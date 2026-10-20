package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.InfrastructureLayers;

class InfrastructureRulesTest {
  @Test void submarineAndLifecyclePrecedence() {
    var row = Map.<String,Object>of("subclass", "cable", "seamark_type", "cable_submarine", "disused", "yes");
    var attrs = InfrastructureLayers.powerline(row, Map.of("construction:power", "line"));
    assertEquals("underwater", attrs.get("location")); assertEquals("construction", attrs.get("lifecycle_type"));
    assertNull(InfrastructureLayers.powerline(Map.of("subclass", "cable", "cable_submarine_category", "ferry"), Map.of()));
  }
  @Test void pipelineDoesNotAbsorbPowerLines() {
    assertNull(InfrastructureLayers.pipeline(Map.of("class", "man_made", "subclass", "cable")));
    assertNotNull(InfrastructureLayers.pipeline(Map.of("class", "man_made", "subclass", "pipeline")));
    assertNotNull(InfrastructureLayers.pipeline(Map.of("class", "seamark:type", "subclass", "pipeline_submarine", "seamark_type", "pipeline_submarine")));
  }
}
