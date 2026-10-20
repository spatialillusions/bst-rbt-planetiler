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
import org.releasablebasemaptiles.rbt.geometry.DeferredIslands;

class DeferredIslandTest {
  @TempDir Path temporary;
  @Test void islandNodeDeduplicationPreservesOriginalEmptyEnglishComparison() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("place_labels"));
    profile.enableGeometryJoins(temporary.resolve("islands.sqlite"), 100, 100);
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory()); var reader = new WKTReader();
    var polygon = SimpleFeature.create(reader.read("POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))"), Map.of("place", "island", "name", "Island"), "osm", "", 1);
    var output = new ArrayList<FeatureCollector.Feature>(); var surface = factory.get(polygon); profile.processFeature(polygon, surface); for (var feature : surface) output.add(feature);
    for (var input : Map.of(2, Map.of("name", "Island"), 3, Map.of("name", "Different"), 4, Map.of("name", "Different", "name:en", "Unique English"), 5, Map.of("name", "Far")).entrySet()) {
      var tags = new java.util.HashMap<String,Object>(input.getValue()); tags.put("place", "island");
      var point = SimpleFeature.create(reader.read(input.getKey() == 5 ? "POINT(0.5 0.5)" : "POINT(0.005 0.005)"), tags, "osm", "", input.getKey());
      profile.processFeature(point, factory.get(point));
    }
    profile.finish("osm", factory, output::add);
    assertEquals(3, output.size());
    assertEquals(Set.of("Island", "Unique English", "Far"), output.stream().map(f -> f.getAttrsAtZoom(13).get("name")).collect(java.util.stream.Collectors.toSet()));
    assertEquals(2L, ((Map<?,?>) profile.deferredDiagnostics().get("islands")).get("suppressedDuplicatePoints"));
  }
  @Test void islandRanksAndNamingOverridesAreExplicit() {
    assertEquals(7, DeferredIslands.rank(9_999_999)); assertEquals(6, DeferredIslands.rank(10_000_000));
    assertEquals(3, DeferredIslands.rank(8_000_000_000.0)); assertEquals(1, DeferredIslands.rank(1e12));
    assertEquals("Etorofu", DeferredIslands.polygonName(-2103185, "Local", "English"));
    assertEquals("Abu Musa", DeferredIslands.polygonName(468798441, "Local", "English"));
    assertEquals("English", DeferredIslands.polygonName(1, "Local", "English"));
  }
}
