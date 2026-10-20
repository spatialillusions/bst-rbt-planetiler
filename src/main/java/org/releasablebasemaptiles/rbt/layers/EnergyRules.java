package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.releasablebasemaptiles.rbt.SqlText;

/** Per-row translation of 014_energy.sql, including pg_trgm classification. */
public final class EnergyRules {
  private EnergyRules() {}
  private static final Set<String> OIL = Set.of("oil", "wellsite", "oilfield", "oil_terminal", "oil_refinery", "refinery");
  private static final Set<String> INDUSTRIAL = Set.of("oil", "oilfield", "oil_refinery", "refinery", "oil_terminal", "wellsite");
  public static Map<String,Object> polygon(Map<String,Object> row, Map<String,Object> tags, boolean landuse, float area) {
    String subtype = string(row, "subclass"), local = string(row, "name"), content = string(row, "content");
    if (landuse) {
      String industrial = string(row, "industrial");
      if (industrial == null || !INDUSTRIAL.contains(industrial)) return null;
      subtype = switch (industrial) { case "oil_refinery", "refinery" -> "oil_refinery"; case "oil_terminal", "terminal" -> "oil_terminal"; default -> "oilfield"; };
    } else {
      boolean eligible = OIL.contains(subtype) || subtype.equals("storage_tank") && content != null && Set.of("oil", "gas", "fuel").contains(content)
        || anySimilar(local, "oil", "refinery", "terminal") || SqlText.similar(string(tags, "content"), "oil") || SqlText.similar(string(tags, "type"), "oil");
      if (!eligible) return null;
      if (Set.of("oil", "wellsite", "storage_tank").contains(subtype) && anySimilar(local, "terminal", "storage", "depot", "farm")) subtype = "oil_terminal";
      else if (Set.of("oil", "wellsite", "storage_tank").contains(subtype) && anySimilar(local, "refinery", "facility", "plant")) subtype = "oil_refinery";
      else if (Set.of("oil", "wellsite").contains(subtype) && SqlText.similar(local, "station")) subtype = "station";
      else if (subtype.equals("wellsite") && anySimilar(local, "area", "field")) subtype = "oilfield";
      else if (subtype.equals("storage_tank") && "oil".equals(content)) subtype = "oil_storage";
    }
    var attrs = new LinkedHashMap<String,Object>(); attrs.put("subclass", subtype); attrs.put("area", area);
    put(attrs, "class", row.get("class")); put(attrs, "name", name(row));
    put(attrs, "operator", nonempty(string(landuse ? tags : row, "operator")));
    put(attrs, "ref", tags.get("ref")); put(attrs, "access", landuse ? row.get("access") : tags.get("access")); put(attrs, "type", tags.get("type"));
    if (!landuse) {
      Object substance = row.get("substance");
      if (substance == null) { String type = string(tags, "type"); substance = type != null && type.toLowerCase(java.util.Locale.ROOT).contains("oil") ? type : tags.get("content"); }
      put(attrs, "substance", substance);
    }
    if (Set.of("oil", "wellsite").contains(subtype) && !attrs.containsKey("name") && !attrs.containsKey("ref") && (area < 1_000_000 || area < 2_000_000 && !attrs.containsKey("operator"))) return null;
    return attrs;
  }
  private static boolean anySimilar(String value, String... choices) { for (String choice : choices) if (SqlText.similar(value, choice)) return true; return false; }
  public static boolean labelVisible(Map<String,Object> attrs) {
    return attrs.containsKey("name") || attrs.containsKey("ref") || ((Number) attrs.get("area")).doubleValue() > 5_000_000 && attrs.containsKey("operator");
  }
}
