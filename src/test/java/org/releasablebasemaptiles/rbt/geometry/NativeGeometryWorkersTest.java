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
   assertThrows(IllegalArgumentException.class,()->NativeGeometryWorkers.apply("union",List.of(point),"invalid union input",2_000_000));
   assertThrows(IllegalStateException.class,()->NativeGeometryWorkers.apply("make-valid",List.of(point),"poisoned pool",2_000_000));
   var failure=assertThrows(java.io.IOException.class,NativeGeometryWorkers::close);
   assertTrue(failure.getMessage().contains("first worker failure retained"));
   assertInstanceOf(IllegalArgumentException.class,failure.getCause());
   var summary=NativeGeometryWorkers.diagnostics();assertEquals(true,summary.get("failed"));var sessions=(List<?>)summary.get("closedSessions");assertEquals(1,sessions.size());
   for(var item:sessions){var session=(Map<?,?>)item;assertEquals(false,session.get("processAlive"));assertFalse(ProcessHandle.of(((Number)session.get("pid")).longValue()).map(ProcessHandle::isAlive).orElse(false));}
  }finally {
   NativeGeometryWorkers.close();if(old==null)System.clearProperty("rbt.geometry_native_workers");else System.setProperty("rbt.geometry_native_workers",old);
   if(directory==null)System.clearProperty("rbt.geometry_repair_directory");else System.setProperty("rbt.geometry_repair_directory",directory);
  }
 }
}
