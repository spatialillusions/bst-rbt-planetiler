package com.onthegomap.planetiler.collection;

import com.carrotsearch.hppc.ByteArrayList;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.util.ByteBufferUtil;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

/** Read-only DIAGNOSTIC hydration. Original SDK getter bytecode is unchanged.
 * Constructors touch fresh disposable paths only. Never use writing factories
 * on retained inputs. Not a supported restart mechanism for production builds.
 */
public final class ReadonlyNodeReplayV1 implements AutoCloseable {
  private final LongLongMap map;
  private final Path scratch;
  private ReadonlyNodeReplayV1(LongLongMap map,Path scratch) {this.map=map;this.scratch=scratch;}
  public long get(long key) {return map.get(key);}
  public void close() throws IOException {map.close();}

  public static void verifySdk(Path manifest) throws Exception {
    var json=new ObjectMapper().readTree(manifest.toFile());
    for(var fields=json.path("classes").properties().iterator();fields.hasNext();) {
      var item=fields.next();String name=item.getKey()+".class";
      try(var in=ReadonlyNodeReplayV1.class.getResourceAsStream(name)) {
        if(in==null || !HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()))
            .equals(item.getValue().asText()))throw new IOException("Unqualified SDK class: "+name);
      }
    }
    if(json.path("classes").size()!=10)throw new IOException("Incomplete SDK getter/storage contract");
  }

  private static Field field(Class<?> type,String name) throws Exception {
    var field=type.getDeclaredField(name);field.setAccessible(true);return field;
  }
  private static Path fresh(Path root,String name) throws IOException {
    Path result=root.resolve(name);
    if(!result.normalize().startsWith(root))throw new IOException("Disposable path escaped root");
    Files.createFile(result);return result;
  }
  private static void input(Path source,Path scratch) throws IOException {
    if(!Files.isRegularFile(source)||source.toRealPath().startsWith(scratch))throw new IOException("Input overlaps mutable scratch");
  }
  private static void attach(AppendStoreMmap store,Path source) throws Exception {
    store.outputStream.close();long bytes=Files.size(source);
    if(bytes%8!=0 && store instanceof AppendStoreMmap.Longs || bytes%4!=0)
      throw new IOException("Truncated primitive input");
    FileChannel channel=FileChannel.open(source,StandardOpenOption.READ);
    try {
      var segments=ByteBufferUtil.mapFile(channel,bytes,store.segmentBytes,false);
      store.outIdx=bytes;
      field(AppendStoreMmap.class,"channel").set(store,channel);
      field(AppendStoreMmap.class,"segments").set(store,segments);
    } catch(Throwable error) {channel.close();throw error;}
  }
  private static AppendStoreMmap.Longs longs(Path source,Path scratch,String name) throws Exception {
    input(source,scratch);
    var result=new AppendStoreMmap.Longs(fresh(scratch,name),false);attach(result,source);return result;
  }
  private static AppendStoreMmap.Ints ints(Path source,Path scratch,String name) throws Exception {
    input(source,scratch);
    var result=new AppendStoreMmap.Ints(fresh(scratch,name),false);attach(result,source);return result;
  }

  private static void read(FileChannel input,ByteBuffer buffer,long start) throws IOException {
    while(buffer.hasRemaining()) {
      int count=input.read(buffer,start+buffer.position());
      if(count<0)throw new IOException("Short read of immutable index");
      if(count==0)Thread.onSpinWait();
    }
    buffer.clear();
  }
  private static void loadOffsets(AppendStoreRam.Longs target,Path source,int threads) throws Exception {
    long bytes=Files.size(source);
    if(bytes%8!=0 || bytes/8>Integer.MAX_VALUE)throw new IOException("Invalid dense index length");
    try(var channel=FileChannel.open(source,StandardOpenOption.READ);var pool=Executors.newFixedThreadPool(threads)) {
      List<Callable<ByteBuffer>> work=new ArrayList<>();
      for(long start=0;start<bytes;start+=target.slabSize) {
        long position=start;int amount=(int)Math.min(target.slabSize,bytes-start);
        work.add(()->{var buffer=ByteBuffer.allocate(target.slabSize);buffer.limit(amount);read(channel,buffer,position);return buffer;});
      }
      for(var future:pool.invokeAll(work))target.arrays.add(future.get());
      target.writeOffset=bytes;
    }
  }
  private static void loadPads(ByteArrayList target,Path source,long groups,int threads) throws Exception {
    if(Files.size(source)!=groups || groups>Integer.MAX_VALUE)throw new IOException("Padding index length differs");
    target.resize((int)groups);
    try(var channel=FileChannel.open(source,StandardOpenOption.READ);var pool=Executors.newFixedThreadPool(threads)) {
      List<Callable<Void>> work=new ArrayList<>();
      for(int start=0;start<groups;start+=1<<20) {
        int position=start,amount=(int)Math.min(1<<20,groups-start);
        work.add(()->{read(channel,ByteBuffer.wrap(target.buffer,position,amount).slice(),position);return null;});
      }
      for(var future:pool.invokeAll(work))future.get();
    }
  }

  public static ReadonlyNodeReplayV1 open(String kind,Path source,Path indexes,Path scratch,int threads) throws Exception {
    if(threads<1||threads>20)throw new IllegalArgumentException("Use 1..20 loader threads");
    source=source.toRealPath();scratch=scratch.toAbsolutePath().normalize();Files.createDirectory(scratch);
    LongLongMap result;
    if(kind.equals("sparsearray")) {
      var values=longs(source,scratch,"values.tmp");
      var sparse=new SparseArrayLongLongMap(values);
      var offsets=(AppendStoreRam.Longs)field(SparseArrayLongLongMap.class,"offsets").get(sparse);
      loadOffsets(offsets,indexes.resolve("sparse.bin"),threads);
      loadPads((ByteArrayList)field(SparseArrayLongLongMap.class,"offsetStartPad").get(sparse),indexes.resolve("pads.bin"),offsets.size(),threads);
      result=sparse;
    } else if(kind.equals("sortedtable")) {
      final Path input=source,owned=scratch;
      AppendStore.SmallLongs keys=new AppendStore.SmallLongs(i->{
        try{return ints(input.resolve("keys-"+i),owned,"keys-"+i+".tmp");}
        catch(Exception e){throw new IllegalStateException(e);}
      });
      long count=0;for(int i=0;i<10;i++)count+=Files.size(source.resolve("keys-"+i))/4;
      field(AppendStore.SmallLongs.class,"numWritten").setLong(keys,count);
      var sorted=new SortedTableLongLongMap(keys,longs(source.resolve("values"),scratch,"values.tmp"));
      loadOffsets((AppendStoreRam.Longs)field(SortedTableLongLongMap.class,"offsets").get(sorted),indexes.resolve("sorted.bin"),threads);
      result=sorted;
    } else if(kind.equals("array")) {
      input(source,scratch);
      // One 32-MiB buffer is allocated by the original constructor, and only
      // its disposable output path can be deleted by the original close().
      var array=new ArrayLongLongMapMmap(fresh(scratch,"array.tmp"),25,1,false);
      var channel=FileChannel.open(source,StandardOpenOption.READ);
      field(ArrayLongLongMapMmap.class,"readChannel").set(array,channel);
      field(ArrayLongLongMapMmap.class,"segmentsArray").set(array,
        ByteBufferUtil.mapFile(channel,channel.size(),1L<<25,false));
      field(ArrayLongLongMapMmap.class,"initialized").setBoolean(array,true);result=array;
    } else throw new IllegalArgumentException("Unknown retained store kind");
    return new ReadonlyNodeReplayV1(result,scratch);
  }
}
