package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class SourceJsonTest {
  @Test void canonicalSpellingMatchesAcquisitionProtocol() throws Exception {
    var value = new ObjectMapper().readTree("{\"z\":1.0,\"a\":\"å😀\\n\\u007f\",\"f\":1e-5,\"list\":[true,null,9007199254740993]}");
    assertEquals("{\"a\":\"\\u00e5\\ud83d\\ude00\\n\\u007f\",\"f\":1e-05,\"list\":[true,null,9007199254740993],\"z\":1.0}", SourceJson.canonical(value));
  }

  @Test void verifiesOptionalRetainedLandcoverPlanFingerprint() throws Exception {
    String selected = System.getenv("RBT_OVERTURE_PLAN_TEST");
    org.junit.jupiter.api.Assumptions.assumeTrue(selected != null);
    var plan = (com.fasterxml.jackson.databind.node.ObjectNode) new ObjectMapper().readTree(java.nio.file.Path.of(selected).toFile());
    String expected = plan.remove("planSha256").asText();
    assertEquals(expected, SourceJson.fingerprint(plan));
  }
}
