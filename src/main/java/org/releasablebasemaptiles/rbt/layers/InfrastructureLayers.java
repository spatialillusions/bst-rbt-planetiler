package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.releasablebasemaptiles.rbt.OsmMappings;

/** Per-row rules from 011, 013, 015 and 018; no invented containment or ranks. */
public final class InfrastructureLayers {
  private InfrastructureLayers() {}
  private static final Set<String> POWER = Set.of("line", "minor_line", "insulator", "transmission", "sub_station", "substation", "cable", "wire", "cable_submarine", "cable_overhead", "busbar", "bay", "power");
  private static final String[] STATES = {"construction", "proposed", "disused", "abandoned", "demolished", "razed", "removed"};
  private static final Set<String> GRAIN = Set.of("grain", "crop", "silage", "wheat", "crops", "feed", "grit");
  public static Map<String, Object> normal(Map<String, Object> row) {
    var attrs = new LinkedHashMap<String, Object>();
    row.forEach((key, value) -> { if (value != null && !(value instanceof String s && s.isEmpty())) attrs.put(key, value); });
    return attrs;
  }
  public static Map<String, Object> powerline(Map<String, Object> row, Map<String, Object> tags) {
    String type = string(row, "subclass");
    if (!POWER.contains(type) && !Set.of(STATES).contains(type)) return null;
    if (row.get("cable_overhead_category") != null && Set.of("ferry", "mooring").contains(string(row, "cable_overhead_category")) || "ferry".equals(string(row, "cable_submarine_category"))) return null;
    var attrs = normal(row); String state = Set.of(STATES).contains(type) ? type : null;
    if (state == null) for (String candidate : STATES) if (trimmed(string(tags, candidate + ":power")) != null) { state = candidate; break; }
    if (state == null) for (String candidate : new String[]{"disused", "abandoned", "demolished", "razed", "removed"}) if (trimmed(string(row, candidate)) != null) { state = candidate; break; }
    attrs.put("lifecycle_type", state == null ? "intact" : state);
    if ("cable_submarine".equals(string(row, "seamark_type"))) attrs.put("location", "underwater");
    return attrs;
  }
  public static Map<String, Object> pipeline(Map<String, Object> row) {
    return Set.of("man_made", "pipeline").contains(string(row, "class")) && !POWER.contains(string(row, "subclass"))
      || row.get("seamark_type") != null && Set.of("pipeline_overhead", "pipeline_submarine").contains(string(row, "seamark_type")) ? normal(row) : null;
  }
  public static void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, DirectLayers.Emitter emit) {
    Map<String, Object> row;
    if (enabled.contains("energy_polygon") || enabled.contains("energy_label")) {
      for (String table : new String[]{"utility_polygon", "landuse_polygon"}) {
        row = mappings.row(table, source);
        if (row == null) continue;
        var attrs = EnergyRules.polygon(row, source.tags(), table.equals("landuse_polygon"), (float) OsmMappings.projectedArea(source));
        if (attrs != null) {
          emit.emit("energy_polygon", source, features, attrs);
          if (EnergyRules.labelVisible(attrs)) emit.emit("energy_label", source, features, attrs);
        }
      }
      row = mappings.row("utility_point", source);
      if (row != null && "mineshaft".equals(string(row, "subclass"))) {
        var attrs = normal(row); put(attrs, "name", name(row)); attrs.remove("area"); attrs.remove("substance"); attrs.remove("disused");
        put(attrs, "disused", bool(row, "disused") ? true : null); emit.emit("energy_label", source, features, attrs);
      }
    }
    if ((enabled.contains("power_station_polygon") || enabled.contains("power_station_label") || enabled.contains("pumping_station_polygon") || enabled.contains("pumping_station_label")) && (row = mappings.row("utility_polygon", source)) != null) {
      String family = "power".equals(string(row, "class")) ? "power_station" : "pumping_station";
      var attrs = normal(row); put(attrs, "name", name(row)); attrs.put("area", (float) OsmMappings.projectedArea(source));
      if (family.equals("power_station") && "plant_part".equals(string(row, "subclass"))) attrs.put("subclass", "plant");
      emit.emit(family + "_polygon", source, features, attrs); emit.emit(family + "_label", source, features, attrs);
    }
    if (enabled.contains("radar_label")) for (String table : new String[]{"utility_point", "building_polygon"}) {
      if (table.equals("building_polygon") && !"radar".equals(string(source.tags(),"tower:type"))) continue;
      row = mappings.row(table, source);
      if (row != null && "radar".equals(string(row, "tower_type"))) {
        var attrs = normal(row); put(attrs, "name", name(row));
        if (table.equals("building_polygon")) { attrs.put("class", "man_made"); attrs.put("subclass", "tower"); }
        emit.emit("radar_label", source, features, attrs);
      }
    }
    if ((enabled.contains("powerline_line") || enabled.contains("pipeline_line")) && (row = mappings.row("utility_linestring", source)) != null) {
      if (enabled.contains("powerline_line")) { var attrs = powerline(row, source.tags()); if (attrs != null) emit.emit("powerline_line", source, features, attrs); }
      if (enabled.contains("pipeline_line")) { var attrs = pipeline(row); if (attrs != null) emit.emit("pipeline_line", source, features, attrs); }
    }
    if (enabled.contains("lock_line") && (row = mappings.row("waterway_linestring", source)) != null && Set.of("lock_gate", "gate", "lock", "lock_basin", "locks").contains(string(row, "subclass"))) {
      var attrs = normal(row); put(attrs, "name", name(row)); attrs.remove("intermittent"); put(attrs, "intermittent", bool(row, "is_intermittent") ? true : null);
      emit.emit("lock_line", source, features, attrs);
    }
    if (enabled.contains("lock_label") && (row = mappings.row("utility_point", source)) != null &&
      (Set.of("lock_gate", "gate", "lock_basin", "lock").contains(string(row, "subclass")) || nonempty(string(row, "lock")) != null || nonempty(string(row, "gate_category")) != null)) {
      var attrs = normal(row); put(attrs, "name", name(row)); emit.emit("lock_label", source, features, attrs);
    }
    if (enabled.contains("grain_polygon") || enabled.contains("grain_point")) for (String geometry : new String[]{"polygon", "point"}) {
      if ((row = mappings.row("utility_" + geometry, source)) == null || !"silo".equals(string(row, "subclass"))) continue;
      String content = string(row, "content"), raw = string(source.tags(), "content");
      boolean eligible = geometry.equals("polygon") ? content != null && GRAIN.contains(content) : content != null && Set.of("grain", "crop").contains(content) || raw != null && GRAIN.contains(raw);
      if (!eligible) continue;
      var attrs = normal(row); put(attrs, "name", name(row));
      if (geometry.equals("polygon")) {
        attrs.put("area", (float) OsmMappings.projectedArea(source)); emit.emit("grain_polygon", source, features, attrs);
      } else { attrs.remove("area"); put(attrs, "content", nonempty(content) == null ? nonempty(raw) : content); }
      emit.emit("grain_point", source, features, attrs);
    }
  }
}
