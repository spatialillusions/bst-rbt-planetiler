package org.releasablebasemaptiles.rbt.geometry;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/** Bounded completion-driven CPU tasks. Only use for caller merges that commute. */
public final class CompletionWorkQueue<T> implements AutoCloseable {
  private record Pending<T>(long weight,long deadline,OrderedWorkQueue.Commit<T> commit) {}
  private final ExecutorService executor;
  private final ExecutorCompletionService<T> completion;
  private final Map<Future<T>,Pending<T>> pending=new HashMap<>();
  private final int threads,maximumPending;
  private final long maximumWeight;
  private long weight,peakWeight,submitted,completed;
  private int peakPending;
  private boolean failed;
  private final AtomicInteger active=new AtomicInteger(),peakActive=new AtomicInteger();
  private final LongAdder workerNanos=new LongAdder();
  private final AtomicLong maximumTaskNanos=new AtomicLong();
  public CompletionWorkQueue(String name,int threads,long maximumWeight) {
    if(threads<1||threads>64||maximumWeight<1)throw new IllegalArgumentException("Invalid completion queue budget");
    this.threads=threads;this.maximumWeight=maximumWeight;maximumPending=2*threads;
    executor=Executors.newFixedThreadPool(threads,Thread.ofPlatform().daemon().name(name+"-",0).factory());completion=new ExecutorCompletionService<>(executor);
  }
  private void healthy() throws Exception {
    if(failed)throw new IllegalStateException("Completion queue failed");
    long now=System.nanoTime();
    for(var entry:pending.entrySet())if(!entry.getKey().isDone()&&entry.getValue().deadline<now){failed=true;throw new TimeoutException("CPU task deadline exceeded");}
  }
  public void submit(long inputWeight,Callable<T> operation,OrderedWorkQueue.Commit<T> commit) throws Exception {
    healthy();if(inputWeight<1||inputWeight>maximumWeight)throw new IllegalArgumentException("Work item exceeds completion queue input budget");
    while(!pending.isEmpty()&&(pending.size()>=maximumPending||weight+inputWeight>maximumWeight))commitCompleted();
    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(300);
    var future=completion.submit(()->{
      int running=active.incrementAndGet();peakActive.accumulateAndGet(running,Math::max);long started=System.nanoTime();
      try{if(Thread.currentThread().isInterrupted())throw new InterruptedException("Worker cancelled");return operation.call();}
      finally{long elapsed=System.nanoTime()-started;workerNanos.add(elapsed);maximumTaskNanos.accumulateAndGet(elapsed,Math::max);active.decrementAndGet();}
    });
    pending.put(future,new Pending<>(inputWeight,deadline,commit));weight+=inputWeight;submitted++;
    peakWeight=Math.max(peakWeight,weight);peakPending=Math.max(peakPending,pending.size());
  }
  private void commitCompleted() throws Exception {
    healthy();long deadline=pending.values().stream().mapToLong(Pending::deadline).min().orElseThrow();
    var future=completion.poll(Math.max(1,deadline-System.nanoTime()),TimeUnit.NANOSECONDS);
    if(future==null){failed=true;throw new TimeoutException("No CPU task completed before deadline");}
    var item=pending.remove(future);
    try{item.commit.accept(future.get());weight-=item.weight;completed++;}
    catch(Exception|Error error){future.cancel(true);failed=true;throw error;}
  }
  public void drain() throws Exception {while(!pending.isEmpty())commitCompleted();}
  public Map<String,Object> diagnostics(){
    var result=new java.util.LinkedHashMap<String,Object>();result.put("ordering","completion-driven-caller-merge");result.put("threads",threads);
    result.put("submitted",submitted);result.put("completed",completed);result.put("maximumPendingItems",maximumPending);result.put("peakPendingItems",peakPending);
    result.put("maximumQueuedInputWeight",maximumWeight);result.put("peakQueuedInputWeight",peakWeight);result.put("peakActiveWorkers",peakActive.get());
    result.put("workerWallSeconds",workerNanos.sum()/1e9);result.put("maximumTaskSeconds",maximumTaskNanos.get()/1e9);return result;
  }
  @Override public void close() throws Exception {
    if(failed||!pending.isEmpty()){for(var future:pending.keySet())future.cancel(true);executor.shutdownNow();}else executor.shutdown();
    if(!executor.awaitTermination(30,TimeUnit.SECONDS)){executor.shutdownNow();throw new IllegalStateException("Completion worker did not stop within 30 seconds");}
  }
}
