package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;

class OsmMappingsTest {
  @Test void basePrefilterRetainsSelectedBuildingDependenciesAndRouteContextWithoutAllOrdinaryBuildings() throws Exception {
    var filters=new OsmMappings(Path.of("vendor/rbt-schema/import/osm")).baseExtractionFilters();
    assertTrue(filters.contains("r/route=road"));assertTrue(filters.contains("nwr/tower:type=radar"));
    String building=filters.stream().filter(f->f.startsWith("nwr/building=")).findFirst().orElseThrow();
    assertFalse(filters.contains("nwr/building"));assertFalse(java.util.Arrays.asList(building.split("=",2)[1].split(",")).contains("yes"));
    String manMade=filters.stream().filter(f->f.startsWith("nwr/man_made=")).findFirst().orElseThrow();
    assertTrue(java.util.Arrays.asList(manMade.split("=",2)[1].split(",")).containsAll(org.releasablebasemaptiles.rbt.layers.UtilityRules.buildingTypes()));
  }
  @Test void closedOsmWaysUsePolygonAreaInsteadOfZeroLineArea() throws Exception {
    var ring = GeoUtils.JTS_FACTORY.createLineString(new Coordinate[]{new Coordinate(18,59), new Coordinate(18.01,59), new Coordinate(18.01,59.01), new Coordinate(18,59.01), new Coordinate(18,59)});
    var source = SimpleFeature.createFakeOsmFeature(ring, Map.of("landuse", "forest"), "osm", "", 1, java.util.List.of());
    assertEquals(0, source.worldGeometry().getArea());
    assertTrue(OsmMappings.projectedArea(source) > 2_000_000);
  }
  @Test void imposmBooleansRetainCulvertAndOtherTruthyValues() {
    assertTrue(OsmMappings.truth("culvert")); assertTrue(OsmMappings.truth("viaduct"));
    assertFalse(OsmMappings.truth("no")); assertFalse(OsmMappings.truth("0"));
    assertFalse(OsmMappings.truth(false)); assertFalse(OsmMappings.truth(null));
  }

  @Test void absentStringsHaveImposmEmptyStringSemanticsAndMappingOrder() throws Exception {
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"));
    var line = GeoUtils.JTS_FACTORY.createLineString(new Coordinate[]{new Coordinate(18, 59), new Coordinate(18.01, 59.01)});
    var feature = SimpleFeature.create(line, Map.of("highway", "primary", "waterway", "stream", "tunnel", "culvert"), "osm", "", 42);
    var road = mappings.row("highway_linestring", feature);
    assertEquals("highway", road.get("class")); assertEquals("primary", road.get("subclass"));
    assertEquals("", road.get("ref")); assertEquals("", road.get("name_en")); assertEquals(true, road.get("is_tunnel"));
    var water = mappings.row("waterway_linestring", feature);
    assertEquals("stream", water.get("subclass")); assertEquals(true, water.get("is_tunnel"));
  }
}
