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
}
