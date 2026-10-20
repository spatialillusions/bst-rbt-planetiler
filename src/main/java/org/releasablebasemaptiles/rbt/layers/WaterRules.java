package org.releasablebasemaptiles.rbt.layers;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public final class WaterRules {
  private WaterRules() {}
  private record Rule(Pattern pattern, String type) {}
  private static final java.util.List<Rule> RULES = java.util.Arrays.stream(new String[][]{
    {"^bas", "basin"}, {"bayou", "bayou"}, {"can[ao]l", "canal"}, {"lake", "lake"}, {"pool", "pool"},
    {"pond", "pond"}, {"res[eo]rvoir", "reservoir"}, {"cove", "cove"}, {"creek", "creek"}, {"spring", "spring"},
    {"river", "river"}, {"ditch", "ditch"}, {"stream", "stream"}, {"^est", "estuary"}, {"fall", "falls"},
    {"^fj[oi]", "fjord"}, {"^ha[rv]bou?r", "harbour"}, {"lag[ou]", "lagoon"}, {"ocean", "ocean"},
    {"^rapi", "rapids"}, {"o[xs]bow", "oxbow"}, {"^tidal", "tidal"}, {"^waste", "wastewater"}
  }).map(rule -> new Rule(Pattern.compile(rule[0]), rule[1])).toList();
  public static String classify(String value) {
    if (value == null || value.isEmpty()) return "water";
    for (Rule rule : RULES) if (rule.pattern().matcher(value).find()) return rule.type();
    return value.equals("yes") ? "water" : value;
  }
  private static final Set<String> PERMANENT = Set.of("artificial", "basin", "bay", "bayou", "brook", "canal", "cenote", "channel", "connector", "canoe_pass", "cove", "creek", "derelict_canal", "disused_canal", "ditch", "drain", "estuary", "falls", "fish_pass", "fishpond", "fjord", "glacial_lage", "guelta", "gulf", "harbour", "lagoon", "lake", "lake;pond", "lake;reservoir", "moat", "ocean", "old_river", "oxbow", "pan", "piscina", "pond", "pond;reservoir", "pool", "rapids", "reservoir", "river", "river;canal", "riverbank", "riverbed", "salt_pond", "sea", "sound", "spillway", "spring", "swimming_pool", "strait", "stream", "stream_pool", "stream;river", "tidal", "tidal_channel", "unclassified", "wastewater", "water", "waterfall", "yes");
  private static final Set<String> WATERWAY = Set.of("river", "canal", "stream", "ditch", "drain", "creek", "brook", "bayou", "rapids", "tidal", "estuary", "falls", "spillway", "channel", "canoe_pass", "fish_pass", "connector");
  // 005b WHERE uses the raw mapped value, before classify_water_type.
  private static final Set<String> LINE_TYPES=Set.of("canal","ditch","drain","river","stream","pond","lake","reservoir","basin","wastewater","weir","rapids","oxbow","drystream","tidal_channel","artificial","lagoon","fishpond","yes","waterfall","derelict_canal","intermittent","brook","harbour","drainage_channel","connector","sluice_gate","lake;pond","tidal","sewer","spillway","construction","pan","riverbank","water","stream;river","culvert","underground_drain","tunnel","drainage_gutter","sewage","abandoned","creek","navigation","seaway","riverbed","lake;reservoir","razed","pond;reservoir","unclassified","disused_canal","sluice","duct","piscina","glacial_lage","seasonal","old_river","channel","river;canal","strait","ocean");
  public static boolean lineEligible(String mappedType) { return mappedType!=null && LINE_TYPES.contains(mappedType); }
  public static boolean permanent(String mappedType) { return PERMANENT.contains(mappedType) && !Set.of("bay", "harbour", "sea", "strait").contains(mappedType); }
  public static int minimumZoom(double sphericalArea, String effectiveType) {
    int zoom = 12;
    for (int candidate = 5; candidate <= 11; candidate++) {
      double resolution = LandcoverLayers.resolution(candidate);
      if (sphericalArea >= resolution * resolution) { zoom = candidate; break; }
    }
    return WATERWAY.contains(effectiveType) ? Math.max(6, zoom) : zoom;
  }
}
