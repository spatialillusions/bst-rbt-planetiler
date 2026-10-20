package org.releasablebasemaptiles.rbt;

import java.util.Map;

public final class Values {
  private Values() {}
  public static String string(Map<String, Object> row, String key) {
    Object value = row.get(key); return value == null ? null : value.toString();
  }
  public static String nonempty(String value) { return value == null || value.isEmpty() ? null : value; }
  public static String trimmed(String value) { return value == null ? null : nonempty(value.trim()); }
  public static String name(Map<String, Object> row) {
    String english = nonempty(string(row, "name_en"));
    return english == null ? nonempty(string(row, "name")) : english;
  }
  public static boolean bool(Map<String, Object> row, String key) { return OsmMappings.truth(row.get(key)); }
  public static void put(Map<String, Object> row, String key, Object value) { if (value != null) row.put(key, value); }
  /** Tippecanoe numeric-to-string coercion uses a decimal value without a trailing .0. */
  public static String tileString(Object value) {
    if (value instanceof Float || value instanceof Double) {
      double number = ((Number) value).doubleValue();
      if (!Double.isFinite(number)) throw new IllegalArgumentException("Non-finite numeric attribute");
      return java.math.BigDecimal.valueOf(number).stripTrailingZeros().toPlainString();
    }
    return value.toString();
  }
}
