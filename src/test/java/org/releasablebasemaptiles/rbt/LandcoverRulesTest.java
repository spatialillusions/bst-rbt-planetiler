package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.LandcoverLayers;

class LandcoverRulesTest {
  @Test void wetlandsAndLeafCycleFollowSqlPrecedence() {
    var attrs = LandcoverLayers.attributes(Map.of("subclass", "wetland", "wetland", "saltern", "leaf_type", "broadleaved", "is_seasonal", true), 1000);
    assertEquals("salt_flat", attrs.get("subclass")); assertEquals("deciduous", attrs.get("leaf_cycle")); assertEquals(true, attrs.get("intermittent"));
    attrs = LandcoverLayers.attributes(Map.of("subclass", "forest", "leaf_type", "coniferous", "leaf_cycle", "semi_deciduous"), 1000);
    assertEquals("deciduous", attrs.get("leaf_cycle"));
  }
  @Test void areaExemptionsAndZoomFamiliesMatchSql() {
    assertNull(LandcoverLayers.attributes(Map.of("subclass", "forest"), 1));
    assertNotNull(LandcoverLayers.attributes(Map.of("subclass", "reef"), 1));
    assertNull(LandcoverLayers.attributes(Map.of("subclass", "tree"), 1e8));
    assertTrue(LandcoverLayers.eligibleAt("sand", 4)); assertFalse(LandcoverLayers.eligibleAt("bog", 5));
    assertTrue(LandcoverLayers.eligibleAt("bog", 6)); assertFalse(LandcoverLayers.eligibleAt("wood", 6));
    assertTrue(LandcoverLayers.eligibleAt("wood", 7)); assertFalse(LandcoverLayers.eligibleAt("grass", 6)); assertTrue(LandcoverLayers.eligibleAt("grass", 7));
    assertTrue(LandcoverLayers.eligibleAt("farmland", 7)); assertTrue(LandcoverLayers.eligibleAt("scrub", 7));
    assertNotNull(LandcoverLayers.attributes(Map.of("subclass", "shingle"), 1e8));
  }
}
