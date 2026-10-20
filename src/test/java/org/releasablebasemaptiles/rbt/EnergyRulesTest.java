package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.EnergyRules;

class EnergyRulesTest {
  @Test void classificationsUseLocalNameAndPreserveEmptyCoalesceSubstance() {
    var attrs = EnergyRules.polygon(Map.of("subclass", "storage_tank", "content", "oil", "name", "Oil Terminal", "name_en", "English", "substance", ""), Map.of(), false, 1000);
    assertEquals("oil_terminal", attrs.get("subclass")); assertEquals("English", attrs.get("name")); assertEquals("", attrs.get("substance"));
    assertTrue(EnergyRules.labelVisible(attrs));
    attrs = EnergyRules.polygon(Map.of("subclass", "industrial", "industrial", "refinery", "name", "Local"), Map.of(), true, 1000);
    assertEquals("oil_refinery", attrs.get("subclass")); assertFalse(attrs.containsKey("substance"));
  }
  @Test void unnamedSmallFieldsAndUnrelatedFacilitiesAreExcluded() {
    assertNull(EnergyRules.polygon(Map.of("subclass", "wellsite"), Map.of(), false, 999999));
    assertNotNull(EnergyRules.polygon(Map.of("subclass", "wellsite", "operator", "Company"), Map.of(), false, 1000000));
    assertNull(EnergyRules.polygon(Map.of("subclass", "storage_tank", "content", "water"), Map.of(), false, 10000000));
    var attrs = EnergyRules.polygon(Map.of("subclass", "wellsite"), Map.of(), false, 2000000);
    assertNotNull(attrs); assertFalse(EnergyRules.labelVisible(attrs));
  }
}
