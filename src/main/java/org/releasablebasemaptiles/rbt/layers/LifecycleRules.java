package org.releasablebasemaptiles.rbt.layers;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** ABT 2.2.0 001_set_schema.sql lifecycle functions, commit 9f1f2a3e90176be19f5b8acc398a1123bb140654. */
public final class LifecycleRules {
  private LifecycleRules() {}
  private static final List<String> STATES = List.of("construction", "proposed", "planned", "disused", "abandoned", "destroyed", "demolished", "razed", "removed");
  private static String text(Object value) { return value == null ? "" : value.toString(); }
  private static String sqlTrim(Object value) { return text(value).replaceAll("^ +| +$", ""); }
  private static String normalized(Object value) { return sqlTrim(value).toLowerCase(Locale.ROOT); }
  private static String prefix(String key, String base) {
    String[] parts = text(key).toLowerCase(Locale.ROOT).split(":", -1);
    return parts.length > 1 && parts[1].equals(base.toLowerCase(Locale.ROOT)) && STATES.contains(parts[0]) ? parts[0] : null;
  }
  public static String type(String key, String value, Map<String,Object> tags, String base) {
    String prefix = prefix(key, base), v = normalized(value);
    if (prefix != null) return prefix;
    if (v.equals("ruins")) return "abandoned";
    if (STATES.contains(v)) return v;
    for (String state : STATES) if (!sqlTrim(tags.get(state + ":" + base)).isEmpty()) return state;
    for (String state : List.of("disused", "abandoned", "destroyed", "demolished", "razed", "removed")) {
      String flag = normalized(tags.get(state));
      if (!flag.isEmpty() && !flag.equals("no")) return state;
    }
    return "intact";
  }
  public static String subject(String key, String value, Map<String,Object> tags, String base, String fallback) {
    String v = normalized(value);
    if (prefix(key, base) != null) return v;
    if (v.equals("ruins") || STATES.contains(v)) {
      for (String candidate : List.of(v, v + ":" + base)) {
        String resolved = normalized(tags.get(candidate));
        if (!resolved.isEmpty() && !resolved.equals("yes")) return resolved;
      }
      return fallback;
    }
    return value;
  }
  public static boolean future(String lifecycle) { return lifecycle.equals("planned") || lifecycle.equals("proposed"); }
}
