package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Per-row rules translated from 003_road.sql. Geographic USA lookup is supplied by the caller. */
public final class RoadRules {
  private RoadRules() {}
  private static final Set<String> ALLOWED = Set.of("demolished", "abandoned", "bridleway", "bus_guideway", "corridor", "cycleway", "footway", "living_street", "motorway", "motorway_link", "path", "pedestrian", "primary", "primary_link", "raceway", "residential", "road", "secondary", "secondary_link", "service", "steps", "tertiary", "tertiary_link", "track", "trunk", "trunk_link", "unclassified", "");
  private static final Set<String> LIFECYCLE = Set.of("construction", "proposed", "planned", "destroyed", "demolished", "razed", "removed", "disused", "abandoned");
  private static final Pattern PAVED = Pattern.compile("asphalt|asphal|asfalt|tarmac|concrete|cement|cobblestone|sett|paving_stone|brick|block|metal|steel|wood|boardwalk|chipseal|tiles|flagstone|bitum|interlock|paver|tartan|unhewn_cobblestone|pebblestone|\\bpaved\\b|tar.*road");
  private static final Pattern UNPAVED = Pattern.compile("unpaved|dirt|gravel|sand|earth|mud|grass|ground|clay|soil|compacted|fine_gravel|ice|snow|shell|rock|stone");
  private static final Pattern STATE = Pattern.compile("^(A[KLRZ]|C[AOT]|D[CE]|FL|GA|HI|I[ADLN]|K[SY]|LA|M[ADEINOST]|N[CDEHJMVY]|O[HKR]|PA|RI|S[CD]|T[NX]|UT|V[AT]|W[AIVY])");

  public static Map<String, Object> line(Map<String, Object> row, Map<String, Object> tags, String relationNetwork, boolean inUsa) {
    if (bool(row, "is_area")) return null;
    String original = string(row, "subclass");
    if (original == null) return null;
    original = original.toLowerCase(Locale.ROOT);
    String subclass = switch (original) {
      case "construction", "proposed", "planned" -> fallback(trimmed(string(row, original)), "road").toLowerCase(Locale.ROOT);
      case "destroyed", "demolished", "razed", "removed" -> fallback(trimmed(string(tags, original + ":highway")), "road").toLowerCase(Locale.ROOT);
      case "motoway" -> "motorway";
      case "minor" -> "tertiary";
      case "livingstreet" -> "living_street";
      default -> original;
    };
    if (!ALLOWED.contains(subclass)) return null;
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("subclass", subclass);
    put(result, "name", name(row));
    String brunnel = bool(row, "is_tunnel") ? bool(row, "is_bridge") ? "tunnel;bridge" : "tunnel"
      : bool(row, "is_bridge") ? bool(row, "is_ford") ? "bridge;ford" : "bridge"
      : bool(row, "is_ford") ? "ford"
      : trimmed(string(row, "destroyed_bridge")) != null ? "bridge"
      : nonempty(string(tags, "destroyed:tunnel")) != null ? "tunnel" : null;
    put(result, "brunnel", brunnel);
    put(result, "brunnel_name", fallback(trimmed(string(row, "bridge_name")), trimmed(string(row, "tunnel_name"))));
    String lifecycle = LIFECYCLE.contains(original) ? original : "intact";
    if (lifecycle.equals("intact")) for (String state : new String[]{"destroyed", "demolished", "razed", "removed"}) {
      if (nonempty(string(tags, state + ":highway")) != null || nonempty(string(tags, state)) != null) { lifecycle = state; break; }
    }
    result.put("lifecycle_type", lifecycle);
    String surface = trimmed(string(row, "surface"));
    result.put("surface", surface == null ? "paved_unknown" : PAVED.matcher(surface.toLowerCase(Locale.ROOT)).find() ? "paved" : UNPAVED.matcher(surface.toLowerCase(Locale.ROOT)).find() ? "unpaved" : "unknown");
    String refRaw = string(row, "ref"), ref = trimmed(refRaw);
    put(result, "ref", ref);
    if (refRaw != null) result.put("ref_len", refRaw.length());
    String number = refRaw == null ? null : nonempty(refRaw.replaceAll("[^0-9]+", ";").replaceAll("^;+|;+$", ""));
    put(result, "ref_number", number);
    if (number != null) result.put("ref_number_len", number.length());
    boolean multi = refRaw != null && refRaw.matches(".*[:,;].*");
    String network = string(row, "network");
    boolean isUs = inUsa || relationNetwork != null && relationNetwork.startsWith("US:") || network != null && network.startsWith("US:") || ref != null && ref.matches("^(I |US |[A-Z]{2} ).*");
    String routeType = null;
    if (isUs && !multi) {
      if (isInterstate(relationNetwork)) routeType = variants(refRaw, "Interstate", true, false);
      else if (isUsRoute(relationNetwork)) routeType = variants(refRaw, "US Hwy", false, false);
      else if (relationNetwork != null && relationNetwork.startsWith("US:")) routeType = variants(refRaw, "State Hwy", false, true);
      else if (refRaw != null && STATE.matcher(refRaw).find()) routeType = variants(refRaw, "State Hwy", false, true);
      else if (refRaw != null && refRaw.startsWith("US ")) routeType = variants(refRaw, "US Hwy", false, false);
      else if (refRaw != null && refRaw.startsWith("I ")) routeType = variants(refRaw, "Interstate", true, false);
      else routeType = "Other";
    } else if (inUsa || relationNetwork != null && relationNetwork.startsWith("US:")) routeType = "Other";
    put(result, "route_type", routeType);
    return result;
  }

  public static int networkPriority(String network) { return isInterstate(network) ? 1 : isUsRoute(network) ? 2 : network != null && network.startsWith("US:") ? 3 : 4; }
  private static boolean isInterstate(String network) { return network != null && (network.equals("US:I") || network.equals("US:interstate") || network.startsWith("US:I:")); }
  private static boolean isUsRoute(String network) { return network != null && (network.equals("US:US") || network.equals("US:us") || network.startsWith("US:US:")); }
  private static String variants(String ref, String prefix, boolean insensitive, boolean state) {
    if (ref == null) return prefix;
    boolean business = state ? ref.matches("^.. .*Bus.*") : insensitive ? ref.toLowerCase(Locale.ROOT).contains("bus") : ref.contains("Bus");
    boolean other = state ? ref.matches("^.. .* .*") : ref.matches(".* .* .*");
    return prefix + (business ? " Business" : other ? " Other" : "");
  }
  private static String fallback(String value, String other) { return value == null ? other : value; }
}
