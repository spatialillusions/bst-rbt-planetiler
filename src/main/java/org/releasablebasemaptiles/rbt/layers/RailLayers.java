package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.SqlText;

/** Per-row translation of 004_railway.sql. Geometry normalization remains a shared stage. */
public final class RailLayers {
  private RailLayers() {}
  private static final Set<String> LIFECYCLE = Set.of("construction", "proposed", "planned", "destroyed", "demolished", "razed", "removed", "disused", "abandoned", "ruins");
  private static final Set<String> SUBCLASS_LIFECYCLE = Set.of("construction", "proposed", "planned", "disused", "abandoned", "demolished", "razed", "removed");
  private static final Set<String> STATIONS = Set.of("station", "bus_station", "ferry_terminal", "rest_area", "services", "platform");
  public static Map<String, Object> line(Map<String, Object> row, Map<String, Object> tags) {
    if (bool(row, "is_area")) return null;
    String original = string(row, "subclass"), lifecycle = LIFECYCLE.contains(original) ? original : "intact";
    if (lifecycle.equals("abandoned")) return null;
    String subclass = original;
    if (SUBCLASS_LIFECYCLE.contains(original.toLowerCase(Locale.ROOT))) {
      String key = original.toLowerCase(Locale.ROOT);
      subclass = trimmed(string(row, key));
      if (subclass == null) subclass = trimmed(string(tags, key + ":railway"));
      subclass = subclass == null ? "unknown" : subclass.toLowerCase(Locale.ROOT);
    }
    String rawGauge = string(row, "gauge"), gauge;
    if (Set.of("narrow_gauge", "miniature").contains(original)) gauge = "narrow";
    else if (rawGauge == null || Set.of("railway", "rail", "unknown", "no", "standard").contains(rawGauge) || rawGauge.toLowerCase(Locale.ROOT).startsWith("14")) gauge = "standard";
    else if (Set.of("wide", "broad").contains(rawGauge) || rawGauge.matches("^(15|16|17|18|19|2\\d{3}).*")) gauge = "broad";
    else gauge = "narrow";
    String electrified = string(row, "electrified");
    boolean electric = !(electrified != null && Set.of("FIXME", "no", "NO", "unknown").contains(electrified)
      || electrified == null && !Set.of("tram", "monorail", "subway", "light_rail", "funicular").contains(original));
    String tracks = string(row, "tracks");
    tracks = tracks == null || trimmed(tracks) == null || Set.of("1", "single", "tram", "monorail").contains(tracks) ? "single" : "multiple";
    String service = null;
    for (String candidate : new String[]{"siding", "spur", "crossover", "yard"}) {
      if (SqlText.similar(string(row, "service"), candidate) || candidate.equals("siding") && SqlText.similar(string(row, "service"), "siting")) { service = candidate; break; }
    }
    var result = new LinkedHashMap<String, Object>();
    result.put("subclass", subclass); result.put("lifecycle_type", lifecycle); result.put("tracks", tracks);
    put(result, "service", service); put(result, "name", firstTrimmed(string(row, "name_en"), string(row, "name")));
    put(result, "brunnel", bool(row, "is_bridge") ? "bridge" : bool(row, "is_tunnel") ? "tunnel" : bool(row, "is_ford") ? "ford" : null);
    result.put("dps_type", (service == null ? "railway_" : "sidetrack_") + (lifecycle.equals("intact") ? "intact_" : "not-intact_")
      + (gauge.equals("narrow") ? "narrow_" : "broadstandard_") + (electric ? "electrified" : "nonelectrified")
      + (service == null ? tracks.equals("single") ? "_singletrack" : "_multipletracks" : ""));
    return result;
  }

  private static String firstTrimmed(String a, String b) { String first = trimmed(a); return first == null ? trimmed(b) : first; }

  public static void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, DirectLayers.Emitter emit) {
    Map<String, Object> row;
    if (enabled.contains("rail_line") && (row = mappings.row("railway_linestring", source)) != null) {
      var attrs = line(row, source.tags()); if (attrs != null) emit.emit("rail_line", source, features, attrs);
    }
    if (enabled.contains("yard_label") || enabled.contains("transportation_station_polygon") || enabled.contains("transportation_station_label")) {
      for (String geometry : new String[]{"polygon", "point"}) {
        row = mappings.row("transportation_" + geometry, source);
        if (row == null) continue;
        String subtype = string(row, "subclass");
        if (subtype.equals("yard") || "yard".equals(string(row, "service").toLowerCase(Locale.ROOT))) {
          var attrs = new LinkedHashMap<String, Object>(); put(attrs, "name", firstTrimmed(string(row, "name_en"), string(row, "name")));
          String size = string(row, "yard_size"), lower = size.toLowerCase(Locale.ROOT);
          if (lower.matches(".*very.*large.*")) size = "very_large";
          else if (lower.matches(".*very.*small.*")) size = "very_small";
          else for (String candidate : new String[]{"large", "medium", "small"}) if (lower.contains(candidate)) { size = candidate; break; }
          put(attrs, "yard_size", trimmed(size)); emit.emit("yard_label", source, features, attrs);
        }
        if (geometry.equals("polygon") && STATIONS.contains(subtype)) {
          var attrs = new LinkedHashMap<String, Object>();
          put(attrs, "class", row.get("class")); put(attrs, "subclass", subtype); put(attrs, "name", name(row));
          for (String key : new String[]{"operator", "station", "service"}) put(attrs, key, nonempty(string(row, key)));
          put(attrs, "platforms", nonempty(string(source.tags(), "platforms")));
          attrs.put("area", (float) OsmMappings.projectedArea(source));
          emit.emit("transportation_station_polygon", source, features, attrs); emit.emit("transportation_station_label", source, features, attrs);
        }
      }
    }
  }
}
