package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

/** Managed-only checkpoint selection and retirement, under the producer run lock. */
final class ManagedRenderCheckpoint {
  static final String SCHEMA="bst.rbt.managed-render-checkpoint/v1";
  static final String PATH_ARG="--rbt-render-checkpoint={renderCheckpoint}";
  static final String MODE_ARG="--rbt-render-checkpoint-mode={renderCheckpointMode}";
  private static final String DIRECTORY="post-sort";
  private static final String SEAL="seal.json";
  private static final String STARTED="checkpoint-process.json";

  record Selected(Path directory,String mode,String sealSha) {
    String argument(String value) {
      return switch(value) {
        case PATH_ARG -> "--rbt-render-checkpoint="+directory;
        case MODE_ARG -> "--rbt-render-checkpoint-mode="+mode;
        default -> value;
      };
    }
  }

  private ManagedRenderCheckpoint() {}

  static boolean enabled(JsonNode plan,JsonNode step,boolean sourceEvidence) throws IOException {
    JsonNode render=plan.path("render").path("checkpoint"), stage=step.path("renderCheckpoint");
    boolean declared=stage.isObject();
    int path=0,mode=0;
    for (var argument:step.path("arguments")) {
      String value=argument.asText();
      if (value.equals(PATH_ARG)) path++;
      else if (value.equals(MODE_ARG)) mode++;
      else if (value.startsWith("--rbt-render-checkpoint") || value.startsWith("--rbt_render_checkpoint"))
        throw new IOException("Producer plan may only use managed checkpoint placeholders");
    }
    if (!declared && path==0 && mode==0 && (!sourceEvidence || render.isMissingNode())) return false;
    require(sourceEvidence && declared && SCHEMA.equals(stage.path("schema").asText()) &&
      same(render,stage) && "after-public-acceptance".equals(stage.path("retention").asText()) && path==1 && mode==1,
      "Managed render checkpoint must bind the public PMTiles plan and stage");
    return true;
  }

  static Selected select(Path step,Path freshAttempt,String producerPlanSha,String publicPlanSha) throws Exception {
    require(step.toRealPath().equals(step) && step.equals(freshAttempt.getParent()),"Unowned checkpoint attempt");
    var sealed=new ArrayList<Selected>();
    try (var children=Files.newDirectoryStream(step,"attempt-*")) {
      for (Path previous:children) {
        if (previous.equals(freshAttempt)) continue;
        require(previous.getFileName().toString().matches("attempt-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}") &&
            Files.isDirectory(previous,LinkOption.NOFOLLOW_LINKS) && previous.toRealPath().equals(previous),
            "Unowned prior producer attempt: "+previous);
        boolean terminal=verifyStopped(previous,producerPlanSha);
        Path checkpoint=previous.resolve(DIRECTORY);
        if (!Files.exists(checkpoint,LinkOption.NOFOLLOW_LINKS)) continue;
        require(Files.isDirectory(checkpoint,LinkOption.NOFOLLOW_LINKS)&&checkpoint.toRealPath().equals(checkpoint),"Checkpoint traverses a link");
        Path seal=checkpoint.resolve(SEAL);
        if (Files.exists(seal,LinkOption.NOFOLLOW_LINKS)) {
          String sha=verifySeal(checkpoint,publicPlanSha);
          Path stopped=previous.resolve("terminal.json");
          if (terminal) {
            var recorded=read(stopped).path("renderCheckpoint");
            require(recorded.isObject() && checkpoint.toString().equals(recorded.path("directory").asText()) &&
              sha.equals(recorded.path("sealSha256").asText()),"Sealed checkpoint disagrees with producer attempt");
          }
          sealed.add(new Selected(checkpoint,"resume",sha));
        } else RenderCheckpoint.retireUnsealed(checkpoint,previous.resolve("checkpoint-discard.json"));
      }
    }
    require(sealed.size()<=1,"Multiple sealed checkpoints exist for one managed render");
    return sealed.isEmpty()?new Selected(freshAttempt.resolve(DIRECTORY),"create",""):sealed.getFirst();
  }

  private static boolean verifyStopped(Path attempt,String producerPlanSha) throws Exception {
    Path terminal=attempt.resolve("terminal.json");
    if (Files.exists(terminal,LinkOption.NOFOLLOW_LINKS)) {
      var stopped=read(terminal);
      require(producerPlanSha.equals(stopped.path("planSha256").asText())&&stopped.path("exitCode").isIntegralNumber(),
        "Previous checkpoint attempt terminal receipt differs");
      return true;
    }
    Path launched=attempt.resolve(STARTED);
    var started=read(launched);
    require(producerPlanSha.equals(started.path("planSha256").asText()) &&
      started.path("pid").isIntegralNumber() && started.path("pid").longValue()>0 &&
      started.path("processStart").isTextual(),"Previous checkpoint process ownership is unverified");
    var handle=ProcessHandle.of(started.path("pid").longValue());
    if (handle.isPresent() && handle.get().isAlive()) {
      var instant=handle.get().info().startInstant();
      require(!"unavailable".equals(started.path("processStart").asText()) && instant.isPresent() &&
        !instant.get().toString().equals(started.path("processStart").asText()),
        "Previous managed render process is still active");
    }
    return false;
  }

  static void started(Path attempt,String producerPlanSha,Process process) throws Exception {
    var instant=process.info().startInstant();
    publish(attempt.resolve(STARTED),JSON.valueToTree(Map.of("pid",process.pid(),"planSha256",producerPlanSha,
      "processStart",instant.map(Object::toString).orElse("unavailable"))));
  }

  static Map<String,Object> terminal(Selected selected,String publicPlanSha) throws Exception {
    Path seal=selected.directory().resolve(SEAL);
    if (!Files.exists(seal,LinkOption.NOFOLLOW_LINKS)) {
      require(selected.mode().equals("create"),"Resumed checkpoint lost its seal");
      return Map.of();
    }
    String digest=verifySeal(selected.directory(),publicPlanSha);
    require(selected.sealSha().isEmpty() || selected.sealSha().equals(digest),"Resumed checkpoint seal changed");
    return Map.of("directory",selected.directory().toString(),"sealSha256",digest);
  }

  private static String verifySeal(Path directory,String publicPlanSha) throws Exception {
    Path seal=directory.resolve(SEAL);
    require(Files.isRegularFile(seal,LinkOption.NOFOLLOW_LINKS)&&seal.toRealPath().equals(seal),
      "Unowned sorted checkpoint seal");
    byte[] bytes=readBytes(seal,32*MIB);
    JsonNode value=JSON.readTree(bytes);
    require("bst.rbt-post-sort-checkpoint/v1".equals(value.path("schema").asText()) &&
      publicPlanSha.equals(value.path("identity").path("planSha256").asText()) &&
      "pmtiles".equals(value.path("identity").path("format").asText()) &&
      "HILBERT".equals(value.path("identity").path("tileOrder").asText()),
      "Sorted checkpoint belongs to a different managed render plan");
    return sha(bytes);
  }

  static void requireReport(JsonNode seal,JsonNode build) throws IOException {
    var report=build.path("renderCheckpoint");
    require("bst.rbt-post-sort-checkpoint/v1".equals(report.path("schema").asText()) &&
      !seal.path("sealSha256").asText().isBlank() &&
      seal.path("directory").equals(report.path("directory")) && seal.path("sealSha256").equals(report.path("sealSha256")),
      "Managed producer build lacks its exact checkpoint report");
  }

  static void retireAccepted(Path producerReceipt,JsonNode build) throws Exception {
    var accepted=read(producerReceipt);
    require("complete".equals(accepted.path("status").asText()),"Checkpoint retirement requires accepted producer output");
    var seal=accepted.path("renderCheckpoint");
    requireReport(seal,build);
    Path checkpoint=Path.of(build.path("renderCheckpoint").path("directory").asText());
    Path owner=checkpoint.getParent();
    require(checkpoint.getFileName().toString().equals(DIRECTORY) &&
      owner.getFileName().toString().matches("attempt-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}") &&
      Objects.equals(owner.getParent(),producerReceipt.getParent()),
      "Accepted checkpoint is not owned by this producer step");
    RenderCheckpoint.retireAccepted(checkpoint,build.path("renderCheckpoint"));
  }
}
