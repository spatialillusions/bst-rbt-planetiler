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
  @Test void connectivityOverridePreservesUnionWorkersQueuesAndOrderedMultipartEmission() throws Exception {
    var baseline = finishOrderedWater(4);
    for (int[] pair : new int[][]{{4,8},{4,1},{1,8}}) {
      var result = finishOrderedWater(pair[0],pair[1]);
      assertEquals(baseline.get("features"),result.get("features"));
      var diagnostics = (Map<?,?>)result.get("diagnostics");
      assertEquals(pair[1],diagnostics.get("effectiveConnectivityThreads"));
      assertEquals(pair[0],diagnostics.get("effectiveUnionThreads"));
      assertEquals(pair[1],((Map<?,?>)diagnostics.get("connectivity")).get("threads"));
      assertEquals(pair[0],((Map<?,?>)diagnostics.get("union")).get("threads"));
      assertTrue((int)diagnostics.get("peakQueuedClusters") <= pair[0]);
      assertEquals(12L,diagnostics.get("clusters"));
    }
    for(int workers : new int[]{1,4}) {
      var diagnostics=(Map<?,?>)finishOrderedWater(workers).get("diagnostics");
      assertEquals(workers,diagnostics.get("effectiveConnectivityThreads"));
      assertEquals(workers,diagnostics.get("effectiveUnionThreads"));
    }
  }
  @Test void rejectsInvalidConnectivityWithoutOpeningOrMutatingStore() throws Exception {
    try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("invalid.sqlite"))) {
      for(int workers : new int[]{0,65}) assertThrows(IllegalArgumentException.class,
        () -> new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store,100,40,4,workers));
    }
  }
  @Test void failedEmissionClosesUnionWorkersAndStoreCanClose() throws Exception {
    try(var store=new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("failure.sqlite"))) {
      var water=new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store,100,40,4,8);
      var reader=new WKTReader();
      water.add(1,reader.read("POLYGON((18 59,18.01 59,18.01 59.01,18 59.01,18 59))"),10);
      water.add(2,reader.read("POLYGON((18.01 59,18.02 59,18.02 59.01,18.01 59.01,18.01 59))"),10);
      var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("water_polygon"));
      var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
      assertThrows(IllegalStateException.class,()->water.finish(profile,factory,feature->{
        if(feature.getMinZoom()==12)throw new IllegalStateException("fixture consumer failure");
      }));
    }
  }
  private Map<String,Object> finishOrderedWater(int threads) throws Exception { return finishOrderedWater(threads,null); }
  private Map<String,Object> finishOrderedWater(int threads,Integer connectivity) throws Exception {
    try (var store = new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("ordered-"+threads+"-"+connectivity+"-"+java.util.UUID.randomUUID()+".sqlite"))) {
      var water = connectivity==null ? new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store, 100, 40, threads) : new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store,100,40,threads,connectivity);
      var reader = new WKTReader();
      for (int group=0; group<12; group++) for (int member=0; member<4; member++) {
        double x=18+group*.1+member*.01;
        water.add(group*4+member, reader.read("POLYGON(("+x+" 59,"+(x+.01)+" 59,"+(x+.01)+" 59.01,"+x+" 59.01,"+x+" 59))"), 10);
      }
      water.add(1000,reader.read("MULTIPOLYGON(((20 59,20.01 59,20.01 59.01,20 59.01,20 59)),((21 59,21.01 59,21.01 59.01,21 59.01,21 59)))"),10);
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
  @Test void nativeWaterDiagnosticsDescribeTheClosedWorkerAndPassAudit() throws Exception {
    String gis = System.getProperty("rbt.test.gdalConfiguration");
    String root = System.getProperty("rbt.test.nativeWaterRoot");
    org.junit.jupiter.api.Assumptions.assumeTrue(gis != null && root != null && System.getProperty("os.name").startsWith("Windows"),
      "Requires the pinned Windows GIS configuration and owned fixture workspace");
    Path evidence = Path.of(root);
    var properties = Map.of("rbt.geodesic_config", gis, "rbt.geometry_worker_backend", "java",
      "rbt.water_union", "geos-oversized", "rbt.geometry_repair_directory", evidence.toString(),
      "rbt.profile.sha256", "a".repeat(64));
    var previous = new java.util.HashMap<String,String>();
    properties.forEach((key, value) -> previous.put(key, System.setProperty(key, value)));
    try (var store = new org.releasablebasemaptiles.rbt.geometry.SpatialStore(temporary.resolve("native-water.sqlite"))) {
      var water = new org.releasablebasemaptiles.rbt.geometry.DeferredWater(store, 100, 1000);
      var reader = new WKTReader();
      water.add(1, reader.read("POLYGON((18 59,18.01 59,18.01 59.01,18 59.01,18 59))"), 10);
      water.add(2, reader.read("POLYGON((18.01 59,18.02 59,18.02 59.01,18.01 59.01,18.01 59))"), 10);
      var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),
        new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("water_polygon"));
      var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());
      var diagnostics = water.finish(profile, factory, feature -> {});
      var json = new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(diagnostics);
      var nativeWorker = json.path("union").path("oversizedNative");
      assertTrue(nativeWorker.path("closed").asBoolean());
      assertFalse(nativeWorker.path("processAlive").asBoolean(true));
      RegionalRbtControl.verifyNativeWorkers(json, evidence.toRealPath(), new java.util.HashSet<>());
    } finally {
      previous.forEach((key, value) -> {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
      });
    }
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
      var first = reader.read("POLYGON((18 59,18.01 59,18.01 59.01,18 59.01,18 59))");
      var second = reader.read("POLYGON((18.01 59,18.02 59,18.02 59.01,18.01 59.01,18.01 59))");
      water.add(21,first,10);
      store.add("unrelated",2,Map.of(),reader.read("POINT(1 1)"));
      water.add(20,second,10);
      var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("water_polygon"));
      var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
      var output=new ArrayList<FeatureCollector.Feature>();
      var diagnostics=water.finish(profile,factory,output::add);
      assertEquals(2,diagnostics.get("componentRecords"));assertEquals(12L,diagnostics.get("componentIndexBytes"));
      assertEquals(1L,diagnostics.get("clusters"));assertEquals(2L,diagnostics.get("touchingMembers"));assertEquals(3,output.size());
      assertEquals(21L, output.get(0).source().id());
      assertEquals(20L, output.get(1).source().id());
      var writer = new org.locationtech.jts.io.WKBWriter();
      assertArrayEquals(writer.write(com.onthegomap.planetiler.geo.GeoUtils.latLonToWorldCoords(first)),
        writer.write(output.get(0).getGeometry()));
      assertArrayEquals(writer.write(com.onthegomap.planetiler.geo.GeoUtils.latLonToWorldCoords(second)),
        writer.write(output.get(1).getGeometry()));
      assertTrue(output.stream().allMatch(f->f.getGeometry().isValid()));
    }
  }
}
