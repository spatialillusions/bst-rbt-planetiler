package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class PerformanceTraceTest {
  @TempDir Path temporary;

  @Test void boundedHeartbeatsRetainZoomActivityAndCompletedNativeCalls() throws Exception {
    Path trace = temporary.resolve("join.jsonl");
    try (var progress = new PerformanceTrace.JoinProgress("landcover", trace, 2, false)) {
      progress.phase("cellGroupsAndDrain", 13, 30);
      progress.processed(12);
      progress.activity("cell-partition");
      progress.nativeCall();
      progress.heartbeat();
      progress.heartbeat();
      progress.heartbeat();
      progress.phase("indexedAdjacencyAndDrain", 12, 25);
      progress.heartbeat();
      progress.finish("complete");
      progress.heartbeat();
    }
    var lines = Files.readAllLines(trace);
    var mapper = new ObjectMapper();
    var rows = new ArrayList<com.fasterxml.jackson.databind.JsonNode>();
    for (String line : lines) rows.add(mapper.readTree(line));
    var progress = rows.stream().filter(row -> row.path("status").asText().equals("progress")).toList();
    assertEquals(2, progress.size());
    var sample = progress.getFirst();
    assertEquals("landcover-join/cellGroupsAndDrain", sample.path("stage").asText());
    assertEquals(13, sample.path("zoom").asInt());
    assertEquals(30, sample.path("total").asLong());
    assertEquals(12, sample.path("processed").asLong());
    assertEquals("cell-partition", sample.path("activity").asText());
    assertEquals(1, sample.path("nativeCallsCompleted").asLong());
    assertTrue(sample.path("joinSeconds").asDouble() >= sample.path("seconds").asDouble());
    var terminal = rows.getLast();
    assertEquals("landcover-join/indexedAdjacencyAndDrain", terminal.path("stage").asText());
    assertEquals("complete", terminal.path("status").asText());
    assertEquals(12, terminal.path("zoom").asInt());
    assertEquals(0, terminal.path("processed").asLong());
    assertFalse(terminal.has("activity"));
  }

  @Test void joinTraceIsOptInAndRecordsTerminalFailure() throws Exception {
    Path root = Path.of("test-output/trace-contract-" + java.util.UUID.randomUUID());
    Path trace = root.resolve("join.jsonl");
    String previousPath = System.getProperty("rbt.performance_trace");
    String previousProgress = System.getProperty("rbt.join_progress");
    Files.createDirectories(root);
    try {
      System.setProperty("rbt.performance_trace", trace.toString());
      System.setProperty("rbt.join_progress", "false");
      PerformanceTrace.measureJoin("water", progress -> {
        assertFalse(progress.enabled());
        return null;
      });
      assertFalse(Files.exists(trace));

      System.setProperty("rbt.join_progress", "true");
      var sourceFailure = new IllegalStateException("test failure");
      assertSame(sourceFailure, assertThrows(IllegalStateException.class, () ->
        PerformanceTrace.measureJoin("water", progress -> {
          assertTrue(progress.enabled());
          throw sourceFailure;
        })));
      var rows = Files.readAllLines(trace);
      assertEquals(2, rows.size());
      assertEquals("failed", new ObjectMapper().readTree(rows.getLast()).path("status").asText());
    } finally {
      if (previousPath == null) System.clearProperty("rbt.performance_trace");
      else System.setProperty("rbt.performance_trace", previousPath);
      if (previousProgress == null) System.clearProperty("rbt.join_progress");
      else System.setProperty("rbt.join_progress", previousProgress);
      Files.deleteIfExists(trace);
      Files.deleteIfExists(root);
    }
  }
}
