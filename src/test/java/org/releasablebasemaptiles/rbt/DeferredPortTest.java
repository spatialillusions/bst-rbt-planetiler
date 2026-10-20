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

class DeferredPortTest {
  @TempDir Path temporary;
  @Test void sliversAndExactDuplicatesUseFractionalContainmentAndOneWinner() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of("port_polygon", "port_label"));
    profile.enableGeometryJoins(temporary.resolve("ports.sqlite"), 100, 100);
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory()); var reader = new WKTReader();
    var inputs = List.of("POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))", "POLYGON((-0.0004 0,0.0096 0,0.0096 0.01,-0.0004 0.01,-0.0004 0))", "POLYGON((0 0,0.01 0,0.01 0.01,0 0.01,0 0))");
    // Reverse input order to ensure the canonical source-ID tie-break controls the winner.
    for (int i = 2; i >= 0; i--) {
      var source = SimpleFeature.create(reader.read(inputs.get(i)), Map.of("landuse", "port", "name", "Port " + i), "osm", "", i+1);
      profile.processFeature(source, factory.get(source));
    }
    var output = new ArrayList<FeatureCollector.Feature>(); profile.finish("osm", factory, output::add);
    var polygons = output.stream().filter(f -> f.getLayer().equals("port_polygon")).toList();
    assertEquals(3, polygons.size()); assertEquals(List.of(0L,1L,1L), polygons.stream().map(f -> (Long) f.getAttrsAtZoom(13).get("contained")).toList());
    var labels = output.stream().filter(f -> f.getLayer().equals("port_label")).toList();
    assertFalse(labels.getFirst().getAttrsAtZoom(13).containsKey("contained")); assertTrue(labels.stream().allMatch(f -> Double.valueOf(1).equals(f.getAttrsAtZoom(13).get("rank"))));
  }
}
