package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;

/** Persistent Java producer supervision with durable recovery receipts. */
public final class ProducerRun {
  private static final ObjectMapper JSON = new ObjectMapper();
  private ProducerRun() {}

  public static void main(String[] arguments) throws Exception {
    if (arguments.length != 2 || !arguments[0].equals("--request")) throw new IllegalArgumentException("Usage: run --request PLAN.json");
    run(Path.of(arguments[1]));
  }

  public static void run(Path request) throws Exception {
    request = request.toRealPath();
    if (Files.size(request) > 4 * 1024 * 1024) throw new IOException("Producer plan exceeds byte limit");
    byte[] document = Files.readAllBytes(request);
    var plan = JSON.readTree(document);
    if (!plan.path("schema").asText().equals("bst.java-producer-run/v1") || !plan.path("steps").isArray()) throw new IOException("Versioned producer plan required");
    long physical=((com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean()).getTotalMemorySize();
    long memoryMiB=plan.path("memoryMiB").asLong(Math.min(49152,physical/1024/1024*3/4));
    if(memoryMiB<1024||memoryMiB>physical/1024/1024)throw new IOException("Producer memory ceiling exceeds available system capacity");
    validateSteps(plan.path("steps"), memoryMiB);
    var kernel=org.releasablebasemaptiles.rbt.geometry.JavaWorkerRuntime.limitCurrentProcess(Math.multiplyExact(memoryMiB,1024*1024));
    Path context = Path.of(plan.path("context").asText()).toRealPath();
    Path work = ownedDirectory(Path.of(plan.path("work").asText()));
    String binding = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(document));
    try (var channel = FileChannel.open(work.resolve("run.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
         var lock = channel.tryLock()) {
      if (lock == null) throw new IOException("Producer run is already owned");
      Path bound = work.resolve("plan.json");
      if (Files.exists(bound)) {
        if (!Arrays.equals(document, Files.readAllBytes(bound))) throw new IOException("Run plan changed; use a new work directory");
      } else Files.write(bound, document, StandardOpenOption.CREATE_NEW);
      var software=new LinkedHashMap<String,Object>();
      software.put("classes",SourceAcquisitionSupport.codeIdentity(ProducerRun.class,RbtCli.class,DistributionRuntime.class));
      software.put("profile",System.getProperty("rbt.profile.sha256","development-classpath"));
      for(String property:List.of("rbt.geodesic_config","rbt.preparation_geos_config","rbt.wagyu_config"))if(System.getProperty(property)!=null)software.put(property,org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.sha(Path.of(System.getProperty(property))));
      Path softwareFile=work.resolve("software.json");
      if(Files.exists(softwareFile)) {
        if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(software),JSON.readTree(softwareFile.toFile())))throw new IOException("Producer runtime changed; use fresh work directory");
      }else publish(softwareFile,software);
      var completed = new ArrayList<String>();
      var state = new LinkedHashMap<String,Object>();
      state.put("schema", "bst.java-producer-result/v1"); state.put("planSha256", binding); state.put("pid", ProcessHandle.current().pid());
      state.put("startedUtc", Instant.now().toString()); state.put("status", "running"); state.put("completed", completed);
      state.put("kernel",kernel);state.put("memoryMiB",memoryMiB);
      publish(work.resolve("result.json"), state);
      try {
        for (var step : plan.path("steps")) {
          String id = step.path("id").asText();
          String command = step.path("command").asText();
          var inputs = identities(step.path("inputs"));
          Path directory = ownedDirectory(work.resolve("steps").resolve(id));
          Path accepted = directory.resolve("accepted.json");
          if (Files.exists(accepted)) {
            var previous = JSON.readTree(accepted.toFile());
            if (!binding.equals(previous.path("planSha256").asText()) || !org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(inputs),previous.path("inputs")) ||
                !org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(identities(step.path("outputs"))),previous.path("outputs"))) throw new IOException("Completed step inputs/outputs changed: " + id);
            System.out.println("REUSE " + id); completed.add(id); continue;
          }
          Path attempt = Files.createDirectory(directory.resolve("attempt-" + UUID.randomUUID()));
          var invocation = new ArrayList<String>();
          invocation.add(Path.of(System.getProperty("java.home"), "bin", "java.exe").toString());
          invocation.add("--enable-native-access=ALL-UNNAMED");
          int heap = step.path("heapMiB").asInt(8192), threads = step.path("threads").asInt(8);
          invocation.add("-Xmx" + heap + "m"); invocation.add("-XX:ActiveProcessorCount=" + threads);
          for (var option : step.path("jvmArguments")) {
            invocation.add(option.asText());
          }
          for (String name : List.of("rbt.geodesic_config", "rbt.preparation_geos_config", "rbt.wagyu_config", "rbt.geos_library", "rbt.geos_version", "rbt.spatial_extension", "duckdb.native.libpath","java.library.path","rbt.profile.sha256","rbt.profile.path","org.sqlite.lib.path","org.sqlite.lib.name","java.io.tmpdir")) {
            if (System.getProperty(name) != null) invocation.add("-D" + name + "=" + System.getProperty(name));
          }
          invocation.add("-cp"); invocation.add(absoluteClasspath()); invocation.add(RbtCli.class.getName()); invocation.add(command);
          for (var argument : step.path("arguments")) {
            invocation.add(argument.asText());
          }
          System.out.println("START " + id + " " + Instant.now());
          var builder = new ProcessBuilder(invocation).directory(context.toFile());
          if (plan.has("nativeDirectories")) {
            var paths = new ArrayList<String>();
            for (var path : plan.path("nativeDirectories")) paths.add(Path.of(path.asText()).toRealPath().toString());
            builder.environment().put("PATH", String.join(File.pathSeparator, paths) + File.pathSeparator + builder.environment().getOrDefault("PATH", ""));
          }
          Process process = builder.start();
          var logFailure=new java.util.concurrent.atomic.AtomicReference<IOException>();
          Thread stdout = copy(process.getInputStream(), attempt.resolve("stdout.log"), System.out,logFailure);
          Thread stderr = copy(process.getErrorStream(), attempt.resolve("stderr.log"), System.err,logFailure);
          int exit;
          try { exit = process.waitFor(); stdout.join(); stderr.join(); }
          catch (InterruptedException interrupted) {
            process.destroyForcibly(); process.waitFor(); Thread.currentThread().interrupt(); throw interrupted;
          }
          var terminal = new LinkedHashMap<String,Object>();
          terminal.put("pid", process.pid()); terminal.put("exitCode", exit); terminal.put("finishedUtc", Instant.now().toString());
          terminal.put("command", invocation); terminal.put("inputs", inputs); terminal.put("planSha256", binding);
          publish(attempt.resolve("terminal.json"), terminal);
          if(logFailure.get()!=null)throw new IOException("Producer log capture failed",logFailure.get());
          if (exit != 0) throw new IOException("Producer step failed: " + id + "; inspect " + attempt);
          if (!inputs.equals(identities(step.path("inputs")))) throw new IOException("Producer step source changed: " + id);
          terminal.put("outputs", identities(step.path("outputs"))); terminal.put("status", "complete");
          publish(accepted, terminal); completed.add(id); publish(work.resolve("result.json"), state);
          System.out.println("COMPLETE " + id + " " + Instant.now());
        }
        state.put("status", "complete");
      } catch (Exception error) { state.put("status", "failed"); state.put("error", error.toString()); throw error; }
      finally { state.put("finishedUtc", Instant.now().toString()); publish(work.resolve("result.json"), state); }
    }
  }

  static void validateSteps(JsonNode steps, long memoryMiB) throws ReflectiveOperationException, IOException {
    var seen = new HashSet<String>();
    for (var step : steps) {
      String id = step.path("id").asText();
      if (!id.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}") || !seen.add(id)) throw new IOException("Unique portable producer step IDs required");
      RbtCli.requireLeafCommand(step.path("command").asText());
      for (String key : List.of("arguments", "inputs", "outputs")) {
        if (!step.path(key).isArray()) throw new IOException("Producer stage requires an explicit " + key + " array: " + id);
        for (var value : step.path(key)) if (!value.isTextual()) throw new IOException("Producer " + key + " must contain strings: " + id);
      }
      int heap = step.path("heapMiB").asInt(8192), threads = step.path("threads").asInt(8);
      if (heap < 256 || heap >= memoryMiB || threads < 1) throw new IOException("Stage heap must fit aggregate memory ceiling and concurrency must be positive");
      for (var option : step.path("jvmArguments")) {
        String value = option.asText();
        if (!(value.startsWith("-D") || value.startsWith("-XX:") || value.startsWith("-Xlog:") ||
              value.startsWith("--enable-native-access=") || value.startsWith("--sun-misc-unsafe-memory-access=")) ||
            value.startsWith("-XX:ActiveProcessorCount=")) throw new IOException("Unsupported stage JVM option");
      }
    }
  }

  private static Path ownedDirectory(Path path) throws IOException {
    if (!path.isAbsolute() || path.normalize().equals(path.getRoot())) throw new IOException("Absolute owned workspace required");
    path = path.normalize();
    for (Path item = path; item != null; item = item.getParent()) {
      if (Files.exists(item, LinkOption.NOFOLLOW_LINKS) && !item.toRealPath().equals(item)) throw new IOException("Workspace traverses a link or alias: " + item);
    }
    Files.createDirectories(path); return path;
  }

  private static List<Map<String,Object>> identities(JsonNode paths) throws IOException {
    if (!paths.isArray()) throw new IOException("Explicit producer input/output arrays required");
    var result = new ArrayList<Map<String,Object>>();
    for (var value : paths) {
      Path path = Path.of(value.asText()).toRealPath();
      var identity = Files.readAttributes(path, BasicFileAttributes.class);
      if (!identity.isRegularFile()) throw new IOException("Regular receipt/input file required: " + path);
      result.add(Map.of("path", path.toString(), "bytes", identity.size(), "modified", identity.lastModifiedTime().toString(), "fileKey", String.valueOf(identity.fileKey())));
    }
    return result;
  }

  private static String absoluteClasspath() {
    return String.join(File.pathSeparator, Arrays.stream(System.getProperty("java.class.path").split(java.util.regex.Pattern.quote(File.pathSeparator)))
      .map(path -> Path.of(path).toAbsolutePath().normalize().toString()).toList());
  }

  private static Thread copy(InputStream source, Path log, PrintStream terminal,java.util.concurrent.atomic.AtomicReference<IOException> failure) {
    return Thread.ofPlatform().start(() -> {
      try (source; var file = Files.newOutputStream(log, StandardOpenOption.CREATE_NEW)) {
        byte[] buffer = new byte[8192]; int count;
        while ((count = source.read(buffer)) != -1) { file.write(buffer, 0, count); file.flush(); terminal.write(buffer, 0, count); terminal.flush(); }
      } catch (IOException error) { failure.compareAndSet(null,error);terminal.println("Producer log error: " + error); }
    });
  }

  private static void publish(Path file, Object state) throws IOException {
    Path partial = file.resolveSibling(file.getFileName() + ".partial-" + UUID.randomUUID());
    Files.writeString(partial, JSON.writeValueAsString(state) + "\n", StandardOpenOption.CREATE_NEW);
    Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
  }
}
