package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPOutputStream;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

/** Optional whole-group GEOS kernel, isolated in one persistent 2 GiB worker.
 * The existing source/cell/cross-cell budgets still apply; a failed worker cannot fall back silently.
 */
public final class NativeLandcoverUnion implements AutoCloseable {
  static final int MAX_BYTES = 64 * 1024 * 1024;
  public static final class OutputBudgetExceeded extends IOException {
    OutputBudgetExceeded(String sizeLimit,long observed,long maximum) {
      super("Native "+sizeLimit+" budget "+maximum+" exceeded by result of size "+observed);
    }
  }
  private record Reply(Geometry geometry,OutputBudgetExceeded oversized) {}
  private static final PrecisionModel GRID = new PrecisionModel(1000);
  private final ObjectMapper json = new ObjectMapper();
  private final ExecutorService io = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("landcover-geos-io").factory());
  private final Path helper;
  private final Path memoryHelper = Path.of("scripts/lib/native_memory.py").toAbsolutePath();
  private final Path directory;
  private final String helperSha, memoryHelperSha, originalHelperSha;
  private final int maximumVertices;
  private final int requestTimeoutSeconds = configuredRequestTimeoutSeconds();
  public static int configuredRequestTimeoutSeconds() {
    int value=Integer.parseInt(System.getProperty("rbt.geometry_native_timeout_seconds","86400"));
    if(value<1 || value>604800)throw new IllegalArgumentException("Native request timeout must be 1..604800 seconds");
    return value;
  }
  private final String operation;
  private final boolean wagyu;
  private final boolean javaWorker = JavaWorkerRuntime.enabled();
  private final Map<Path,String> wagyuPins=new LinkedHashMap<>();
  private final BufferedWriter calls;
  private final DataInputStream input;
  private final DataOutputStream output;
  private final Process process;
  private final boolean qualificationTiming=Boolean.getBoolean("rbt.landcover_join_qualification");
  private long helperVerificationNanos,helperVerificationCalls,framedExchangeAndValidationNanos,requests,requestWkbBytes,requestFrameBytes;
  private long nativeReportedRequestNanos,nativeProcessCpuNanos=-1;
  private long completedCalls;
  private volatile boolean failed;
  private boolean closed;
  private final java.util.concurrent.atomic.AtomicReference<Exception> firstFailure = new java.util.concurrent.atomic.AtomicReference<>();

  public NativeLandcoverUnion(Path root, int maximumVertices) throws Exception {
    this(root,maximumVertices,"union");
  }
  public NativeLandcoverUnion(Path root, int maximumVertices,String operation) throws Exception {
    if(!Set.of("union","make-valid","mixed").contains(operation))throw new IllegalArgumentException("Unknown native land-cover operation");
    this.operation=operation;
    wagyu=operation.equals("mixed")&&"wagyu".equals(System.getProperty("rbt.military_cleaner","jts"));
    helper=Path.of(operation.equals("mixed")?(wagyu?"scripts/geometry-kernel-wagyu-worker.py":"scripts/geometry-kernel-worker.py"):"scripts/landcover-union-worker.py").toAbsolutePath();
    if(wagyu && !javaWorker) {
      Path config=Path.of("config/wagyu-kernel.json");
      var lock=json.readTree(config.toFile());
      Path library=Path.of(lock.path("library").asText());
      if(!library.toRealPath().startsWith(Path.of(".tools").toRealPath())||!NativePolygonRepair.sha(library).equals(lock.path("binarySha256").asText()))throw new IOException("Wagyu binary differs from qualified lock");
      for(var path:List.of(config,library,Path.of("scripts/lib/wagyu_kernel.py"),Path.of("scripts/geometry-kernel-worker.py")))wagyuPins.put(path,NativePolygonRepair.sha(path));
    }
    this.maximumVertices = maximumVertices;
    if (maximumVertices < 1 || maximumVertices > 100_000_000) throw new IllegalArgumentException("Invalid native land-cover vertex budget");
    Path generated = org.releasablebasemaptiles.rbt.GeneratedPaths.canonical(Path.of("test-output"));
    root = org.releasablebasemaptiles.rbt.GeneratedPaths.canonical(root);
    if (!root.startsWith(generated)) throw new IOException("Native union evidence escapes generated output");
    Files.createDirectories(root);
    if (!root.toRealPath().startsWith(generated.toRealPath())) throw new IOException("Native union evidence escapes generated output");
    directory = Files.createDirectory(root.resolve(UUID.randomUUID().toString()));
    helperSha = javaWorker ? JavaWorkerRuntime.codeSha() : NativePolygonRepair.sha(helper);
    memoryHelperSha = javaWorker ? helperSha : NativePolygonRepair.sha(memoryHelper);
    originalHelperSha = javaWorker ? helperSha : NativePolygonRepair.sha(Path.of("scripts/landcover-union-worker.py"));
    verifyHelpers();
    calls = Files.newBufferedWriter(directory.resolve("calls.jsonl"),StandardOpenOption.CREATE_NEW);
    try {
      var command = javaWorker ? JavaWorkerRuntime.command("--maximum-vertices", Integer.toString(maximumVertices),
          "--operation", operation, "--receipt", directory.resolve("worker.json").toString(), "--wagyu", Boolean.toString(wagyu))
        : List.of(NativePolygonRepair.defaultPython(),helper.toString(),"--maximum-vertices",Integer.toString(maximumVertices),"--operation",operation,"--receipt",directory.resolve("worker.json").toString());
      process = JavaWorkerRuntime.start(new ProcessBuilder(command)
        .redirectError(directory.resolve("stderr.log").toFile()));
    } catch (IOException error) { calls.close(); io.shutdownNow(); throw error; }
    input = new DataInputStream(new BufferedInputStream(process.getInputStream()));
    output = new DataOutputStream(new BufferedOutputStream(process.getOutputStream()));
    try {
      Map<String,Object> greeting = exchange(() -> readJsonFrame(),600);
      String memoryField = javaWorker ? JavaWorkerRuntime.memoryCeilingField() : "processMemoryLimitBytes";
      long memoryCeiling = javaWorker ? JavaWorkerRuntime.framedWorkerMemoryCeiling() : JavaWorkerRuntime.FRAMED_WORKER_MEMORY_BYTES;
      if(!operation.equals(greeting.get("operation")))throw new IOException("Native land-cover operation differs from request");
      if (!Objects.equals(greeting.get("formatVersion"),operation.equals("mixed")?2:1) || ((Number)greeting.get("pid")).longValue()!=process.pid() || !"running".equals(greeting.get("status")) || ((Number)greeting.get("maximumVertices")).intValue()!=maximumVertices || !(greeting.get(memoryField) instanceof Number limit) || limit.longValue()!=memoryCeiling) throw new IOException("Unexpected native union greeting");
      if(javaWorker && (!"java-ffm/v1".equals(greeting.get("workerBackend")) || !helperSha.equals(greeting.get("workerCodeSha256")))) throw new IOException("Java native worker code differs");
      if(!javaWorker && operation.equals("mixed")&&!NativePolygonRepair.sha(Path.of("scripts/landcover-union-worker.py")).equals(greeting.get("originalHelperSha256")))throw new IOException("Original GEOS operation helper differs");
      if(!javaWorker && wagyu&&(!Objects.equals(greeting.get("wagyuConfigSha256"),wagyuPins.get(Path.of("config/wagyu-kernel.json")))||
        !Objects.equals(greeting.get("mixedHelperSha256"),wagyuPins.get(Path.of("scripts/geometry-kernel-worker.py")))||
        !Objects.equals(greeting.get("wagyuLibrarySha256"),json.readTree(Path.of("config/wagyu-kernel.json").toFile()).path("binarySha256").asText())||
        !List.of("union","make-valid","wagyu-clean").equals(greeting.get("operations"))))throw new IOException("Unexpected Wagyu native capability or identity");
      session("running",null);
    } catch (Exception error) { fail(error); throw error; }
  }

  public synchronized Geometry union(List<Geometry> shapes, String context) throws Exception {
    if(!operation.equals("union")&&!operation.equals("mixed"))throw new IllegalArgumentException("This worker is configured for MakeValid");
    return call(shapes,context,"union");
  }
  public synchronized Geometry makeValid(Geometry shape,String context) throws Exception {
    if(!operation.equals("make-valid")&&!operation.equals("mixed"))throw new IllegalArgumentException("This worker is configured for union");
    return call(List.of(shape),context,"make-valid");
  }
  public synchronized Geometry wagyuClean(Geometry shape,String context) throws Exception {
    if(!wagyu)throw new IllegalArgumentException("Original military cleanup is not enabled on this worker");
    return call(List.of(shape),context,"wagyu-clean");
  }
  private Geometry call(List<Geometry> shapes,String context,String requestedOperation) throws Exception {
    if (closed || failed) throw new IOException("Native union worker is not available: "+directory);
    long vertices = 0;
    for (var shape : shapes) {
      if (!requestedOperation.equals("make-valid") && !(shape instanceof Polygonal)) throw new IllegalArgumentException("Native polygon input must be polygonal");
      vertices += shape.getNumPoints();
    }
    if (shapes.isEmpty() || vertices > maximumVertices) throw new IllegalArgumentException("Native union input exceeds its vertex budget or is empty");
    long expectedVertices = vertices;
    try {
      verifyHelpers();
      Reply result = requestExchange(() -> {
        var digest = MessageDigest.getInstance("SHA-256"); var writer = new WKBWriter(); long bytes = 0;
        if(operation.equals("mixed"))output.writeInt(switch(requestedOperation){case "union"->1;case "make-valid"->2;default->3;});
        output.writeInt(shapes.size());
        if(qualificationTiming)requestFrameBytes+=operation.equals("mixed")?8:4;
        for (var shape : shapes) {
          byte[] raw = writer.write(shape); bytes += raw.length;
          if (bytes > MAX_BYTES) throw new IOException("Native union input exceeds the byte budget");
          output.writeInt(raw.length); output.write(raw);
          if(qualificationTiming){requestWkbBytes+=raw.length;requestFrameBytes+=4L+raw.length;}
          digest.update(ByteBuffer.allocate(4).putInt(raw.length).array()); digest.update(raw);
        }
        output.flush();
        int frameLength=input.readInt();
        byte[] raw=frameLength==0?new byte[0]:readFrame(frameLength,MAX_BYTES);
        Map<String,Object> receipt = readJsonFrame();
        if(!requestedOperation.equals(receipt.get("operation")))throw new IOException("Native response operation differs from request");
        String outputSha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        if (((Number)receipt.get("call")).longValue()!=completedCalls+1 || ((Number)receipt.get("inputGeometries")).intValue()!=shapes.size() || ((Number)receipt.get("inputVertices")).longValue()!=expectedVertices || ((Number)receipt.get("inputBytes")).longValue()!=bytes || !HexFormat.of().formatHex(digest.digest()).equals(receipt.get("inputSha256")) || !outputSha.equals(receipt.get("outputSha256")) || ((Number)receipt.get("outputBytes")).intValue()!=raw.length) throw new IOException("Native union reply identity differs from the request");
        if (receipt.get("sizeLimit")!=null || raw.length==0) {
          String limit=receipt.get("sizeLimit") instanceof String reason?reason:"";
          long maximum=switch(limit) {
            case "output-vertices" -> requestedOperation.equals("wagyu-clean")?Math.min(maximumVertices,2_000_000):maximumVertices;
            case "output-bytes" -> MAX_BYTES;
            default -> throw new IOException("Unknown native output size limit");
          };
          if (raw.length!=0 || !(receipt.get("observedOutputSize") instanceof Number observed) ||
              observed.longValue()<=maximum || !(receipt.get("outputVertices") instanceof Number measuredVertices) ||
              measuredVertices.longValue()<0 || limit.equals("output-vertices") && measuredVertices.longValue()!=observed.longValue())
            throw new IOException("Invalid native output size rejection");
          writeCall(receipt,context);
          return new Reply(null,new OutputBudgetExceeded(limit,observed.longValue(),maximum));
        }
        Geometry geometry = new WKBReader().read(raw);
        if (!geometry.isValid() || !requestedOperation.equals("make-valid") && !geometry.isEmpty() && !(geometry instanceof Polygonal) || geometry.getNumPoints()>maximumVertices || ((Number)receipt.get("outputVertices")).intValue()!=geometry.getNumPoints()) throw new IOException("Native operation violates output geometry/vertex requirements");
        long nonGridValues = 0; double maximumGridDistance = 0;
        for (var coordinate : geometry.getCoordinates()) for (double value : new double[]{coordinate.x,coordinate.y}) {
          if (!Double.isFinite(value)) throw new IOException("Native union returned a nonfinite coordinate");
          double distance = Math.abs(value-GRID.makePrecise(value)); maximumGridDistance = Math.max(maximumGridDistance,distance);
          if (distance>2*Math.ulp(value)) nonGridValues++;
        }
        if(qualificationTiming && receipt.get("seconds") instanceof Number seconds && Double.isFinite(seconds.doubleValue()) && seconds.doubleValue()>=0)
          nativeReportedRequestNanos+=(long)(seconds.doubleValue()*1e9);
        // GEOS's single/disjoint-input fast paths may preserve original vertices.
        // Record this rather than adding a precision-reduction operation absent from ABT SQL.
        var record=new LinkedHashMap<>(receipt);
        record.put("nonGridCoordinateValues",nonGridValues); record.put("maximumGridDistanceMetres",maximumGridDistance);
        writeCall(record,context);
        return new Reply(geometry,null);
      },requestTimeoutSeconds);
      completedCalls++; verifyHelpers();
      if (result.oversized!=null) throw result.oversized;
      return result.geometry;
    } catch (OutputBudgetExceeded error) {
      throw error;
    } catch (Exception error) {
      fail(error);
      try {
        Geometry geometry = shapes.getFirst().getFactory().buildGeometry(shapes); byte[] raw = new WKBWriter().write(geometry);
        if (raw.length <= MAX_BYTES) try (var gzip = new GZIPOutputStream(Files.newOutputStream(directory.resolve("failed-input.wkb.gz"),StandardOpenOption.CREATE_NEW))) { gzip.write(raw); }
        json.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("failed-request.json").toFile(),Map.of("context",context,"vertices",expectedVertices,"error",error.toString()));
      } catch (Exception evidence) { error.addSuppressed(evidence); }
      throw new IOException("Native land-cover union failed for "+context+"; inspect "+directory,error);
    }
  }

  private void writeCall(Map<String,Object> receipt,String context) throws IOException {
    var record=new LinkedHashMap<>(receipt);record.put("context",context);
    calls.write(json.writeValueAsString(record));calls.newLine();calls.flush();
  }
  private byte[] readFrame(int maximum) throws IOException {
    return readFrame(input.readInt(),maximum);
  }
  private byte[] readFrame(int length,int maximum) throws IOException {
    if (length <= 0 || length > maximum) throw new IOException("Native union returned an invalid frame length");
    byte[] raw = input.readNBytes(length);
    if (raw.length != length) throw new EOFException("Truncated native union response");
    return raw;
  }
  @SuppressWarnings("unchecked") private Map<String,Object> readJsonFrame() throws IOException { return json.readValue(readFrame(65536),Map.class); }
  private <T> T exchange(Callable<T> operation, int seconds) throws Exception {
    Future<T> future = io.submit(operation);
    try { return future.get(seconds,TimeUnit.SECONDS); }
    catch (ExecutionException error) { if (error.getCause() instanceof Exception cause) throw cause; throw error; }
    catch (TimeoutException | InterruptedException error) { process.destroyForcibly(); future.cancel(true); throw error; }
  }
  /** Includes framing, IPC/native waiting, receipt checks, geometry validation and call evidence writes. */
  private <T> T requestExchange(Callable<T> operation,int seconds) throws Exception {
    if(!qualificationTiming)return exchange(operation,seconds);
    long started=System.nanoTime();requests++;
    try{return exchange(operation,seconds);}
    finally{framedExchangeAndValidationNanos+=System.nanoTime()-started;}
  }
  private void verifyHelpers() throws IOException {
    if(!qualificationTiming){verifyHelpersChecked();return;}
    long started=System.nanoTime();helperVerificationCalls++;
    try{verifyHelpersChecked();}finally{helperVerificationNanos+=System.nanoTime()-started;}
  }
  private void verifyHelpersChecked() throws IOException {
    if (javaWorker) {
      if (!helperSha.equals(JavaWorkerRuntime.codeSha())) throw new IOException("Java native worker code changed");
      return;
    }
    String key=operation.equals("mixed")?(wagyu?"rbt.geometry_wagyu_helper_sha256":"rbt.geometry_mixed_helper_sha256"):"rbt.landcover_union_helper_sha256";
    if (!NativePolygonRepair.sha(helper).equals(System.getProperty(key,helperSha)) || !NativePolygonRepair.sha(memoryHelper).equals(System.getProperty("rbt.landcover_memory_helper_sha256",memoryHelperSha))) throw new IOException("Native land-cover helper changed since startup");
    if(operation.equals("mixed")&&!NativePolygonRepair.sha(Path.of("scripts/landcover-union-worker.py")).equals(System.getProperty("rbt.landcover_union_helper_sha256",originalHelperSha)))throw new IOException("Original GEOS helper changed");
    for(var pin:wagyuPins.entrySet())if(!NativePolygonRepair.sha(pin.getKey()).equals(pin.getValue()))throw new IOException("Wagyu runtime changed: "+pin.getKey());
  }
  private void session(String status, Exception error) throws IOException {
    var state = new LinkedHashMap<String,Object>(); state.put("status",status); state.put("pid",process.pid()); state.put("directory",directory.toString());
    state.put("helperSha256",helperSha); state.put("memoryHelperSha256",memoryHelperSha); state.put("completedCalls",completedCalls);state.put("requestTimeoutSeconds",requestTimeoutSeconds);
    state.put("profileArtifactSha256",System.getProperty("rbt.profile.sha256","in-process-test-classpath"));
    if(wagyu)state.put("wagyuRuntimePins",wagyuPins.entrySet().stream().collect(java.util.stream.Collectors.toMap(e->e.getKey().toString(),Map.Entry::getValue)));
    if (error!=null) state.put("error",error.toString());
    json.writerWithDefaultPrettyPrinter().writeValue(directory.resolve("session.json").toFile(),state);
  }
  private void fail(Exception error) {
    firstFailure.compareAndSet(null,error);
    failed = true; process.destroyForcibly();
    try { process.waitFor(10,TimeUnit.SECONDS); session("failed",firstFailure.get()); } catch (Exception evidence) { error.addSuppressed(evidence); }
    io.shutdownNow();
    try { calls.close(); } catch (IOException evidence) { error.addSuppressed(evidence); }
    try { input.close(); output.close(); } catch (IOException evidence) { error.addSuppressed(evidence); }
  }
  public Path directory() { return directory; }
  /** Interrupt a failed enclosing pipeline without waiting for the synchronized call lock. */
  public void abort() {
    firstFailure.compareAndSet(null,new IOException("Native worker aborted after shared pool failure"));
    failed=true;process.destroyForcibly();io.shutdownNow();
  }
  public Map<String,Object> summary() throws IOException {
    var result=Map.<String,Object>of("directory",directory.toString(),"completedCalls",completedCalls,"helperSha256",helperSha,"memoryHelperSha256",memoryHelperSha,
      "callsSha256",NativePolygonRepair.sha(directory.resolve("calls.jsonl")),"worker",json.readTree(directory.resolve("worker.json").toFile()),"pid",process.pid(),"processAlive",process.isAlive(),"requestTimeoutSeconds",requestTimeoutSeconds);
    if(!qualificationTiming)return result;
    var measured=new LinkedHashMap<>(result);
    measured.put("qualificationTiming",Map.of("helperVerificationNanos",helperVerificationNanos,"helperVerificationCalls",helperVerificationCalls,
      "framedExchangeAndValidationNanos",framedExchangeAndValidationNanos,"requests",requests,"requestWkbBytes",requestWkbBytes,"requestFrameBytes",requestFrameBytes,
      "nativeReportedRequestNanos",nativeReportedRequestNanos,"nativeProcessCpuNanos",nativeProcessCpuNanos,
      "scope","Per-worker sums. Helper verification times verifyHelpers checks during startup, both checks around every request, and healthy shutdown; initial pin acquisition and greeting identity checks are excluded; full current Java codeSha checks remain intact. Exchange includes WKB serialization, framed IPC, native waiting, receipt/output verification and evidence writes. Native reported wall time overlaps exchange and includes request reading/kernel work, not CPU. Native process CPU is sampled before terminal shutdown when available and excludes shutdown; -1 means unavailable. Failed/cancelled snapshots may be partial; attribute costs from successful terminal sessions."));
    return measured;
  }
  @Override public synchronized void close() throws Exception {
    if (closed) return; closed = true;
    if(qualificationTiming)nativeProcessCpuNanos=process.info().totalCpuDuration().map(java.time.Duration::toNanos).orElse(-1L);
    if (failed) {fail(firstFailure.get());return;}
    try {
      exchange(() -> { output.writeInt(0); output.flush(); return true; },86400);
      if (!process.waitFor(86400,TimeUnit.SECONDS) || process.exitValue()!=0) throw new IOException("Native union worker failed to close normally");
      verifyHelpers(); calls.close(); input.close(); output.close(); session("complete",null);
    } catch (Exception error) { fail(error); throw error; }
    finally { io.shutdownNow(); }
  }
}
