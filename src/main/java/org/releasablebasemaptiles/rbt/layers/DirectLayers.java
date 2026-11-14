package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.releasablebasemaptiles.rbt.OsmMappings;

public final class DirectLayers {
  private DirectLayers() {}
  @FunctionalInterface public interface Emitter {
    void emit(String layer, SourceFeature source, FeatureCollector features, Map<String, Object> attrs);
  }
  private static final Set<String> BUILTUP_LANDUSE = Set.of("residential", "commercial", "retail", "industrial", "railway", "brownfield", "depot", "garages", "civic_admin", "construction", "education", "fairground", "institutional");
  private static final Set<String> BUILTUP_AMENITY = Set.of("school", "university", "kindergarten", "college", "library");
  private static final Set<String> PARKS = Set.of("District", "Regional", "aboriginal_lands", "bunker", "city_park", "community", "county_park", "dog_park", "fairway", "golf_course", "green", "national_park", "natural_area", "nature_reserve", "neighbourhood", "park", "pitch", "private_park", "protected_area", "recreation_ground", "regional", "special", "state_beach", "state_historic_park", "state_park");

  public static void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, Emitter emitter) {
    Map<String, Object> row;
    for (String geometry : new String[]{"point", "line"}) {
      String layer = "barrier_" + geometry;
      if (enabled.contains(layer) && (row = mappings.row("barrier_" + (geometry.equals("line") ? "linestring" : "point"), source)) != null) {
        var attrs = new LinkedHashMap<String,Object>();
        put(attrs, "subclass", row.get("subclass")); put(attrs, "name", name(row));
        emitter.emit(layer, source, features, attrs);
      }
    }
    if ((enabled.contains("stadium_polygon") || enabled.contains("stadium_label")) && (row = mappings.row("builtup_area", source)) != null && Set.of("stadium", "sports_centre").contains(string(row, "subclass"))) {
      var attrs = InfrastructureLayers.normal(row); put(attrs, "name", name(row)); attrs.put("area", (float) OsmMappings.projectedArea(source));
      emitter.emit("stadium_polygon", source, features, attrs); emitter.emit("stadium_label", source, features, attrs);
    }
    if (enabled.contains("poi_point")) for (String geometry : new String[]{"point", "polygon"}) {
      row = mappings.row("poi_" + geometry, source);
      if (row == null) continue;
      String subtype = string(row, "subclass");
      String kind = switch (subtype) {
        case "hospital", "police", "fire_station", "townhall", "courthouse", "public_building", "diplomatic", "place_of_worship" -> subtype;
        case "school", "kindergarten" -> "school";
        case "university", "college" -> "college";
        default -> null;
      };
      if (kind != null) {
        var attrs = new LinkedHashMap<String, Object>(); attrs.put("class", kind); attrs.put("subclass", subtype);
        put(attrs, "name", name(row)); put(attrs, "religion", nonempty(string(row, "religion"))); emitter.emit("poi_point", source, features, attrs);
      }
    }
    if (enabled.contains("builtup_polygon") && (row = mappings.row("builtup_area", source)) != null) {
      String kind = string(row, "class"), subtype = string(row, "subclass");
      if (kind.equals("landuse") && BUILTUP_LANDUSE.contains(subtype) || kind.equals("amenity") && BUILTUP_AMENITY.contains(subtype)) emitter.emit("builtup_polygon", source, features, Map.of("class", "osm"));
    }
    if (enabled.contains("glacier_polygon") && (row = mappings.row("landcover_polygon", source)) != null && "glacier".equals(string(row, "subclass"))) {
      Map<String, Object> attrs = new LinkedHashMap<>(Map.of("source", "osm")); put(attrs, "name", trimmed(string(source.tags(), "name")));
      emitter.emit("glacier_polygon", source, features, attrs);
    }
    if (enabled.contains("park_polygon")) {
      row = mappings.row("park_polygon", source);
      if (row != null && PARKS.contains(string(row, "subclass"))) {
        String leisure = string(row, "leisure");
        Map<String, Object> attrs = new LinkedHashMap<>();
        put(attrs, "subclass", Set.of("park", "nature_reserve", "golf_course", "dog_park", "recreation_ground", "garden").contains(leisure) ? leisure : nonempty(string(row, "subclass")));
        put(attrs, "name", name(row)); put(attrs, "protect_class", nonempty(string(row, "protect_class")));
        attrs.put("area", (float) OsmMappings.projectedArea(source)); emitter.emit("park_polygon", source, features, attrs);
      }
      row = mappings.row("landuse_polygon", source);
      if (row != null && "pitch".equals(string(row, "subclass"))) {
        Map<String, Object> attrs = new LinkedHashMap<>(Map.of("subclass", "pitch", "area", (float) OsmMappings.projectedArea(source)));
        put(attrs, "name", name(row)); emitter.emit("park_polygon", source, features, attrs);
      }
    }
    if (enabled.contains("ferry_line") && (row = mappings.row("shipway_linestring", source)) != null) {
      Map<String, Object> attrs = new LinkedHashMap<>(); put(attrs, "name", name(row));
      emitter.emit("ferry_line", source, features, attrs);
    }
    for (String geometry : new String[]{"line", "polygon"}) {
      String layer = "pier_" + geometry;
      if (enabled.contains(layer) && (row = mappings.row("pier_" + (geometry.equals("line") ? "linestring" : "polygon"), source)) != null) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        put(attrs, "class", row.get("class")); put(attrs, "subclass", row.get("subclass")); put(attrs, "name", nonempty(string(row, "name")));
        put(attrs, "is_floating", bool(row, "is_floating") ? true : null);
        if (geometry.equals("polygon")) attrs.put("area", (float) OsmMappings.projectedArea(source));
        emitter.emit(layer, source, features, attrs);
      }
    }
    if (enabled.contains("culvert_point") && (row = mappings.row("water_point", source)) != null && ("culvert".equals(string(row, "subclass")) || "culvert".equals(string(row, "tunnel")))) {
      Map<String, Object> attrs = new LinkedHashMap<>(); put(attrs, "name", name(row)); put(attrs, "subclass", row.get("subclass"));
      emitter.emit("culvert_point", source, features, attrs);
    }
  }
}
