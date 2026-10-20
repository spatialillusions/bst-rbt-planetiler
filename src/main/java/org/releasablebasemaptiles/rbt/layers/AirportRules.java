package org.releasablebasemaptiles.rbt.layers;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.releasablebasemaptiles.rbt.SqlText;

public final class AirportRules {
  public record Runway(Float lengthFeet, String surface) {}
  public record Counts(long longRunways, long mediumRunways, long shortRunways, long unknownRunways, long total) {}
  private final List<Map<String,String>> patterns;
  private final Map<String,String> exact = new LinkedHashMap<>();
  @SuppressWarnings("unchecked")
  public AirportRules(Path catalog) throws Exception {
    var root = new ObjectMapper().readValue(catalog.toFile(), Map.class);
    patterns = (List<Map<String,String>>) root.get("patterns");
    for (var item : (List<Map<String,String>>) root.get("exact")) exact.putIfAbsent(item.get("original"), item.get("code"));
  }
  public String surface(String raw) {
    if (raw == null) return null;
    for (var pattern : patterns) if (SqlText.like(raw.toLowerCase(Locale.ROOT), pattern.get("original").toLowerCase(Locale.ROOT))) return pattern.get("code");
    return exact.getOrDefault(raw, raw);
  }
  public static boolean ghostPoint(double lon, double lat) { return lon > -2 && lon < 2 && lat > -2 && lat < 2; }
  public static boolean heliName(String name) {
    String lower = name.toLowerCase(Locale.ROOT); return lower.contains("helicopter") || lower.contains("helipad") || lower.contains("heliport");
  }
  public static boolean airportLabel(String name, String type) { return !heliName(name) && !type.equals("heliport"); }
  public static String heliType(String name, String rawType) {
    if (heliName(name) && rawType.equals("closed")) return "closed_heliport";
    if (heliName(name) && !rawType.equals("closed") && !rawType.equals("heliport")) return "heliport";
    return rawType;
  }
  public static String hospital(String name) {
    String lower = name.toLowerCase(Locale.ROOT);
    return lower.contains("hospital") || lower.contains("clinic") || lower.contains("emergency") || lower.contains("medic") ? "y" : "n";
  }
  public static int heliRank(String type, String hospital) { return type.equals("heliport") ? hospital.equals("y") ? 1 : 2 : type.equals("closed_heliport") && hospital.equals("y") ? 3 : 4; }
  public static int category(Float osmArea, Counts counts) {
    if (osmArea != null && osmArea >= 2_500_000) return 1;
    if (counts.longRunways() == counts.total() || counts.total() > 1 && (counts.longRunways() == 1 && counts.mediumRunways() >= 1 || counts.mediumRunways() > 1)) return 2;
    if (counts.total() >= 1 && counts.longRunways() == 0 && counts.mediumRunways() == 1) return 3;
    return 4;
  }
}
