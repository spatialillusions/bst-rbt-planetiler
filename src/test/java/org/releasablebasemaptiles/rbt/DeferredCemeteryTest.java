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
  @Test void properContainmentAndRanksAreComputedBeforeFiltering() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("cemetery_polygon", "cemetery_label"));
    profile.enableGeometryJoins(temporary.resolve("landuse.sqlite"), 100, 100);
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory());
    var reader = new WKTReader(); long id = 1;
    for (String wkt : List.of("POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))", "POLYGON((0.001 0.001,0.009 0.001,0.009 0.009,0.001 0.009,0.001 0.001))", "POLYGON((0 0,0.005 0,0.005 0.005,0 0.005,0 0))", "POLYGON((0.02 0,0.025 0,0.025 0.005,0.02 0.005,0.02 0))")) {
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
