package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.*;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BoundedPmtilesTest {
  @TempDir Path root;
  private static final ObjectMapper JSON=new ObjectMapper();
  @Test void knownHilbertAddressesAndTmsFlip() throws Exception {
    assertEquals(0,DirectPmtilesFormat.id(0,0,0));
    assertEquals(1,DirectPmtilesFormat.id(1,0,1));
    assertEquals(2,DirectPmtilesFormat.id(1,0,0));
    assertEquals(3,DirectPmtilesFormat.id(1,1,0));
    assertEquals(4,DirectPmtilesFormat.id(1,1,1));
    assertEquals(5,DirectPmtilesFormat.id(2,0,3));
    assertThrows(IOException.class,()->DirectPmtilesFormat.id(13,8192,0));
  }
  @Test void rawGzipEmptyAndExactCollisionChecksPreserveEveryAddress() throws Exception {
    byte[] a={1,2,3},b={3,2,1},g=DirectPmtilesFormat.gzip(b),emptyGz=DirectPmtilesFormat.gzip(new byte[0]);
    var metadata=JSON.createObjectNode().put("format","pbf").put("scheme","tms").put("json","{\"vector_layers\":[]}")
      .put("bounds","4,53,34,72").put("center","19,62,5").put("attribution","test");
    Path out=root.resolve("a.pmtiles"),scratch=root.resolve("scratch");
    var result=BoundedPmtiles.write(out,scratch,metadata,0,sink->{
      sink.put(13,8191,8191,emptyGz);
      sink.put(1,1,1,b);sink.put(1,1,0,a);sink.put(1,0,0,a);sink.put(1,0,1,g);
      sink.put(0,0,0,new byte[0]);
    },data->new byte[]{42});
    assertEquals(6L,result.get("sourceTiles"));assertEquals(5L,result.get("addressedTiles"));
    assertEquals(4L,result.get("tileContents"));assertEquals(4L,result.get("tileEntries"));
    assertFalse(Files.exists(scratch));
    try(var reader=new DirectPmtilesReader(out)){
      assertNull(reader.tile(0));assertArrayEquals(g,reader.tile(1));
      assertArrayEquals(a,DirectPmtilesReader.inflate(reader.tile(2),3));assertArrayEquals(reader.tile(2),reader.tile(3));
      assertArrayEquals(b,DirectPmtilesReader.inflate(reader.tile(4),3));assertArrayEquals(emptyGz,reader.tile(DirectPmtilesFormat.id(13,8191,8191)));
      assertEquals(1,reader.minZoom);assertEquals(13,reader.maxZoom);assertEquals(5,reader.centerZoom);
      assertArrayEquals(new int[]{40000000,530000000,340000000,720000000},reader.bounds);
      assertTrue(reader.metadata.path("vector_layers").isArray());assertFalse(reader.metadata.has("scheme"));
    }
    try(var damage=new RandomAccessFile(out.toFile(),"rw")){damage.seek(8);damage.writeLong(0);}
    assertThrows(IOException.class,()->new DirectPmtilesReader(out));
  }
  @Test void irregularAddressesUseLeavesAndSurviveReordering() throws Exception {
    var metadata=JSON.createObjectNode().put("format","pbf");
    Path out=root.resolve("leaf.pmtiles");
    BoundedPmtiles.write(out,root.resolve("scratch"),metadata,0,sink->{
      for(int x=69;x>=0;x--)for(int y=30;y>=0;y--)sink.put(8,x,y,new byte[]{(byte)x,(byte)y});
    });
    try(var reader=new DirectPmtilesReader(out)){
      assertTrue(reader.leafBytes>0);assertEquals(2170,reader.addressed);
      for(int x=0;x<70;x+=3)for(int y=0;y<=30;y+=2)
        assertArrayEquals(new byte[]{(byte)x,(byte)y},DirectPmtilesReader.inflate(reader.tile(DirectPmtilesFormat.id(8,x,y)),2));
      assertNull(reader.tile(DirectPmtilesFormat.id(8,70,0)));
    }
  }
  @Test void failedProducerOrConflictCannotCompleteOutput() throws Exception {
    var metadata=JSON.createObjectNode().put("format","pbf");
    Path out=root.resolve("staged.pmtiles"),scratch=root.resolve("failed-scratch");
    assertThrows(IOException.class,()->BoundedPmtiles.write(out,scratch,metadata,0,sink->{
      sink.put(0,0,0,new byte[]{2});throw new IOException("fixture stop");
    }));
    assertTrue(Files.exists(scratch));assertThrows(IOException.class,()->new DirectPmtilesReader(out));
    byte[] original=Files.readAllBytes(out);
    assertThrows(FileAlreadyExistsException.class,()->BoundedPmtiles.write(out,root.resolve("different"),metadata,0,sink->{}));
    assertTrue(Arrays.equals(original,Files.readAllBytes(out)));assertFalse(Files.exists(root.resolve("different")));
    BoundedPmtiles.write(root.resolve("retry.pmtiles"),root.resolve("retry"),metadata,0,sink->sink.put(0,0,0,new byte[]{2}));
  }
}
