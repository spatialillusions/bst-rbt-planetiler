package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;

/** Canonical JSON spelling shared with retained acquisition plan fingerprints. */
final class SourceJson {
  private static final char[] HEX = "0123456789abcdef".toCharArray();
  private SourceJson() {}

  static String fingerprint(JsonNode value) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical(value).getBytes(StandardCharsets.UTF_8)));
  }

  static String canonical(JsonNode value) {
    if (value.isObject()) {
      var names = new ArrayList<String>();
      value.fieldNames().forEachRemaining(names::add);
      names.sort((left, right) -> Arrays.compare(left.codePoints().toArray(), right.codePoints().toArray()));
      var result = new StringBuilder("{");
      for (String name : names) {
        if (result.length() > 1) result.append(',');
        result.append(quoted(name)).append(':').append(canonical(value.get(name)));
      }
      return result.append('}').toString();
    }
    if (value.isArray()) {
      var result = new StringBuilder("[");
      for (JsonNode child : value) {
        if (result.length() > 1) result.append(',');
        result.append(canonical(child));
      }
      return result.append(']').toString();
    }
    if (value.isTextual()) return quoted(value.textValue());
    if (value.isFloatingPointNumber()) return PrepareNgaSnapshot.pythonFloat(value.doubleValue());
    if (value.isIntegralNumber() || value.isBoolean() || value.isNull()) return value.toString();
    throw new IllegalArgumentException("Unsupported canonical source JSON value");
  }

  private static String quoted(String value) {
    var result = new StringBuilder("\"");
    for (int index = 0; index < value.length(); index++) {
      char character = value.charAt(index);
      switch (character) {
        case '"' -> result.append("\\\"");
        case '\\' -> result.append("\\\\");
        case '\b' -> result.append("\\b");
        case '\f' -> result.append("\\f");
        case '\n' -> result.append("\\n");
        case '\r' -> result.append("\\r");
        case '\t' -> result.append("\\t");
        default -> {
          if (character < 32 || character >= 127) {
            result.append("\\u").append(HEX[(character >>> 12) & 15]).append(HEX[(character >>> 8) & 15])
              .append(HEX[(character >>> 4) & 15]).append(HEX[character & 15]);
          } else result.append(character);
        }
      }
    }
    return result.append('"').toString();
  }
}
