package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/** Bounded CPU work with caller-thread, submission-order commits. No SQLite/collector sharing. */
public final class OrderedWorkQueue<T> implements AutoCloseable {
  @FunctionalInterface public interface Commit<T> { void accept(T value) throws Exception; }
  private record Pending<T>(long weight, long deadline, Future<T> future, Commit<T> commit) {}
  private final ExecutorService executor;
  private final ArrayDeque<Pending<T>> pending = new ArrayDeque<>();
  private final int threads, maximumPending;
  private final long maximumWeight, taskNanos;
  private long weight, peakWeight, submitted, completed;
  private int peakPending;
  private boolean failed;
  private final AtomicInteger active = new AtomicInteger(), peakActive = new AtomicInteger();
  private final LongAdder workerNanos = new LongAdder();
  private final java.util.concurrent.atomic.AtomicLong maximumTaskNanos = new java.util.concurrent.atomic.AtomicLong();

  public OrderedWorkQueue(String name, int threads, long maximumWeight) {
    this(name, threads, maximumWeight, 86400);
  }
  public OrderedWorkQueue(String name, int threads, long maximumWeight, int taskSeconds) {
    if(threads<1 || threads>64 || maximumWeight<1 || taskSeconds<1 || taskSeconds>604800)
      throw new IllegalArgumentException("Invalid bounded worker/weight/deadline budget");
    this.threads=threads;this.maximumPending=threads*2;this.maximumWeight=maximumWeight;
    taskNanos=TimeUnit.SECONDS.toNanos(taskSeconds);
    executor=Executors.newFixedThreadPool(threads,Thread.ofPlatform().daemon().name(name+"-",0).factory());
  }
  public void submit(long inputWeight, Callable<T> operation, Commit<T> commit) throws Exception {
    if(failed)throw new IllegalStateException("Worker queue has failed");
    if(inputWeight<1 || inputWeight>maximumWeight)throw new IllegalArgumentException("Work item exceeds queue input budget: "+inputWeight);
    while(!pending.isEmpty() && (pending.size()>=maximumPending || weight+inputWeight>maximumWeight))commitFirst();
    long deadline=System.nanoTime()+taskNanos;
    var future=executor.submit(()->{
      int running=active.incrementAndGet();peakActive.accumulateAndGet(running,Math::max);long started=System.nanoTime();
      try {if(Thread.currentThread().isInterrupted())throw new InterruptedException("Worker cancelled");return operation.call();}
      finally {long elapsed=System.nanoTime()-started;workerNanos.add(elapsed);maximumTaskNanos.accumulateAndGet(elapsed,Math::max);active.decrementAndGet();}
    });
    pending.addLast(new Pending<>(inputWeight,deadline,future,commit));weight+=inputWeight;submitted++;
    peakWeight=Math.max(peakWeight,weight);peakPending=Math.max(peakPending,pending.size());
  }
  private void commitFirst() throws Exception {
    var item=pending.removeFirst();
    try {
      T result=item.future.get(Math.max(1,item.deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
      item.commit.accept(result);completed++;weight-=item.weight;
    } catch(Exception | Error error) {item.future.cancel(true);failed=true;throw error;}
  }
  public void drain() throws Exception {while(!pending.isEmpty())commitFirst();}
  public Map<String,Object> diagnostics() {
    return Map.of("threads",threads,"submitted",submitted,"completed",completed,"peakPendingItems",peakPending,
      "maximumPendingItems",maximumPending,"peakQueuedInputWeight",peakWeight,"maximumQueuedInputWeight",maximumWeight,
      "peakActiveWorkers",peakActive.get(),"workerWallSeconds",workerNanos.sum()/1e9,"maximumTaskSeconds",maximumTaskNanos.get()/1e9);
  }
  @Override public void close() throws Exception {
    if(!pending.isEmpty() || failed) {for(var item:pending)item.future.cancel(true);executor.shutdownNow();}
    else executor.shutdown();
    if(!executor.awaitTermination(30,TimeUnit.SECONDS)) {
      executor.shutdownNow();throw new IllegalStateException("Worker did not stop within 30 seconds; enclosing process guard must terminate this failed run");
    }
  }
}
