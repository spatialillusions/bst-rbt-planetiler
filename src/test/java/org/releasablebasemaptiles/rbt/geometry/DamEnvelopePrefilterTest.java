package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Envelope;

class DamEnvelopePrefilterTest {
  @TempDir Path temporary;
  private static final String QUERY="SELECT 1 FROM bounds b CROSS JOIN boxes q ON q.id=b.id WHERE q.family=? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? LIMIT 1";
  private record Probe(String family,Envelope box){}
  private static boolean exact(PreparedStatement sql,Probe probe) throws SQLException {
    var box=probe.box();sql.setString(1,probe.family());sql.setDouble(2,box.getMaxX());sql.setDouble(3,box.getMinX());sql.setDouble(4,box.getMaxY());sql.setDouble(5,box.getMinY());
    try(var rows=sql.executeQuery()){return rows.next();}
  }
  @Test void storedFloatRtreeBoundariesAndSaturatingWorldEdgesRemainConservative() throws Exception {
    try(var database=DriverManager.getConnection("jdbc:sqlite:"+temporary.resolve("bounds.sqlite"))){
      try(var sql=database.createStatement()){
        sql.execute("CREATE TABLE boxes(id INTEGER PRIMARY KEY,family TEXT)");sql.execute("CREATE VIRTUAL TABLE bounds USING rtree(id,xmin,xmax,ymin,ymax)");
        sql.execute("INSERT INTO boxes VALUES(1,'water'),(2,'road'),(3,'road')");
        sql.execute("INSERT INTO bounds VALUES(1,17.499999999,17.500000001,59.249999999,59.250000001),(2,-180.005,-179.99,-90.005,-89.99),(3,179.99,180.005,89.99,90.005)");
      }
      var filter=new DamEnvelopePrefilter();var probes=new ArrayList<Probe>();
      try(var sql=database.createStatement();var rows=sql.executeQuery("SELECT family,xmin,xmax,ymin,ymax FROM bounds b JOIN boxes q ON q.id=b.id")){
        while(rows.next()){
          var box=new Envelope(rows.getDouble(2),rows.getDouble(3),rows.getDouble(4),rows.getDouble(5));String family=rows.getString(1);filter.add(family,box);
          for(double x:List.of(box.getMinX(),box.getMaxX(),Math.nextDown(box.getMinX()),Math.nextUp(box.getMaxX())))
            for(double y:List.of(box.getMinY(),box.getMaxY()))probes.add(new Probe(family,new Envelope(x,x,y,y)));
        }
      }
      probes.add(new Probe("road",new Envelope(-1000,1000,-1000,1000)));
      try(var query=database.prepareStatement(QUERY)){for(var probe:probes)if(exact(query,probe))assertTrue(filter.mightAffect(probe.family(),probe.box()),probe.toString());}
    }
  }
  private static Map<String,Long> ioCounters() throws Exception {
    if(!System.getProperty("os.name").startsWith("Windows"))return Map.of();
    var linker=java.lang.foreign.Linker.nativeLinker();
    var kernel=java.lang.foreign.SymbolLookup.libraryLookup("kernel32",java.lang.foreign.Arena.global());
    var current=linker.downcallHandle(kernel.find("GetCurrentProcess").orElseThrow(),java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.ADDRESS));
    var query=linker.downcallHandle(kernel.find("GetProcessIoCounters").orElseThrow(),java.lang.foreign.FunctionDescriptor.of(java.lang.foreign.ValueLayout.JAVA_INT,java.lang.foreign.ValueLayout.ADDRESS,java.lang.foreign.ValueLayout.ADDRESS));
    try(var arena=java.lang.foreign.Arena.ofConfined()){
      var state=arena.allocate(48,8);
      if((int)query.invokeExact((java.lang.foreign.MemorySegment)current.invokeExact(),state)==0)throw new java.io.IOException("Cannot query benchmark process I/O");
      return Map.of("readBytes",state.get(java.lang.foreign.ValueLayout.JAVA_LONG,24),"writeBytes",state.get(java.lang.foreign.ValueLayout.JAVA_LONG,32));
    }catch(Throwable failure){if(failure instanceof Exception error)throw error;throw new java.io.IOException(failure);}
  }
  @Test void benchmarkSparseDenseAndLargeProbesAgainstIdenticalPreparedSql() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(Boolean.getBoolean("rbt.dam.benchmark"));
    Path output=Path.of(System.getProperty("rbt.dam.benchmark.output",temporary.resolve("benchmark.json").toString()));
    boolean windows=System.getProperty("os.name").startsWith("Windows");
    if(windows)JavaWorkerRuntime.limitCurrentProcess(4L<<30);
    var random=new Random(19471112);var probes=new ArrayList<Probe>();
    var filter=new DamEnvelopePrefilter();var targetProbes=new ArrayList<Probe>();
    try(var database=DriverManager.getConnection("jdbc:sqlite:"+temporary.resolve("bench.sqlite"))){
      try(var sql=database.createStatement()){sql.execute("CREATE TABLE boxes(id INTEGER PRIMARY KEY,family TEXT)");sql.execute("CREATE VIRTUAL TABLE bounds USING rtree(id,xmin,xmax,ymin,ymax)");sql.execute("PRAGMA journal_mode=OFF");}
      database.setAutoCommit(false);
      try(var boxes=database.prepareStatement("INSERT INTO boxes VALUES(?,?)");var bounds=database.prepareStatement("INSERT INTO bounds VALUES(?,?,?,?,?)")){
        for(int id=1;id<=5000;id++){
          double x=-180+random.nextDouble()*360,y=-85+random.nextDouble()*170;
          boxes.setInt(1,id);boxes.setString(2,id%2==0?"road":"water");boxes.executeUpdate();
          bounds.setInt(1,id);bounds.setDouble(2,x);bounds.setDouble(3,x+.015);bounds.setDouble(4,y);bounds.setDouble(5,y+.015);bounds.executeUpdate();
        }
      }database.commit();
      try(var sql=database.createStatement();var rows=sql.executeQuery("SELECT family,xmin,xmax,ymin,ymax FROM bounds b JOIN boxes q ON q.id=b.id")){
        while(rows.next()){
          var box=new Envelope(rows.getDouble(2),rows.getDouble(3),rows.getDouble(4),rows.getDouble(5));String family=rows.getString(1);
          filter.add(family,box);double x=(box.getMinX()+box.getMaxX())/2,y=(box.getMinY()+box.getMaxY())/2;
          targetProbes.add(new Probe(family,new Envelope(x,x,y,y)));
        }
      }
      for(int i=0;i<100000;i++){
        double x=-180+random.nextDouble()*360,y=-85+random.nextDouble()*170;
        double width=i%1000==0?10:.001;
        probes.add(i%50==0?targetProbes.get(i%targetProbes.size()):new Probe(i%2==0?"road":"water",new Envelope(x,x+width,y,y+width)));
      }
      var timings=new ArrayList<Map<String,Object>>();java.util.BitSet expected=null;
      try(var sql=database.prepareStatement(QUERY)){
        for(int trial=0;trial<6;trial++)for(boolean prefilter:trial%2==0?List.of(false,true):List.of(true,false)){
          var beforeIo=ioCounters();long processCpu=ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
          long started=System.nanoTime(),cpu=java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime(),hits=0,queries=0;var accepted=new java.util.BitSet();
          for(int i=0;i<probes.size();i++){var probe=probes.get(i);if(!prefilter||filter.mightAffect(probe.family(),probe.box())){queries++;if(exact(sql,probe)){accepted.set(i);hits++;}}}
          long wall=System.nanoTime()-started,threadCpu=java.lang.management.ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime()-cpu;
          long digest=Arrays.hashCode(accepted.toLongArray());if(expected==null)expected=(java.util.BitSet)accepted.clone();else assertEquals(expected,accepted,"Exact accepted probe IDs changed");
          var afterIo=ioCounters();var timing=new LinkedHashMap<String,Object>();
          timing.putAll(Map.of("trial",trial,"prefilter",prefilter,"wallNanos",wall,"threadCpuNanos",threadCpu,"queries",queries,"accepted",hits,"acceptedIdDigest",digest));
          timing.put("processCpuNanos",ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-processCpu);
          if(windows){timing.put("readBytes",afterIo.get("readBytes")-beforeIo.get("readBytes"));timing.put("writeBytes",afterIo.get("writeBytes")-beforeIo.get("writeBytes"));timing.put("kernel",JavaWorkerRuntime.currentProcessMemorySnapshot());}
          timings.add(timing);
        }
      }
      publish(output,JSON.valueToTree(Map.of("schema","bst.rbt.dam-prefilter-benchmark/v1","probes",probes.size(),"targets",5000,"trials",timings,"source","deterministic synthetic global sparse boxes with periodic large envelopes; exact RTree SQL as oracle")));
    }
  }
}
