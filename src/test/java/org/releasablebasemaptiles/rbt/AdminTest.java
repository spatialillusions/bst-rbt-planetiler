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
import org.locationtech.jts.io.WKTReader;

class AdminTest {
  @Test void profileEnablesEveryNonContourContractLayer() throws Exception {
    var contract = new LayerContract(Path.of("config/layer-contract.json"));
    assertEquals(contract.layers().keySet(),RbtProfile.IMPLEMENTED); assertEquals(63,RbtProfile.IMPLEMENTED.size());
    var profile = new RbtProfile(contract,new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("adm0_label"));
    assertTrue(profile.attribution().contains("National Geospatial-Intelligence Agency")); assertTrue(profile.attribution().contains("OurAirports"));
    assertEquals(6,new com.fasterxml.jackson.databind.ObjectMapper().readTree(profile.extraArchiveMetadata().get("license")).size());
  }
  @Test void preparedAdministrativeFeaturesKeepNamesTypesAndZoomRanges() throws Exception {
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("adm0_label","adm2_line"));
    var factory = new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory()); var reader = new WKTReader();
    var sources = java.util.List.of(
      SimpleFeature.create(reader.read("POINT(10 10)"),Map.of("iso_3","AAA","adm0_name","Island (FR.)","nga_short_name","I. (FR.)","status_cd",98,"area",1200.5,"unused","internal"),"admin_adm0_label","",1),
      SimpleFeature.create(reader.read("LINESTRING(10 10,10.1 10.1)"),Map.of("iso_2","AA","iso_3","AAA","adm0_name","Name","adm1_name","County","status_cd",1),"admin_adm2_line","",2));
    for (var source : sources) {
      var collector = factory.get(source); profile.processFeature(source,collector); var features = new ArrayList<FeatureCollector.Feature>(); collector.forEach(features::add);
      assertEquals(1,features.size()); var feature = features.getFirst();
      assertEquals(source.isPoint()?0:11,feature.getMinZoom()); assertEquals(13,feature.getMaxZoom());
      assertFalse(feature.getAttrsAtZoom(13).containsKey("unused"));
      assertEquals("AAA",feature.getAttrsAtZoom(13).get("iso_3"));
      assertInstanceOf(Long.class,feature.getAttrsAtZoom(13).get("status_cd"));
    }
  }
}
