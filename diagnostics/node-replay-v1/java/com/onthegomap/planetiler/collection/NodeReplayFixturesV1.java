package com.onthegomap.planetiler.collection;

import com.carrotsearch.hppc.ByteArrayList;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.lang.reflect.Field;
import java.util.*;

/** Independent oracle: indexes and missing results come from actual SDK puts. */
public final class NodeReplayFixturesV1 {
  private static Object field(Object target,Class<?> type,String name) throws Exception {
    Field f=type.getDeclaredField(name);f.setAccessible(true);return f.get(target);
  }
  private static void dump(AppendStoreRam.Longs store,Path path) throws Exception {
    try(var out=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
      long remaining=store.writeOffset;
      for(var slab:store.arrays) {
        var data=slab.duplicate();data.clear();data.limit((int)Math.min(remaining,store.slabSize));
        while(data.hasRemaining())out.write(data);
        remaining-=data.limit();
      }
      if(remaining!=0)throw new AssertionError("Index slab length");
    }
  }
  public static void main(String[] args) throws Exception {
    ReadonlyNodeReplayV1.verifySdk(Path.of(args[0]));
    Path root=Path.of(args[1]);Files.createDirectory(root);
    if(args[2].equals("create")) {
      var cases=new ArrayList<Object>();
      for(String name:List.of("low","high")) {
        Path dir=root.resolve(name);Files.createDirectory(dir);Path indexes=dir.resolve("expected-indexes");Files.createDirectory(indexes);
        long[] ids=name.equals("low")?new long[]{1,3,255,256,258,511,512,513,1024}:
          new long[]{1,255,256,(1L<<31)-1,1L<<31,(1L<<31)+1,(1L<<31)+258,(1L<<32)+258};
        var probes=new TreeSet<Long>();
        if(name.equals("low"))for(long n=0;n<1100;n++)probes.add(n);
        for(long id:ids)for(long n=Math.max(0,id-1);n<=id+1;n++)probes.add(n);
        probes.add((1L<<31)+512);probes.add((1L<<32)+512);probes.add(20_000_000_000L);
        var expected=new LinkedHashMap<Long,Long>();
        for(String kind:name.equals("low")?List.of("sortedtable","sparsearray","array"):List.of("sortedtable","sparsearray")) {
          Path data=dir.resolve(kind.equals("sortedtable")?"source-sorted":kind.equals("sparsearray")?"source-sparse.bin":"array-original.tmp");
          try(var map=LongLongMap.from(kind,"mmap",data,false)) {
            try(var writer=map.newWriter()) {for(long id:ids)writer.put(id,0x123400000000L+id*3);}
            for(long id:probes) {
              long value=map.get(id);
              if(expected.containsKey(id)&&expected.get(id)!=value)throw new AssertionError("SDK stores disagree");
              expected.put(id,value);
            }
            if(kind.equals("sortedtable"))dump((AppendStoreRam.Longs)field(map,SortedTableLongLongMap.class,"offsets"),indexes.resolve("sorted.bin"));
            if(kind.equals("sparsearray")) {
              dump((AppendStoreRam.Longs)field(map,SparseArrayLongLongMap.class,"offsets"),indexes.resolve("sparse.bin"));
              var pad=(ByteArrayList)field(map,SparseArrayLongLongMap.class,"offsetStartPad");
              Files.write(indexes.resolve("pads.bin"),Arrays.copyOf(pad.buffer,pad.size()),StandardOpenOption.CREATE_NEW);
            }
            if(kind.equals("array"))Files.copy(data,dir.resolve("source-array.bin"));
          }
        }
        var rows=new ArrayList<Object>();expected.forEach((k,v)->rows.add(Map.of("key",Long.toString(k),"value",Long.toString(v))));
        var entry=Map.of("name",name,"directory",dir.toAbsolutePath().toString(),"probes",rows,"nodes",ids.length);
        cases.add(entry);
      }
      new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(root.resolve("fixtures.json").toFile(),Map.of("status","pass","cases",cases));
    } else {
      throw new IllegalArgumentException("Use create; replay is a separate command with guarded existing fixtures");
    }
  }
}
