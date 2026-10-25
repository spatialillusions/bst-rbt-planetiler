package org.releasablebasemaptiles.rbt.runtime;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.util.ByteBufferUtil;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MappedFileRegistryV1Test {
  @TempDir Path temporary;
  private static final String TOKEN="a".repeat(32);
  private final ObjectMapper json=new ObjectMapper();
  private Path registry() {return temporary.resolve("registry");}
  private MappedFileRegistryV1.Session session(long minimum,long timeout) throws IOException {
    Files.createDirectory(registry());
    return new MappedFileRegistryV1.Session(registry(),TOKEN,minimum,timeout);
  }
  private JsonNode snapshot() throws IOException {
    return json.readTree(Files.readString(registry().resolve("registry.json")));
  }
  private FileChannel channel() throws IOException {
    Path data=temporary.resolve("data.bin");
    if(!Files.exists(data))Files.write(data,new byte[131072]);
    return FileChannel.open(data,StandardOpenOption.READ);
  }

  @Test void emptySessionPublishesIdentityAndExactDecimalRevision() throws Exception {
    session(0,1000);
    var state=snapshot();
    assertEquals("rbt-mmap-registry-v1",state.path("schema").asText());
    assertEquals(TOKEN,state.path("token").asText());
    assertEquals(ProcessHandle.current().pid(),state.path("pid").asLong());
    assertEquals("1",state.path("revision").asText());
    assertEquals("idle",state.path("state").asText());
    assertEquals(0,state.path("maps").size());
  }

  @Test void directAddressesAndActualOffsetsSurviveAtomicReplacementAndPositionChanges() throws Exception {
    var owner=session(0,1000);
    try(var input=channel()) {
      var first=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      var second=input.map(FileChannel.MapMode.READ_ONLY,65536,65536);
      try {
        var one=owner.begin(input.size());one.add(first,0,65536);one.commit();
        long revision=Long.parseLong(snapshot().path("revision").asText());
        var two=owner.begin(input.size());two.add(second,65536,65536);two.commit();
        var state=snapshot();
        assertTrue(Long.parseLong(state.path("revision").asText())>revision);
        assertEquals(2,state.path("maps").size());
        assertEquals("65536",state.path("maps").get(1).path("offset").asText());
        assertTrue(Long.parseLong(state.path("maps").get(0).path("base").asText())>0);
        first.position(17);second.limit(12);
        owner.beforeFree(first,second);
        assertEquals("idle",snapshot().path("state").asText());
        assertEquals(0,snapshot().path("maps").size());
      } finally {ByteBufferUtil.free(first,second);}
    }
  }

  @Test void skippedFilesNeverEnterRegistry() throws Exception {
    var owner=session(131073,1000);
    try(var input=channel()) {
      var buffer=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      try {
        var batch=owner.begin(input.size());batch.add(buffer,0,65536);batch.commit();
        assertEquals(0,snapshot().path("maps").size());
      } finally {ByteBufferUtil.free(buffer);}
    }
  }

  @Test void heapWritableMisalignedOutOfRangeAndRepeatedCommitReject() throws Exception {
    var owner=session(0,1000);
    var batch=owner.begin(65536);
    assertThrows(IOException.class,()->batch.add(ByteBuffer.allocate(65536),0,65536));
    assertThrows(IOException.class,()->batch.add(ByteBuffer.allocateDirect(65536),0,65536));
    try(var input=channel()) {
      var buffer=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      try {
        assertThrows(IOException.class,()->batch.add(buffer,1,65536));
        assertThrows(IOException.class,()->batch.add(buffer,0,65535));
        assertThrows(IOException.class,()->batch.add(buffer,65536,65536));
        batch.add(buffer,0,65536);batch.commit();
        assertThrows(IOException.class,batch::commit);
        owner.beforeFree(buffer);
      } finally {ByteBufferUtil.free(buffer);}
    }
  }

  @Test void duplicateLiveAddressFailsSessionAndWritesMarker() throws Exception {
    var owner=session(0,1000);
    try(var input=channel()) {
      var buffer=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      try {
        var first=owner.begin(input.size());first.add(buffer,0,65536);first.commit();
        var again=owner.begin(input.size());again.add(buffer,0,65536);
        assertThrows(IOException.class,again::commit);
        assertEquals("failed",snapshot().path("state").asText());
        assertTrue(Files.exists(registry().resolve("failed.marker")));
        assertThrows(IOException.class,()->owner.begin(input.size()));
      } finally {ByteBufferUtil.free(buffer);}
    }
  }

  @Test void freeWaitsForClaimReleaseAndPublishesRetirementBeforeUnmapping() throws Exception {
    var owner=session(0,5000);
    try(var input=channel();var worker=Executors.newSingleThreadExecutor()) {
      var buffer=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      try {
        var batch=owner.begin(input.size());batch.add(buffer,0,65536);batch.commit();
        String group=snapshot().path("maps").get(0).path("group").asText();
        Path claim=registry().resolve(group+".lease");Files.writeString(claim,TOKEN+"\n");
        var done=worker.submit(()->{owner.beforeFree(buffer);return true;});
        long end=System.nanoTime()+2_000_000_000;
        while(!snapshot().path("maps").get(0).path("state").asText().equals("retiring")) {
          if(System.nanoTime()>end)fail("Retirement not published");
          Thread.sleep(5);
        }
        assertFalse(done.isDone());
        assertEquals(0,buffer.get(0));
        Files.delete(claim);
        assertTrue(done.get(2,TimeUnit.SECONDS));
        assertEquals(0,snapshot().path("maps").size());
      } finally {ByteBufferUtil.free(buffer);}
    }
  }

  @Test void wrongClaimTokenAndReleaseTimeoutFailClosed() throws Exception {
    var owner=session(0,100);
    try(var input=channel()) {
      var buffer=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      try {
        var batch=owner.begin(input.size());batch.add(buffer,0,65536);batch.commit();
        Path claim=registry().resolve(snapshot().path("maps").get(0).path("group").asText()+".lease");
        Files.writeString(claim,"b".repeat(32)+"\n");
        assertThrows(IOException.class,()->owner.beforeFree(buffer));
        assertEquals("failed",snapshot().path("state").asText());
      } finally {ByteBufferUtil.free(buffer);}
    }
  }

  @Test void unreleasedClaimTimesOutWithoutUnmapping() throws Exception {
    var owner=session(0,100);
    try(var input=channel()) {
      var buffer=input.map(FileChannel.MapMode.READ_ONLY,0,65536);
      try {
        var batch=owner.begin(input.size());batch.add(buffer,0,65536);batch.commit();
        Path claim=registry().resolve(snapshot().path("maps").get(0).path("group").asText()+".lease");
        Files.writeString(claim,TOKEN+"\n");
        assertThrows(IOException.class,()->owner.beforeFree(buffer));
        assertEquals(0,buffer.get(0));
        assertEquals("failed",snapshot().path("state").asText());
      } finally {ByteBufferUtil.free(buffer);}
    }
  }

  @Test void freshDirectoryAndSettingsAreMandatory() throws Exception {
    Files.createDirectory(registry());
    assertThrows(IOException.class,()->new MappedFileRegistryV1.Session(registry(),"bad",0,100));
    assertThrows(IOException.class,()->new MappedFileRegistryV1.Session(registry(),TOKEN,-1,100));
    assertThrows(IOException.class,()->new MappedFileRegistryV1.Session(registry(),TOKEN,0,99));
    Files.writeString(registry().resolve("existing"),"keep");
    assertThrows(IOException.class,()->new MappedFileRegistryV1.Session(registry(),TOKEN,0,100));
    assertEquals("keep",Files.readString(registry().resolve("existing")));
  }
}
