package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.geometry.CompletionWorkQueue;

class CompletionWorkQueueTest {
 @Test void aSlowFirstTileDoesNotLeaveOtherWorkersIdleBehindItsCommit() throws Exception {
  var release=new CountDownLatch(1);var started=new CountDownLatch(2);var output=new ArrayList<Integer>();long caller=Thread.currentThread().threadId();
  try(var work=new CompletionWorkQueue<Integer>("completion-control",2,2)){
   work.submit(1,()->{started.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return 1;},output::add);
   work.submit(1,()->{started.countDown();assertTrue(started.await(5,TimeUnit.SECONDS));return 2;},value->{assertEquals(caller,Thread.currentThread().threadId());output.add(value);});
   work.submit(1,()->3,output::add);assertEquals(java.util.List.of(2),output);release.countDown();work.drain();
   assertEquals(Set.of(1,2,3),Set.copyOf(output));var d=work.diagnostics();assertEquals(3L,d.get("completed"));assertEquals(2L,d.get("peakQueuedInputWeight"));assertEquals(2,d.get("peakActiveWorkers"));
  }finally{release.countDown();}
 }
 @Test void failureRejectsFurtherWorkWithoutCommittingItsResult() throws Exception {
  var output=new ArrayList<Integer>();
  try(var work=new CompletionWorkQueue<Integer>("completion-failure",2,10)){
   work.submit(1,()->{throw new IllegalArgumentException("bad tile");},output::add);
   assertThrows(java.util.concurrent.ExecutionException.class,work::drain);assertTrue(output.isEmpty());
   assertThrows(IllegalStateException.class,()->work.submit(1,()->2,output::add));
  }
 }
 @Test void inputCapIsEnforcedBeforeDispatch() throws Exception {
  try(var work=new CompletionWorkQueue<Integer>("completion-cap",2,10)){assertThrows(IllegalArgumentException.class,()->work.submit(11,()->1,value->fail("oversized task ran")));}
 }
}
