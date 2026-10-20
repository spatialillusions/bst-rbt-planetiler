package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.RailLayers;

class RailRulesTest {
  @Test void lifecycleAndSqlBridgePriority() {
    var row = RailLayers.line(Map.of("subclass", "construction", "gauge", "1435", "electrified", "no", "tracks", "2", "is_bridge", true, "is_tunnel", true), Map.of("construction:railway", " LIGHT_RAIL "));
    assertEquals("construction", row.get("lifecycle_type")); assertEquals("light_rail", row.get("subclass"));
    assertEquals("bridge", row.get("brunnel")); assertEquals("railway_not-intact_broadstandard_nonelectrified_multipletracks", row.get("dps_type"));
    assertNull(RailLayers.line(Map.of("subclass", "abandoned"), Map.of()));
    assertNull(RailLayers.line(Map.of("subclass", "rail", "is_area", true), Map.of()));
  }
  @Test void pgTrgmAndSidetrackClassification() {
    assertEquals(1, SqlText.similarity("Siding", "siding"));
    assertTrue(SqlText.similar("siting", "siding")); assertFalse(SqlText.similar("main", "yard"));
    var row = RailLayers.line(Map.of("subclass", "rail", "service", "yard", "gauge", "1000", "electrified", "yes"), Map.of());
    assertEquals("yard", row.get("service")); assertEquals("sidetrack_intact_narrow_electrified", row.get("dps_type"));
  }
  @Test void preserveEmptyStringSemanticsRatherThanInventingDefaults() {
    var row = RailLayers.line(Map.of("subclass", "rail", "gauge", "", "electrified", "", "tracks", ""), Map.of());
    assertEquals("railway_intact_narrow_electrified_singletrack", row.get("dps_type"));
    assertEquals("single", row.get("tracks"));
  }
}
