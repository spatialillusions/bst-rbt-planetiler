package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.DeferredRivers;
import org.releasablebasemaptiles.rbt.geometry.DeferredWater;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

class DeferredGeometryBudgetTest {
  @TempDir Path temporary;
  private final FeatureCollector.Factory factory =
    new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());

  private static RbtProfile profile(String layer) throws Exception {
    return new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),
      new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of(layer));
  }

  @Test void waterContinuesWithBoundedSourceAndConnectedClusterOutput() throws Exception {
    var warnings = new Warnings(DeferredWater.class);
    try (warnings; var store = new SpatialStore(temporary.resolve("water.sqlite"))) {
      var water = new DeferredWater(store, 20, 8, 2);
      var reader = new WKTReader();
      water.add(11, reader.read("POLYGON((18 59,18.01 59,18.01 59.01,18 59.01,18 59))"), 10);
      water.add(12, reader.read("POLYGON((18.01 59,18.02 59,18.02 59.01,18.01 59.01,18.01 59))"), 10);
      var geometryFactory = new GeometryFactory();
      water.add(13, geometryFactory.createPoint(new Coordinate(19,59)).buffer(.01, 24), 10);
      var output = new ArrayList<FeatureCollector.Feature>();
      var diagnostics = water.finish(profile("water_polygon"), factory, output::add);
      var recovery = (Map<?,?>) diagnostics.get("vertexBudgetRecovery");
      assertEquals(1L,recovery.get("oversizedSources"));
      assertEquals(1L,recovery.get("oversizedComponents"));
      assertEquals(2L,recovery.get("recoveryUnionBatches"));
      assertEquals(0L,recovery.get("droppedPieces"));
      assertEquals(2, warnings.messages.size());
      assertEquals(2, output.stream().filter(feature -> feature.getMinZoom() == 12).count());
      assertTrue(output.stream().filter(feature -> feature.getMinZoom() == 10).count() > 2);
      assertTrue(output.stream().allMatch(feature -> feature.getGeometry().getNumPoints() <= 8 && feature.getGeometry().isValid()));
    }
  }

  @Test void riverPreservesGroupAttributesAndLengthZoomAcrossBoundedBatches() throws Exception {
    var warnings = new Warnings(DeferredRivers.class);
    try (warnings; var store = new SpatialStore(temporary.resolve("rivers.sqlite"))) {
      var reader = new WKTReader();
      store.add("river_member", 1, Map.of("relation_id",101,"name","Long River","intermittent",true),
        reader.read("LINESTRING(0 0,1 0,2 0,3 0,4 0)"));
      store.add("river_member", 2, Map.of("relation_id",101,"name","Long River","intermittent",false),
        reader.read("LINESTRING(4 0,5 0,6 0)"));
      store.add("river_member", 3, Map.of("relation_id",102,"name","Small River","intermittent",true),
        reader.read("LINESTRING(10 0,10.5 0)"));
      var output = new ArrayList<FeatureCollector.Feature>();
      var diagnostics = new DeferredRivers(store,4,2).finish(profile("water_line"),factory,output::add);
      assertEquals(2L,diagnostics.get("relationGroups"));
      var recovery = (Map<?,?>) diagnostics.get("vertexBudgetRecovery");
      assertEquals(1L,recovery.get("oversizedRelations"));
      assertEquals(3L,recovery.get("recoveryUnionBatches"));
      assertEquals(1,warnings.messages.size());
      var large = output.stream().filter(feature -> "Long River".equals(feature.getAttrsAtZoom(9).get("name"))).toList();
      assertEquals(3,large.size());
      assertTrue(large.stream().allMatch(feature -> feature.getMinZoom() == 6
        && feature.getGeometry().getNumPoints() <= 4 && feature.getAttrsAtZoom(9).get("intermittent") == null));
      assertTrue(output.stream().anyMatch(feature -> feature.getMinZoom() == 9
        && "Small River".equals(feature.getAttrsAtZoom(9).get("name"))));
    }
  }

  private static final class Warnings extends Handler implements AutoCloseable {
    private final Logger logger;
    private final ArrayList<LogRecord> messages = new ArrayList<>();
    Warnings(Class<?> type) {
      logger = Logger.getLogger(type.getName());
      logger.addHandler(this);
    }
    @Override public void publish(LogRecord record) {
      if (record.getLevel() == Level.WARNING) messages.add(record);
    }
    @Override public void flush() {}
    @Override public void close() { logger.removeHandler(this); }
  }
}
