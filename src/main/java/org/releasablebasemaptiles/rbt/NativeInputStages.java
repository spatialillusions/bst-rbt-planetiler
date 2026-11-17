package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmInputFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Checkpointed native extraction with immutable input/output identities and resource supervision. */
final class NativeInputStages {
  final ArrayNode commands = JSON.createArrayNode();
  private final Path root;
  private final long maximum;
  private final long reserve;
  NativeInputStages(Path root, long maximum, long reserve) { this.root = root; this.maximum = maximum; this.reserve = reserve; }

  void guard() throws Exception {
    require(Files.getFileStore(root).getUsableSpace() >= reserve, "Matched-input disk reserve reached");
    require(allocatedBytes() <= maximum, "Matched-input output allocation exceeded");
  }

  long allocatedBytes() throws Exception {
    long[] bytes = {0};
    Files.walkFileTree(root, new java.nio.file.SimpleFileVisitor<>() {
      @Override public java.nio.file.FileVisitResult preVisitDirectory(Path path, BasicFileAttributes attributes) throws java.io.IOException {
        require(!attributes.isSymbolicLink() && !attributes.isOther(), "Linked matched-input directory forbidden"); return java.nio.file.FileVisitResult.CONTINUE;
      }
      @Override public java.nio.file.FileVisitResult visitFile(Path path, BasicFileAttributes attributes) throws java.io.IOException {
        require(attributes.isRegularFile(), "Linked/special matched-input file forbidden"); bytes[0] = Math.addExact(bytes[0], attributes.size());
        require(bytes[0] <= maximum, "Matched-input output allocation exceeded"); return java.nio.file.FileVisitResult.CONTINUE;
      }
      @Override public java.nio.file.FileVisitResult visitFileFailed(Path path, java.io.IOException error) throws java.io.IOException {
        if (error instanceof java.nio.file.NoSuchFileException) return java.nio.file.FileVisitResult.CONTINUE;
        throw error;
      }
    });
    return bytes[0];
  }

  ObjectNode run(String name, List<String> argv, List<Path> outputs) throws Exception {
    require(name.matches("[A-Za-z0-9_-]+"), "Portable native stage ID required");
    Path work = child(root, "logs/" + name); Files.createDirectories(work);
    try (var owner = new Locked(work.resolve("owner.lock"))) {
      Path terminal = work.resolve("native-run.json"), accepted = work.resolve("completed.json");
      if (Files.exists(terminal)) {
        JsonNode previous = read(terminal); var process = ProcessHandle.of(previous.path("pid").asLong(-1));
        if (previous.path("status").asText().equals("running") && process.isPresent() && process.get().isAlive()) {
          String started = process.get().info().startInstant().map(Instant::toString).orElse("");
          require(previous.has("processStartedUtc") && !started.equals(previous.path("processStartedUtc").asText()), "Recorded regional native worker is still alive");
        }
      }
      ObjectNode inputs = object();
      for (String argument : argv) {
        Path path;
        try { path = Path.of(argument); } catch (java.nio.file.InvalidPathException ignored) { continue; }
        if (path.isAbsolute() && Files.isRegularFile(path) && !outputs.contains(path)) inputs.set(path.toString(), JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
      }
      ObjectNode invocation = object().put("id", name).put("reused", false); invocation.set("argv", JSON.valueToTree(argv)); commands.add(invocation);
      String implementation = SourceAcquisitionSupport.codeIdentity(NativeInputStages.class);
      if (Files.exists(accepted)) {
        ObjectNode saved = (ObjectNode) read(accepted);
        require(same(saved.path("argv"), JSON.valueToTree(argv)) && same(saved.path("inputs"), inputs)
          && saved.path("implementationSha256").asText().equals(implementation), "Completed regional native inputs/code changed");
        for (JsonNode pin : saved.path("outputs")) require(SourceAcquisitionSupport.matchesIdentity(Path.of(pin.path("path").asText()), pin.path("source_stamp")), "Completed regional native output changed");
        invocation.put("reused", true); return saved;
      }
      for (Path output : outputs) {
        child(root, root.relativize(output).toString().replace('\\', '/'));
        if (Files.exists(output)) Files.move(output, work.resolve("failed-output-" + java.util.UUID.randomUUID() + ".bin"));
      }
      String attempt = java.util.UUID.randomUUID().toString();
      Path stdout = work.resolve(attempt + ".stdout.log"), stderr = work.resolve(attempt + ".stderr.log");
      guard();
      Process process = new ProcessBuilder(argv).directory(root.toFile()).redirectOutput(stdout.toFile()).redirectError(stderr.toFile()).start();
      ObjectNode running = object().put("status", "running").put("pid", process.pid()).put("startedUtc", Instant.now().toString())
        .put("processStartedUtc", process.info().startInstant().map(Instant::toString).orElse("")).put("stdout", stdout.toString()).put("stderr", stderr.toString());
      running.set("argv", JSON.valueToTree(argv)); checkpoint(terminal, running);
      try {
        while (!process.waitFor(2, TimeUnit.SECONDS)) guard();
        require(process.exitValue() == 0, "Regional native stage failed " + name + " exit " + process.exitValue());
        guard(); running.put("status", "complete").put("exitCode", process.exitValue());
      } catch (Exception error) {
        running.put("status", "failed").put("error", error.toString());
        if (process.isAlive()) { process.destroy(); if (!process.waitFor(10, TimeUnit.MINUTES)) { process.destroyForcibly(); process.waitFor(); } }
        throw error;
      } finally { running.put("completedUtc", Instant.now().toString()); checkpoint(terminal, running); }
      ObjectNode result = object().put("implementationSha256", implementation); result.set("argv", JSON.valueToTree(argv)); result.set("inputs", inputs);
      ArrayNode pins = result.putArray("outputs"); for (Path output : outputs) pins.add(outputPin(output));
      publish(accepted, result); return result;
    }
  }

  static ObjectNode outputPin(Path path) throws Exception {
    try (var guard = new SourceAcquisitionSupport.SourceGuard(path)) {
      ObjectNode stamp = (ObjectNode) JSON.valueToTree(SourceAcquisitionSupport.identity(path));
      ObjectNode identity = stamp.deepCopy(); identity.remove("size"); identity.put("bytes", Files.size(path));
      ObjectNode result = object().put("path", path.toRealPath().toString()).put("bytes", Files.size(path)).put("sha256", sha(path));
      result.set("identity", identity); result.set("source_stamp", stamp); guard.recheck(); return result;
    }
  }

  static boolean hasObjects(Path source) throws Exception {
    try (var blocks = OsmInputFile.readFrom(source)) {
      blocks.forEachBlock(block -> {
        for (OsmElement element : block) if (!(element instanceof OsmElement.Other)) throw new FoundObject();
      });
      return false;
    } catch (FoundObject found) { return true; }
  }
  private static final class FoundObject extends RuntimeException {}
}
