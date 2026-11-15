package org.releasablebasemaptiles.rbt.geometry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import org.locationtech.jts.geom.Geometry;

/** One process-wide native budget shared by MakeValid and union, never multiplied per Java worker. */
public final class NativeGeometryWorkers {
  private NativeGeometryWorkers() {}
  private static Pool instance;
  private static boolean accepting=true;
  private static Map<String,Object> terminal=Map.of("completedCalls",0,"workers",0);
  public static int configuredWorkers() {return Integer.parseInt(System.getProperty("rbt.geometry_native_workers","1"));}
  private static synchronized Pool pool() {
    if(!accepting)throw new IllegalStateException("Native pool is closed; reset before a new run");
    if(instance==null)instance=new Pool(configuredWorkers());return instance;
  }
  public static Geometry apply(String operation,List<Geometry> input,String context,int maximumVertices) throws Exception {
    return pool().apply(operation,input,context,maximumVertices);
  }
  public static synchronized void close() throws Exception {
    accepting=false;
    if(instance!=null)try{instance.close();}finally{terminal=instance.summary();instance=null;}
  }
  public static synchronized void reset() throws Exception {close();terminal=Map.of("completedCalls",0,"workers",0);accepting=true;}
  public static synchronized Map<String,Object> diagnostics() {return instance==null?terminal:instance.summary();}

  private static final class Slot {
    volatile NativeLandcoverUnion worker;
    String operation;
  }
  private static final class Pool implements AutoCloseable {
    final int count, workerVertices;
    final ArrayBlockingQueue<Slot> available;
    final List<Slot> slots=new ArrayList<>();
    final List<Map<String,Object>> sessions=new ArrayList<>();
    final AtomicInteger active=new AtomicInteger(),peak=new AtomicInteger();
    long completed;
    volatile boolean failed;
    final java.util.concurrent.atomic.AtomicReference<Exception> firstFailure=new java.util.concurrent.atomic.AtomicReference<>();
    Pool(int count) {
      if(count<1 || count>8)throw new IllegalArgumentException("Native worker count must be 1..8; each has a 2-GiB process cap");
      this.count=count;workerVertices=Math.max(2_000_000,Integer.getInteger("rbt.geometry_native_vertices",2_000_000));
      available=new ArrayBlockingQueue<>(count);for(int i=0;i<count;i++){var slot=new Slot();slots.add(slot);available.add(slot);}
    }
    Geometry apply(String operation,List<Geometry> input,String context,int maximumVertices) throws Exception {
      if(!List.of("union","make-valid","wagyu-clean").contains(operation)||!operation.equals("union")&&input.size()!=1)throw new IllegalArgumentException("Invalid native operation/input count");
      if(failed)throw new IllegalStateException("Shared native pool failed");
      long vertices=input.stream().mapToLong(Geometry::getNumPoints).sum();
      if(input.isEmpty() || vertices>maximumVertices || maximumVertices>workerVertices)throw new IllegalArgumentException("Native request exceeds caller's vertex budget");
      Slot slot=available.poll(86400,java.util.concurrent.TimeUnit.SECONDS);
      if(slot==null)throw new java.util.concurrent.TimeoutException("Timed out waiting for shared native memory slot");
      int running=active.incrementAndGet();peak.accumulateAndGet(running,Math::max);
      try {
        if(failed)throw new IllegalStateException("Shared native pool failed");
        if(slot.worker==null) {
          slot.worker=new NativeLandcoverUnion(Path.of(System.getProperty("rbt.geometry_repair_directory","test-output/geometry-repairs")).resolve("shared-native-pool"),workerVertices,"mixed");
          slot.operation="mixed";
        }
        if(failed){slot.worker.abort();throw new IllegalStateException("Native pool closed during worker startup");}
        Geometry result=switch(operation) {
          case "union" -> slot.worker.union(input,context);
          case "make-valid" -> slot.worker.makeValid(input.getFirst(),context);
          default -> slot.worker.wagyuClean(input.getFirst(),context);
        };
        if(result.getNumPoints()>maximumVertices)throw new IllegalStateException("Native output exceeds caller's vertex budget");
        synchronized(this){completed++;}return result;
      } catch(Exception error){firstFailure.compareAndSet(null,error);failed=true;for(var peer:slots)if(peer.worker!=null)peer.worker.abort();throw error;}
      finally{active.decrementAndGet();available.add(slot);}
    }
    private void retire(Slot slot) throws Exception {
      if(slot.worker!=null){var worker=slot.worker;slot.worker=null;try{worker.close();}finally{synchronized(this){sessions.add(worker.summary());}}}
    }
    synchronized Map<String,Object> summary() {return Map.of("workers",count,"processMemoryLimitBytesEach",2L*1024*1024*1024,"maximumNativeProcessCommitBytes",count*2L*1024*1024*1024,"completedCalls",completed,"peakConcurrentCalls",peak.get(),"closedSessions",List.copyOf(sessions),"failed",failed);}
    @Override public void close() throws Exception {
      if(active.get()!=0) {
        failed=true;for(var slot:slots)if(slot.worker!=null)slot.worker.abort();
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
        while(active.get()!=0&&System.nanoTime()<deadline)Thread.sleep(10);
        if(active.get()!=0)throw new IllegalStateException("Native calls failed to stop after abort");
      }
      Exception failure=null;for(var slot:slots)try{retire(slot);}catch(Exception error){if(failure==null)failure=error;else failure.addSuppressed(error);}
      if(firstFailure.get()!=null) {
        var original=new java.io.IOException("Native geometry pool failed; first worker failure retained",firstFailure.get());
        if(failure!=null)original.addSuppressed(failure);throw original;
      }
      if(failure!=null)throw failure;
    }
  }
}
