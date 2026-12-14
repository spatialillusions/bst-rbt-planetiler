package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;
import org.releasablebasemaptiles.rbt.GeneratedPaths;

/** Water union in one persistent worker with its own admitted memory reservation. */
public final class NativeWaterUnion implements AutoCloseable {
  public static final int THRESHOLD = 2_000_000;
  public static final String MEMORY_PROPERTY = "rbt.water_worker_memory_bytes";
  static final long DEFAULT_MEMORY_BYTES = 4L * 1024 * 1024 * 1024;
  private static final long MINIMUM_JAVA_MEMORY_BYTES = 2L * 1024 * 1024 * 1024;
  private static final long MAX_BYTES = 256L * 1024 * 1024;
  private final ObjectMapper json = new ObjectMapper();
  private final ExecutorService io = Executors.newSingleThreadExecutor(Thread.ofPlatform().daemon().name("water-geos-io").factory());
  private final Map<Path,String> pins = new LinkedHashMap<>();
  private final Path directory;
  private final Process process;
  private final BufferedReader input;
  private final BufferedWriter output;
  private final int maximumVertices;
  private final long memoryLimit;
  private long calls, vertexBudgetRejections;
  private boolean failed, closed;
  private final boolean javaWorker = JavaWorkerRuntime.enabled();
  private final String memoryCeilingField = javaWorker ? JavaWorkerRuntime.memoryCeilingField() : "processMemoryLimitBytes";
  private final String workerCodeSha = JavaWorkerRuntime.codeSha();

  public static long memoryBudget(long available, boolean javaWorker) {
    long minimum = javaWorker ? MINIMUM_JAVA_MEMORY_BYTES : DEFAULT_MEMORY_BYTES;
    if (available < minimum) {
      throw new IllegalArgumentException("Water worker needs at least " + minimum +
        " bytes after heap, other workers and overhead are reserved. Available: " + available);
    }
    return javaWorker ? available : DEFAULT_MEMORY_BYTES;
  }

  public NativeWaterUnion(Path root, int maximumVertices) throws Exception {
    if(maximumVertices<1 || maximumVertices>10_000_000)throw new IllegalArgumentException("Water component budget must be 1..10000000");
    this.maximumVertices=maximumVertices;
    memoryLimit = javaWorker ? memoryBudget(Long.parseLong(System.getProperty(MEMORY_PROPERTY,
      Long.toString(DEFAULT_MEMORY_BYTES))), true) : DEFAULT_MEMORY_BYTES;
    Path generated=GeneratedPaths.canonical(Path.of("test-output"));
    root=GeneratedPaths.canonical(root);
    if(!root.startsWith(generated)||root.equals(generated))throw new IOException("Water evidence needs a private generated root");
    Files.createDirectories(root);
    if(!root.toRealPath().startsWith(generated.toRealPath()))throw new IOException("Water evidence escapes generated root");
    directory=Files.createDirectory(root.resolve(UUID.randomUUID().toString())).toRealPath();
    for(String name:javaWorker ? List.<String>of() : List.of("scripts/water-union-worker-v1.py","scripts/landcover-union-worker.py","scripts/lib/windows_job.py")) {
      Path path=Path.of(name).toAbsolutePath();pins.put(path,NativePolygonRepair.sha(path));
    }
    String profile=System.getProperty("rbt.profile.sha256","");
    if(!profile.matches("[0-9a-f]{64}"))throw new IOException("Water worker requires a frozen profile identity");
    var command = javaWorker ? JavaWorkerRuntime.command("--directory",directory.toString(),"--maximum-vertices",Integer.toString(maximumVertices),"--profile-sha256",profile,"--memory-bytes",Long.toString(memoryLimit))
      : List.of(NativePolygonRepair.defaultPython(),Path.of("scripts/water-union-worker-v1.py").toAbsolutePath().toString(),
      "--directory",directory.toString(),"--maximum-vertices",Integer.toString(maximumVertices),"--profile-sha256",profile);
    process=JavaWorkerRuntime.start(new ProcessBuilder(command)
      .redirectError(directory.resolve("stderr.log").toFile()));
    input=process.inputReader(java.nio.charset.StandardCharsets.UTF_8);
    output=process.outputWriter(java.nio.charset.StandardCharsets.UTF_8);
    try {
      var greeting=exchange(600);
      if(javaWorker && (!greeting.path("workerBackend").asText().equals("java-ffm/v1") || !greeting.path("workerCodeSha256").asText().equals(workerCodeSha))) throw new IOException("Java water worker code differs");
      if(!greeting.path("status").asText().equals("running")||greeting.path("pid").asLong()!=process.pid()
          ||greeting.path("formatVersion").asInt()!=1||greeting.path(memoryCeilingField).asLong()!=memoryLimit
          ||greeting.path("maximumComponentVertices").asInt()!=maximumVertices||greeting.path("maximumMemberVertices").asInt()!=THRESHOLD
          ||greeting.path("maximumGeometryBytes").asLong()!=64L*1024*1024||greeting.path("maximumComponentBytes").asLong()!=MAX_BYTES
          ||!profile.equals(greeting.path("profileArtifactSha256").asText()))throw new IOException("Water worker greeting differs from requested limits/identity");
      for(var pin:pins.entrySet())if(!pin.getValue().equals(greeting.path("helperPins").path(pin.getKey().toString()).asText()))throw new IOException("Water helper identity differs");
      verifyPins();
    } catch(Exception error){abort();throw error;}
  }

  static final class VertexBudgetExceeded extends IOException {
    VertexBudgetExceeded(String stage, long observed, int maximum) {
      super("Water " + stage + " has " + observed + " vertices (limit " + maximum + ")");
    }
  }

  public Geometry union(List<Geometry> shapes,long cluster) throws Exception {
    if(closed||failed)throw new IOException("Water worker unavailable: "+directory);
    long vertices=0;
    for(var shape:shapes) {
      if(!(shape instanceof Polygonal)||shape.getNumPoints()>THRESHOLD)throw new IllegalArgumentException("Water member exceeds polygon/vertex contract");
      vertices=Math.addExact(vertices,shape.getNumPoints());
    }
    if(shapes.isEmpty()||vertices>maximumVertices)throw new IllegalArgumentException("Water component exceeds vertex contract");
    Path source=directory.resolve("component-%09d.bin".formatted(calls+1));
    Path result=source.resolveSibling(source.getFileName().toString().replace(".bin",".wkb"));
    try {
      verifyPins();
      try(var stream=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(source,StandardOpenOption.CREATE_NEW),1024*1024))) {
        stream.writeInt(0x52425731);stream.writeInt(shapes.size());long bytes=8;
        var writer=new WKBWriter();
        for(var shape:shapes) {
          byte[] raw=writer.write(shape);bytes+=4L+raw.length;
          if(raw.length>64*1024*1024||bytes>MAX_BYTES)throw new IOException("Water component exceeds byte contract");
          stream.writeInt(raw.length);stream.write(raw);
        }
      }
      String sha=NativePolygonRepair.sha(source);
      output.write(json.writeValueAsString(Map.of("operation","union","input",source.getFileName().toString(),"inputBytes",Files.size(source),
        "inputSha256",sha,"inputVertices",vertices,"inputGeometries",shapes.size())));output.newLine();output.flush();
      var reply=exchange(86400);
      if(!reply.path("input").asText().equals(source.getFileName().toString())
          ||!reply.path("inputSha256").asText().equals(sha)||reply.path("inputBytes").asLong()!=Files.size(source)
          ||reply.path("inputVertices").asLong()!=vertices||reply.path("inputGeometries").asInt()!=shapes.size())
        throw new IOException("Water response input accounting/identity differs");
      if(reply.path("status").asText().equals("vertex-budget-exceeded")) {
        String stage=reply.path("budgetStage").asText();
        var observed=reply.path("observedVertices");
        if(!(stage.equals("precision")||stage.equals("output"))||!observed.isIntegralNumber()
            ||!observed.canConvertToLong()||observed.longValue()<=maximumVertices||reply.has("output")
            ||Files.exists(result,LinkOption.NOFOLLOW_LINKS))
          throw new IOException("Invalid water vertex budget response");
        verifyPins();
        recordCleanup(cluster,List.of(source),"verified water vertex budget rejection");
        calls++;
        vertexBudgetRejections++;
        throw new VertexBudgetExceeded(stage,observed.longValue(),maximumVertices);
      }
      if(!reply.path("status").asText().equals("complete")||!reply.path("valid").asBoolean()
          ||!reply.path("output").asText().equals(result.getFileName().toString())
          ||Files.isSymbolicLink(result)||!result.toRealPath().getParent().equals(directory)
          ||Files.size(result)>MAX_BYTES||reply.path("outputBytes").asLong()!=Files.size(result)
          ||!reply.path("outputSha256").asText().equals(NativePolygonRepair.sha(result)))throw new IOException("Water response accounting/identity differs");
      Geometry geometry=new WKBReader().read(Files.readAllBytes(result));
      if((!geometry.isEmpty()&&!(geometry instanceof Polygonal))||geometry.getNumPoints()>maximumVertices
          ||geometry.getNumPoints()!=reply.path("outputVertices").asInt())throw new IOException("Water result exceeds dimension/vertex contract");
      // GEOS validity was checked inside the bounded worker. Repeating the monolithic
      // JTS holes-in-shell check here can take many minutes on the same valid result.
      var boundary=WaterGridBoundary.fingerprint(geometry);
      try(var log=Files.newBufferedWriter(directory.resolve("verified-calls.jsonl"),StandardOpenOption.CREATE,StandardOpenOption.APPEND)) {
        log.write(json.writeValueAsString(Map.of("cluster",cluster,"inputVertices",vertices,"inputGeometries",shapes.size(),
            "outputSha256",reply.path("outputSha256").asText(),"boundary",boundary,
            "waterUnionKernel",reply.path("waterUnionKernel").asText("geos-fixed-grid"))));log.newLine();
      }
      verifyPins();calls++;
      recordCleanup(cluster,List.of(source,result),"verified water transfer consumed");
      return geometry;
    } catch (VertexBudgetExceeded budget) {
      throw budget;
    }catch(Exception error){
      abort();
      String detail="";
      Path terminal=directory.resolve("worker.json");
      try {
        if(Files.isRegularFile(terminal,LinkOption.NOFOLLOW_LINKS)&&Files.size(terminal)<=65536) {
          var worker=json.readTree(terminal.toFile());
          if(worker.path("status").asText().equals("failed"))
            detail=" ("+worker.path("error").asText("worker failed")+")";
        }
      }catch(IOException receiptError){error.addSuppressed(receiptError);}
      throw new IOException("Whole-water union failed for cluster "+cluster+detail+"; retained transfer: "+directory,error);
    }
  }

  private void recordCleanup(long cluster,List<Path> paths,String reason) throws IOException {
    try(var log=Files.newBufferedWriter(directory.resolve("cleanup.jsonl"),StandardOpenOption.CREATE,StandardOpenOption.APPEND)) {
      for(Path path:paths) {
        long bytes=Files.size(path);String hash=NativePolygonRepair.sha(path);Files.delete(path);
        log.write(json.writeValueAsString(Map.of("cluster",cluster,"path",path.toString(),"bytes",bytes,"sha256",hash,"reason",reason)));
        log.newLine();
      }
    }
  }

  private com.fasterxml.jackson.databind.JsonNode exchange(int seconds) throws Exception {
    Future<String> future=io.submit(()->{
      StringBuilder line=new StringBuilder();int ch;
      while((ch=input.read())!=-1&&ch!='\n'){if(line.length()>=65536)throw new IOException("Oversized water control message");line.append((char)ch);}
      if(ch==-1)throw new EOFException("Water worker terminated");return line.toString();
    });
    try{return json.readTree(future.get(seconds,TimeUnit.SECONDS));}
    catch(Exception error){future.cancel(true);abort();throw error;}
  }
  private void verifyPins() throws IOException {
    if(javaWorker && !workerCodeSha.equals(JavaWorkerRuntime.codeSha())) throw new IOException("Java water worker code changed");
    for(var pin:pins.entrySet())if(!pin.getValue().equals(NativePolygonRepair.sha(pin.getKey())))throw new IOException("Water helper changed: "+pin.getKey());
  }
  private void abort(){failed=true;process.destroyForcibly();try{process.waitFor(15,TimeUnit.SECONDS);}catch(InterruptedException error){Thread.currentThread().interrupt();}io.shutdownNow();}
  public Map<String,Object> diagnostics(){
    var result = new LinkedHashMap<String,Object>(Map.of("kernel","whole-geos-oversized-v1","calls",calls,"directory",directory.toString(),
      memoryCeilingField,memoryLimit,"thresholdVertices",THRESHOLD,"maximumComponentVertices",maximumVertices,
      "pid",process.pid(),"processAlive",process.isAlive(),"failed",failed,"closed",closed));
    result.put("vertexBudgetRejections",vertexBudgetRejections);
    return result;
  }
  @Override public void close() throws Exception {
    if(closed)return;closed=true;
    try {
      if(!failed){verifyPins();output.write("{\"operation\":\"close\"}\n");output.flush();
        if(!process.waitFor(86400,TimeUnit.SECONDS)||process.exitValue()!=0)throw new IOException("Water worker did not close successfully");
        var receipt=json.readTree(directory.resolve("worker.json").toFile());
        if(!receipt.path("status").asText().equals("complete")||receipt.path("calls").asLong()!=calls)throw new IOException("Water terminal receipt differs");verifyPins();}
    }finally{if(process.isAlive())abort();io.shutdownNow();input.close();output.close();}
  }
}
