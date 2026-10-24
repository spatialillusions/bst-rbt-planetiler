package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.IntComponents;

class DeferredWaterTest {
  @TempDir Path temporary;
  @Test void parallelComponentsPreserveEmissionOrderAndStayWithinInputBudgets() throws Exception {
    var serial = finishOrderedWater(1);
    var parallel = finishOrderedWater(4);
    assertEquals(serial.get("features"), parallel.get("features"));
    var diagnostics = (Map<?,?>) parallel.get("diagnostics");
    assertEquals(12L, diagnostics.get("clusters"));
    assertTrue((int) diagnostics.get("peakQueuedClusters") <= 4);
    assertTrue((long) diagnostics.get("peakBufferedInputVertices") <= 80);
  }
  private Map<String,Object> finishOrderedWater(int threads) throws Exception {
    try (var store = new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("ordered-"+threads+".sqlite"))) {
      var water = new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store, 100, 40, threads);
      var reader = new WKTReader();
      for (int group=0; group<12; group++) for (int member=0; member<4; member++) {
        double x=18+group*.1+member*.01;
        water.add(group*4+member, reader.read("POLYGON(("+x+" 59,"+(x+.01)+" 59,"+(x+.01)+" 59.01,"+x+" 59.01,"+x+" 59))"), 10);
      }
      var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("water_polygon"));
      var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());
      var features = new ArrayList<String>(); var writer = new org.locationtech.jts.io.WKBWriter();
      long caller = Thread.currentThread().threadId();
      var diagnostics = water.finish(profile, factory, feature -> {
        assertEquals(caller, Thread.currentThread().threadId());
        features.add(java.util.HexFormat.of().formatHex(writer.write(feature.getGeometry()))+":"+
          feature.getMinZoom()+":"+feature.getMaxZoom()+":"+feature.getAttrsAtZoom(13));
      });
      return Map.of("features",features,"diagnostics",diagnostics);
    }
  }
  @Test void waterClustersAreCappedBeforeTilingAndSnappedOnce() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("water_polygon"));
    profile.enableGeometryJoins(temporary.resolve("water.sqlite"), 100, 1000);
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());
    var reader = new WKTReader();
    for (var input : Map.of(1, "POLYGON((18 59,18.01 59,18.01 59.01,18 59.01,18 59))", 2, "POLYGON((18.0100004 59,18.02 59,18.02 59.01,18.0100004 59.01,18.0100004 59))", 3, "POLYGON((18.1 59,18.11 59,18.11 59.01,18.1 59.01,18.1 59))").entrySet()) {
      var source = SimpleFeature.create(reader.read(input.getValue()), Map.of("natural", "water"), "osm", "", input.getKey());
      var collector = factory.get(source); profile.processFeature(source, collector);
      assertFalse(collector.iterator().hasNext());
    }
    var output = new ArrayList<FeatureCollector.Feature>(); profile.finish("osm", factory, output::add);
    assertEquals(1L, ((Map<?,?>) profile.deferredDiagnostics().get("water")).get("clusters")); assertEquals(2L, ((Map<?,?>) profile.deferredDiagnostics().get("water")).get("touchingMembers"));
    var merged = output.stream().filter(f -> f.getMinZoom() == 12 && Boolean.FALSE.equals(f.getAttrsAtZoom(13).get("capped"))).toList();
    assertEquals(1, merged.size()); assertTrue(merged.getFirst().getGeometry().isValid()); assertEquals(13, merged.getFirst().getMaxZoom());
    var capped = output.stream().filter(f -> Boolean.TRUE.equals(f.getAttrsAtZoom(11).get("capped"))).toList();
    assertEquals(2, capped.size()); assertTrue(capped.stream().allMatch(f -> f.getMaxZoom() == 11));
    assertEquals(4, output.size());
  }
  @Test void compactComponentsReconcileChainsAndRetainTheirSizes() {
    var graph = new IntComponents(5); for (int i = 1; i <= 5; i++) graph.add(i);
    graph.union(3,4); graph.union(1,2); graph.union(2,3);
    assertEquals(1, graph.root(4)); assertEquals(4, graph.size(3)); assertEquals(1, graph.size(5)); assertEquals(24, graph.bytes());
  }
  @Test void sparse64BitSharedStoreIdsDoNotInflateTheWaterIndexOrItsBudget() throws Exception {
    try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("sparse.sqlite"))) {
      var reader=new WKTReader();
      store.add("unrelated",1,Map.of(),reader.read("POINT(0 0)"));
      try(var sql=store.connection().createStatement()) {
        sql.execute("INSERT INTO features SELECT 5000000000,family,source_id,attrs,geom,xmin,xmax,ymin,ymax FROM features WHERE fid=1");
      }
      var water=new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store,2,1000);
      water.add(20,reader.read("POLYGON((18 59,18.01 59,18.01 59.01,18 59.01,18 59))"),10);
      water.add(21,reader.read("POLYGON((18.01 59,18.02 59,18.02 59.01,18.01 59.01,18.01 59))"),10);
      var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("water_polygon"));
      var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
      var output=new ArrayList<FeatureCollector.Feature>();
      var diagnostics=water.finish(profile,factory,output::add);
      assertEquals(2,diagnostics.get("componentRecords"));assertEquals(12L,diagnostics.get("componentIndexBytes"));
      assertEquals(1L,diagnostics.get("clusters"));assertEquals(2L,diagnostics.get("touchingMembers"));assertEquals(3,output.size());
      assertTrue(output.stream().allMatch(f->f.getGeometry().isValid()));
    }
  }
}
