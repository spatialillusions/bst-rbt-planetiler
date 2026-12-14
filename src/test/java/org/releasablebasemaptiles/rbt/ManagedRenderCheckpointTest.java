package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManagedRenderCheckpointTest {
  @TempDir Path work;
  private static final String PRODUCER="a".repeat(64), PLAN="b".repeat(64);

  @Test void retriesOwnedTerminalPresealAttemptThenBindsTheExactSealedGenerationUntilAccepted() throws Exception {
    Path step=Files.createDirectories(work.resolve("supervision/steps/render-pmtiles")).toRealPath();
    Path first=Files.createDirectory(attempt(step));
    Path incomplete=Files.createDirectories(first.resolve("post-sort/feature.db"));
    Files.write(incomplete.resolve("chunk1"),new byte[]{7,8,9});
    publish(first.resolve("terminal.json"),object().put("planSha256",PRODUCER).put("exitCode",1));

    Path second=attempt(step);
    var fresh=ManagedRenderCheckpoint.select(step,second,PRODUCER,PLAN);
    assertEquals("create",fresh.mode());
    assertFalse(Files.exists(first.resolve("post-sort")));
    assertEquals(3L,read(first.resolve("checkpoint-discard.json")).path("bytes").asLong());
    assertEquals("retired-unsealed",read(first.resolve("checkpoint-discard.json")).path("status").asText());
    Files.createDirectory(second);
    var identity=object().put("planSha256",PLAN).put("format","pmtiles").put("tileOrder","HILBERT");
    com.fasterxml.jackson.databind.JsonNode report;
    try (var checkpoint=RenderCheckpoint.open(fresh.directory().toString(),"create",work.resolve("scratch"),
        work.resolve("input.pbf"),work.resolve("output.pmtiles"),"0,0,1,1")) {
      Path sdk=Files.createDirectory(fresh.directory().resolve("feature.db"));
      Files.write(sdk.resolve("chunk1"),new byte[]{1,2});
      Files.write(sdk.resolve("feature.db.strings"),new byte[]{3,4});
      Files.writeString(sdk.resolve("feature.db.manifest"),
        "{\"chunks\":[{\"filename\":\"chunk1\",\"itemCount\":1,\"bytesInMemory\":256}],\"totalFeatures\":1}");
      checkpoint.beforeArchive(identity,Map::of);
      report=JSON.valueToTree(checkpoint.report());
    }
    var finalSeal=ManagedRenderCheckpoint.terminal(fresh,PLAN);
    var terminal=object().put("planSha256",PRODUCER).put("exitCode",1);
    terminal.set("renderCheckpoint",JSON.valueToTree(finalSeal));
    publish(second.resolve("terminal.json"),terminal);

    var resumed=ManagedRenderCheckpoint.select(step,attempt(step),PRODUCER,PLAN);
    assertEquals("resume",resumed.mode());
    assertEquals(fresh.directory(),resumed.directory());
    assertEquals(report.path("sealSha256").asText(),resumed.sealSha());
    assertThrows(java.io.IOException.class,()->ManagedRenderCheckpoint.select(step,attempt(step),PRODUCER,"c".repeat(64)));
    assertTrue(Files.isRegularFile(fresh.directory().resolve("feature.db/chunk1")));
    var build=object();
    build.set("renderCheckpoint",report);
    ManagedRenderCheckpoint.requireReport(terminal.path("renderCheckpoint"),build);
    assertTrue(Files.exists(fresh.directory().resolve("feature.db")));
    Path accepted=step.resolve("accepted.json");
    publish(accepted,terminal.put("exitCode",0).put("status","complete"));
    ManagedRenderCheckpoint.retireAccepted(accepted,build);
    assertFalse(Files.exists(fresh.directory().resolve("feature.db")));
    ManagedRenderCheckpoint.retireAccepted(accepted,build);
  }

  @Test void activeUnsealedAndUnknownFilesAreNeverDiscarded() throws Exception {
    Path step=Files.createDirectories(work.resolve("steps/render-pmtiles")).toRealPath();
    Path first=Files.createDirectory(attempt(step));
    Path incomplete=Files.createDirectories(first.resolve("post-sort/feature.db"));
    Path unknown=Files.writeString(incomplete.resolve("keep-me.bin"),"unowned");
    var current=ProcessHandle.current();
    publish(first.resolve("checkpoint-process.json"),object().put("pid",current.pid())
      .put("planSha256",PRODUCER).put("processStart",current.info().startInstant().orElseThrow().toString()));
    assertThrows(java.io.IOException.class,()->ManagedRenderCheckpoint.select(step,attempt(step),PRODUCER,PLAN));
    assertEquals("unowned",Files.readString(unknown));
    publish(first.resolve("terminal.json"),object().put("planSha256",PRODUCER).put("exitCode",1));
    assertThrows(java.io.IOException.class,()->ManagedRenderCheckpoint.select(step,attempt(step),PRODUCER,PLAN));
    assertEquals("unowned",Files.readString(unknown));
  }

  private static Path attempt(Path step) { return step.resolve("attempt-"+UUID.randomUUID()); }
}
