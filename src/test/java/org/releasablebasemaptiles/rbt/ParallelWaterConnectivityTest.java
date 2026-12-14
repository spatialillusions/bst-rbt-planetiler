package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.IntComponents;
import org.releasablebasemaptiles.rbt.geometry.ParallelWaterConnectivity;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

class ParallelWaterConnectivityTest {
  @TempDir Path temporary;
  @Test void minimumIdRootsAndSizesAreIndependentOfCompletionOrder() {
    var edges = new java.util.ArrayList<int[]>();
    for(int i=2;i<=100;i++) edges.add(new int[]{i-1,i});
    var random = new java.util.Random(512);
    for(int repeat=0;repeat<20;repeat++) {
      java.util.Collections.shuffle(edges,random);
      var components = new IntComponents(101); for(int i=1;i<=101;i++)components.add(i);
      for(var edge:edges)components.union(edge[0],edge[1]);
      for(int i=1;i<=100;i++) { assertEquals(1,components.root(i)); assertEquals(100,components.size(i)); }
      assertEquals(101,components.root(101)); assertEquals(1,components.size(101));
    }
  }
  @Test void reconcilesCrossBatchChainsAndFailsClosedOnPairOverflow() throws Exception {
    try (var store = new SpatialStore(temporary.resolve("input.sqlite"))) {
      var reader = new WKTReader();
      for (int i=0;i<6;i++) store.add("water",i,Map.of(),reader.read("POLYGON(("+i+" 0,"+(i+1)+" 0,"+(i+1)+" 1,"+i+" 1,"+i+" 0))"));
      try (var sql = store.connection().createStatement()) {
        sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER UNIQUE)");
        sql.execute("INSERT INTO water_component_ids SELECT fid,row_number() OVER(ORDER BY fid) FROM features");
      }
      store.flush();
      for (int threads : new int[]{1,4,8}) {
        var components = new IntComponents(6); for(int i=1;i<=6;i++)components.add(i);
        var result = ParallelWaterConnectivity.compute(store.path,6,components,threads,2,10);
        assertEquals(5L,result.get("adjacencyPairs"));
        for(int i=1;i<=6;i++) { assertEquals(1,components.root(i)); assertEquals(6,components.size(i)); }
      }
      var components = new IntComponents(6); for(int i=1;i<=6;i++)components.add(i);
      assertThrows(java.util.concurrent.ExecutionException.class,
        () -> ParallelWaterConnectivity.compute(store.path,6,components,4,6,1));
    }
  }
  @Test void rejectsExistingWorkerBoundsBeforeOpeningDatabase() {
    for(int workers:new int[]{0,65}) assertThrows(IllegalArgumentException.class,
      ()->ParallelWaterConnectivity.compute(temporary.resolve("invalid.sqlite"),0,new IntComponents(0),workers));
  }
  @Test void missingSourceIsNotCreatedByReadOnlyWorkers() {
    var missing = temporary.resolve("missing.sqlite");
    var components = new IntComponents(1); components.add(1);
    assertThrows(Exception.class, () -> ParallelWaterConnectivity.compute(missing,1,components,4));
    assertFalse(Files.exists(missing));
  }
  @Test void cacheHitsNeverMaterializeJdbcWkbAndEmptyOrOversizedGeometriesStayUncached() throws Exception {
    var reader = new WKTReader();
    var square = reader.read("POLYGON((0 0,1 0,1 1,0 1,0 0))");
    try (var store = new SpatialStore(temporary.resolve("cache.sqlite"))) {
      try (var sql = store.connection().createStatement()) {
        sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER UNIQUE)");
      }
      store.flush();
      try (var worker = new WorkerProbe(store.path,10)) {
        var first = worker.snap(1,square);
        assertSame(first,worker.snap(1,square));
        assertEquals(1,worker.fetches,"A forced hit must make zero JDBC getBytes calls");
        worker.snap(2,square); worker.snap(1,square); worker.snap(3,square);
        assertSame(first,worker.snap(1,square),"Cache access must refresh LRU ownership");
        worker.snap(2,square);
        assertEquals(4,worker.fetches,"Least recently used geometry must be evicted at the vertex budget");
        var oversized = square.getCentroid().buffer(.4, 8);
        assertTrue(oversized.getNumPoints() > 10);
        var retained = worker.snap(1,square);
        worker.snap(5,oversized);
        worker.snap(5,oversized);
        assertSame(retained,worker.snap(1,square),"An oversized cache miss must keep existing prepared inputs resident");
        var empty = reader.read("POLYGON EMPTY");
        int beforeEmpty = worker.fetches;
        worker.snap(4,empty); worker.snap(4,empty);
        assertEquals(beforeEmpty+2,worker.fetches,"Empty geometries must not accumulate cache entries");
      }
      try (var worker = new WorkerProbe(store.path,4)) {
        worker.snap(1,square); worker.snap(1,square);
        assertEquals(2,worker.fetches,"An oversized geometry remains uncached");
      }
    }
  }

  @Test void lazyAndEagerReadsPreserveTouchingHolesAndSnappedBoundaryRoots() throws Exception {
    try (var store = new SpatialStore(temporary.resolve("precision.sqlite"))) {
      var reader = new WKTReader();
      String[] geometries = {
        "POLYGON((0 0,4 0,4 4,0 4,0 0),(1 1,1 3,3 3,3 1,1 1))",
        "POLYGON((1.2 1.2,2 1.2,2 2,1.2 2,1.2 1.2))", // inside hole: separate
        "POLYGON((4.0000004 0,5 0,5 1,4.0000004 1,4.0000004 0))", // snaps to shell
        "POLYGON((5 1,6 1,6 2,5 2,5 1))", // point touch
        "POLYGON((6.0000016 1,7 1,7 2,6.0000016 2,6.0000016 1))", // remains separated
        "MULTIPOLYGON(((10 0,11 0,11 1,10 1,10 0)),((12 0,13 0,13 1,12 1,12 0)))"
      };
      for (int i=0;i<geometries.length;i++) store.add("water",i,Map.of(),reader.read(geometries[i]));
      try (var sql=store.connection().createStatement()) {
        sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER UNIQUE)");
        sql.execute("INSERT INTO water_component_ids SELECT fid,row_number() OVER(ORDER BY fid) FROM features");
      }
      store.flush();
      for (boolean eager : new boolean[]{true,false}) try (var worker=new WorkerProbe(store.path,1_000_000,eager)) {
        var read=worker.worker.getClass().getDeclaredMethod("read",int.class,int.class); read.setAccessible(true);
        assertArrayEquals(new int[]{1,3,3,4},(int[])read.invoke(worker.worker,1,6),"Exact owned edges must match both variants");
      }
      for (int threads : new int[]{1,4,8}) for (boolean eager : new boolean[]{true,false}) {
        var components = new IntComponents(6); for (int i=1;i<=6;i++) components.add(i);
        var report=ParallelWaterConnectivity.computeForQualification(store.path,6,components,threads,2,100,eager);
        assertEquals(2L,report.get("adjacencyPairs"));
        assertArrayEquals(new int[]{1,2,1,1,5,6},java.util.stream.IntStream.rangeClosed(1,6).map(components::root).toArray());
        var cache=(Map<?,?>)report.get("geometryCache");
        long misses=(long)cache.get("misses"), hits=(long)cache.get("hits");
        assertEquals(misses+(eager ? hits : 0),(long)cache.get("wkbMaterializations"));
        assertTrue((long)cache.get("wkbBytes")>0);
        if (threads==1) assertTrue(hits>0);
      }
    }
  }

  /** Observe the real private cache with a JDBC proxy that counts every BLOB access. */
  private static final class WorkerProbe implements AutoCloseable {
    private final Object worker;
    private final java.lang.reflect.Method snapped;
    private final java.sql.Connection connection;
    private int fetches;
    WorkerProbe(Path database,int vertices) throws Exception { this(database,vertices,false); }
    WorkerProbe(Path database,int vertices,boolean eager) throws Exception {
      var type=Class.forName(ParallelWaterConnectivity.class.getName()+"$Worker");
      var constructor=type.getDeclaredConstructor(Path.class,int.class,int.class,boolean.class,boolean.class);
      constructor.setAccessible(true); worker=constructor.newInstance(database,vertices,100,true,eager);
      snapped=type.getDeclaredMethod("snapped",int.class,java.sql.ResultSet.class,int.class); snapped.setAccessible(true);
      var field=type.getDeclaredField("connection"); field.setAccessible(true); connection=(java.sql.Connection)field.get(worker);
    }
    org.locationtech.jts.geom.Geometry snap(int id,org.locationtech.jts.geom.Geometry geometry) throws Exception {
      byte[] bytes=new org.locationtech.jts.io.WKBWriter().write(geometry);
      var rows=(java.sql.ResultSet)java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
        new Class<?>[]{java.sql.ResultSet.class},(proxy,method,args) -> {
          if (!method.getName().equals("getBytes") || !args[0].equals(3)) throw new AssertionError("Unexpected JDBC access: "+method);
          fetches++; return bytes;
        });
      return (org.locationtech.jts.geom.Geometry)snapped.invoke(worker,id,rows,3);
    }
    @Override public void close() throws Exception {
      ((AutoCloseable) worker).close();
      assertTrue(connection.isClosed());
    }
  }

}
