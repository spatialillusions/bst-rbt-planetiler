package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.WKBWriter;
import org.releasablebasemaptiles.rbt.geometry.DeferredLandcover;
import org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

/** Bounded qualification only: exact parity/accounting assertions, with overhead reported rather than gated. */
class NativeJoinAttributionTest {
  private static final GeometryFactory GEOMETRY=new GeometryFactory();
  private static final ObjectMapper JSON=new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
  private static final String FLAG="rbt.landcover_join_qualification";
  private record Fixture(String name,List<Geometry> input,int expectedOutput) {}
  private record Result(List<FeatureCollector.Feature> output,Map<String,Object> report) {}

  @Test void boundedTwoSlotReplayPreservesOutputAndAccountsForDisjointPhases() throws Exception {
    var saved=new HashMap<String,String>();
    for(String key:List.of(FLAG,"rbt.geometry_native_workers","rbt.geometry_repair_directory","rbt.geometry_worker_backend"))saved.put(key,System.getProperty(key));
    Path root=Path.of("test-output/native-join-attribution-tests",UUID.randomUUID().toString());Files.createDirectories(root);
    System.setProperty("rbt.geometry_native_workers","2");System.setProperty("rbt.geometry_worker_backend","java");
    System.setProperty("rbt.geometry_repair_directory",root.resolve("native").toString());
    var evidence=new LinkedHashMap<String,Object>();var cases=new ArrayList<Map<String,Object>>();
    evidence.put("ownedFixtureRoot",root.toRealPath().toString());evidence.put("workers",2);
    evidence.put("javaVersion",System.getProperty("java.version"));evidence.put("maximumHeapBytes",Runtime.getRuntime().maxMemory());evidence.put("parentAvailableProcessors",Runtime.getRuntime().availableProcessors());
    evidence.put("purpose","Bounded attribution parity and overhead qualification; retain compact evidence, retire fixture after review");
    evidence.put("scope","Same JVM, one measured warmup per distribution, then three alternating off/on repetitions. Elapsed includes finish plus terminal shared-pool close. Parent CPU includes this Java process only; native CPU is sampled per worker before shutdown when available. Ranges describe fixture overhead, not regional production performance.");
    try {
      for(var fixture:List.of(disjoint(),crossing())) {
        var warmup=run(root,fixture,true,"warmup");
        var trials=new ArrayList<Map<String,Object>>();
        for(int repeat=0;repeat<3;repeat++)for(boolean measured:new boolean[]{false,true}) {
          var result=run(root,fixture,measured,repeat+"-"+measured);
          assertSameOutput(warmup.output,result.output);
          assertEquals(warmup.report.get("orderedOutputSha256"),result.report.get("orderedOutputSha256"));
          trials.add(result.report);
        }
        var item=new LinkedHashMap<String,Object>();item.put("distribution",fixture.name);item.put("inputPolygons",fixture.input.size());
        item.put("warmup",warmup.report);item.put("trials",trials);item.put("elapsedNanosRanges",ranges(trials,"elapsedNanos"));
        item.put("parentCpuNanosRanges",ranges(trials,"parentCpuNanos"));cases.add(item);
      }
      evidence.put("cases",cases);
      String target=System.getProperty("rbt.landcover_join_qualification_report");
      Path report=target==null?root.resolve("qualification-summary.json"):Path.of(target);Files.createDirectories(report.toAbsolutePath().getParent());
      Files.writeString(report,JSON.writerWithDefaultPrettyPrinter().writeValueAsString(evidence)+"\n",StandardOpenOption.CREATE_NEW);
    } finally {
      try{NativeGeometryWorkers.close();}finally{saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
    }
  }

  private static Result run(Path root,Fixture fixture,boolean measured,String label) throws Exception {
    System.setProperty(FLAG,Boolean.toString(measured));NativeGeometryWorkers.reset();
    var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of("landcover_polygon"));
    var collectors=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());
    var output=new ArrayList<FeatureCollector.Feature>();
    Path database=root.resolve(fixture.name+"-"+label+".sqlite");
    Map<String,Object> join,pool;long elapsed,parentCpu;
    try(var store=new SpatialStore(database)) {
      var dissolve=new DeferredLandcover(store,10000,2_000_000,false,"geos",2,DeferredLandcover.AdjacencySourceMode.EAGER);
      for(int id=0;id<fixture.input.size();id++)dissolve.addMetres(id+1,fixture.input.get(id),Map.of("subclass","wood","leaf_type","broadleaved"),13,13,13);
      long cpuBefore=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos(),started=System.nanoTime();
      join=dissolve.finish(profile,collectors,output::add);NativeGeometryWorkers.close();
      elapsed=System.nanoTime()-started;parentCpu=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpuBefore;
      pool=NativeGeometryWorkers.diagnostics();
    } finally {NativeGeometryWorkers.close();}
    assertEquals(fixture.expectedOutput,output.size());assertEquals(0,profile.processingFailures());
    assertTrue(number(pool,"peakConcurrentCalls")<=2);assertTrue(number(pool,"peakConcurrentCalls")>0);
    assertEquals(true,pool.get("retired"));
    var sessions=(List<?>)pool.get("closedSessions");assertTrue(sessions.size()<=2);assertFalse(sessions.isEmpty());
    long calls=0,wkbBytes=0,frameBytes=0;
    for(var item:sessions) {
      var session=(Map<?,?>)item;assertEquals(false,session.get("processAlive"));
      assertFalse(ProcessHandle.of(((Number)session.get("pid")).longValue()).map(ProcessHandle::isAlive).orElse(false));
      assertEquals(measured,session.containsKey("qualificationTiming"));
      var worker=(com.fasterxml.jackson.databind.JsonNode)session.get("worker");
      assertEquals("java-ffm/v1",worker.path("workerBackend").asText());assertEquals(2L*1024*1024*1024,worker.path("processMemoryLimitBytes").asLong());
      for(String line:Files.readAllLines(Path.of((String)session.get("directory")).resolve("calls.jsonl"))) {
        var request=JSON.readTree(line);calls++;wkbBytes+=request.path("inputBytes").asLong();
        frameBytes+=request.path("inputBytes").asLong()+4L*request.path("inputGeometries").asLong()+8;
      }
    }
    long expectedCalls=0;
    for(var level:(List<?>)join.get("levels")){var counts=(Map<?,?>)level;expectedCalls+=number(counts,"cellGroups")+number(counts,"crossCellClusters");}
    assertEquals(expectedCalls,calls);assertEquals(calls,number(pool,"completedCalls"));
    assertEquals(measured,join.containsKey("qualificationTiming"));assertEquals(measured,pool.containsKey("qualificationTiming"));
    if(measured) {
      var timing=(Map<?,?>)join.get("qualificationTiming");var phases=(Map<?,?>)timing.get("phaseNanos");
      long sum=0;for(var value:phases.values()){long nanos=((Number)value).longValue();assertTrue(nanos>=0);sum+=nanos;}
      assertEquals(number(timing,"wallNanos"),sum);assertTrue(sum<=elapsed);
      assertTrue(phases.keySet().containsAll(List.of("setup","sourceCascadeAndDrain","cellGroupsAndDrain","reconcileSetupAndSnapshot","indexedAdjacencyAndDrain","componentGroupingEmissionAndDrains","levelCleanupAndReport","queueAndWorkerClose","finalCleanupAndReport")));
      var nativeTiming=(Map<?,?>)pool.get("qualificationTiming");
      assertEquals(calls,number(nativeTiming,"requests"));assertEquals(calls,number(nativeTiming,"slotWaitCalls"));assertEquals(0,number(nativeTiming,"slotWaitRejections"));
      assertEquals(wkbBytes,number(nativeTiming,"requestWkbBytes"));assertEquals(frameBytes,number(nativeTiming,"requestFrameBytes"));
      assertEquals(sessions.size(),number(nativeTiming,"terminalWorkers"));
      assertEquals(2*calls+2*sessions.size(),number(nativeTiming,"helperVerificationCalls"));
      assertTrue(number(nativeTiming,"helperVerificationNanos")>0);assertTrue(number(nativeTiming,"framedExchangeAndValidationNanos")>0);assertTrue(number(nativeTiming,"slotWaitNanos")>=0);
    }
    var report=new LinkedHashMap<String,Object>();report.put("measurementEnabled",measured);report.put("elapsedNanos",elapsed);report.put("parentCpuNanos",parentCpu);
    report.put("outputFeatures",output.size());report.put("orderedOutputSha256",digest(output));report.put("nativeCalls",calls);report.put("requestWkbBytes",wkbBytes);report.put("requestFrameBytes",frameBytes);
    report.put("join",join);report.put("terminalNativePool",pool);return new Result(output,report);
  }
  private static long number(Map<?,?> map,String key){return ((Number)map.get(key)).longValue();}
  private static void assertSameOutput(List<FeatureCollector.Feature> expected,List<FeatureCollector.Feature> actual) {
    assertEquals(expected.size(),actual.size());
    for(int i=0;i<expected.size();i++) {
      var left=expected.get(i);var right=actual.get(i);assertEquals(left.getLayer(),right.getLayer());
      assertEquals(left.getGeometry(),right.getGeometry());assertEquals(left.getMinZoom(),right.getMinZoom());assertEquals(left.getMaxZoom(),right.getMaxZoom());
      for(int z=0;z<=13;z++)assertEquals(left.getAttrsAtZoom(z),right.getAttrsAtZoom(z));
    }
  }
  private static String digest(List<FeatureCollector.Feature> output) throws Exception {
    var digest=MessageDigest.getInstance("SHA-256");var wkb=new WKBWriter();
    for(var feature:output) {
      byte[] geometry=wkb.write(feature.getGeometry());digest.update(java.nio.ByteBuffer.allocate(4).putInt(geometry.length).array());digest.update(geometry);
      var attributes=new ArrayList<Map<String,Object>>();for(int z=0;z<=13;z++)attributes.add(feature.getAttrsAtZoom(z));
      digest.update(JSON.writeValueAsBytes(List.of(feature.getLayer(),feature.getMinZoom(),feature.getMaxZoom(),attributes)));
    }
    return HexFormat.of().formatHex(digest.digest());
  }
  private static Map<String,Object> ranges(List<Map<String,Object>> trials,String key) {
    var result=new LinkedHashMap<String,Object>();
    for(boolean enabled:new boolean[]{false,true}) {
      long[] values=trials.stream().filter(row->row.get("measurementEnabled").equals(enabled)).mapToLong(row->number(row,key)).sorted().toArray();
      result.put(enabled?"on":"off",Map.of("minimum",values[0],"median",values[values.length/2],"maximum",values[values.length-1]));
    }
    return result;
  }
  private static Fixture disjoint() {
    var input=new ArrayList<Geometry>();for(int i=0;i<1024;i++){double x=(i%32)*100000.0+1000,y=(i/32)*100000.0+1000;input.add(rectangle(x,y,x+1000,y+1000));}
    return new Fixture("small-disjoint",input,1024);
  }
  private static Fixture crossing() {
    var input=new ArrayList<Geometry>();
    for(int i=0;i<192;i++) {
      double x=(i%16)*400000.0+98500,y=(i/16)*400000.0;
      input.add(rectangle(x,y,x+2000,y+1000));input.add(rectangle(x+2000,y,x+4000,y+1000));
    }
    input.add(GEOMETRY.createPolygon(ring(8000000,8000000,20000,1024,false),new LinearRing[]{ring(8000000,8000000,12000,512,true)}));
    return new Fixture("crossing-touching-ring",input,193);
  }
  private static LinearRing ring(double x,double y,double radius,int points,boolean reverse) {
    var coordinates=new Coordinate[points+1];for(int i=0;i<points;i++){double angle=(reverse?-1:1)*2*Math.PI*i/points;coordinates[i]=new Coordinate(x+radius*Math.cos(angle),y+radius*Math.sin(angle));}
    coordinates[points]=new Coordinate(coordinates[0]);return GEOMETRY.createLinearRing(coordinates);
  }
  private static Polygon rectangle(double x,double y,double right,double top){return GEOMETRY.createPolygon(new Coordinate[]{new Coordinate(x,y),new Coordinate(right,y),new Coordinate(right,top),new Coordinate(x,top),new Coordinate(x,y)});}
}
