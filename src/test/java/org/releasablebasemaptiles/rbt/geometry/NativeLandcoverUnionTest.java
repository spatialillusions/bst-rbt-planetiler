package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class NativeLandcoverUnionTest {
  private static NativeLandcoverUnion worker(int budget) throws Exception {
    Assumptions.assumeTrue(Files.isRegularFile(Path.of(NativePolygonRepair.defaultPython())),"Requires pinned native GIS environment");
    return new NativeLandcoverUnion(Path.of("test-output/tests/native-landcover",UUID.randomUUID().toString()),budget);
  }
  private static org.locationtech.jts.geom.Geometry wkt(String value) throws Exception { return new WKTReader().read(value); }

  @Test void oneWorkerUnionsWholeInputsAndPreservesHolesAcrossRepeatedRequests() throws Exception {
    Path directory; long pid;
    try (var worker = worker(1000)) {
      directory = worker.directory();
      var before = new com.fasterxml.jackson.databind.ObjectMapper().readTree(directory.resolve("worker.json").toFile()); pid = before.path("pid").asLong();
      var first = worker.union(List.of(wkt("POLYGON((0 0,1.00049 0,1.00049 1,0 1,0 0))"),wkt("POLYGON((1.000499 0,2 0,2 1,1.000499 1,1.000499 0))")),"rounding-contact");
      assertTrue(first.equalsTopo(wkt("POLYGON((0 0,2 0,2 1,0 1,0 0))"))); assertEquals(2,first.getArea());
      var second = worker.union(List.of(wkt("POLYGON((0 0,10 0,10 10,0 10,0 0),(2 2,2 8,8 8,8 2,2 2))"),wkt("POLYGON((4 4,6 4,6 6,4 6,4 4))")),"hole-and-island");
      assertTrue(second.isValid()); assertEquals(68,second.getArea()); assertEquals(2,second.getNumGeometries());
      assertEquals(pid,new com.fasterxml.jackson.databind.ObjectMapper().readTree(directory.resolve("worker.json").toFile()).path("pid").asLong());
    }
    var terminal = new com.fasterxml.jackson.databind.ObjectMapper().readTree(directory.resolve("worker.json").toFile());
    assertEquals("complete",terminal.path("status").asText()); assertEquals(2,terminal.path("calls").asInt());
    assertEquals(2L*1024*1024*1024,terminal.path("processMemoryLimitBytes").asLong());
    assertTrue(terminal.path("peakCommittedMemoryBytes").asLong()>0);
    assertFalse(ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false));
    assertEquals(2,Files.readAllLines(directory.resolve("calls.jsonl")).size());
  }

  @Test void clientBudgetRejectionDoesNotSendAPartialRequestOrPoisonTheWorker() throws Exception {
    try (var worker = worker(9)) {
      var a = wkt("POLYGON((0 0,2 0,2 2,0 2,0 0))"); var b = wkt("POLYGON((1 0,3 0,3 2,1 2,1 0))");
      assertThrows(IllegalArgumentException.class,() -> worker.union(List.of(a,b),"budget"));
      assertEquals(4,worker.union(List.of(a),"valid-after-budget-rejection").getArea());
    }
  }
  @Test void aValidatedNativeOutputBudgetRejectionDoesNotPoisonTheWorker() throws Exception {
    try (var worker = worker(10)) {
      var a=wkt("POLYGON((1 4,8 4,8 5,1 5,1 4))");
      var b=wkt("POLYGON((4 1,5 1,5 8,4 8,4 1))");
      assertThrows(NativeLandcoverUnion.OutputBudgetExceeded.class,()->worker.union(List.of(a,b),"oversized-output"));
      assertEquals(7,worker.union(List.of(a),"valid-after-output-budget-rejection").getArea());
      assertFalse(Files.exists(worker.directory().resolve("failed-request.json")));
      var lines=Files.readAllLines(worker.directory().resolve("calls.jsonl"));
      var receipt=new com.fasterxml.jackson.databind.ObjectMapper().readTree(lines.getFirst());
      assertEquals("output-vertices",receipt.path("sizeLimit").asText());
      assertEquals(13,receipt.path("observedOutputSize").asInt());
      assertEquals(0,receipt.path("outputBytes").asInt());
    }
  }
  @Test void singleInputFastPathIsPreservedInsteadOfAddingAnUnspecifiedPrecisionReduction() throws Exception {
    try (var worker = worker(1000)) {
      var source = wkt("POLYGON((0.0003 0,1.0003 0,1.0003 1,0.0003 1,0.0003 0))");
      assertTrue(source.norm().equalsExact(worker.union(List.of(source),"single-input-fast-path").norm()));
      var record = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Files.readString(worker.directory().resolve("calls.jsonl")).trim());
      assertTrue(record.path("nonGridCoordinateValues").asLong()>0); assertEquals(.0003,record.path("maximumGridDistanceMetres").asDouble(),1e-12);
    }
  }

  @Test void invalidInputFailsWithEvidenceInsteadOfRepairingOrDroppingIt() throws Exception {
    try (var worker = worker(1000)) {
      var bowtie = wkt("POLYGON((0 0,2 2,2 0,0 2,0 0))");
      assertThrows(java.io.IOException.class,() -> worker.union(List.of(bowtie),"invalid-source-control"));
      assertTrue(Files.isRegularFile(worker.directory().resolve("failed-input.wkb.gz")));
      var failure = new com.fasterxml.jackson.databind.ObjectMapper().readTree(worker.directory().resolve("worker.json").toFile());
      assertEquals("failed",failure.path("status").asText()); assertTrue(failure.path("error").asText().contains("valid polygonal input"));
      assertThrows(java.io.IOException.class,() -> worker.union(List.of(wkt("POLYGON((0 0,1 0,1 1,0 1,0 0))")),"after-failure"));
    }
  }

  @Test void anUnexpectedWorkerExitRejectsTheRequestAndRetainsItsInput() throws Exception {
    try (var worker = worker(1000)) {
      var metadata = new com.fasterxml.jackson.databind.ObjectMapper().readTree(worker.directory().resolve("worker.json").toFile());
      var owned = ProcessHandle.of(metadata.path("pid").asLong()).orElseThrow();
      owned.destroyForcibly(); owned.onExit().get(10,java.util.concurrent.TimeUnit.SECONDS);
      assertThrows(java.io.IOException.class,() -> worker.union(List.of(wkt("POLYGON((0 0,1 0,1 1,0 1,0 0))")),"worker-exit"));
      assertTrue(Files.isRegularFile(worker.directory().resolve("failed-request.json")));
    }
  }

  @Test void abortClosesWithoutSubmittingToTerminatedIoAndRecordsFailedSession() throws Exception {
    var worker=worker(1000);var directory=worker.directory();
    worker.abort();assertDoesNotThrow(worker::close);assertDoesNotThrow(worker::close);
    var session=new com.fasterxml.jackson.databind.ObjectMapper().readTree(directory.resolve("session.json").toFile());
    assertEquals("failed",session.path("status").asText());
    assertTrue(session.path("error").asText().contains("aborted after shared pool failure"));
    assertEquals(false,worker.summary().get("processAlive"));
  }
}
