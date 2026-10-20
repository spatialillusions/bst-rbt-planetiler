package org.releasablebasemaptiles.rbt;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Evaluates the Tippecanoe filter subset used by the pinned RBT schema. */
public final class ZoomFilter {
  private ZoomFilter() {}

  public static boolean matches(Object expression, Map<String, Object> properties, int zoom) {
    if (expression == null || expression instanceof Map<?, ?> map && map.isEmpty()) return true;
    if (expression instanceof Boolean result) return result;
    if (!(expression instanceof List<?> args) || args.isEmpty()) throw new IllegalArgumentException("Invalid filter " + expression);
    String op = args.getFirst().toString();
    if (op.equals("all")) return args.subList(1, args.size()).stream().allMatch(e -> matches(e, properties, zoom));
    if (op.equals("any")) return args.subList(1, args.size()).stream().anyMatch(e -> matches(e, properties, zoom));
    if (op.equals("none")) return args.subList(1, args.size()).stream().noneMatch(e -> matches(e, properties, zoom));
    if (op.equals("!")) return !matches(args.get(1), properties, zoom);
    String key = args.get(1).toString();
    Object actual = key.equals("$zoom") ? zoom : properties.get(key);
    if (op.equals("has")) return properties.containsKey(key);
    if (op.equals("!has")) return !properties.containsKey(key);
    Object expected = args.get(2);
    boolean equals = equal(actual, expected);
    return switch (op) {
      case "==" -> equals;
      case "!=" -> !equals;
      case "in" -> args.subList(2, args.size()).stream().anyMatch(v -> equal(actual, v));
      case "!in" -> args.subList(2, args.size()).stream().noneMatch(v -> equal(actual, v));
      case ">", ">=", "<", "<=" -> {
        if (!(actual instanceof Number a) || !(expected instanceof Number b)) yield false;
        int cmp = Double.compare(a.doubleValue(), b.doubleValue());
        yield switch (op) { case ">" -> cmp > 0; case ">=" -> cmp >= 0; case "<" -> cmp < 0; default -> cmp <= 0; };
      }
      default -> throw new IllegalArgumentException("Unsupported filter operator " + op);
    };
  }

  private static boolean equal(Object a, Object b) {
    if (a instanceof Number na && b instanceof Number nb) return Double.compare(na.doubleValue(), nb.doubleValue()) == 0;
    return Objects.equals(a, b);
  }
}
