package com.onthegomap.planetiler.collection;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

/** Real way/reference sequences, every raw result checked against an oracle.
 * Timings include the per-reference equality check, not geometry or PBF parse.
 */
public final class NodeReplayBenchV1 {
  public static void main(String[] args) throws Exception {
    ReadonlyNodeReplayV1.verifySdk(Path.of(args[0]));Path trace=Path.of(args[1]),indexes=Path.of(args[2]);
    var description=new ObjectMapper().readTree(trace.resolve("oracle.json").toFile());
    int ways=description.path("ways").asInt(),references=description.path("references").asInt();
    if(ways<1||ways>1_000_000||references<ways||references>20_000_000)throw new IOException("Trace size bounds");
    long[] ids=new long[references],expected=new long[references];int[] starts=new int[ways+1];
    try(var input=new DataInputStream(new BufferedInputStream(Files.newInputStream(trace.resolve("ways.bin")),1<<20));
        var oracle=new DataInputStream(new BufferedInputStream(Files.newInputStream(trace.resolve(args[5]+".expected.bin")),1<<20))) {
      int pos=0;long previous=-1;
      for(int w=0;w<ways;w++) {
        long id=input.readLong();int count=input.readInt();
        if(id<=previous||count<1||count>1_000_000||count>references-pos)throw new IOException("Invalid way sequence");
        previous=id;starts[w]=pos;
        for(int i=0;i<count;i++) {ids[pos]=input.readLong();expected[pos]=oracle.readLong();pos++;}
      }
      starts[ways]=pos;
      if(pos!=references||input.read()!=-1||oracle.read()!=-1)throw new IOException("Trace/oracle length differs");
    }
    int threads=Integer.parseInt(args[7]);if(threads<1||threads>20)throw new IOException("Thread budget");
    long setup=System.nanoTime();var passes=new ArrayList<Object>();
    var os=(com.sun.management.OperatingSystemMXBean)ManagementFactory.getOperatingSystemMXBean();
    try(var map=ReadonlyNodeReplayV1.open(args[4],Path.of(args[3]),indexes,Path.of(args[6]),4);
        var pool=Executors.newFixedThreadPool(threads)) {
      long setupNanos=System.nanoTime()-setup;
      for(int pass=0;pass<2;pass++) {
        var work=new ArrayList<Callable<long[]>>();
        for(int n=0;n<threads;n++) {
          int from=starts[(int)((long)n*ways/threads)],to=starts[(int)((long)(n+1)*ways/threads)];
          work.add(()->{
            long count=0,missing=0,checksum=0;
            for(int i=from;i<to;i++) {
              long result=map.get(ids[i]);
              if(result!=expected[i])throw new AssertionError("Coordinate mismatch at reference "+i+" node "+ids[i]);
              checksum+=Long.rotateLeft(result^ids[i],i&63);count++;
              if(result==LongLongMap.MISSING_VALUE)missing++;
            }
            return new long[]{count,missing,checksum};
          });
        }
        long cpu=os.getProcessCpuTime(),start=System.nanoTime(),checked=0,missing=0,checksum=0;
        for(var future:pool.invokeAll(work)) {
          var result=future.get();checked+=result[0];missing+=result[1];checksum+=result[2];
        }
        long elapsed=System.nanoTime()-start,cpuNanos=os.getProcessCpuTime()-cpu;
        if(checked!=references||missing!=description.path("missingReferences").asLong())throw new AssertionError("Lookup count/missing differs");
        passes.add(Map.of("pass",pass,"checked",checked,"missing",missing,"checksumUnsigned",Long.toUnsignedString(checksum),
            "seconds",elapsed/1e9,"processCpuSeconds",cpuNanos/1e9,"referencesPerSecond",checked/(elapsed/1e9),
            "waysPerSecond",ways/(elapsed/1e9)));
      }
      var report=new LinkedHashMap<String,Object>();
      report.put("status","pass");report.put("store",args[4]);report.put("oracle",args[5]);
      report.put("source",args[3]);report.put("threads",threads);report.put("setupSeconds",setupNanos/1e9);
      report.put("ways",ways);report.put("references",references);report.put("passes",passes);
      report.put("cacheState","uncontrolled first traversal; immediate second traversal; no cache purge");
      report.put("scope","Actual SDK get and per-reference equality check; not geometry or whole-build timing");
      new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[8]).toFile(),report);
    }
  }
}
