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
    if (op.equals("all")) {
      for (int i = 1; i < args.size(); i++) if (!matches(args.get(i), properties, zoom)) return false;
      return true;
    }
    if (op.equals("any")) {
      for (int i = 1; i < args.size(); i++) if (matches(args.get(i), properties, zoom)) return true;
      return false;
    }
    if (op.equals("none")) {
      for (int i = 1; i < args.size(); i++) if (matches(args.get(i), properties, zoom)) return false;
      return true;
    }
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
      case "in", "!in" -> {
        boolean found = false;
        for (int i = 2; i < args.size(); i++) if (equal(actual, args.get(i))) { found = true; break; }
        yield op.equals("in") == found;
      }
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
