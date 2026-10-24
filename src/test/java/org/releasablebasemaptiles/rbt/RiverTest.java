package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmReader;
import com.onthegomap.planetiler.reader.osm.OsmRelationInfo;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.DeferredRivers;

class RiverTest {
  @TempDir Path temporary;
  @Test void realPbfRetainsOutsideBoundsMembersForFullRelationLength() throws Exception {
    Path output = temporary.resolve("river.mbtiles");
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/complete-river.osm.pbf","--output="+output,"--layers=water_line","--bounds=0,0,1,1","--threads=2","--tmpdir="+temporary.resolve("work")});
    var json = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Path.of(output+".build.json").toFile());
    assertEquals(3,json.path("deferredGeometry").path("rivers").path("memberRows").asInt());
    assertFalse(Path.of(json.path("deferredGeometry").path("database").asText()).startsWith(temporary.resolve("work")),"The join database must survive Planetiler's startup cleanup");
    boolean found = false;
    try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:"+output); var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT tile_data FROM tiles WHERE zoom_level=8")) {
      while (rows.next()) {
        byte[] tile; try (var gzip = new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(1)))) { tile = gzip.readAllBytes(); }
        for (var feature : com.onthegomap.planetiler.VectorTile.decode(tile)) if ("Whole River".equals(feature.tags().get("name"))) {
          found = true; assertEquals(8L,feature.tags().get("z_level"));
        }
      }
    }
    assertTrue(found,"The full 334 km relation must appear at z8 despite the small processing bounds");
  }
  @Test void lengthThresholdsIncludeTheirExactBoundary() {
    assertEquals(6,DeferredRivers.minimumZoom(500000)); assertEquals(7,DeferredRivers.minimumZoom(499999));
    assertEquals(7,DeferredRivers.minimumZoom(400000)); assertEquals(8,DeferredRivers.minimumZoom(300000)); assertEquals(9,DeferredRivers.minimumZoom(299999));
  }
  @Test void parallelWholeRelationUnionsPreserveOrderedGeometryAndIntermittentAttributes() throws Exception {
    var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("water_line"));
    var reader=new WKTReader();var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());List<FeatureCollector.Feature> reference=null;
    for(int threads:List.of(1,4))try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("river-parallel-"+threads+".sqlite"))){
      for(int relation=0;relation<32;relation++)for(int part=0;part<3;part++){
        double x=relation+part*1.5;store.add("river_member",relation*3L+part,Map.of("relation_id",relation,"name","River "+relation,"intermittent",part!=1),reader.read("LINESTRING("+x+" 1,"+(x+2)+" 1)"));
      }
      var rivers=new DeferredRivers(store,100000,threads);var output=new ArrayList<FeatureCollector.Feature>();var diagnostics=rivers.finish(profile,factory,output::add);assertEquals(32,output.size());
      if(reference==null){reference=output;continue;}
      for(int i=0;i<output.size();i++){
        var left=reference.get(i);var right=output.get(i);assertEquals(left.getGeometry(),right.getGeometry());assertEquals(left.getMinZoom(),right.getMinZoom());assertEquals(left.getMaxZoom(),right.getMaxZoom());
        for(int z=6;z<=9;z++)assertEquals(left.getAttrsAtZoom(z),right.getAttrsAtZoom(z));
      }
      assertTrue(((Number)((Map<?,?>)diagnostics.get("workers")).get("peakActiveWorkers")).intValue()>1);
    }
  }
  @Test void sourceMappingUsesRelationTagsAndPreservesNegativeImposmId() throws Exception {
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"),"reference-2026-09");
    var row = mappings.relationMemberRow("waterway_relation",new OsmElement.Relation(12,Map.of("waterway","river","name","Raw name","name:en","English"),List.of()));
    assertEquals(-12L,row.get("osm_id")); assertEquals("Raw name",row.get("name"));
    assertNull(mappings.relationMemberRow("waterway_relation",new OsmElement.Relation(13,Map.of("route","road"),List.of())));
  }
  @Test void overlappingMembersUnionBeforeLengthAndIntermittentIsAndAcrossMembers() throws Exception {
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),mappings,Set.of("water_line"));
    profile.enableGeometryJoins(temporary.resolve("rivers.sqlite"),1000,1000);
    var info = profile.preprocessOsmRelation(new OsmElement.Relation(1,Map.of("type","waterway","waterway","river","name","Whole River"),List.of())).getFirst();
    var reader = new WKTReader(); var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    var geometries = List.of("LINESTRING(0 0,2.5 0)","LINESTRING(2 0,4.5 0)","LINESTRING(0 1,20 1)","LINESTRING(0 2,1 2,0 2)");
    for (int index=0;index<geometries.size();index++) {
      String role = index==2?"side_stream":index==1?"main_stream":"";
      List<OsmReader.RelationMember<OsmRelationInfo>> membership = List.of(new OsmReader.RelationMember<>(role,info,List.of()));
      var source = SimpleFeature.createFakeOsmFeature(reader.read(geometries.get(index)),Map.of("waterway","river","intermittent",index==0?"yes":"no","name","Member name"),"osm","",index+1,membership);
      profile.processFeature(source,factory.get(source));
    }
    var output = new ArrayList<FeatureCollector.Feature>(); profile.finish("osm",factory,output::add);
    assertEquals(1,output.size()); var river = output.getFirst();
    assertEquals(6,river.getMinZoom()); assertEquals(9,river.getMaxZoom()); assertEquals("Whole River",river.getAttrsAtZoom(6).get("name"));
    assertFalse(river.getAttrsAtZoom(6).containsKey("intermittent")); assertFalse(river.getAttrsAtZoom(6).containsKey("brunnel"));
    assertEquals(4.5/360,river.getGeometry().getLength(),1e-12);
    assertEquals(2L,((Map<?,?>)profile.deferredDiagnostics().get("rivers")).get("memberRows"));
  }
}
