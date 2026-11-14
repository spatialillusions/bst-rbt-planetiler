package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RenderSpoolTest {
  @TempDir Path root;
  @Test void globalCapacityBudgetSpillsWithoutChangingBytesOrLeakingReservations()throws Exception {
    var reserved=new AtomicLong();byte[] bytes=new byte[16000];new java.util.Random(42).nextBytes(bytes);
    var first=new RenderSpool(root,reserved,16384,32768);
    var second=new RenderSpool(root,reserved,16384,32768);
    try {
      first.write(bytes,0,8192);assertEquals(8192,reserved.get());
      second.write(bytes);assertTrue(second.onDisk());assertEquals(8192,reserved.get());
      first.write(bytes,8192,7808);assertEquals(16384,reserved.get());
      first.close();second.close();assertFalse(first.onDisk());
      try(var in=first.input()){assertArrayEquals(bytes,in.readAllBytes());}
      try(var in=second.input()){assertArrayEquals(bytes,in.readAllBytes());}
    } finally {first.release();second.release();}
    assertEquals(0,reserved.get());try(var files=java.nio.file.Files.list(root)){assertEquals(0,files.count());}
  }
  @Test void oversizedBatchAndZeroBudgetUseDiskAndPreserveByteOrder()throws Exception {
    for(long budget:new long[]{0,65536}) {
      var reserved=new AtomicLong();var spool=new RenderSpool(root,reserved,budget,8192);
      try {
        var expected=new java.io.ByteArrayOutputStream();
        for(int i=0;i<10000;i++){spool.write(i);expected.write(i);}
        spool.close();assertTrue(spool.onDisk());assertEquals(10000,spool.length());
        try(var input=spool.input()){assertArrayEquals(expected.toByteArray(),input.readAllBytes());}
      } finally {spool.release();}
      assertEquals(0,reserved.get());
    }
  }
}
