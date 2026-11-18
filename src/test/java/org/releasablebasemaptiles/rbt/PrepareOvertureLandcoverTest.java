package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

@EnabledOnOs(OS.WINDOWS)
class PrepareOvertureLandcoverTest {
  @Test void qualifiesRetainedPlanAndAllIdentitiesWithoutReadingRawPayloads() throws Exception {
    String selected = System.getenv("RBT_OVERTURE_PLAN_TEST"), receipt = System.getenv("RBT_OVERTURE_RECEIPT_TEST"), store = System.getenv("RBT_OVERTURE_STORE_TEST");
    org.junit.jupiter.api.Assumptions.assumeTrue(selected != null && receipt != null && store != null);
    try (var sources = PrepareOvertureLandcover.verifySources(Path.of(selected), Path.of(store).toRealPath(), Path.of(receipt), false)) {
      assertFalse(sources.sources.isEmpty());
      assertEquals(sources.sources.size(), sources.inheritedDigests);
      assertEquals(0, sources.rehashedBytes);
      sources.recheck();
    }
  }
}
