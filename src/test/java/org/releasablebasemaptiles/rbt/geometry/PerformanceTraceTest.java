package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;

class PerformanceTraceTest {
  @Test void completedStageSurvivesLaterFailureAndOriginalErrorIsPreserved() throws Exception {
    Path root=Path.of("test-output/performance-trace-tests",UUID.randomUUID().toString());Files.createDirectories(root);
    Path file=root.resolve("trace.jsonl");String previous=System.getProperty("rbt.performance_trace");
    try {
      System.setProperty("rbt.performance_trace",file.toString());
      assertEquals(42,PerformanceTrace.measure("water",()->42));
      var failure=new IllegalStateException("original stage failure");
      assertSame(failure,assertThrows(IllegalStateException.class,()->PerformanceTrace.measure("airport",()->{throw failure;})));
      var json=new ObjectMapper();var rows=Files.readAllLines(file);assertEquals(4,rows.size());
      assertEquals("complete",json.readTree(rows.get(1)).path("status").asText());
      assertEquals("failed",json.readTree(rows.get(3)).path("status").asText());
      assertEquals("airport",json.readTree(rows.get(3)).path("stage").asText());
    } finally {
      if(previous==null)System.clearProperty("rbt.performance_trace");else System.setProperty("rbt.performance_trace",previous);
      Files.deleteIfExists(file);Files.delete(root);
    }
  }
}
