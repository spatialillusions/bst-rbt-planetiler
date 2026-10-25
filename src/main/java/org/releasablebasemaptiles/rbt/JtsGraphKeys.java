package org.releasablebasemaptiles.rbt;

import com.onthegomap.planetiler.config.Arguments;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Managed geometry choice; JVM environment flags cannot override the signed CLI recipe. */
public final class JtsGraphKeys {
  private JtsGraphKeys() {}

  public static String validate(String mode) {
    if (!Set.of("legacy", "uniform").contains(mode))
      throw new IllegalArgumentException("Unknown JTS graph-key mode: " + mode);
    return mode;
  }

  public static String configure(Arguments arguments) {
    String mode = validate(arguments.getString("jts_graph_keys",
      "JTS graph lookup keys: legacy or experimental uniform", "legacy"));
    System.setProperty("rbt.experimental_normalized_graph_keys", Boolean.toString(mode.equals("uniform")));
    return mode;
  }

  public static Map<String, String> contextIdentity(Map<String, String> legacy, String mode) {
    validate(mode);
    var result = new TreeMap<>(legacy);
    if (mode.equals("uniform")) {
      result.put("version", "dam-target-envelopes-v2");
      result.put("jtsGraphKeys", mode);
    }
    return Map.copyOf(result);
  }
}
