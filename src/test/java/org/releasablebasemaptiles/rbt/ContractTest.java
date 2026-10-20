package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ContractTest {
  @Test void includesAllNonContourLayersAndEffectiveRoadThresholds() throws Exception {
    var contract = new LayerContract(Path.of("config/layer-contract.json"));
    assertEquals(59, contract.layers().size());
    var road = contract.layer("road_line");
    assertFalse(road.visible(Map.of("subclass", "motorway"), 4));
    assertTrue(road.visible(Map.of("subclass", "motorway"), 6));
    assertFalse(road.visible(Map.of("subclass", "residential"), 11));
    assertTrue(road.visible(Map.of("subclass", "residential"), 12));
  }

  @Test void buildingEligibilityThresholdsAreInclusive() throws Exception {
    var layer = new LayerContract(Path.of("config/layer-contract.json")).layer("building_polygon");
    assertFalse(layer.visible(Map.of("area", 39999), 11));
    assertTrue(layer.visible(Map.of("area", 40000), 11));
    assertFalse(layer.visible(Map.of("area", 6399), 12));
    assertTrue(layer.visible(Map.of("area", 6400), 12));
    assertTrue(layer.visible(Map.of("area", 1), 13));
    assertFalse(layer.visible(Map.of("area", 40000), 14));
  }

  @Test void filterDoesNotCoerceStringsToNumbers() {
    assertFalse(ZoomFilter.matches(java.util.List.of(">=", "rank", 4), Map.of("rank", "5"), 13));
    assertTrue(ZoomFilter.matches(java.util.List.of("==", "rank", "5"), Map.of("rank", "5"), 13));
    assertThrows(IllegalArgumentException.class, () -> ZoomFilter.matches(java.util.List.of("unknown", "rank", 1), Map.of(), 13));
  }
}
