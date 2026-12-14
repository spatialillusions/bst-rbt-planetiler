package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.require;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles;
import org.releasablebasemaptiles.rbt.geometry.JavaWorkerRuntime;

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
    long physical=physicalMemoryMiB();
    long memoryMiB=plan.path("memoryMiB").asLong(Math.min(49152,physical*3/4));
    if(memoryMiB<1024||memoryMiB>physical)throw new IOException("Producer memory ceiling exceeds available system capacity");
    validateSteps(plan.path("steps"), memoryMiB);
    Path context = Path.of(plan.path("context").asText()).toRealPath();
    var reserve=plan.path("minimumFreeBytes");
    if(!reserve.isMissingNode()&&(!reserve.isIntegralNumber()||!reserve.canConvertToLong()||reserve.longValue()<0))
      throw new IOException("Producer minimumFreeBytes must be a nonnegative integer");
    long minimumFree=reserve.asLong(0);
    Long sharedWorkerMemoryMiB = JavaWorkerRuntime.linuxWorkerGroupMemoryMiB();
    Path requestedWork=Path.of(plan.path("work").asText());
    if(usableSpace(requestedWork)<minimumFree)throw new IOException("Producer volume is below minimumFreeBytes");
    var kernel = limitMemory(Math.multiplyExact(memoryMiB, 1024 * 1024));
    Path work = ownedDirectory(requestedWork);
    String binding = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(document));
    String publicRenderBinding = plan.path("render").path("schema").asText().equals("bst.rbt.render/v1")
      ? org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(JSON.writeValueAsBytes(plan)) : null;
    try (var channel = FileChannel.open(work.resolve("run.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
         var lock = channel.tryLock()) {
      if (lock == null) throw new IOException("Producer run is already owned");
      Path bound = work.resolve("plan.json");
      if (Files.exists(bound)) {
        if (!Arrays.equals(document, Files.readAllBytes(bound))) throw new IOException("Run plan changed; use a new work directory");
      } else Files.write(bound, document, StandardOpenOption.CREATE_NEW);
      var software=new LinkedHashMap<String,Object>();
      software.put("classes",SourceAcquisitionSupport.codeIdentity(ProducerRun.class,RbtCli.class,DistributionRuntime.class,
        SourcePolygonPolicy.class,ManagedRenderCheckpoint.class,RenderCheckpoint.class));
      software.put("profile",System.getProperty("rbt.profile.sha256","development-classpath"));
      if (sharedWorkerMemoryMiB != null) software.put(JavaWorkerRuntime.LINUX_WORKER_GROUP_MEMORY_MIB_PROPERTY, sharedWorkerMemoryMiB);
      for(String property:List.of("rbt.geodesic_config","rbt.preparation_geos_config","rbt.geometry_geos_config","rbt.wagyu_config","rbt.spatial_extension"))if(System.getProperty(property)!=null)software.put(property,org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.sha(Path.of(System.getProperty(property))));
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
          boolean managedSourceEvidence = publicRenderBinding!=null && plan.path("render").path("format").asText().equals("pmtiles")
            && id.equals("render-pmtiles") && command.equals("build");
          boolean managedCheckpoint=ManagedRenderCheckpoint.enabled(plan,step,managedSourceEvidence);
          if (Files.exists(accepted)) {
            var previous = JSON.readTree(accepted.toFile());
            if (!binding.equals(previous.path("planSha256").asText()) || !org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(inputs),previous.path("inputs")) ||
                !org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(identities(step.path("outputs"))),previous.path("outputs"))) throw new IOException("Completed step inputs/outputs changed: " + id);
            if (managedSourceEvidence) verifyManagedSourceEvidence(previous,step.path("outputs"));
            ManagedScratchVolumes.verifyEvidence(previous);
            System.out.println("REUSE " + id); completed.add(id); continue;
          }
          Path attempt=directory.resolve("attempt-"+UUID.randomUUID());
          var checkpoint=managedCheckpoint?ManagedRenderCheckpoint.select(directory,attempt,binding,publicRenderBinding):null;
          Files.createDirectory(attempt);
          if (managedSourceEvidence) Files.createDirectory(attempt.resolve(SourcePolygonPolicy.EVIDENCE_DIRECTORY));
          // Keep the path short for SQLite's Windows file names, including its journal suffix.
          Path scratch = step.path("ownedScratch").asBoolean() ? Files.createTempDirectory(work,"s-") : null;
          try (var scratchVolumes=ManagedScratchVolumes.open(plan,attempt)) {
          var invocation = new ArrayList<String>();
          String javaLauncher = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
          invocation.add(Path.of(System.getProperty("java.home"), "bin", javaLauncher).toString());
          invocation.add("--enable-native-access=ALL-UNNAMED");
          int heap = step.path("heapMiB").asInt(8192), threads = step.path("threads").asInt(8);
          invocation.add("-Xmx" + heap + "m"); invocation.add("-XX:ActiveProcessorCount=" + threads);
          for (var option : step.path("jvmArguments")) {
            invocation.add(option.asText());
          }
          for (String name : List.of("rbt.geodesic_config", "rbt.preparation_geos_config", "rbt.geometry_geos_config", "rbt.wagyu_config", "rbt.geos_library", "rbt.geos_version", SpatialExtensionBinding.LOCATION, SpatialExtensionBinding.EXTERNAL_DIGEST, "duckdb.native.libpath","java.library.path","rbt.profile.sha256","rbt.profile.path","org.sqlite.lib.path","org.sqlite.lib.name","java.io.tmpdir","rbt.distribution.bound")) {
            if (System.getProperty(name) != null) invocation.add("-D" + name + "=" + System.getProperty(name));
          }
          if (sharedWorkerMemoryMiB != null) {
            invocation.add("-D" + JavaWorkerRuntime.LINUX_WORKER_GROUP_MEMORY_MIB_PROPERTY + "=" + sharedWorkerMemoryMiB);
          }
          if (managedSourceEvidence) invocation.add("-D"+SourcePolygonPolicy.MANAGED_ATTEMPT_PROPERTY+"="+attempt);
          Path joinTrace=joinProgressTrace(plan,step,context,publicRenderBinding!=null);
          if (joinTrace!=null) {
            invocation.add("-Drbt.join_progress=true");
            invocation.add("-Drbt.performance_trace="+joinTrace);
            publish(attempt.resolve("join-progress.json"),Map.of("path",joinTrace.toString(),"schema","bst.rbt.join-progress/v1"));
          }
          invocation.add("-cp"); invocation.add(absoluteClasspath()); invocation.add(RbtCli.class.getName()); invocation.add(command);
          if (checkpoint!=null && !checkpoint.sealSha().isEmpty())
            invocation.add("--rbt-render-checkpoint-seal-sha256="+checkpoint.sealSha());
          for (var argument : step.path("arguments")) {
            String value=argument.asText();
            if (value.equals("--rbt-public-render-plan-sha256={planSha256}")) {
              if (publicRenderBinding==null || !id.equals("render-pmtiles") || !command.equals("build"))
                throw new IOException("Public render plan digest placeholder requires its PMTiles build step");
              invocation.add("--rbt-public-render-plan-sha256="+publicRenderBinding);
            } else if (checkpoint!=null && (value.equals(ManagedRenderCheckpoint.PATH_ARG)||value.equals(ManagedRenderCheckpoint.MODE_ARG))) {
              invocation.add(checkpoint.argument(value));
            } else invocation.add(scratch!=null&&value.equals("--tmpdir={attemptScratch}/sdk") ?
              "--tmpdir="+scratch.resolve("sdk") : value);
          }
          String defaultJoinScratch=defaultManagedJoinScratch(plan,step,publicRenderBinding!=null,scratch);
          if(defaultJoinScratch!=null)invocation.add(defaultJoinScratch);
          if(scratchVolumes!=null) invocation.addAll(scratchVolumes.arguments());
          System.out.println("START " + id + " " + Instant.now());
          var builder = new ProcessBuilder(invocation).directory(context.toFile());
          ManagedScratchVolumes.environment(builder,publicRenderBinding!=null);
          if (plan.has("nativeDirectories")) {
            var paths = new ArrayList<String>();
            for (var path : plan.path("nativeDirectories")) paths.add(Path.of(path.asText()).toRealPath().toString());
            builder.environment().put("PATH", String.join(File.pathSeparator, paths) + File.pathSeparator + builder.environment().getOrDefault("PATH", ""));
          }
          Process process = builder.start();
          if (checkpoint!=null) {
            try { ManagedRenderCheckpoint.started(attempt,binding,process); }
            catch (Exception failure) { process.destroyForcibly();process.waitFor();throw failure; }
          }
          var logFailure=new java.util.concurrent.atomic.AtomicReference<IOException>();
          Thread stdout = copy(process.getInputStream(), attempt.resolve("stdout.log"), System.out,logFailure);
          Thread stderr = copy(process.getErrorStream(), attempt.resolve("stderr.log"), System.err,logFailure);
          int exit;
          IOException capacityFailure=null;
          try {
            while(!process.waitFor(1,java.util.concurrent.TimeUnit.SECONDS)) {
              try {checkCapacity(work,minimumFree,step.path("outputByteCaps"));if(scratchVolumes!=null)scratchVolumes.checkReserves();}
              catch(IOException exhausted) {capacityFailure=exhausted;process.destroyForcibly();break;}
            }
            exit=process.waitFor();
            stdout.join();stderr.join();
          }
          catch (InterruptedException interrupted) {
            process.destroyForcibly(); process.waitFor(); Thread.currentThread().interrupt(); throw interrupted;
          }
          var terminal = new LinkedHashMap<String,Object>();
          terminal.put("pid", process.pid()); terminal.put("exitCode", exit); terminal.put("finishedUtc", Instant.now().toString());
          terminal.put("command", invocation); terminal.put("inputs", inputs); terminal.put("planSha256", binding);
          if (managedSourceEvidence) terminal.put("sourceGeometryAttempt",attempt.toString());
          if (joinTrace!=null) terminal.put("joinProgressTrace",joinTrace.toString());
          Exception checkpointFailure=null;
          if (checkpoint!=null) {
            try {
              var retained=ManagedRenderCheckpoint.terminal(checkpoint,publicRenderBinding);
              if (!retained.isEmpty()) terminal.put("renderCheckpoint",retained);
            } catch (Exception invalidSeal) { checkpointFailure=invalidSeal; }
          }
          publish(attempt.resolve("terminal.json"), terminal);
          if(scratch!=null)retireScratch(work,attempt,scratch);
          if(checkpointFailure!=null)throw checkpointFailure;
          if(capacityFailure!=null)throw capacityFailure;
          checkCapacity(work,minimumFree,step.path("outputByteCaps"));
          if(logFailure.get()!=null)throw new IOException("Producer log capture failed",logFailure.get());
          if (exit != 0) throw new IOException("Producer step failed: " + id + "; inspect " + attempt);
          if (!inputs.equals(identities(step.path("inputs")))) throw new IOException("Producer step source changed: " + id);
          terminal.put("outputs", identities(step.path("outputs"))); terminal.put("status", "complete");
          if (managedSourceEvidence) terminal.put("sourceGeometryEvidence",managedSourceEvidence(attempt,step.path("outputs")));
          if (checkpoint!=null) ManagedRenderCheckpoint.requireReport(JSON.valueToTree(terminal.get("renderCheckpoint")),
            ReceiptFiles.read(Path.of(step.path("outputs").path(1).asText())));
          if(scratchVolumes!=null){scratchVolumes.close();terminal.put("scratchVolumes",scratchVolumes.evidence());}
          publish(accepted, terminal); completed.add(id); publish(work.resolve("result.json"), state);
          System.out.println("COMPLETE " + id + " " + Instant.now());
          } finally {
            if(scratch!=null && Files.exists(scratch,LinkOption.NOFOLLOW_LINKS))retireScratch(work,attempt,scratch);
          }
        }
        state.put("status", "complete");
      } catch (Exception error) { state.put("status", "failed"); state.put("error", error.toString()); throw error; }
      finally {
        if(!System.getProperty("os.name").equals("Linux"))state.put("kernelFinal",JavaWorkerRuntime.currentProcessMemorySnapshot());
        state.put("finishedUtc", Instant.now().toString()); publish(work.resolve("result.json"), state);
      }
    }
  }

  static String defaultManagedJoinScratch(JsonNode plan,JsonNode step,boolean publicRender,Path scratch) {
    if (!publicRender || scratch==null || !step.path("command").asText().equals("build") ||
        !step.path("id").asText().equals("render-"+plan.path("render").path("format").asText()) ||
        plan.path("scratchVolumes").has("join")) return null;
    // Keep the database and SQLite journal outside the SDK-cleared directory.
    // The short j.sqlite name fits in deeper managed workspaces on Windows.
    return "--rbt-join-scratch-dir="+scratch.resolve("joins");
  }

  static Path joinProgressTrace(JsonNode plan,JsonNode step,Path context,boolean publicRender) throws IOException {
    JsonNode stage=step.path("joinProgress");
    JsonNode requested=plan.path("render").path("joinProgress");
    if (stage.isMissingNode() && requested.isMissingNode()) return null;
    require(publicRender && stage.isBoolean() && stage.booleanValue() && stage.equals(requested) &&
      step.path("command").asText().equals("build") && step.path("id").asText().equals("render-"+plan.path("render").path("format").asText()),
      "Join-progress trace requires its bound public render stage");
    Path generated=context.resolve("test-output");
    Files.createDirectories(generated);
    return Files.createTempDirectory(generated.toRealPath(),"join-progress-").resolve("stages.jsonl");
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
      var capped=step.path("outputByteCaps");
      if(!capped.isMissingNode()){
        if(!capped.isObject())throw new IOException("Producer outputByteCaps must be an object");
        var outputs=new HashSet<String>();
        step.path("outputs").forEach(value->outputs.add(value.textValue()));
        for(var item:capped.properties()){
          if(!outputs.contains(item.getKey())||!Path.of(item.getKey()).isAbsolute()||
             !item.getValue().isIntegralNumber()||!item.getValue().canConvertToLong()||item.getValue().longValue()<1)
            throw new IOException("Output byte cap needs a declared absolute output and positive limit: "+id);
        }
      }
      if(step.has("ownedScratch")&&!step.path("ownedScratch").isBoolean())throw new IOException("ownedScratch must be boolean");
      int heap = step.path("heapMiB").asInt(8192), threads = step.path("threads").asInt(8);
      if (heap < 256 || heap >= memoryMiB || threads < 1) throw new IOException("Stage heap must fit aggregate memory ceiling and concurrency must be positive");
      for (var option : step.path("jvmArguments")) {
        String value = option.asText();
        if (!(value.startsWith("-D") || value.startsWith("-XX:") || value.startsWith("-Xlog:") ||
              value.startsWith("--enable-native-access=") || value.startsWith("--sun-misc-unsafe-memory-access=")) ||
            value.startsWith("-XX:ActiveProcessorCount=") ||
            value.split("=",2)[0].equals("-D"+SourcePolygonPolicy.MANAGED_ATTEMPT_PROPERTY))
          throw new IOException("Unsupported or reserved stage JVM option");
      }
    }
  }

  static long physicalMemoryMiB() {
    var bean=(com.sun.management.OperatingSystemMXBean)java.lang.management.ManagementFactory.getOperatingSystemMXBean();
    return bean.getTotalMemorySize()/(1024*1024);
  }

  private static Map<String, Long> limitMemory(long bytes) throws Exception {
    if (!System.getProperty("os.name").equals("Linux")) {
      return org.releasablebasemaptiles.rbt.geometry.JavaWorkerRuntime.limitCurrentProcess(bytes);
    }
    Path root = Path.of("/sys/fs/cgroup");
    for (String line : Files.readAllLines(Path.of("/proc/self/cgroup"))) {
      if (!line.startsWith("0::/")) continue;
      Path group = root.resolve(line.substring("0::/".length())).normalize();
      if (!group.startsWith(root)) break;
      long memory = finiteCgroupLimit(group.resolve("memory.max"));
      long swap = finiteCgroupLimit(group.resolve("memory.swap.max"));
      if (memory > 0 && memory <= bytes && swap == 0) {
        return Map.of("cgroupMemoryMaxBytes", memory, "cgroupMemorySwapMaxBytes", swap);
      }
      break;
    }
    throw new IOException("Linux producer requires a cgroup v2 with memory.max at or below memoryMiB and memory.swap.max=0");
  }

  private static long finiteCgroupLimit(Path file) throws IOException {
    if (!Files.isRegularFile(file)) return -1;
    String limit = Files.readString(file).strip();
    return limit.equals("max") ? -1 : Long.parseLong(limit);
  }

  static long usableSpace(Path path) throws IOException {
    Path ancestor=path.toAbsolutePath().normalize();
    while(!Files.exists(ancestor,LinkOption.NOFOLLOW_LINKS))ancestor=ancestor.getParent();
    return Files.getFileStore(ancestor).getUsableSpace();
  }

  private static void checkCapacity(Path work,long reserve,JsonNode caps) throws IOException {
    if(reserve>0&&usableSpace(work)<reserve)throw new IOException("Producer volume fell below minimumFreeBytes");
    for(var cap:caps.properties()){
      Path path=Path.of(cap.getKey());
      if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)>cap.getValue().longValue())
        throw new IOException("Producer output exceeded its byte cap: "+path);
    }
  }

  private static void retireScratch(Path work,Path attempt,Path scratch) throws IOException {
    if(!scratch.getParent().equals(work.toRealPath())||!scratch.getFileName().toString().startsWith("s-")||
        !scratch.toRealPath().equals(scratch))
      throw new IOException("Producer scratch identity changed");
    List<Path> paths;
    try(var tree=Files.walk(scratch)){paths=tree.sorted(Comparator.reverseOrder()).toList();}
    long bytes=0;
    for(Path path:paths){
      var attributes=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
      if(!path.toRealPath().equals(path)||(!attributes.isRegularFile()&&!attributes.isDirectory()))
        throw new IOException("Unexpected entry in producer scratch: "+path);
      if(attributes.isRegularFile())bytes=Math.addExact(bytes,attributes.size());
    }
    Path journal=attempt.resolve("scratch-cleanup.json");
    publish(journal,Map.of("path",scratch.toString(),"bytes",bytes,"status","retiring"));
    for(Path path:paths)Files.delete(path);
    publish(journal,Map.of("path",scratch.toString(),"bytes",bytes,"status","retired"));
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

  static void verifyAcceptedInputs(Path accepted,JsonNode paths) throws IOException {
    var previous=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(accepted);
    if(!previous.path("status").asText().equals("complete")||
        !org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(identities(paths)),previous.path("inputs")))
      throw new IOException("Accepted producer step inputs changed");
  }

  static void verifyAcceptedOutputs(Path accepted,JsonNode paths,String planSha) throws IOException {
    var previous=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(accepted);
    if(!previous.path("status").asText().equals("complete")||!previous.path("planSha256").asText().equals(planSha)||
        !org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(identities(paths)),previous.path("outputs")))
      throw new IOException("Accepted producer step outputs changed");
    ManagedScratchVolumes.verifyEvidence(previous);
    if(accepted.getParent().getFileName().toString().equals("render-pmtiles"))
      verifyManagedSourceEvidence(previous,paths);
  }

  static void verifyManagedSourceEvidence(JsonNode receipt,JsonNode outputs) throws IOException {
    Path attempt = Path.of(ReceiptFiles.text(receipt,"sourceGeometryAttempt"));
    var actual = managedSourceEvidence(attempt,outputs);
    require(ReceiptFiles.same(JSON.valueToTree(actual),receipt.path("sourceGeometryEvidence")),
      "Accepted source audit identities changed");
  }

  static Map<String,Object> managedSourceEvidence(Path attempt,JsonNode outputs) throws IOException {
    Path archive = null, build = null;
    for (var output : outputs) {
      Path path = Path.of(output.asText());
      if (path.getFileName().toString().equals("output.pmtiles")) archive = path;
      if (path.getFileName().toString().equals("output.pmtiles.build.json")) build = path;
    }
    require(archive!=null && build!=null && build.equals(Path.of(archive+".build.json")),
      "Managed render archive and build manifest required");
    Path directory=SourcePolygonPolicy.managedEvidence(archive,attempt);
    JsonNode manifest=JSON.readTree(ReceiptFiles.readBytes(build,16*ReceiptFiles.MIB));
    JsonNode policy=manifest.path("sourceGeometryPolicy");
    JsonNode readsOsm=manifest.path("osmPbfSourceRead");
    String mode=manifest.path("sourceGeometryPolicyMode").asText();
    require(readsOsm.isBoolean() && Set.of("strict","repair").contains(mode) && mode.equals(policy.path("policy").asText()),
      "Explicit managed render source audit policy required");
    Path journal=directory.resolve(SourcePolygonPolicy.JOURNAL_FILE);
    Path summary=directory.resolve(SourcePolygonPolicy.SUMMARY_FILE);
    if (!readsOsm.booleanValue() || mode.equals("strict")) {
      require(policy.path("osmAuditRequired").isBoolean() && !policy.path("osmAuditRequired").booleanValue()
        && !Files.exists(journal,LinkOption.NOFOLLOW_LINKS) && !Files.exists(summary,LinkOption.NOFOLLOW_LINKS),
        "Unexpected managed render source audit");
      return Map.of("policy",mode,"osmPbfSourceRead",readsOsm.booleanValue(),"status","audit-not-required");
    }
    String status="complete-source-stage";
    require(journal.toString().equals(policy.path("journal").asText()) && summary.toString().equals(policy.path("summary").asText())
      && status.equals(policy.path("sourceStageStatus").asText()) && policy.path("sourceStageSealed").isBoolean()
      && policy.path("sourceStageSealed").booleanValue() && policy.path("failure").isNull(),
      "Sealed source audit belonging to this managed render attempt required");
    JsonNode provenance = policy.path("provenance");
    String osmSha = manifest.path("osmSourceSha256").asText();
    require(osmSha.matches("[0-9a-f]{64}") && osmSha.equals(provenance.path("inputSha256").asText())
      && manifest.path("input").equals(provenance.path("input")) && manifest.path("inputBytes").equals(provenance.path("inputBytes"))
      && !provenance.path("profileIdentity").asText().isBlank(), "Managed source audit provenance differs from build");
    var journalIdentity=evidenceIdentity(journal);
    var summaryIdentity=evidenceIdentity(summary);
    long journalBytes = (long) journalIdentity.get("bytes");
    require(policy.path("journalBytes").isIntegralNumber() && policy.path("journalBytes").longValue()==journalBytes
      && journalBytes<=1024L*ReceiptFiles.MIB, "Managed source audit journal length differs from build");
    byte[] summaryBytes=ReceiptFiles.readBytes(summary,ReceiptFiles.MIB);
    JsonNode audit=JSON.readTree(summaryBytes);
    require(audit!=null && status.equals(audit.path("status").asText()) && audit.path("processingFailures").isIntegralNumber()
      && audit.path("processingFailures").longValue()==0 && audit.path("unexpectedSdkLosses").isObject()
      && audit.path("unexpectedSdkLosses").isEmpty() && audit.path("unclassifiedPartialCount").isIntegralNumber()
      && audit.path("unclassifiedPartialCount").longValue()==0,"Managed source audit summary contains unexpected failures");
    for (var field : policy.properties()) require(ReceiptFiles.same(field.getValue(),audit.path(field.getKey())),
      "Managed source audit summary differs from build for "+field.getKey());
    String journalSha=policy.path("journalSha256").asText(), summarySha;
    try {
      require(journalSha.matches("[0-9a-f]{64}") && journalSha.equals(ReceiptFiles.sha(journal)),
        "Managed source audit journal digest differs from source-stage seal");
      summarySha=ReceiptFiles.sha(summaryBytes);
    } catch (IOException error) { throw error; }
    catch (Exception error) { throw new IOException("Cannot hash managed source audit evidence",error); }
    require(journalIdentity.equals(evidenceIdentity(journal)) && summaryIdentity.equals(evidenceIdentity(summary)),
      "Managed source audit changed during verification");
    journalIdentity.put("sha256",journalSha);
    summaryIdentity.put("sha256",summarySha);
    return Map.of("policy",mode,"osmPbfSourceRead",true,"status",status,"journal",journalIdentity,"summary",summaryIdentity);
  }

  private static Map<String,Object> evidenceIdentity(Path path) throws IOException {
    require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) && path.equals(path.toRealPath()),
      "Physical managed source audit file required: "+path);
    return new LinkedHashMap<>(identities(JSON.createArrayNode().add(path.toString())).getFirst());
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
