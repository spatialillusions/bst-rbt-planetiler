package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Isolated GEOS/Wagyu server using the existing bounded binary/file protocols. */
public final class JavaGeometryWorker {
  static final int MAX_BYTES = 64 * 1024 * 1024;
  private static final int COMPONENT_BYTES = 256 * 1024 * 1024;
  // The isolated 4 GiB worker exhausted commit at 8.8M vertices on an actual planet component.
  private static final int WATER_PARTITION_VERTICES = 8_000_000;
  private static final ObjectMapper JSON = new ObjectMapper();
  private JavaGeometryWorker() {}

  public static void main(String[] args) throws Exception {
    var options = new HashMap<String,String>();
    for (int i = 0; i < args.length; i += 2) {
      if (i + 1 == args.length || !args[i].startsWith("--") || options.put(args[i].substring(2), args[i + 1]) != null) throw new IllegalArgumentException("Expected unique --key value options");
    }
    if (options.containsKey("repair")) GdalRepairWorker.run(options);
    else if (options.containsKey("directory")) water(options);
    else framed(options);
  }

  private static Path receipt(Path path) throws IOException {
    Path generated = Path.of("test-output").toRealPath();
    Path parent = path.toAbsolutePath().normalize().getParent().toRealPath();
    if (!parent.startsWith(generated) || parent.equals(generated) || Files.exists(path, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Fresh owned worker receipt required");
    return parent.resolve(path.getFileName());
  }

  static void publish(Path file, Object state) throws IOException, InterruptedException {
    Path partial = file.resolveSibling(file.getFileName() + ".partial-" + UUID.randomUUID());
    Files.writeString(partial, JSON.writeValueAsString(state) + "\n", StandardOpenOption.CREATE_NEW);
    for (int attempt = 0; ; attempt++) {
      try { Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); return; }
      catch (AccessDeniedException error) {
        if (attempt == 7) throw error;
        Thread.sleep(Math.min(10L << attempt, 200));
      }
    }
  }

  private static Map<String,Object> state(int version, int maximum, String operation, long limit) throws IOException {
    var state = new LinkedHashMap<String,Object>();
    state.put("status", "running"); state.put("formatVersion", version); state.put("pid", ProcessHandle.current().pid());
    state.put("calls", 0L); state.put("operation", operation); state.put("maximumVertices", maximum);
    state.put("maximumBytesPerRequest", MAX_BYTES);
    JavaWorkerRuntime.describeMemoryCeiling(state, limit);
    state.put("workerBackend", "java-ffm/v1"); state.put("workerCodeSha256", JavaWorkerRuntime.codeSha());
    return state;
  }

  private static void frame(DataOutputStream output, byte[] raw) throws IOException {
    output.writeInt(raw.length); output.write(raw);
  }

  private static byte[] exact(DataInputStream input, int length) throws IOException {
    if (length < 1 || length > MAX_BYTES) throw new IOException("Geometry frame byte budget exceeded");
    byte[] result = input.readNBytes(length);
    if (result.length != length) throw new EOFException("Truncated native geometry frame");
    return result;
  }

  private static String digest(byte[] bytes) throws NoSuchAlgorithmException {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  @FunctionalInterface
  interface MemoryMonitor {
    Map<String, Long> snapshot() throws Exception;
  }

  static MemoryMonitor memoryMonitor(long limit, boolean aggregate) throws Exception {
    return JavaWorkerRuntime.isLinux() ? new LinuxWorkerMemory(limit)::snapshot :
      new WorkerMemoryLimit(limit, aggregate)::snapshot;
  }

  private static void recordFramedMemory(Map<String, Object> state, MemoryMonitor memory) throws Exception {
    var snapshot = memory.snapshot();
    state.put("kernel", snapshot);
    if (JavaWorkerRuntime.isLinux()) {
      state.put("peakCgroupMemoryBytes", snapshot.get("cgroupPeakMemoryBytes"));
    } else state.put("peakCommittedMemoryBytes", snapshot.get("peakProcessMemoryUsedBytes"));
  }

  private static void framed(Map<String,String> options) throws Exception {
    int maximum = Integer.parseInt(options.get("maximum-vertices"));
    String operation = options.get("operation");
    if (maximum < 1 || maximum > 100_000_000 || !Set.of("mixed", "union", "make-valid").contains(operation)) throw new IllegalArgumentException("Invalid geometry worker limits/operation");
    Path receipt = receipt(Path.of(options.get("receipt")));
    long memoryCeiling = JavaWorkerRuntime.framedWorkerMemoryCeiling();
    var memory = memoryMonitor(memoryCeiling, false);
    var state = state(operation.equals("mixed") ? 2 : 1, maximum, operation, memoryCeiling);
    try {
      var geos = new GeosKernel();
      WagyuKernel wagyu = options.getOrDefault("wagyu", "false").equals("true") ? new WagyuKernel() : null;
      state.putAll(geos.identity);
      if (wagyu != null) { state.putAll(wagyu.identity); state.put("operations", List.of("union", "make-valid", "wagyu-clean")); }
      recordFramedMemory(state, memory); publish(receipt, state);
      var input = new DataInputStream(new BufferedInputStream(System.in));
      var output = new DataOutputStream(new BufferedOutputStream(System.out));
      frame(output, JSON.writeValueAsBytes(state)); output.flush();
      long calls = 0;
      while (true) {
        int code = input.readInt();
        if (code == 0) break;
        String requested = operation;
        int count = code;
        if (operation.equals("mixed")) {
          requested = switch (code) { case 1 -> "union"; case 2 -> "make-valid"; case 3 -> "wagyu-clean"; default -> throw new IOException("Unknown native operation"); };
          count = input.readInt();
        }
        long start = System.nanoTime();
        var response = request(geos, wagyu, input, count, maximum, requested, false);
        response.receipt.put("call", ++calls);
        response.receipt.put("seconds", (System.nanoTime() - start) / 1e9);
        state.put("calls", calls); state.put("lastCall", response.receipt); recordFramedMemory(state, memory);
        publish(receipt, state);
        frame(output, response.raw); frame(output, JSON.writeValueAsBytes(response.receipt)); output.flush();
      }
      state.put("status", "complete"); recordFramedMemory(state, memory); publish(receipt, state);
    } catch (Exception error) {
      state.put("status", "failed"); state.put("error", error.toString()); publish(receipt, state); throw error;
    }
  }

  private record Response(byte[] raw, Map<String,Object> receipt) {}

  private static Response request(GeosKernel geos, WagyuKernel wagyu, DataInputStream input, int count,
      int maximum, String operation, boolean water) throws Exception {
    if (count < 1 || count > maximum || !operation.equals("union") && count != 1) throw new IOException("Native geometry count exceeds operation budget");
    var digest = MessageDigest.getInstance("SHA-256");
    long bytes = 0, vertices = 0, reducedVertices = 0;
    String fixedWaterFailure = null;
    int waterPartitions = 0;
    MemorySegment ctx = geos.context(), group = MemorySegment.NULL, result = MemorySegment.NULL;
    var members = new ArrayList<MemorySegment>();
    try {
      byte[] wagyuRaw = null;
      for (int i = 0; i < count; i++) {
        int size = input.readInt();
        bytes += size;
        if (bytes > (water ? COMPONENT_BYTES : MAX_BYTES)) throw new IOException("Native component byte budget exceeded");
        byte[] raw = exact(input, size);
        digest.update(ByteBuffer.allocate(4).putInt(size).array()); digest.update(raw);
        if (operation.equals("wagyu-clean")) {
          if (wagyu == null) throw new IOException("Wagyu capability was not requested");
          vertices = WagyuKernel.vertices(raw, maximum); wagyuRaw = raw; continue;
        }
        MemorySegment geometry = geos.read(ctx, raw);
        members.add(geometry);
        int points = geos.points(ctx, geometry), kind = geos.kind(ctx, geometry);
        if (points < 0 || operation.equals("union") && (kind != 3 && kind != 6 ||
            !water && !geos.flag("GEOSisValid_r", ctx, geometry))) throw new IOException("Native union requires individually valid polygonal input");
        if (water && (points < 1 || points > 2_000_000)) throw new IOException("Water member vertex budget exceeded");
        vertices += points;
        if (vertices > maximum) throw new IOException("Native component vertex budget exceeded");
        if (water && reducedVertices <= maximum) {
          MemorySegment reduced = geos.precision(ctx, geometry, GeosKernel.WATER_GRID);
          members.set(members.size() - 1, reduced);
          geos.destroy(ctx, geometry);
          int reducedPoints = geos.points(ctx, reduced);
          if (reducedPoints < 0) throw new IOException("Cannot count reduced water vertices");
          reducedVertices += reducedPoints;
        }
      }
      if (water && reducedVertices > maximum)
        return waterBudgetResponse(count, vertices, "precision", reducedVertices);
      byte[] raw;
      int outputVertices;
      String sizeLimit=null;
      long observedOutputSize=0;
      if (operation.equals("wagyu-clean")) {
        try {
          var cleaned = wagyu.apply(wagyuRaw, Math.min(maximum, 2_000_000));
          raw = cleaned.wkb(); outputVertices = cleaned.vertices();
        } catch (WagyuKernel.OutputVerticesExceeded excess) {
          outputVertices = Math.toIntExact(excess.minimumVertices);
          sizeLimit = "output-vertices"; observedOutputSize = outputVertices; raw = new byte[0];
        }
      } else {
        group = operation.equals("make-valid") ? members.getFirst() : geos.collection(ctx, members);
        members.clear();
        GeosKernel.OperationFailure primaryUnionFailure = null;
        if (!water || reducedVertices < WATER_PARTITION_VERTICES) {
          try { result = geos.apply(ctx, group, water ? "water" : operation); }
          catch (GeosKernel.OperationFailure error) {
            if (!water || !error.recoverableFixedWaterUnion()) throw error;
            primaryUnionFailure = error;
            fixedWaterFailure = error.getMessage();
          }
        }
        if (result.address() == 0) {
          System.err.println("Water fixed-grid union using bounded spatial partitions (" + reducedVertices + " vertices)"
            + (fixedWaterFailure == null ? "" : ": " + fixedWaterFailure));
          try {
            var reducedGroup = group;
            group = MemorySegment.NULL;
            var recovery = new PartitionedWaterUnion(geos, ctx).run(reducedGroup);
            result = recovery.geometry();
            waterPartitions = recovery.leaves();
          }
          catch (Exception recoveryFailure) {
            if (primaryUnionFailure != null) recoveryFailure.addSuppressed(primaryUnionFailure);
            throw recoveryFailure;
          }
        }
        outputVertices = geos.points(ctx, result);
        // The partition dissolve already verified validity together with its coverage area.
        if (outputVertices < 0 || waterPartitions == 0 && !geos.flag("GEOSisValid_r", ctx, result) ||
            operation.equals("union") && !geos.flag("GEOSisEmpty_r", ctx, result) && geos.kind(ctx, result) != 3 && geos.kind(ctx, result) != 6) throw new IOException("Native output validity/type/vertex budget failed");
        if (outputVertices > maximum) {
          if (water) return waterBudgetResponse(count, vertices, "output", outputVertices);
          sizeLimit="output-vertices"; observedOutputSize=outputVertices; raw=new byte[0];
        } else {
          try { raw=geos.write(ctx,result,water?COMPONENT_BYTES:MAX_BYTES); }
          catch (GeosKernel.OutputBytesExceeded error) {
            if (water) throw error;
            sizeLimit="output-bytes"; observedOutputSize=error.bytes; raw=new byte[0];
          }
        }
      }
      var receipt = new LinkedHashMap<String,Object>();
      receipt.put("operation", operation); receipt.put("inputGeometries", count); receipt.put("inputVertices", vertices);
      receipt.put("inputBytes", bytes); receipt.put("inputSha256", HexFormat.of().formatHex(digest.digest()));
      receipt.put("outputVertices", outputVertices); receipt.put("outputBytes", raw.length); receipt.put("outputSha256", digest(raw));
      if (sizeLimit!=null) {
        receipt.put("sizeLimit",sizeLimit); receipt.put("observedOutputSize",observedOutputSize);
      }
      if (water) {
        receipt.put("reducedVertices", reducedVertices);
        receipt.put("waterUnionKernel", waterPartitions == 0 ? "geos-fixed-grid" : "geos-spatial-partitions");
        if (waterPartitions != 0) receipt.put("waterPartitions", waterPartitions);
        if (fixedWaterFailure != null) receipt.put("fixedUnionFailure", fixedWaterFailure);
      }
      return new Response(raw, receipt);
    } finally {
      geos.destroy(ctx, result); geos.destroy(ctx, group);
      for (var member : members) geos.destroy(ctx, member);
      geos.finish(ctx);
    }
  }

  private static Response waterBudgetResponse(int count, long vertices, String stage, long observedVertices) {
    var receipt = new LinkedHashMap<String,Object>();
    receipt.put("inputGeometries", count); receipt.put("inputVertices", vertices);
    receipt.put("budgetStage", stage); receipt.put("observedVertices", observedVertices);
    return new Response(null, receipt);
  }

  private static String control(BufferedReader input) throws IOException {
    var line = new StringBuilder(); int next;
    while ((next = input.read()) != -1 && next != '\n') {
      if (line.length() == 65536) throw new IOException("Oversized water control message");
      line.append((char) next);
    }
    if (next == -1) throw new EOFException("Truncated water control message");
    return line.toString();
  }

  private static void water(Map<String,String> options) throws Exception {
    Path root = Path.of(options.get("directory")).toRealPath();
    Path receipt = receipt(root.resolve("worker.json"));
    int maximum = Integer.parseInt(options.get("maximum-vertices"));
    String profile = options.get("profile-sha256");
    if (maximum < 1 || maximum > 10_000_000 || profile == null || !profile.matches("[0-9a-f]{64}")) throw new IOException("Invalid water worker binding");
    long memoryLimit = NativeWaterUnion.memoryBudget(Long.parseLong(options.getOrDefault("memory-bytes",
      Long.toString(NativeWaterUnion.DEFAULT_MEMORY_BYTES))), true);
    var memory = memoryMonitor(memoryLimit, true);
    var state = state(1, maximum, "water", memoryLimit);
    state.put("maximumComponentVertices", maximum); state.put("maximumMemberVertices", 2_000_000);
    state.put("maximumGeometryBytes", MAX_BYTES); state.put("maximumComponentBytes", COMPONENT_BYTES);
    state.put("profileArtifactSha256", profile); state.put("helperPins", Map.of()); state.put("transport", "owned-file-v1");
    try {
      var geos = new GeosKernel(); state.putAll(geos.identity); state.put("kernel", memory.snapshot()); publish(receipt, state);
      var input = new BufferedReader(new InputStreamReader(System.in, java.nio.charset.StandardCharsets.UTF_8));
      System.out.println(JSON.writeValueAsString(state));
      long calls = 0;
      while (true) {
        var message = JSON.readTree(control(input));
        if (message.path("operation").asText().equals("close")) break;
        String name = message.path("input").asText();
        if (!message.path("operation").asText().equals("union") || !name.matches("component-[0-9]{9}\\.bin")) throw new IOException("Invalid owned water operation");
        Path source = root.resolve(name);
        if (Files.isSymbolicLink(source) || !source.toRealPath().equals(source) || Files.size(source) > COMPONENT_BYTES || Files.size(source) < 8 || message.path("inputBytes").asLong() != Files.size(source)) throw new IOException("Water file identity/size differs");
        var before = Files.readAttributes(source, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        long start = System.nanoTime();
        Response response;
        var digest = MessageDigest.getInstance("SHA-256");
        try (var stream = new DataInputStream(new DigestInputStream(Files.newInputStream(source), digest))) {
          if (stream.readInt() != 0x52425731) throw new IOException("Invalid water transfer header");
          int count = stream.readInt();
          if (count > 2_500_000) throw new IOException("Water member count exceeds budget");
          response = request(geos, null, stream, count, maximum, "union", true);
          if (stream.read() != -1) throw new IOException("Trailing water transfer bytes");
        }
        var after = Files.readAttributes(source, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        String hash = HexFormat.of().formatHex(digest.digest());
        if (!Objects.equals(before.fileKey(), after.fileKey()) || before.size() != after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime()) ||
            !hash.equals(message.path("inputSha256").asText()) || ((Number) response.receipt.get("inputVertices")).longValue() != message.path("inputVertices").asLong() ||
            ((Number) response.receipt.get("inputGeometries")).intValue() != message.path("inputGeometries").asInt()) throw new IOException("Water input changed or accounting differs");
        Path target = root.resolve(name.replace(".bin", ".wkb"));
        Path partial = target.resolveSibling(target.getFileName() + ".partial");
        if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Fresh water output required");
        if (response.raw == null) {
          response.receipt.put("status", "vertex-budget-exceeded");
        } else {
          Files.write(partial, response.raw, StandardOpenOption.CREATE_NEW); Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
          response.receipt.put("status", "complete"); response.receipt.put("valid", true);
          response.receipt.put("output", target.getFileName().toString());
        }
        response.receipt.put("input", name);
        response.receipt.put("inputBytes", before.size()); response.receipt.put("inputSha256", hash);
        response.receipt.put("seconds", (System.nanoTime() - start) / 1e9); response.receipt.put("kernel", memory.snapshot());
        state.put("calls", ++calls); state.put("kernel", memory.snapshot());
        Files.writeString(root.resolve("calls.jsonl"), JSON.writeValueAsString(response.receipt) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        publish(receipt, state); System.out.println(JSON.writeValueAsString(response.receipt));
      }
      state.put("status", "complete"); publish(receipt, state);
    } catch (Exception error) {
      state.put("status", "failed"); state.put("error", error.toString());
      try { state.put("kernel", memory.snapshot()); }
      catch (Exception diagnostic) { error.addSuppressed(diagnostic); }
      publish(receipt, state); throw error;
    }
  }
}
