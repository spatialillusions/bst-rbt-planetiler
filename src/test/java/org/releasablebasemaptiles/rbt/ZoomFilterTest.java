package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.Test;

class ZoomFilterTest {
  static List<Object> expression(Object... values) { return Arrays.asList(values); }

  @Test void identityAndEmptyLogicalListsKeepTheirTruthValues() {
    for (Object value : Arrays.asList(null, Map.of(), true, expression("all"), expression("none")))
      assertTrue(ZoomFilter.matches(value, Map.of(), 0), String.valueOf(value));
    assertFalse(ZoomFilter.matches(false, Map.of(), 13));
    assertFalse(ZoomFilter.matches(expression("any"), Map.of(), 13));
    assertTrue(ZoomFilter.matches(expression("!", false), Map.of(), 13));
  }

  @Test void logicalShortCircuitDoesNotEvaluateUnreachableInvalidExpressions() {
    var invalid = expression("unsupported", "x", 1);
    assertTrue(ZoomFilter.matches(expression("any", true, invalid), Map.of(), 1));
    assertFalse(ZoomFilter.matches(expression("all", false, invalid), Map.of(), 1));
    assertFalse(ZoomFilter.matches(expression("none", true, invalid), Map.of(), 1));
    assertThrows(IllegalArgumentException.class, () -> ZoomFilter.matches(expression("any", false, invalid), Map.of(), 1));
    assertThrows(IllegalArgumentException.class, () -> ZoomFilter.matches(expression("all", true, invalid), Map.of(), 1));
    assertThrows(IllegalArgumentException.class, () -> ZoomFilter.matches(expression("none", false, invalid), Map.of(), 1));
  }

  @Test void numericEqualityRetainsDoubleCompareSemanticsAndStringDistinction() {
    for (Object number : List.of((byte) 1, (short) 1, 1, 1L, 1f, 1d, new BigDecimal("1.00")))
      assertTrue(ZoomFilter.matches(expression("==", "x", 1d), Map.of("x", number), 0));
    assertFalse(ZoomFilter.matches(expression("==", "x", 1), Map.of("x", "1"), 0));
    assertFalse(ZoomFilter.matches(expression("==", "x", -0.0), Map.of("x", 0.0), 0));
    assertTrue(ZoomFilter.matches(expression("==", "x", Double.NaN), Map.of("x", Double.NaN), 0));
    assertTrue(ZoomFilter.matches(expression("!=", "x", 1), Map.of(), 0));
  }

  @Test void membershipPreservesNullMissingAndExactScalarTypes() {
    assertTrue(ZoomFilter.matches(expression("in", "missing", "a", null), Map.of(), 0));
    assertFalse(ZoomFilter.matches(expression("!in", "missing", "a", null), Map.of(), 0));
    assertTrue(ZoomFilter.matches(expression("in", "x", "1", false, 1d), Map.of("x", 1L), 0));
    assertTrue(ZoomFilter.matches(expression("!in", "x", "1", false), Map.of("x", 1L), 0));
    assertFalse(ZoomFilter.matches(expression("in", "x", 1, "true"), Map.of("x", true), 0));
  }

  @Test void hasUsesPropertyPresenceWhileZoomComparisonsUseTheArgument() {
    Map<String,Object> properties = new HashMap<>();properties.put("null", null);properties.put("$zoom", -1);
    assertTrue(ZoomFilter.matches(expression("has", "null"), properties, 13));
    assertFalse(ZoomFilter.matches(expression("!has", "null"), properties, 13));
    assertTrue(ZoomFilter.matches(expression("has", "$zoom"), properties, 13));
    assertTrue(ZoomFilter.matches(expression("==", "$zoom", 13), properties, 13));
    assertFalse(ZoomFilter.matches(expression("has", "$zoom"), Map.of(), 13));
  }

  @Test void comparisonAndNestedPredicatesPreserveBoundaryConditions() {
    var filter = expression("all", expression(">=", "$zoom", 11), expression("any", expression("in", "class", "a", "b"), expression(">", "area", 100)));
    assertFalse(ZoomFilter.matches(filter, Map.of("class", "a"), 10));
    assertTrue(ZoomFilter.matches(filter, Map.of("class", "b"), 11));
    assertTrue(ZoomFilter.matches(filter, Map.of("area", 101L), 13));
    assertFalse(ZoomFilter.matches(filter, Map.of("area", 100), 13));
    assertFalse(ZoomFilter.matches(filter, Map.of("area", "101"), 13));
    for (String op : List.of(">", ">=", "<", "<="))
      assertFalse(ZoomFilter.matches(expression(op, "missing", 1), Map.of(), 0));
    assertTrue(ZoomFilter.matches(expression("<=", "x", 1L), Map.of("x", 1.0), 0));
    assertTrue(ZoomFilter.matches(expression("<", "x", 2L), Map.of("x", 1.0), 0));
  }
}
