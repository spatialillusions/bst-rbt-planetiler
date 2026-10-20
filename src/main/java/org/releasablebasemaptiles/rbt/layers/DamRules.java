package org.releasablebasemaptiles.rbt.layers;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import static org.releasablebasemaptiles.rbt.Values.*;

/** Surface precedence and the deliberately different point buckets in 022_dam.sql. */
public final class DamRules {
  private DamRules() {}
  public static final Set<String> TYPES = Set.of("dam", "weir", "sluice_gate", "flood_gate");
  private static final Set<String> HARD = Set.of("asphalt", "cement", "cobblestone", "concrete", "concrete:lanes", "concrete:plates", "dam", "metal", "metal_grid", "paved", "paving_stones", "pebblestone", "rock", "sett", "stepping_stones", "stone", "unhewn_cobblestone", "wood", "concrete_faced", "roller_compacted_concrete", "masonry", "arch");
  private static final Set<String> LOOSE = Set.of("compacted", "dirt", "earth", "fine_gravel", "grass", "gravel", "ground", "mud", "sand", "unpaved", "earth_fill", "rock_fill", "embankment", "earthen");
  private static final Pattern ROAD_HARD = Pattern.compile("asphalt|asphal|asfalt|tarmac|concrete|cement|cobblestone|sett|paving_stone|brick|block|metal|steel|wood|boardwalk|chipseal|tiles|flagstone|bitum|interlock|paver|tartan|unhewn_cobblestone|pebblestone|(?<![\\p{L}\\p{N}_])paved(?![\\p{L}\\p{N}_])");
  private static final Pattern ROAD_LOOSE = Pattern.compile("unpaved|dirt|gravel|sand|earth|mud|grass|ground|clay|soil|compacted|fine_gravel|ice|snow|shell|rock|stone");
  public static String ownSurface(Map<String,Object> tags) {
    String value = null;
    for (String key : new String[]{"surface", "material", "dam:type"}) if ((value = nonempty(string(tags,key))) != null) break;
    if (value == null) return null;
    value = value.toLowerCase(Locale.ROOT);
    return HARD.contains(value) ? "hard" : LOOSE.contains(value) ? "loose" : null;
  }
  public static String pointSurface(String raw) {
    if (raw == null) return null;
    String value = raw.toLowerCase(Locale.ROOT);
    return Set.of("asphalt", "cement", "concrete", "rock", "stone", "wood").contains(value) ? "hard" :
      Set.of("dirt", "earth", "grass", "gravel", "mud", "sand").contains(value) ? "loose" : null;
  }
  public static String roadSurface(String raw) {
    if (raw == null) return null;
    String value = raw.toLowerCase(Locale.ROOT);
    return ROAD_HARD.matcher(value).find() ? "hard" : ROAD_LOOSE.matcher(value).find() ? "loose" : null;
  }
}
