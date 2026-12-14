package org.releasablebasemaptiles.rbt.geometry;

import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.stats.Stats;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

/** Optional GEOS worker: one at a time, preserved evidence, finite time/geometry budgets. */
public final class NativePolygonRepair {
  private NativePolygonRepair() {}
  private static final Semaphore WORKER=new Semaphore(1);
  private static final java.util.concurrent.ConcurrentLinkedQueue<Map<String,Object>> RECORDS=new java.util.concurrent.ConcurrentLinkedQueue<>();
  public static void reset(){RECORDS.clear();}
  public static List<Map<String,Object>> records(){return List.copyOf(RECORDS);}
  public static String defaultPython(){
    String configured=System.getProperty("rbt.geometry_python",System.getenv("RBT_PYTHON"));
    if(configured!=null&&!configured.isBlank())return Path.of(configured).toAbsolutePath().toString();
    String localAppData=System.getenv("LOCALAPPDATA");
    if(localAppData!=null){
      Path installed=Path.of(localAppData,"Programs","Python","Python313","python.exe");
      if(Files.isRegularFile(installed))return installed.toString();
    }
    return "python";
  }
  public static String sha(Path path) throws IOException {
    try(var stream=Files.newInputStream(path)){var digest=java.security.MessageDigest.getInstance("SHA-256");byte[] bytes=new byte[65536];int n;while((n=stream.read(bytes))>=0)digest.update(bytes,0,n);return java.util.HexFormat.of().formatHex(digest.digest());}
    catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
  }
  private static String sha(byte[] bytes) {
    try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes)); }
    catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
  }
  public static Geometry repair(Geometry geometry,PrecisionModel precision,int maximumVertices,Stats stats) throws IOException,InterruptedException {
    if(geometry.getNumPoints()>maximumVertices)throw new IllegalArgumentException("Native repair exceeds the vertex budget");
    WORKER.acquire();Process process=null;
    try {
      Path root=Path.of(System.getProperty("rbt.geometry_repair_directory","test-output/geometry-repairs")).toAbsolutePath().normalize(),generated=Path.of("test-output").toAbsolutePath().normalize();Files.createDirectories(root);
      if(!root.toRealPath().startsWith(generated.toRealPath()))throw new IOException("Native evidence path escapes generated output");
      Path directory=Files.createDirectory(root.resolve(UUID.randomUUID().toString())),input=directory.resolve("input.wkb.gz"),output=directory.resolve("output.wkb.gz"),helper=Path.of("scripts/repair-coalesced.py").toAbsolutePath();
      boolean javaWorker = JavaWorkerRuntime.enabled();
      String helperSha=javaWorker ? JavaWorkerRuntime.codeSha() : sha(helper),expected=javaWorker ? helperSha : System.getProperty("rbt.native_repair_helper_sha256",helperSha);
      if(!helperSha.equals(expected))throw new IOException("Native repair helper changed since startup");
      byte[] raw=new WKBWriter().write(geometry);if(raw.length>64*1024*1024)throw new IOException("Native repair exceeds the byte budget");
      try(var gzip=new GZIPOutputStream(Files.newOutputStream(input,StandardOpenOption.CREATE_NEW))){gzip.write(raw);}
      String python=System.getProperty("rbt.geometry_python",defaultPython());
      var command=javaWorker ? JavaWorkerRuntime.command("--repair","true","--input",input.toString(),"--output",output.toString(),"--grid-size",Double.toString(precision.gridSize()))
        : List.of(python,helper.toString(),"--input",input.toString(),"--output",output.toString(),"--grid-size",Double.toString(precision.gridSize()));
      process=JavaWorkerRuntime.start(new ProcessBuilder(command).redirectOutput(directory.resolve("stdout.json").toFile()).redirectError(directory.resolve("stderr.log").toFile()));
      var record=new LinkedHashMap<String,Object>();record.put("pid",process.pid());record.put("helperSha256",helperSha);record.put("profileArtifactSha256",System.getProperty("rbt.profile.sha256","in-process-test-classpath"));record.put("command",command);record.put("startedUtc",java.time.Instant.now().toString());
      new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(directory.resolve("run.json").toFile(),record);
      if(!process.waitFor(86400,TimeUnit.SECONDS)){process.destroyForcibly();process.waitFor();throw new IOException("Native polygon repair timed out; inspect "+directory);}
      if(process.exitValue()!=0)throw new IOException("Native polygon repair failed; inspect "+directory);
      if(!(javaWorker ? JavaWorkerRuntime.codeSha() : sha(helper)).equals(helperSha))throw new IOException("Native repair helper changed during execution");
      var workerReceipt = new ObjectMapper().readTree(directory.resolve("stdout.json").toFile());
      if ("size-limit".equals(workerReceipt.path("status").asText()) && !Files.exists(output) &&
          workerReceipt.path("inputSha256").asText().equals(sha(raw)) &&
          workerReceipt.path("outputBytes").asLong() > 64*1024*1024) {
        throw new NativeLandcoverUnion.OutputBudgetExceeded("output-bytes", workerReceipt.path("outputBytes").asLong(), 64*1024*1024);
      }
      if(!Files.isRegularFile(output))throw new IOException("Native polygon repair returned no output; inspect "+directory);
      byte[] bytes;try(var gzip=new GZIPInputStream(Files.newInputStream(output))){bytes=gzip.readNBytes(64*1024*1024+1);}
      if(bytes.length>64*1024*1024)throw new NativeLandcoverUnion.OutputBudgetExceeded("output-bytes",bytes.length,64*1024*1024);
      Geometry result;try{result=new WKBReader().read(bytes);}catch(org.locationtech.jts.io.ParseException e){throw new IOException("Native repair returned invalid WKB",e);}
      if(!result.isValid() || !result.isEmpty() && !(result instanceof org.locationtech.jts.geom.Polygonal))throw new IOException("Native repair violates output geometry requirements");
      if(result.getNumPoints()>maximumVertices)throw new NativeLandcoverUnion.OutputBudgetExceeded("output-vertices",result.getNumPoints(),maximumVertices);
      for(var coordinate:result.getCoordinates())if(coordinate.x!=precision.makePrecise(coordinate.x)||coordinate.y!=precision.makePrecise(coordinate.y))throw new IOException("Native repair lost the target precision grid");
      record.put("completedUtc",java.time.Instant.now().toString());record.put("status","complete");record.put("result",workerReceipt);new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(directory.resolve("run.json").toFile(),record);
      if(RECORDS.size()<50)RECORDS.add(Map.of("directory",directory.toString(),"helperSha256",helperSha,"result",record.get("result")));
      stats.dataError("coalesce_native_geos_repair");return result;
    } finally {if(process!=null && process.isAlive()){process.destroyForcibly();process.waitFor();}WORKER.release();}
  }
}
