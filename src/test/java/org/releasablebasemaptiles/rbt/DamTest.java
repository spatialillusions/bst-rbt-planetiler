package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.DeferredDams;
import org.releasablebasemaptiles.rbt.geometry.GeographyBuffer;
import org.releasablebasemaptiles.rbt.layers.DamRules;

class DamTest {
  @TempDir Path temporary;
  private final WKTReader reader = new WKTReader();
  @Test void surfacePrecedenceMatchesDistinctPointAndHighwaySqlRules() {
    assertEquals("hard",DamRules.ownSurface(Map.of("surface","ROCK","material","earth")));
    assertEquals("loose",DamRules.ownSurface(Map.of("surface","","material","earth_fill")));
    assertNull(DamRules.ownSurface(Map.of("surface","unknown","material","concrete")));
    assertNull(DamRules.ownSurface(Map.of("surface"," concrete ")));
    assertNull(DamRules.pointSurface("paved")); assertEquals("hard",DamRules.pointSurface("rock"));
    assertEquals("loose",DamRules.roadSurface("unpaved")); assertEquals("loose",DamRules.roadSurface("rock"));
    assertEquals("hard",DamRules.roadSurface("gravel; asphalt")); assertNull(DamRules.roadSurface("unpavedx".replace("unpaved","semipaved")));
  }
  @Test void metreCorridorsUseLocalProjectionIncludingSouthernAndPolarCoordinates() throws Exception {
    for (String wkt : List.of("LINESTRING(18 59,18.001 59)","LINESTRING(151 -34,151.001 -34)","LINESTRING(10 78,10.001 78)")) {
      var line = reader.read(wkt); var corridor = GeographyBuffer.buffer(line,20);
      assertTrue(corridor.isValid()); assertTrue(corridor.contains(line));
      double latitudeRadiusMetres = (corridor.getEnvelopeInternal().getMaxY() - line.getEnvelopeInternal().getMaxY()) * 111_132;
      assertEquals(20,latitudeRadiusMetres,0.5);
    }
    assertThrows(IllegalArgumentException.class,() -> GeographyBuffer.buffer(reader.read("LINESTRING(170 10,-170 10)"),20));
  }
  private RbtProfile profile() throws Exception {
    return profile("joins");
  }
  private RbtProfile profile(String name) throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("dam_polygon","dam_line","dam_label"));
    profile.enableGeometryJoins(temporary.resolve(name+".sqlite"),1000,10000); return profile;
  }
  private SimpleFeature source(int id, String wkt, Map<String,Object> tags) throws Exception { return SimpleFeature.create(reader.read(wkt),tags,"osm","",id); }
  @Test void sourceJoinsAggregateSplitRoadsRemoveAreaEchoesAndDeduplicateLabels() throws Exception {
    var profile = profile(); var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    var inputs = inputs();
    for (var input : inputs) profile.processFeature(input,factory.get(input));
    var output = new ArrayList<FeatureCollector.Feature>(); profile.finish("osm",factory,output::add);
    assertExpectedJoins(output,profile);
  }
  private List<SimpleFeature> inputs() throws Exception {
    return List.of(
      source(1,"POLYGON((10 10,10.001 10,10.001 10.0001,10 10.0001,10 10))",Map.of("waterway","dam","name","Outer Dam")),
      source(2,"LINESTRING(10 10.00005,10.0005 10.00005)",Map.of("highway","service","surface","concrete")),
      source(3,"LINESTRING(10.0005 10.00005,10.001 10.00005)",Map.of("highway","service","surface","asphalt")),
      source(4,"LINESTRING(10 10.00005,10.001 10.00005)",Map.of("waterway","dam","name","Area Echo")),
      source(5,"POINT(10.0005 10.00005)",Map.of("waterway","dam")),
      source(6,"LINESTRING(10.01 10.01,10.011 10.01)",Map.of("waterway","weir","name","River Weir")),
      source(7,"LINESTRING(10.01 10.01005,10.011 10.01005)",Map.of("highway","service","surface","gravel")),
      source(8,"LINESTRING(10.009 10.014,10.012 10.014)",Map.of("waterway","stream")),
      source(9,"POINT(20 20)",Map.of("waterway","dam","name","Point Dam","surface","rock")),
      source(10,"POINT(21 21)",Map.of("waterway","dam","name:en","Only English")),
      source(11,"POLYGON((30 30,30.00005 30,30.00005 30.00005,30 30.00005,30 30))",Map.of("waterway","dam","name","Surface label","surface","concrete")),
      source(12,"LINESTRING(29.9999 30.000025,29.99999 30.000025)",Map.of("waterway","weir","name","Nearby curve","surface","concrete")));
  }
  private void assertExpectedJoins(List<FeatureCollector.Feature> output,RbtProfile profile) {
    var polygons = output.stream().filter(f -> f.getLayer().equals("dam_polygon")).toList(); assertEquals(2,polygons.size());
    assertEquals("hard",polygons.getFirst().getAttrsAtZoom(13).get("surface"));
    var lines = output.stream().filter(f -> f.getLayer().equals("dam_line")).toList(); assertEquals(2,lines.size());
    var weir = lines.stream().filter(f -> "River Weir".equals(f.getAttrsAtZoom(13).get("name"))).findFirst().orElseThrow();
    assertEquals("loose",weir.getAttrsAtZoom(13).get("surface")); assertEquals(0.001,((Number)weir.getAttrsAtZoom(13).get("length")).doubleValue(),1e-10);
    var labels = output.stream().filter(f -> f.getLayer().equals("dam_label")).toList(); assertEquals(3,labels.size());
    assertTrue(labels.stream().allMatch(f -> !f.getAttrsAtZoom(13).containsKey("name")));
    assertEquals(1,labels.stream().filter(f -> "Y".equals(f.getAttrsAtZoom(13).get("water_intersect"))).count());
    assertEquals(1,labels.stream().filter(f -> "N".equals(f.getAttrsAtZoom(13).get("dam_srf_crv_intersect"))).count());
    var diagnostics = (Map<?,?>)profile.deferredDiagnostics().get("dams");
    assertEquals(1L,diagnostics.get("suppressedAreaEchoes")); assertEquals(1L,diagnostics.get("suppressedNearbyCurveLabels"));
  }
  @Test void selectiveContextPreservesEveryJoinWhileDiscardingUnrelatedDependencies() throws Exception {
    var mappings=new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    var inputs=new ArrayList<>(inputs());
    inputs.add(source(101,"LINESTRING(-100 -20,-90 -20)",Map.of("highway","service","surface","asphalt")));
    inputs.add(source(102,"LINESTRING(-100 -19,-90 -19)",Map.of("waterway","river")));
    // Long dependency extends far outside every target envelope; it must be kept whole.
    inputs.add(source(103,"LINESTRING(9 10.00005,10.001 10.00005,11 10.00005)",Map.of("highway","service","surface","concrete")));
    Path index=temporary.resolve("context.sqlite");Map<String,String> identity=Map.of("input","same-complete-fixture");
    try(var builder=new org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.Builder(index,identity,100,1024*1024)) {
      for(var source:inputs)builder.add(mappings.prepare(source),mappings);builder.complete();
    }
    new com.fasterxml.jackson.databind.ObjectMapper().writeValue(Path.of(index+".source.json").toFile(),Map.of("status","complete","kind","dam-target-envelopes-v1","bytes",java.nio.file.Files.size(index),"sha256",org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.sha256(index)));
    var all=profile("all");var selective=profile("selective");
    var lookup=org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.open(index,identity);selective.setDamDependencyIndex(lookup);
    var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    for(var input:inputs){all.processFeature(input,factory.get(input));selective.processFeature(input,factory.get(input));}
    var expected=new ArrayList<FeatureCollector.Feature>();var actual=new ArrayList<FeatureCollector.Feature>();
    all.finish("osm",factory,expected::add);selective.finish("osm",factory,actual::add);
    assertEquals(expected.size(),actual.size());
    for(int i=0;i<expected.size();i++) {
      assertEquals(expected.get(i).getId(),actual.get(i).getId());
      assertEquals(expected.get(i).getLayer(),actual.get(i).getLayer());
      assertArrayEquals(new org.locationtech.jts.io.WKBWriter().write(expected.get(i).getGeometry()),new org.locationtech.jts.io.WKBWriter().write(actual.get(i).getGeometry()));
      assertEquals(expected.get(i).getGeometry(),actual.get(i).getGeometry());
      for(int zoom=9;zoom<=13;zoom++)assertEquals(expected.get(i).getAttrsAtZoom(zoom),actual.get(i).getAttrsAtZoom(zoom));
    }
    var before=(Map<?,?>)all.deferredDiagnostics().get("dams");var after=(Map<?,?>)selective.deferredDiagnostics().get("dams");
    assertEquals(((Number)before.get("dependencyRecords")).longValue()-2,((Number)after.get("dependencyRecords")).longValue());
    assertEquals(2L,lookup.diagnostics().get("skippedDependencies"));
    assertTrue(((Number)lookup.diagnostics().get("verifiedTargets")).longValue()>0);
    selective.verifyDamDependencyIndex();all.closeLookups();selective.closeLookups();
  }
  @Test void dependencyBudgetEscapesPerFeatureRecovery() throws Exception {
    var profile = profile(); profile.setDamDependencyBudget(1); var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    var source = source(1,"LINESTRING(10 10,10.001 10)",Map.of("highway","service","surface","gravel"));
    profile.processFeature(source,factory.get(source));
    assertThrows(DeferredDams.DependencyBudgetExceeded.class,() -> profile.processFeature(source,factory.get(source)));
    profile.finish("osm",factory,feature -> {});
  }
}
