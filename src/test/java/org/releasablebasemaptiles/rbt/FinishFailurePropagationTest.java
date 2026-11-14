package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;

class FinishFailurePropagationTest {
  @TempDir Path temporary;

  @Test void deferredConsumerFailurePropagatesAndClosesGeometryStore() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),
        new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("place_labels"));
    Path database = temporary.resolve("islands.sqlite");
    profile.enableGeometryJoins(database, 100, 100);
    var collectors = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());
    var input = SimpleFeature.create(new WKTReader().read("POINT(1 1)"),
        Map.of("place", "island", "name", "Failure fixture"), "osm", "", 1);
    profile.processFeature(input, collectors.get(input));
    var injected = new IllegalStateException("Injected finish consumer failure");
    var failure = assertThrows(IllegalStateException.class,
        () -> profile.finish("osm", collectors, feature -> { throw injected; }));
    assertEquals("Deferred geometry generation failed", failure.getMessage());
    assertEquals(1, profile.processingFailures());
    assertTrue(profile.failureExamples().stream().anyMatch(row -> "osm_finish".equals(row.get("source"))));
    Path closed = temporary.resolve("closed.sqlite");
    Files.move(database, closed);
    Files.delete(closed);
  }
}
