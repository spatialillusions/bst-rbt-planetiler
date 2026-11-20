package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import org.releasablebasemaptiles.rbt.geometry.IntComponents;
import org.releasablebasemaptiles.rbt.geometry.ParallelWaterConnectivity;

/** Read-only country graph replay against roots retained by the original core build. */
public final class WaterConnectivityReplay {
  public static void main(String[] args) throws Exception {
    if (args.length >= 2 && args[0].equals("--create-fixture")) {
      createFixture(Path.of(args[1]), args.length > 2 ? Integer.parseInt(args[2]) : 120);
      return;
    }
    if (args.length < 3 || args.length > 4 || (args.length == 4 && !args[3].equals("eager") && !args[3].equals("lazy")))
      throw new IllegalArgumentException("Usage: <database> <report.json> <workers> [eager|lazy], or --create-fixture <database> [side]");
    var database = Path.of(args[0]); int workers = Integer.parseInt(args[2]);
    boolean eagerWkb = args.length == 4 && args[3].equals("eager");
    var allocation = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    if (allocation.isThreadAllocatedMemorySupported()) allocation.setThreadAllocatedMemoryEnabled(true);
    long allocatedBefore = allocation.isThreadAllocatedMemoryEnabled() ? allocation.getTotalThreadAllocatedBytes() : -1;
    long gcCountBefore = gcCount(), gcMillisBefore = gcMillis();
    long started = System.nanoTime();
    long cpuBefore = ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos();
    try (var connection = DriverManager.getConnection("jdbc:sqlite:"+database.toAbsolutePath().toUri()+"?mode=ro")) {
      int records;
      try (var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT count(*) FROM water_component_ids")) { records=rows.getInt(1); }
      var components = new IntComponents(records); for(int i=1;i<=records;i++)components.add(i);
      long connectivityStarted = System.nanoTime();
      var diagnostics = ParallelWaterConnectivity.computeForQualification(database,records,components,workers,512,1_000_000,eagerWkb);
      double connectivitySeconds = (System.nanoTime()-connectivityStarted)/1e9;
      var digest = MessageDigest.getInstance("SHA-256"); long mismatches=0;
      try (var sql=connection.createStatement(); var rows=sql.executeQuery("SELECT d.cid,coalesce(c.cluster,d.cid) FROM water_component_ids d LEFT JOIN water_clusters c USING(fid) ORDER BY d.cid")) {
        while (rows.next()) {
          int root=components.root(rows.getInt(1));
          if(root!=rows.getInt(2))mismatches++;
          digest.update(java.nio.ByteBuffer.allocate(4).putInt(root).array());
        }
      }
      var report = new LinkedHashMap<String,Object>();
      report.put("records",records); report.put("workers",workers); report.put("mismatchesWithOriginalRoots",mismatches);
      report.put("orderedRootsSha256",HexFormat.of().formatHex(digest.digest())); report.put("connectivity",diagnostics);
      report.put("variant", eagerWkb ? "eager" : "lazy");
      report.put("connectivitySeconds",connectivitySeconds);
      report.put("allocatedBytes", allocatedBefore < 0 ? -1 : allocation.getTotalThreadAllocatedBytes()-allocatedBefore);
      report.put("gcCollections",gcCount()-gcCountBefore); report.put("gcMillis",gcMillis()-gcMillisBefore);
      report.put("elapsedSeconds",(System.nanoTime()-started)/1e9);
      report.put("cpuSeconds",(ProcessHandle.current().info().totalCpuDuration().orElseThrow().toNanos()-cpuBefore)/1e9);
      new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(args[1]).toFile(),report);
      if(mismatches!=0)throw new IllegalStateException("Parallel graph differs from retained original roots: "+mismatches);
    }
  }

  private static long gcCount() {
    return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(bean -> Math.max(0,bean.getCollectionCount())).sum();
  }
  private static long gcMillis() {
    return ManagementFactory.getGarbageCollectorMXBeans().stream().mapToLong(bean -> Math.max(0,bean.getCollectionTime())).sum();
  }

  /** Fresh bounded store: a touching grid plus isolated squares gives roughly 27% cache hits. */
  private static void createFixture(Path database, int side) throws Exception {
    if (side < 2 || side > 256) throw new IllegalArgumentException("Fixture side must be between 2 and 256");
    int denseRows = Math.max(2,side/10);
    var factory = new org.locationtech.jts.geom.GeometryFactory();
    try (var store = new org.releasablebasemaptiles.rbt.geometry.SpatialStore(database)) {
      for (int y=0;y<side;y++) for (int x=0;x<side;x++) {
        double left = y < denseRows ? x : x*2, bottom = y < denseRows ? y : y*2+side+10;
        var points = new org.locationtech.jts.geom.Coordinate[129];
        for (int i=0;i<32;i++) {
          double t=i/32.0;
          points[i]=new org.locationtech.jts.geom.Coordinate(left+t,bottom);
          points[32+i]=new org.locationtech.jts.geom.Coordinate(left+1,bottom+t);
          points[64+i]=new org.locationtech.jts.geom.Coordinate(left+1-t,bottom+1);
          points[96+i]=new org.locationtech.jts.geom.Coordinate(left,bottom+1-t);
        }
        points[128]=new org.locationtech.jts.geom.Coordinate(points[0]);
        store.add("water",(long)y*side+x,java.util.Map.of(),factory.createPolygon(points));
      }
      try (var sql=store.connection().createStatement()) {
        sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER UNIQUE)");
        sql.execute("INSERT INTO water_component_ids SELECT fid,row_number() OVER(ORDER BY fid) FROM features");
        sql.execute("CREATE TABLE water_clusters(fid INTEGER PRIMARY KEY,cluster INTEGER)");
        sql.execute("INSERT INTO water_clusters SELECT fid,CASE WHEN fid<="+((long)denseRows*side)+" THEN 1 ELSE fid END FROM features");
      }
      store.flush();
    }
  }
}
