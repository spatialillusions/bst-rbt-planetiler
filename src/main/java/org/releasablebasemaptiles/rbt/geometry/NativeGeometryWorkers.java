package org.releasablebasemaptiles.rbt.geometry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import org.locationtech.jts.geom.Geometry;

/** One process-wide native budget shared by MakeValid and union, never multiplied per Java worker. */
public final class NativeGeometryWorkers {
  private NativeGeometryWorkers() {}
  private static Pool instance;
  private static volatile boolean accepting=true;
  private static Map<String,Object> terminal=Map.of("completedCalls",0,"workers",0);
  private static Map<String,Object> sourcePhase;
  private static volatile int landcoverWorkers;
  public static int configuredWorkers() {return Integer.parseInt(System.getProperty("rbt.geometry_native_workers","1"));}
  public static boolean useSharedLandcoverWorkers() {return landcoverWorkers>0 && accepting || configuredWorkers()>1;}
  public static int landcoverWorkerCount() {return landcoverWorkers>0?landcoverWorkers:configuredWorkers();}
  static synchronized void startLandcoverPhase(int workers) throws Exception {
    if (workers<1 || workers>8) throw new IllegalArgumentException("Landcover native workers must be 1..8");
    if (!accepting || landcoverWorkers!=0) throw new IllegalStateException("Native pool cannot enter landcover phase");
    if (instance!=null) instance.sealIdleForTransition();
    close();
    sourcePhase=terminal;
    instance=new Pool(workers);
    landcoverWorkers=workers;
    accepting=true;
  }
  static synchronized Pool pool() {
    if(!accepting)throw new IllegalStateException("Native pool is closed; reset before a new run");
    if(instance==null)instance=new Pool(configuredWorkers());return instance;
  }
  public static Geometry apply(String operation,List<Geometry> input,String context,int maximumVertices) throws Exception {
    return pool().apply(operation,input,context,maximumVertices);
  }
  public static synchronized void close() throws Exception {
    accepting=false;
    if(instance!=null)try{instance.close();}finally{
      terminal=instance.summary();
      // Interrupted/cancelled draining still owns callers and native handles.
      // Keep the closed instance for close/reset retry until retirement completes.
      if(instance.retired)instance=null;
    }
  }
  public static synchronized void reset() throws Exception {
    close();terminal=Map.of("completedCalls",0,"workers",0);sourcePhase=null;landcoverWorkers=0;accepting=true;
  }
  static synchronized Map<String,Object> sourceDiagnostics() {
    return sourcePhase==null ? diagnostics() : sourcePhase;
  }
  public static synchronized Map<String,Object> diagnostics() {
    var current=instance==null?terminal:instance.summary();
    if (sourcePhase==null) return current;
    var summary=new java.util.LinkedHashMap<>(current);
    summary.put("phase","landcover");summary.put("sourcePhase",sourcePhase);
    return summary;
  }

  private static final class Slot {
    volatile NativeLandcoverUnion worker;
    String operation;
  }
  static final class Pool implements AutoCloseable {
    final int count, workerVertices;
    private final boolean sharedLinuxCgroup = JavaWorkerRuntime.enabled() && JavaWorkerRuntime.isLinux();
    private final long memoryCeiling = sharedLinuxCgroup ? JavaWorkerRuntime.framedWorkerMemoryCeiling() :
      JavaWorkerRuntime.FRAMED_WORKER_MEMORY_BYTES;
    final ArrayDeque<Slot> available;
    private final Object lifecycle=new Object();
    private int admitted;
    private volatile boolean closed,retired;
    private final boolean qualificationTiming=Boolean.getBoolean("rbt.landcover_join_qualification");
    private final java.util.concurrent.atomic.LongAdder slotWaitNanos=new java.util.concurrent.atomic.LongAdder(),
      slotWaitCalls=new java.util.concurrent.atomic.LongAdder(),slotWaitRejections=new java.util.concurrent.atomic.LongAdder();
    final List<Slot> slots=new ArrayList<>();
    final List<Map<String,Object>> sessions=new ArrayList<>();
    final AtomicInteger active=new AtomicInteger(),peak=new AtomicInteger();
    // Package-private deterministic lifecycle fixture seam; absent in production.
    volatile java.util.function.Consumer<String> lifecycleObserver;
    private void observe(String event) { var observer=lifecycleObserver;if(observer!=null)observer.accept(event); }
    long completed;
    volatile boolean failed;
    final java.util.concurrent.atomic.AtomicReference<Exception> firstFailure=new java.util.concurrent.atomic.AtomicReference<>();
    Pool(int count) {
      if(count<1 || count>8)throw new IllegalArgumentException("Native worker count must be 1..8; each has a 2-GiB process cap");
      this.count=count;workerVertices=Math.max(2_000_000,Integer.getInteger("rbt.geometry_native_vertices",2_000_000));
      available=new ArrayDeque<>(count);for(int i=0;i<count;i++){var slot=new Slot();slots.add(slot);available.add(slot);}
    }
    Geometry apply(String operation,List<Geometry> input,String context,int maximumVertices) throws Exception {
      if(!List.of("union","make-valid","wagyu-clean").contains(operation)||!operation.equals("union")&&input.size()!=1)throw new IllegalArgumentException("Invalid native operation/input count");
      long vertices=input.stream().mapToLong(Geometry::getNumPoints).sum();
      if(input.isEmpty() || vertices>maximumVertices || maximumVertices>workerVertices)throw new IllegalArgumentException("Native request exceeds caller's vertex budget");
      // Admission and permanent closure share one lock. Include queued callers so
      // close cannot retire slots while a previously admitted call still owns one.
      synchronized(lifecycle){checkOpen();admitted++;}
      long slotWaitStarted=qualificationTiming?System.nanoTime():0;
      Slot slot=null;
      try {
        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.DAYS.toNanos(1);
        synchronized(lifecycle) {
          while(available.isEmpty()) {
            checkOpen();observe("waiting");
            long remaining=deadline-System.nanoTime();
            if(remaining<=0)throw new java.util.concurrent.TimeoutException("Timed out waiting for shared native memory slot");
            java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(lifecycle,remaining);
          }
          checkOpen();slot=available.removeFirst();
          if(qualificationTiming)slotWaitNanos.add(System.nanoTime()-slotWaitStarted);
          int running=active.incrementAndGet();peak.accumulateAndGet(running,Math::max);
        }
        observe("leased");
        synchronized(lifecycle){checkOpen();}
        if(slot.worker==null) {
          // Startup/exchanges never hold lifecycle: close can cancel peers and
          // wake queue waiters even while a worker is starting or processing.
          slot.worker=new NativeLandcoverUnion(Path.of(System.getProperty("rbt.geometry_repair_directory","test-output/geometry-repairs")).resolve("shared-native-pool"),workerVertices,"mixed");
          slot.operation="mixed";
        }
        synchronized(lifecycle){checkOpen();}
        Geometry result=switch(operation) {
          case "union" -> slot.worker.union(input,context);
          case "make-valid" -> slot.worker.makeValid(input.getFirst(),context);
          default -> slot.worker.wagyuClean(input.getFirst(),context);
        };
        if(result.getNumPoints()>maximumVertices)
          throw new NativeLandcoverUnion.OutputBudgetExceeded("output-vertices",result.getNumPoints(),maximumVertices);
        synchronized(this){completed++;}return result;
      } catch(NativeLandcoverUnion.OutputBudgetExceeded error) {
        synchronized(this){completed++;}
        throw error;
      } catch(Exception error) {
        // Queue cancellation/rejection is not a worker failure. Retain the first
        // actual leased-call failure before notifying and aborting peer workers.
        if(slot!=null) {
          firstFailure.compareAndSet(null,error);
          synchronized(lifecycle){failed=true;lifecycle.notifyAll();}
          abortWorkers();
        }
        throw error;
      } finally {
        if(qualificationTiming) {
          slotWaitCalls.increment();
          if(slot==null){slotWaitNanos.add(System.nanoTime()-slotWaitStarted);slotWaitRejections.increment();}
        }
        synchronized(lifecycle) {
          if(slot!=null){active.decrementAndGet();available.addLast(slot);}
          admitted--;lifecycle.notifyAll();
        }
      }
    }
    private void checkOpen() {
      if(closed)throw new IllegalStateException("Native pool is closed; reset before a new run");
      if(failed)throw new IllegalStateException("Shared native pool failed",firstFailure.get());
    }
    private void sealIdleForTransition() {
      synchronized(lifecycle) {
        checkOpen();
        if (admitted!=0) throw new IllegalStateException("Drain admitted native requests before starting the landcover phase");
        closed=true;
      }
    }
    private void abortWorkers() {for(var peer:slots)if(peer.worker!=null)peer.worker.abort();}

    private void retire(Slot slot) throws Exception {
      if(slot.worker!=null) {
        var worker=slot.worker;Exception failure=null;
        try{worker.close();}catch(Exception error){failure=error;}
        try {
          var session=worker.summary();
          if(Boolean.TRUE.equals(session.get("processAlive")))throw new IllegalStateException("Native worker is still alive after close");
          synchronized(this){sessions.add(session);}slot.worker=null;
        } catch(Exception error){if(failure==null)failure=error;else failure.addSuppressed(error);}
        if(failure!=null)throw failure;
      }
    }
    synchronized Map<String,Object> summary() {
      var result=new java.util.LinkedHashMap<>(Map.<String,Object>of("workers",count,"completedCalls",completed,
        "peakConcurrentCalls",peak.get(),"closedSessions",List.copyOf(sessions),"failed",failed,"closed",closed,"retired",retired));
      if (sharedLinuxCgroup) JavaWorkerRuntime.describeMemoryCeiling(result, memoryCeiling);
      else {
        result.put("processMemoryLimitBytesEach", memoryCeiling);
        result.put("maximumNativeProcessCommitBytes", count * memoryCeiling);
      }
      if(!qualificationTiming)return result;
      result.put("qualificationTiming",qualificationSummary());return result;
    }
    private Map<String,Object> qualificationSummary() {
      var totals=new java.util.LinkedHashMap<String,Object>();
      for(String key:List.of("helperVerificationNanos","helperVerificationCalls","framedExchangeAndValidationNanos","requests","requestWkbBytes","requestFrameBytes","nativeReportedRequestNanos"))totals.put(key,0L);
      long cpu=0;int cpuWorkers=0,measuredWorkers=0;
      for(var session:sessions)if(session.get("qualificationTiming") instanceof Map<?,?> timing) {
        measuredWorkers++;
        for(var key:List.copyOf(totals.keySet()))totals.put(key,((Number)totals.get(key)).longValue()+((Number)timing.get(key)).longValue());
        long sample=((Number)timing.get("nativeProcessCpuNanos")).longValue();if(sample>=0){cpu+=sample;cpuWorkers++;}
      }
      totals.put("nativeProcessCpuNanos",cpuWorkers==0?-1:cpu);totals.put("nativeCpuWorkers",cpuWorkers);totals.put("terminalWorkers",measuredWorkers);
      totals.put("slotWaitNanos",slotWaitNanos.sum());totals.put("slotWaitCalls",slotWaitCalls.sum());totals.put("slotWaitRejections",slotWaitRejections.sum());
      totals.put("scope","Slot wait includes admission-to-lease queue/lock waiting and rejected admitted waiters; excludes worker startup and exchange. Native totals include retired worker sessions only, so use after terminal close. Worker wall sums overlap caller phases and each other. Shared-pool totals include other native consumers; request contexts identify landcover calls. CPU samples exclude shutdown; -1 means unavailable.");
      return totals;
    }
    @Override public void close() throws Exception {
      boolean abort;
      synchronized(lifecycle) {
        closed=true;abort=active.get()!=0;
        if(abort)failed=true;
        lifecycle.notifyAll();
      }
      if(abort)abortWorkers();
      // This short deadline follows explicit pool cancellation, never healthy
      // request execution or ordinary idle worker shutdown.
      long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30);
      synchronized(lifecycle) {
        while(admitted!=0) {
          long remaining=deadline-System.nanoTime();
          if(remaining<=0)throw new IllegalStateException("Native calls failed to stop after abort");
          java.util.concurrent.TimeUnit.NANOSECONDS.timedWait(lifecycle,remaining);
        }
      }
      Exception failure=null;for(var slot:slots)try{retire(slot);}catch(Exception error){if(failure==null)failure=error;else failure.addSuppressed(error);}
      retired=slots.stream().allMatch(slot->slot.worker==null);
      if(firstFailure.get()!=null) {
        var original=new java.io.IOException("Native geometry pool failed; first worker failure retained",firstFailure.get());
        if(failure!=null)original.addSuppressed(failure);throw original;
      }
      if(failure!=null)throw failure;
    }
  }
}
