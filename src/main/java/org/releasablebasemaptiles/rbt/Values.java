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
  /** Tippecanoe -T field:int rounds numeric fractions; C round uses halves away from zero. */
  public static long tileInteger(Object value) {
    if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) return ((Number)value).longValue();
    if (value instanceof Float || value instanceof Double) {
      double number=((Number)value).doubleValue();
      if (!Double.isFinite(number)) throw new IllegalArgumentException("Non-finite numeric attribute");
      if(number>=0x1.0p63 || number < -0x1.0p63)throw new ArithmeticException("Integer attribute exceeds int64");
      if(number==-0x1.0p63)return Long.MIN_VALUE;
      return number<0?-Math.round(-number):Math.round(number);
    }
    return new java.math.BigDecimal(value.toString()).setScale(0,java.math.RoundingMode.HALF_UP).longValueExact();
  }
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
