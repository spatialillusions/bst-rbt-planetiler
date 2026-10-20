package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class HydrographicTest {
  @Test void curatedAndUnrankedLabelsKeepDifferentZoomEligibilityAndOnlyExportFields() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("hydrographic_label"));
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    for (var tags : java.util.List.of(Map.<String,Object>of("name","Curated sea","desig_cd","SEA","class","sea","scalerank",2,"min_label",2.5,"display","not exported"),Map.<String,Object>of("name","Local bay","desig_cd","BAY","class","bay(s)","name_rank","1"))) {
      var source = SimpleFeature.create(new WKTReader().read("POINT(10 10)"),tags,"hydrographic","",1); var collector = factory.get(source);
      profile.processFeature(source,collector); var output = new java.util.ArrayList<FeatureCollector.Feature>(); collector.forEach(output::add);
      int expected = tags.containsKey("min_label") ? 3 : 9;
      assertEquals(expected,output.getFirst().getMinZoom());
      assertEquals(13,output.getLast().getMaxZoom());
      for (var feature : output) {
        var attrs = feature.getAttrsAtZoom(13); assertFalse(attrs.containsKey("name_rank")); assertFalse(attrs.containsKey("display")); assertEquals(tags.get("name"),attrs.get("name"));
      }
    }
  }
}
