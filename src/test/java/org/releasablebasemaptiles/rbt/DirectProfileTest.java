package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class DirectProfileTest {
  private List<FeatureCollector.Feature> process(String geometry, Map<String, Object> tags, Set<String> layers) throws Exception {
    var source = SimpleFeature.createFakeOsmFeature(new WKTReader().read(geometry), new HashMap<>(tags), "osm", "", 1, List.of());
    var collector = new FeatureCollector.Factory(PlanetilerConfig.defaults(), Stats.inMemory()).get(source);
    var profile = new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")), new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), layers);
    profile.processFeature(source, collector);
    assertEquals(0, profile.processingFailures());
    return StreamSupport.stream(collector.spliterator(), false).toList();
  }
  private static final String RING = "LINESTRING(18 59,18.01 59,18.01 59.01,18 59.01,18 59)";
  private static final String LINE = "LINESTRING(18 59,18.01 59.01)";

  @Test void changingIntermittentBasinToPermanentReflectingPoolMovesTheSameShape() throws Exception {
    // r13212718 changed these tags on 2026-09-08, after the reference build.
    var layers=Set.of("water_polygon","inland_water_intermittent_polygon");
    var old=process(RING,Map.of("natural","water","water","basin","intermittent","yes"),layers);
    var current=process(RING,Map.of("natural","water","water","reflecting_pool","intermittent","no"),layers);
    assertEquals(1,old.size());assertEquals("inland_water_intermittent_polygon",old.getFirst().getLayer());
    assertEquals(1,current.size());assertEquals("water_polygon",current.getFirst().getLayer());
    assertEquals(old.getFirst().getGeometry(),current.getFirst().getGeometry());
  }

  @Test void grainPolygonCreatesPointAndRetainsNonPowerStationSqlEligibility() throws Exception {
    var features = process(RING, Map.of("man_made", "silo", "content", "wheat"), Set.of("grain_point", "grain_polygon", "pumping_station_polygon", "pumping_station_label"));
    assertEquals(Set.of("grain_point", "grain_polygon", "pumping_station_polygon", "pumping_station_label"), features.stream().map(FeatureCollector.Feature::getLayer).collect(java.util.stream.Collectors.toSet()));
    for (var feature : features) assertTrue(((Number) feature.getAttrsAtZoom(13).get("area")).doubleValue() > 2e6);
    var point = features.stream().filter(f -> f.getLayer().equals("grain_point")).findFirst().orElseThrow();
    assertEquals("Point", point.getGeometry().getGeometryType()); assertEquals("wheat", point.getAttrsAtZoom(13).get("content"));
    assertTrue(process("POINT(18 59)", Map.of("man_made", "silo"), Set.of("grain_point")).isEmpty());
  }
  @Test void schoolPoiAndPowerPlantPartEmitExactClasses() throws Exception {
    var poi = process(RING, Map.of("amenity", "kindergarten", "name", "Local", "name:en", "English"), Set.of("poi_point"));
    assertEquals(1, poi.size()); assertEquals("school", poi.getFirst().getAttrsAtZoom(13).get("class"));
    assertEquals("English", poi.getFirst().getAttrsAtZoom(13).get("name"));
    var power = process(RING, Map.of("power", "plant_part"), Set.of("power_station_polygon", "power_station_label", "pumping_station_polygon"));
    assertEquals(2, power.size()); assertTrue(power.stream().allMatch(f -> f.getAttrsAtZoom(13).get("subclass").equals("plant")));
  }
  @Test void forestCascadeHasDistinctZoomsAndProjectedLabelArea() throws Exception {
    var output = process(RING, Map.of("landuse", "forest", "leaf_type", "needleleaved", "name", "Forest"), Set.of("landcover_polygon", "landcover_label"));
    var label = output.stream().filter(f -> f.getLayer().equals("landcover_label")).findFirst().orElseThrow();
    assertTrue(((Number) label.getAttrsAtZoom(13).get("area")).doubleValue() > 2e6);
    var polygons = output.stream().filter(f -> f.getLayer().equals("landcover_polygon")).toList(); assertFalse(polygons.isEmpty());
    for (var polygon : polygons) {
      assertEquals(polygon.getMinZoom(), polygon.getMaxZoom());
      assertEquals((long) polygon.getMinZoom(), polygon.getAttrsAtZoom(polygon.getMinZoom()).get("z_level"));
      assertEquals("evergreen", polygon.getAttrsAtZoom(13).get("leaf_cycle"));
      assertTrue(polygon.getGeometry().isValid());
    }
  }
  @Test void railYardsAppearAtThirteenAndLockTypesStaySeparate() throws Exception {
    var rail = process(LINE, Map.of("railway", "rail", "service", "yard", "electrified", "no", "gauge", "1435"), Set.of("rail_line"));
    assertEquals(1, rail.size()); assertEquals(13, rail.getFirst().getMinZoom());
    var lock = process(LINE, Map.of("waterway", "lock_gate", "intermittent", "yes"), Set.of("lock_line", "water_line"));
    // 005b's explicit WHERE list excludes lock_gate from water_line.
    assertEquals(1, lock.size());assertEquals("lock_line",lock.getFirst().getLayer());
    // SQL's lock intermediate contains intermittent, but export/lock_line.json omits it.
    assertFalse(lock.stream().filter(f -> f.getLayer().equals("lock_line")).findFirst().orElseThrow().getAttrsAtZoom(13).containsKey("intermittent"));
  }
  @Test void radarUsesInternalOsmBuildingDependency() throws Exception {
    var radar = process(RING, Map.of("building", "yes", "tower:type", "radar", "name", "Radar"), Set.of("radar_label"));
    assertEquals(1, radar.size()); assertEquals("Point", radar.getFirst().getGeometry().getGeometryType());
  }
}
