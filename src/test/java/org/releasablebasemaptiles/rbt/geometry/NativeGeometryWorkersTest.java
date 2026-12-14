package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.io.WKTReader;

class NativeGeometryWorkersTest {
 @Test void wagyuUnionAndMakeValidShareTheSameTwoProcesses() throws Exception {
  var saved=new HashMap<String,String>();for(String key:List.of("rbt.military_cleaner","rbt.geometry_native_workers","rbt.geometry_repair_directory"))saved.put(key,System.getProperty(key));
  System.setProperty("rbt.military_cleaner","wagyu");System.setProperty("rbt.geometry_native_workers","2");System.setProperty("rbt.geometry_repair_directory","test-output/wagyu-shared-pool-tests/"+UUID.randomUUID());NativeGeometryWorkers.reset();
  try {
   var reader=new WKTReader();var shape=reader.read("POLYGON((0 0,8 0,8 8,0 8,0 0))");
   var first=new CountDownLatch(2);
   try(var executor=Executors.newFixedThreadPool(4)) {
    var tasks=new ArrayList<Future<Geometry>>();
    for(int i=0;i<8;i++){String operation=i%2==0?"wagyu-clean":"union";tasks.add(executor.submit(()->{first.countDown();assertTrue(first.await(5,TimeUnit.SECONDS));return NativeGeometryWorkers.apply(operation,List.of(shape),"mixed-original-kernel",2_000_000);}));}
    for(var task:tasks)assertTrue(shape.equalsTopo(task.get()));
   }
   assertTrue(NativeGeometryWorkers.apply("make-valid",List.of(reader.read("POLYGON((0 0,8 8,8 0,0 8,0 0))")),"repair-in-same-pool",2_000_000).isValid());
   NativeGeometryWorkers.close();var summary=NativeGeometryWorkers.diagnostics();assertEquals(9L,summary.get("completedCalls"));assertEquals(2,summary.get("peakConcurrentCalls"));
   var sessions=(List<?>)summary.get("closedSessions");assertEquals(2,sessions.size());
   for(var item:sessions){var session=(Map<?,?>)item;assertEquals(false,session.get("processAlive"));var worker=(com.fasterxml.jackson.databind.JsonNode)session.get("worker");assertEquals(2L*1024*1024*1024,worker.path("processMemoryLimitBytes").asLong());assertTrue(worker.path("operations").toString().contains("wagyu-clean"));}
  } finally {NativeGeometryWorkers.close();saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
 }
 @Test void unionAndRepairShareTwoSlotsAndPreserveSerialWkb() throws Exception {
  String old=System.getProperty("rbt.geometry_native_workers"),directory=System.getProperty("rbt.geometry_repair_directory");
  var root=Path.of("test-output/native-shared-pool-tests/"+UUID.randomUUID());
  System.setProperty("rbt.geometry_native_workers","2");System.setProperty("rbt.geometry_repair_directory",root.toString());NativeGeometryWorkers.reset();
  var reader=new WKTReader();var polygons=List.of(reader.read("POLYGON((0 0,2 0,2 2,0 2,0 0))"),reader.read("POLYGON((1 0,3 0,3 2,1 2,1 0))"));
  try {
   byte[] expected;
   try(var serial=new NativeLandcoverUnion(root.resolve("reference"),2_000_000)){expected=new WKBWriter().write(serial.union(polygons,"serial reference"));}
   var first=new CountDownLatch(2);
   try(var executor=Executors.newFixedThreadPool(4)) {
    var futures=new ArrayList<Future<byte[]>>();
    for(int i=0;i<8;i++)futures.add(executor.submit(()->{first.countDown();assertTrue(first.await(5,TimeUnit.SECONDS));return new WKBWriter().write(NativeGeometryWorkers.apply("union",polygons,"parallel union",2_000_000));}));
    for(var future:futures)assertArrayEquals(expected,future.get());
   }
   Geometry invalid=reader.read("POLYGON((0 0,2 2,2 0,0 2,0 0))");
   var fixed=NativeGeometryWorkers.apply("make-valid",List.of(invalid),"operation switch",2_000_000);assertTrue(fixed.isValid());
   assertArrayEquals(expected,new WKBWriter().write(NativeGeometryWorkers.apply("union",polygons,"switch back",2_000_000)));
   NativeGeometryWorkers.close();var summary=NativeGeometryWorkers.diagnostics();assertEquals(10L,summary.get("completedCalls"));assertTrue((int)summary.get("peakConcurrentCalls")<=2);assertTrue((int)summary.get("peakConcurrentCalls")>1);
   var sessions=(List<?>)summary.get("closedSessions");assertEquals(2,sessions.size());for(var item:sessions)assertEquals(false,((Map<?,?>)item).get("processAlive"));
  } finally {
   NativeGeometryWorkers.close();if(old==null)System.clearProperty("rbt.geometry_native_workers");else System.setProperty("rbt.geometry_native_workers",old);
   if(directory==null)System.clearProperty("rbt.geometry_repair_directory");else System.setProperty("rbt.geometry_repair_directory",directory);
  }
 }
 @Test void failurePoisonsThePoolAndClosesEveryNativeChild() throws Exception {
  String old=System.getProperty("rbt.geometry_native_workers"),directory=System.getProperty("rbt.geometry_repair_directory");
  var root=Path.of("test-output/native-shared-pool-failure-tests/"+UUID.randomUUID());
  System.setProperty("rbt.geometry_native_workers","2");System.setProperty("rbt.geometry_repair_directory",root.toString());NativeGeometryWorkers.reset();
  try {
   var point=new WKTReader().read("POINT(0 0)");
   var original=assertThrows(IllegalArgumentException.class,()->NativeGeometryWorkers.apply("union",List.of(point),"invalid union input",2_000_000));
   assertThrows(IllegalStateException.class,()->NativeGeometryWorkers.apply("make-valid",List.of(point),"poisoned pool",2_000_000));
   var failure=assertThrows(java.io.IOException.class,NativeGeometryWorkers::close);
   assertTrue(failure.getMessage().contains("first worker failure retained"));
   assertInstanceOf(IllegalArgumentException.class,failure.getCause());assertSame(original,failure.getCause());
   var summary=NativeGeometryWorkers.diagnostics();assertEquals(true,summary.get("failed"));var sessions=(List<?>)summary.get("closedSessions");assertEquals(1,sessions.size());
   for(var item:sessions){var session=(Map<?,?>)item;assertEquals(false,session.get("processAlive"));assertFalse(ProcessHandle.of(((Number)session.get("pid")).longValue()).map(ProcessHandle::isAlive).orElse(false));}
  }finally {
   NativeGeometryWorkers.close();if(old==null)System.clearProperty("rbt.geometry_native_workers");else System.setProperty("rbt.geometry_native_workers",old);
   if(directory==null)System.clearProperty("rbt.geometry_repair_directory");else System.setProperty("rbt.geometry_repair_directory",directory);
  }
 }
 @Test void landcoverPhaseRetiresSourceSessionsBeforeStartingFourDeterministicWorkers() throws Exception {
  try (var fixture=new LifecycleFixture()) {
   var input=List.of(fixture.shape);
   byte[] expected=new WKBWriter().write(NativeGeometryWorkers.apply("union",input,"ingestion",2_000_000));
   var old=NativeGeometryWorkers.pool();
   NativeGeometryWorkers.startLandcoverPhase(4);
   assertTerminal(old.summary());
   assertThrows(IllegalStateException.class, ()->old.apply("union",input,"stale source lease",2_000_000));
   assertNotSame(old,NativeGeometryWorkers.pool());
   assertEquals(1,NativeGeometryWorkers.configuredWorkers());
   assertEquals(4,NativeGeometryWorkers.landcoverWorkerCount());
   assertTrue(NativeGeometryWorkers.useSharedLandcoverWorkers());
   var leased=new CountDownLatch(4);
   var release=new CountDownLatch(1);
   NativeGeometryWorkers.pool().lifecycleObserver=event->{if(event.equals("leased")){leased.countDown();await(release);}};
   try (var executor=Executors.newFixedThreadPool(4)) {
    var jobs=new ArrayList<Future<byte[]>>();
    for (int i=0;i<4;i++) jobs.add(executor.submit(()->new WKBWriter().write(
      NativeGeometryWorkers.apply("union",input,"landcover phase",2_000_000))));
    try { assertTrue(leased.await(10,TimeUnit.SECONDS)); }
    finally { release.countDown(); }
    for (var job:jobs) assertArrayEquals(expected,job.get(20,TimeUnit.SECONDS));
   }
   NativeGeometryWorkers.close();
   var summary=NativeGeometryWorkers.diagnostics();
   assertEquals(4,summary.get("peakConcurrentCalls"));
   assertEquals(4L,summary.get("completedCalls"));
   assertEquals(4,((List<?>)summary.get("closedSessions")).size());
   assertEquals(1L,NativeGeometryWorkers.sourceDiagnostics().get("completedCalls"));
   assertEquals("landcover",summary.get("phase"));
   assertTerminal(summary);
   assertTerminal(NativeGeometryWorkers.sourceDiagnostics());
  } finally { NativeGeometryWorkers.reset(); }
 }
 @org.junit.jupiter.api.RepeatedTest(3) void staleCallerCannotRestartADetachedClosedPool() throws Exception {
  try(var fixture=new LifecycleFixture()) {
   var stale=NativeGeometryWorkers.pool();
   var lookedUp=new CountDownLatch(1);var proceed=new CountDownLatch(1);
   try(var executor=Executors.newSingleThreadExecutor()) {
    var caller=executor.submit(()->{lookedUp.countDown();await(proceed);return stale.apply("union",List.of(fixture.shape),"stale lookup",2_000_000);});
    try {
     assertTrue(lookedUp.await(5,TimeUnit.SECONDS));NativeGeometryWorkers.close();proceed.countDown();
     var failure=assertThrows(ExecutionException.class,()->caller.get(10,TimeUnit.SECONDS));
     assertInstanceOf(IllegalStateException.class,failure.getCause());
     assertEquals(0L,stale.summary().get("completedCalls"));
     assertTrue(((List<?>)stale.summary().get("closedSessions")).isEmpty(),"No worker may start after idle close");
    } finally {proceed.countDown();try{caller.get(10,TimeUnit.SECONDS);}catch(ExecutionException expected){}stale.close();}
   }
   fixture.assertFreshReset();
  }
 }
 @org.junit.jupiter.api.RepeatedTest(3) void closeWakesQueuedCallerBeforeTheLeasedCallerReturns() throws Exception {
  try(var fixture=new LifecycleFixture()) {
   // Start the packaged worker before pausing the real leased-call path.
   NativeGeometryWorkers.apply("union",List.of(fixture.shape),"warm before close",2_000_000);
   var pool=NativeGeometryWorkers.pool();var leased=new CountDownLatch(1);var release=new CountDownLatch(1);var queued=new CountDownLatch(1);
   pool.lifecycleObserver=event->{if(event.equals("leased")){leased.countDown();await(release);}else if(leased.getCount()==0)queued.countDown();};
   try(var executor=Executors.newFixedThreadPool(3)) {
    var first=executor.submit(()->pool.apply("union",List.of(fixture.shape),"leased during close",2_000_000));
    assertTrue(leased.await(5,TimeUnit.SECONDS));
    var second=executor.submit(()->pool.apply("union",List.of(fixture.shape),"queued during close",2_000_000));
    assertTrue(queued.await(5,TimeUnit.SECONDS));
    var closing=executor.submit(()->{NativeGeometryWorkers.close();return null;});
    try {
     var failure=assertThrows(ExecutionException.class,()->second.get(2,TimeUnit.SECONDS));
     assertInstanceOf(IllegalStateException.class,failure.getCause());
     assertEquals(1L,pool.summary().get("completedCalls"),"Queued call must never exchange with a worker");
    } finally {
     release.countDown();pool.lifecycleObserver=null;
     assertThrows(ExecutionException.class,()->first.get(10,TimeUnit.SECONDS));
     assertThrows(ExecutionException.class,()->closing.get(10,TimeUnit.SECONDS));
     assertTerminal(pool.summary());
    }
   }
   fixture.assertFreshReset();
  }
 }
 @org.junit.jupiter.api.RepeatedTest(3) void interruptedCloseRetainsPoolUntilCallersAndWorkersRetire() throws Exception {
  try(var fixture=new LifecycleFixture()) {
   NativeGeometryWorkers.apply("union",List.of(fixture.shape),"warm interrupted close",2_000_000);
   var pool=NativeGeometryWorkers.pool();var leased=new CountDownLatch(1);var release=new CountDownLatch(1);
   pool.lifecycleObserver=event->{if(event.equals("leased")){leased.countDown();await(release);}};
   try(var executor=Executors.newFixedThreadPool(2)) {
    var caller=executor.submit(()->pool.apply("union",List.of(fixture.shape),"held through interrupted close",2_000_000));
    try {
     assertTrue(leased.await(5,TimeUnit.SECONDS));
     var closer=executor.submit(()->{Thread.currentThread().interrupt();NativeGeometryWorkers.close();return null;});
     assertInstanceOf(InterruptedException.class,assertThrows(ExecutionException.class,()->closer.get(5,TimeUnit.SECONDS)).getCause());
     assertThrows(IllegalStateException.class,()->NativeGeometryWorkers.apply("union",List.of(fixture.shape),"rejected while unretired",2_000_000));
     // A reset must retry the retained pool; it cannot admit a replacement while
     // the prior leased caller and worker are still owned by interrupted close.
     var reset=executor.submit(()->{Thread.currentThread().interrupt();NativeGeometryWorkers.reset();return null;});
     assertInstanceOf(InterruptedException.class,assertThrows(ExecutionException.class,()->reset.get(5,TimeUnit.SECONDS)).getCause());
     assertThrows(IllegalStateException.class,()->NativeGeometryWorkers.apply("union",List.of(fixture.shape),"still rejected after interrupted reset",2_000_000));
    } finally {
     release.countDown();pool.lifecycleObserver=null;
     assertThrows(ExecutionException.class,()->caller.get(10,TimeUnit.SECONDS));
     // Direct retry also cleans up the intentionally failing pre-fix fixture.
     try{pool.close();}catch(java.io.IOException expected){}
     try{NativeGeometryWorkers.close();}catch(java.io.IOException expected){}
     assertTerminal(pool.summary());
    }
   }
   fixture.assertFreshReset();
  }
 }
 private static void await(CountDownLatch latch) {
  try {if(!latch.await(10,TimeUnit.SECONDS))throw new AssertionError("Lifecycle fixture latch timed out");}
  catch(InterruptedException error){Thread.currentThread().interrupt();throw new AssertionError(error);}
 }
 private static void assertTerminal(Map<String,Object> summary) {
  var sessions=(List<?>)summary.get("closedSessions");assertFalse(sessions.isEmpty());
  for(var item:sessions){var session=(Map<?,?>)item;assertEquals(false,session.get("processAlive"));assertFalse(ProcessHandle.of(((Number)session.get("pid")).longValue()).map(ProcessHandle::isAlive).orElse(false));}
 }
 private static final class LifecycleFixture implements AutoCloseable {
  final Map<String,String> saved=new HashMap<>();
  final Geometry shape;
  LifecycleFixture() throws Exception {
   for(String key:List.of("rbt.geometry_native_workers","rbt.geometry_repair_directory"))saved.put(key,System.getProperty(key));
   System.setProperty("rbt.geometry_native_workers","1");System.setProperty("rbt.geometry_repair_directory","test-output/native-shared-pool-lifecycle-tests/"+UUID.randomUUID());
   NativeGeometryWorkers.reset();shape=new WKTReader().read("POLYGON((0 0,1 0,1 1,0 1,0 0))");
  }
  void assertFreshReset() throws Exception {
   NativeGeometryWorkers.reset();assertTrue(shape.equalsTopo(NativeGeometryWorkers.apply("union",List.of(shape),"fresh reset",2_000_000)));NativeGeometryWorkers.close();assertTerminal(NativeGeometryWorkers.diagnostics());
  }
  @Override public void close() throws Exception {try{NativeGeometryWorkers.close();}finally{saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}}
 }

}
