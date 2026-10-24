package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.geometry.OrderedWorkQueue;

class OrderedWorkQueueTest {
 @Test void parallelExecutionKeepsCallerCommitsOrderedAndBounded() throws Exception {
  var output=new ArrayList<Integer>();long caller=Thread.currentThread().threadId();
  var started=new CountDownLatch(2);
  try(var work=new OrderedWorkQueue<Integer>("test-compute",4,12)) {
   for(int i=0;i<24;i++){int value=i;work.submit(3,()->{started.countDown();assertTrue(started.await(5,TimeUnit.SECONDS));return value;},v->{assertEquals(caller,Thread.currentThread().threadId());output.add(v);});}
   work.drain();assertEquals(java.util.stream.IntStream.range(0,24).boxed().toList(),output);
   var d=work.diagnostics();assertTrue((int)d.get("peakActiveWorkers")>=2);assertTrue((long)d.get("peakQueuedInputWeight")<=12);assertEquals(24L,d.get("completed"));
  }
 }
 @Test void workerFailureNeverCommitsFailedOrLaterItems() throws Exception {
  var output=new ArrayList<Integer>();
  try(var work=new OrderedWorkQueue<Integer>("test-failure",2,100)) {
   work.submit(1,()->1,output::add);work.submit(1,()->{throw new IllegalArgumentException("diagnosed failure");},output::add);work.submit(1,()->3,output::add);
   assertThrows(java.util.concurrent.ExecutionException.class,work::drain);assertEquals(java.util.List.of(1),output);
   assertThrows(IllegalStateException.class,()->work.submit(1,()->4,output::add));
  }
 }
 @Test void rejectsItemsBeyondInputBudget() throws Exception {
  try(var work=new OrderedWorkQueue<Integer>("test-budget",2,10)){assertThrows(IllegalArgumentException.class,()->work.submit(11,()->1,v->{}));}
 }
}
