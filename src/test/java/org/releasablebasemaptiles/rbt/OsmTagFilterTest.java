package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.RailLayers;

class OsmTagFilterTest {
  @Test void elementTypeMappedValuesColumnsAndGlobalIncludesMatchImposm() {
    Map<String,Map<String,Object>> tables = Map.of(
      "roads", Map.of("type", "linestring", "mapping", Map.of("highway", List.of("primary")), "columns", List.of(Map.of("key", "name")), "filters", Map.of("reject", Map.of("covered", List.of("yes")))),
      "pois", Map.of("type", "point", "mapping", Map.of("amenity", List.of("__any__")), "columns", List.of()));
    var filter = new OsmTagFilter(tables, Map.of());
    var source = Map.<String,Object>of("highway", "primary", "name", "Name", "covered", "yes", "amenity", "cafe", "area", "no");
    assertEquals(Map.of("highway", "primary", "name", "Name", "area", "no"), filter.filter("way",source));
    assertEquals(Map.of("amenity", "cafe", "area", "no"), filter.filter("node",source));
    assertFalse(filter.filter("way",Map.of("highway", "service")).containsKey("highway"));
    var included = new OsmTagFilter(tables, Map.of("tags", Map.of("include", List.of("covered"))));
    assertTrue(included.filter("way",source).containsKey("covered"));
  }
  @Test void referenceEraAndCurrentBaseHaveExplicitLifecycleDifferences() throws Exception {
    var shape = new WKTReader().read("LINESTRING(18 59,18.01 59.01)");
    var source = SimpleFeature.createFakeOsmFeature(shape, Map.of("railway", "construction", "construction:railway", "unmapped_track_kind"), "osm", "", 1, List.of());
    for (String mode : List.of("upstream", "reference-2026-09")) {
      var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"), mode);
      var filtered = mappings.prepare(source);
      assertEquals(mode.equals("upstream"), filtered.tags().containsKey("construction:railway"));
      var result = RailLayers.line(mappings.row("railway_linestring", filtered), filtered.tags());
      assertEquals(mode.equals("upstream") ? "unmapped_track_kind" : "unknown", result.get("subclass"));
    }
    assertTrue(source.tags().containsKey("construction:railway"));
  }

  @Test void upstreamRestoresPlatformSubjectsAndNarrowGaugeLifecycleFlags() throws Exception {
    var shape = new WKTReader().read("LINESTRING(18 59,18.01 59.01)");
    var upstream = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"), "upstream");
    var reference = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"), "reference-2026-09");

    var constructionPlatform = Map.<String,Object>of("railway", "construction", "construction:railway", "platform");
    var upstreamPlatform = railAttributes(shape, constructionPlatform, upstream);
    var referencePlatform = railAttributes(shape, constructionPlatform, reference);
    assertEquals("platform", upstreamPlatform.get("subclass"));
    assertEquals("unknown", referencePlatform.get("subclass"));
    assertEquals("construction", upstreamPlatform.get("lifecycle_type"));

    for (String lifecycle : List.of("construction", "disused")) {
      var taggedPlatform = Map.<String,Object>of("railway", "platform", lifecycle + ":railway", "yes",
          "gauge", "1000", "electrified", "yes");
      var retained = railAttributes(shape, taggedPlatform, upstream);
      var omitted = railAttributes(shape, taggedPlatform, reference);
      assertEquals("platform", retained.get("subclass"));
      assertEquals(lifecycle, retained.get("lifecycle_type"));
      assertEquals("railway_not-intact_narrow_electrified_singletrack", retained.get("dps_type"));
      assertEquals("intact", omitted.get("lifecycle_type"));
      assertEquals("railway_intact_narrow_electrified_singletrack", omitted.get("dps_type"));
    }

    for (String lifecycle : List.of("proposed", "abandoned")) {
      var taggedRail = Map.<String,Object>of("railway", "rail", lifecycle + ":railway", "yes");
      assertNull(railAttributes(shape, taggedRail, upstream));
      assertEquals("intact", railAttributes(shape, taggedRail, reference).get("lifecycle_type"));
    }
    var mappedValue = Map.<String,Object>of("construction:railway", "rail");
    assertEquals(railAttributes(shape, mappedValue, reference),railAttributes(shape, mappedValue, upstream));
    assertEquals("construction",railAttributes(shape, mappedValue, upstream).get("lifecycle_type"));
  }

  private static Map<String,Object> railAttributes(org.locationtech.jts.geom.Geometry shape, Map<String,Object> tags,
      OsmMappings mappings) {
    var source = SimpleFeature.createFakeOsmFeature(shape,tags,"osm","",1,List.of());
    var filtered = mappings.prepare(source);
    return RailLayers.line(mappings.row("railway_linestring",filtered),filtered.tags());
  }

  @Test void readTimeFilteringAffectsRejectFiltersAndDoesNotMutateSourceGeometry() throws Exception {
    var shape = new WKTReader().read("LINESTRING(18 59,18.01 59,18.01 59.01,18 59.01,18 59)");
    var source = SimpleFeature.createFakeOsmFeature(shape, Map.of("natural", "water", "covered", "yes"), "osm", "", 1, List.of());
    var current = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"), "upstream");
    var reference = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"), "reference-2026-09");
    assertNull(current.row("water_polygon", current.prepare(source)));
    var filtered = reference.prepare(source);
    assertNotNull(reference.row("water_polygon", filtered));
    assertTrue(OsmMappings.projectedArea(filtered) > 2e6);
    assertSame(source.worldGeometry(), filtered.worldGeometry());
  }
}
