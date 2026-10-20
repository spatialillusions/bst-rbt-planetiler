package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class IntegerAttributesTest {
  @Test void forcedIntegersUseTippecanoeRoundingInsteadOfTruncation() {
    // Same-path Stockholm polygons independently expose 454 vs truncated 453,
    // 581 vs 580 and 1056 vs 1055. C round, not Java Math.round, governs ties.
    assertEquals(454,Values.tileInteger(453.8));assertEquals(581,Values.tileInteger(580.9f));
    assertEquals(1056,Values.tileInteger("1055.75"));
    assertEquals(2,Values.tileInteger(1.5));assertEquals(-2,Values.tileInteger(-1.5));
    assertEquals(-1,Values.tileInteger(-1.499));
    assertEquals(0,Values.tileInteger(Math.nextDown(0.5)));assertEquals(0,Values.tileInteger(-Math.nextDown(0.5)));
    assertEquals(Long.MIN_VALUE,Values.tileInteger(-0x1.0p63));assertThrows(ArithmeticException.class,()->Values.tileInteger(0x1.0p63));
    assertEquals(9_007_199_254_740_993L,Values.tileInteger(9_007_199_254_740_993L));
    assertEquals(Long.MAX_VALUE,Values.tileInteger(Long.MAX_VALUE));
    assertThrows(IllegalArgumentException.class,()->Values.tileInteger(Double.NaN));
    assertThrows(ArithmeticException.class,()->Values.tileInteger("9223372036854775808"));
  }
}
