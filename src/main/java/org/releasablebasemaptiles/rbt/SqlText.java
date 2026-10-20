package org.releasablebasemaptiles.rbt;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** Text semantics used by the pinned SQL. The pg_trgm default threshold is 0.3. */
public final class SqlText {
  private SqlText() {}
  private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}]+");
  public static double similarity(String left, String right) {
    Set<String> a = trigrams(left), b = trigrams(right);
    if (a.isEmpty() || b.isEmpty()) return 0;
    long shared = a.stream().filter(b::contains).count();
    return (double) shared / (a.size() + b.size() - shared);
  }
  public static boolean similar(String left, String right) { return similarity(left, right) >= 0.3; }
  public static boolean like(String value, String pattern) {
    if (value == null || pattern == null) return false;
    StringBuilder expression = new StringBuilder("(?s)");
    for (int i = 0; i < pattern.length(); i++) {
      char c = pattern.charAt(i);
      if (c == '\\' && i + 1 < pattern.length()) expression.append(Pattern.quote(String.valueOf(pattern.charAt(++i))));
      else if (c == '%') expression.append(".*");
      else if (c == '_') expression.append('.');
      else expression.append(Pattern.quote(String.valueOf(c)));
    }
    return value.matches(expression.toString());
  }
  private static Set<String> trigrams(String value) {
    var result = new HashSet<String>();
    if (value == null) return result;
    var matcher = WORD.matcher(value.toLowerCase(Locale.ROOT));
    while (matcher.find()) {
      int[] chars = ("  " + matcher.group() + " ").codePoints().toArray();
      for (int i = 0; i + 2 < chars.length; i++) result.add(new String(chars, i, 3));
    }
    return result;
  }
}
