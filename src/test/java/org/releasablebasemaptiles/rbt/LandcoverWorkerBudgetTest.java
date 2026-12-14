package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LandcoverWorkerBudgetTest {
  private static final long GIB = 1024 * LandcoverWorkerBudget.MIB;

  @Test void windowsPlanetProfileSelectsAtLeastFourWithinSeparatePhaseReservations() {
    assertEquals(4, LandcoverWorkerBudget.select(36*GIB,24*GIB,20,8,8,null));
    assertEquals(5, LandcoverWorkerBudget.select(36*GIB,24*GIB,20,16,8,null));
    assertEquals(12*GIB,LandcoverWorkerBudget.sourcePhaseBytes(2,true));
    assertEquals(10*GIB,LandcoverWorkerBudget.landcoverPhaseBytes(4));
  }

  @Test void automaticCountRespectsEffectiveProcessorsThreadsMemoryAndQueueWidth() {
    assertEquals(2, LandcoverWorkerBudget.select(36*GIB,24*GIB,5,16,8,null));
    assertEquals(3, LandcoverWorkerBudget.select(36*GIB,24*GIB,20,7,8,null));
    assertEquals(1, LandcoverWorkerBudget.select(28*GIB,24*GIB,20,16,8,null));
    assertEquals(3, LandcoverWorkerBudget.select(36*GIB,24*GIB,20,16,3,null));
    assertEquals(8, LandcoverWorkerBudget.select(80*GIB,24*GIB,64,64,32,null));
    assertThrows(IllegalArgumentException.class, ()->LandcoverWorkerBudget.select(28*GIB-1,24*GIB,20,16,8,null));
  }

  @Test void explicitCountCanOverrideCpuTuningAndMustFitMemoryAndQueueWidth() {
    assertEquals(5, LandcoverWorkerBudget.select(36*GIB,24*GIB,20,16,8,5));
    assertThrows(IllegalArgumentException.class, ()->LandcoverWorkerBudget.select(36*GIB-1,24*GIB,20,16,8,5));
    assertThrows(IllegalArgumentException.class, ()->LandcoverWorkerBudget.select(40*GIB,24*GIB,20,16,4,5));
  }
}
