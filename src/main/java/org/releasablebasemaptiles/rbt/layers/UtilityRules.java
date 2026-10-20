package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class UtilityRules {
  private UtilityRules() {}
  private static final Set<String> POINT_TYPES = Set.of("oil_well", "petroleum_well", "antenna", "chimney", "communications_tower", "crane", "flare", "gasometer", "lighthouse", "mast", "obelisk", "offshore_platform", "pumping_station", "silo", "storage_tank", "stupa", "tower", "utility_pole", "water_tower", "windmill", "windpump", "generator", "pole", "portal", "substation", "light_major", "platform", "pylon", "gate");
  private static final Set<String> BUILDING_TYPES = Set.of("storage_tank", "oil_well", "petroleum_well", "offshore_platform", "lighthouse", "communications_tower", "tower", "mast", "antenna", "utility_pole", "pole", "water_tower", "substation", "transmission", "silo", "telescope", "lock_gate");
  private static final Pattern HEIGHT = Pattern.compile("^[0-9]+([.,][0-9]+)?\\s*m?$", Pattern.CASE_INSENSITIVE);
  public static boolean buildingEligible(Map<String,Object> tags) { String value=string(tags,"man_made");return value!=null && BUILDING_TYPES.contains(value); }
  public static Set<String> buildingTypes() { return BUILDING_TYPES; }
  public static String height(Object value) {
    String raw = value == null ? null : value.toString().trim();
    return raw != null && HEIGHT.matcher(raw).matches() ? raw.replaceAll("[^0-9.,]", "").replace(',', '.') : null;
  }
  public static Map<String,Object> attributes(Map<String,Object> row, Map<String,Object> tags, boolean building, boolean onLand) {
    String subtype = string(row, building ? "man_made" : "subclass");
    if (subtype == null || !(building ? BUILDING_TYPES : POINT_TYPES).contains(subtype)) return null;
    var attrs = InfrastructureLayers.normal(row);
    put(attrs, "name", name(row)); attrs.remove("height"); put(attrs, "height", height(row.get("height")));
    if (building) {
      attrs.put("class", "man_made"); attrs.put("subclass", subtype);
      for (String field : new String[]{"substation", "pumping_station", "operator", "content", "substance", "capacity", "location", "access"}) put(attrs, field, nonempty(string(tags, field)));
      for (String[] field : new String[][]{{"plant:source", "plant_source"}, {"plant:method", "plant_method"}, {"plant:storage", "plant_storage"}, {"plant:output", "plant_output"}, {"generator:source", "generator_source"}, {"generator:method", "generator_method"}, {"generator:type", "generator_type"}, {"generator:output", "generator_output"}, {"generator:plant", "generator_plant"}, {"seamark:pylon:category", "seamark_pylon_category"}, {"seamark:platform:category", "seamark_platform_category"}, {"seamark:production_area:category", "seamark_production_area_category"}, {"seamark:name", "seamark_name"}, {"seamark:platform:height", "seamark_platform_height"}, {"mast:type", "mast_type"}, {"rotor:diameter", "rotor_diameter"}}) put(attrs, field[1], nonempty(string(tags, field[0])));
      attrs.remove("shore");
    } else if ("wind".equals(string(row, "generator_source"))) attrs.put("shore", onLand ? "on" : "off");
    return attrs;
  }
}
