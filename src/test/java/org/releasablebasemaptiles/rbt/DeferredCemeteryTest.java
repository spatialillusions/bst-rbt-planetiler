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

class DeferredCemeteryTest {
  @TempDir Path temporary;
  @Test void subtypeCaseRulesMatchTheSqlRatherThanLowercasingEveryPredicate() {
    for(String value:List.of("cemetery","CEMETERY","pet_Cemetery","graveyard","GRAVEYARD","grave_yard","grave","gravesite","burial_ground"))assertTrue(org.releasablebasemaptiles.rbt.layers.CemeteryRules.eligible(value),value);
    for(String value:List.of("GRAVE_YARD","GRAVE","GRAVESITE","BURIAL_GROUND","yes","industrial","grave_site"))assertFalse(org.releasablebasemaptiles.rbt.layers.CemeteryRules.eligible(value),value);
    assertFalse(org.releasablebasemaptiles.rbt.layers.CemeteryRules.eligible(null));
  }
  @Test void unnamedPartsShareOneGlobalRankPartitionIncludingContainedPartsAndTies() throws Exception {
    var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("cemetery_polygon","cemetery_label"));
    profile.enableGeometryJoins(temporary.resolve("unnamed.sqlite"),100,100);
    var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());var reader=new WKTReader();long id=1;
    for(String wkt:List.of(
      "POLYGON((20 20,20.02 20,20.02 20.02,20 20.02,20 20))",
      "POLYGON((20.001 20.001,20.019 20.001,20.019 20.019,20.001 20.019,20.001 20.001))",
      "POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))",
      "POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))",
      "POLYGON((20 20,20.005 20,20.005 20.005,20 20.005,20 20))")) {
      var input=SimpleFeature.create(reader.read(wkt),Map.of("landuse","cemetery"),"osm","",id++);profile.processFeature(input,factory.get(input));
    }
    var output=new ArrayList<FeatureCollector.Feature>();profile.finish("osm",factory,output::add);
    var labels=output.stream().filter(f->f.getLayer().equals("cemetery_label")).toList();
    assertEquals(List.of(1.0,3.0,3.0,5.0),labels.stream().map(f->(Double)f.getAttrsAtZoom(13).get("rank")).sorted().toList());
    assertTrue(labels.stream().noneMatch(f->f.getAttrsAtZoom(13).containsKey("name")));
    assertEquals(1L,((Map<?,?>)profile.deferredDiagnostics().get("cemeteries")).get("properlyContainedParts"));
  }
  @Test void rankUsesFullPrecisionAreaEvenWhenExportedFloatAreasTie() throws Exception {
    var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("cemetery_polygon","cemetery_label"));
    var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());var reader=new WKTReader();
    try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("rank-precision.sqlite"))) {
      var cemetery=new org.releasablebasemaptiles.rbt.geometry.DeferredCemeteries(store);
      var attrs=Map.<String,Object>of("name","Shared","subclass","cemetery","area",1000f);
      cemetery.add(SimpleFeature.fromLatLonGeometry(reader.read("POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))"),1),attrs);
      cemetery.add(SimpleFeature.fromLatLonGeometry(reader.read("POLYGON((0.02 0,0.030000000001 0,0.030000000001 0.01,0.02 0.01,0.02 0))"),2),attrs);
      var output=new ArrayList<FeatureCollector.Feature>();cemetery.finish(profile,factory,output::add);
      var labels=output.stream().filter(f->f.getLayer().equals("cemetery_label")).toList();
      assertEquals(2,labels.size());assertEquals(labels.get(0).getAttrsAtZoom(13).get("area_part"),labels.get(1).getAttrsAtZoom(13).get("area_part"));
      assertEquals(2.0,labels.get(0).getAttrsAtZoom(13).get("rank"));assertEquals(1.0,labels.get(1).getAttrsAtZoom(13).get("rank"));
      assertTrue(labels.stream().noneMatch(f->f.getAttrsAtZoom(13).containsKey("_rank_area")));
    }
  }
  @Test void containmentUsesFullWidthStoreIdsRatherThanTruncatingToAnotherPart() throws Exception {
    var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("cemetery_polygon","cemetery_label"));
    var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());var reader=new WKTReader();
    try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("wide-ids.sqlite"))) {
      var cemetery=new org.releasablebasemaptiles.rbt.geometry.DeferredCemeteries(store);
      var attrs=Map.<String,Object>of("name","Shared","subclass","cemetery","area",1000f);
      cemetery.add(SimpleFeature.fromLatLonGeometry(reader.read("POLYGON((10 10,10.01 10,10.01 10.01,10 10.01,10 10))"),1),attrs);
      try(var sql=store.connection().createStatement()){sql.executeUpdate("INSERT INTO features(fid,family,source_id,attrs,geom,xmin,xmax,ymin,ymax) SELECT 4294967296,'unrelated',0,'{}',geom,xmin,xmax,ymin,ymax FROM features WHERE fid=1");}
      cemetery.add(SimpleFeature.fromLatLonGeometry(reader.read("POLYGON((10.001 10.001,10.009 10.001,10.009 10.009,10.001 10.009,10.001 10.001))"),2),attrs);
      var output=new ArrayList<FeatureCollector.Feature>();var diagnostics=cemetery.finish(profile,factory,output::add);
      assertEquals(1L,diagnostics.get("properlyContainedParts"));assertEquals(1L,diagnostics.get("includedParts"));assertEquals(2,output.size());
    }
  }
  @Test void properContainmentAndRanksAreComputedBeforeFiltering() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("cemetery_polygon", "cemetery_label"));
    profile.enableGeometryJoins(temporary.resolve("landuse.sqlite"), 100, 100);
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());
    var reader = new WKTReader(); long id = 1;
    for (String wkt : List.of("POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))", "POLYGON((0.001 0.001,0.009 0.001,0.009 0.009,0.001 0.009,0.001 0.001))", "POLYGON((0 0,0.005 0,0.005 0.005,0 0.005,0 0))", "POLYGON((0 0,0.005 0,0.005 0.005,0 0.005,0 0))")) {
      var source = SimpleFeature.create(reader.read(wkt), Map.of("landuse", "cemetery", "name", "Shared", "religion", "christian"), "osm", "", id++);
      profile.processFeature(source, factory.get(source));
    }
    var output = new ArrayList<FeatureCollector.Feature>(); profile.finish("osm", factory, output::add);
    var labels = output.stream().filter(f -> f.getLayer().equals("cemetery_label")).toList();
    assertEquals(3, labels.size());
    assertEquals(List.of(1.0,3.0,3.0), labels.stream().map(f -> (Double) f.getAttrsAtZoom(13).get("rank")).sorted().toList());
    assertTrue(labels.stream().allMatch(f -> Double.valueOf(0).equals(f.getAttrsAtZoom(13).get("contained"))));
    assertEquals(1L, ((Map<?,?>) profile.deferredDiagnostics().get("cemeteries")).get("properlyContainedParts"));
  }
}
