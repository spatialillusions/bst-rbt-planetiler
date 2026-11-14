package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.RoadRules;

class RoadRulesTest {
  @Test void bridgeTunnelAndSurfacePriorityMatchSql() {
    Map<String,Object> row = new HashMap<>(Map.of("subclass", "primary", "is_bridge", true, "is_tunnel", true, "surface", "unpaved", "name", "Local", "name_en", "English"));
    var actual = RoadRules.line(row, Map.of(), null, false);
    assertEquals("tunnel;bridge", actual.get("brunnel"));
    assertEquals("unpaved", actual.get("surface"));
    assertEquals("English", actual.get("name"));
    assertEquals("intact", actual.get("lifecycle_type"));
  }
  @Test void relationStateNetworkIsNotMisreadAsInterstate() {
    var actual = RoadRules.line(Map.of("subclass", "primary", "ref", "IA 12"), Map.of(), "US:IA", true);
    assertEquals("State Hwy", actual.get("route_type"));
    assertEquals(3, RoadRules.networkPriority("US:IA"));
    assertEquals(1, RoadRules.networkPriority("US:I:Business"));
  }
  @Test void rawReferenceLengthsAndMultiNumbersAreRetained() {
    var actual = RoadRules.line(Map.of("subclass", "primary", "ref", "  US 1;US 9 "), Map.of(), null, true);
    assertEquals("US 1;US 9", actual.get("ref"));
    assertEquals(12, actual.get("ref_len"));
    assertEquals("1;9", actual.get("ref_number"));
    assertEquals("Other", actual.get("route_type"));
  }
  @Test void constructionClassAndNegativeGeometryCases() {
    var actual = RoadRules.line(Map.of("subclass", "construction", "construction", "primary"), Map.of("construction", "primary"), null, false);
    assertEquals("primary", actual.get("subclass")); assertEquals("construction", actual.get("lifecycle_type"));
    assertNull(RoadRules.line(Map.of("subclass", "pier"), Map.of(), null, false));
    assertNull(RoadRules.line(Map.of("subclass", "primary", "is_area", true), Map.of(), null, false));
  }
}
