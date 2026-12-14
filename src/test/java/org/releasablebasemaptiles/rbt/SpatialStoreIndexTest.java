package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

class SpatialStoreIndexTest {
  @TempDir Path temporary;
  @Test void bulkIndexMatchesEagerRtreeExactlyAndRetainsCascadeTriggers() throws Exception {
    Path path=temporary.resolve("bulk.sqlite");
    var geometry=new WKTReader().read("LINESTRING(-100000.0003 -50.00003,100000.0004 50.00004)");
    try(var store=new SpatialStore(path)) {
      store.add("water",9007199254740991L,Map.of("area",5292.174f),geometry);
      store.flush();
      try(var check=DriverManager.getConnection("jdbc:sqlite:"+path);var sql=check.createStatement();var rows=sql.executeQuery("SELECT count(*) FROM bounds")) {
        assertTrue(rows.next());assertEquals(0,rows.getInt(1));
      }
      var db=store.connection();
      try(var sql=db.createStatement()) {
        sql.execute("CREATE VIRTUAL TABLE eager USING rtree(fid,xmin,xmax,ymin,ymax)");
        sql.execute("INSERT INTO eager SELECT fid,xmin,xmax,ymin,ymax FROM features ORDER BY fid");
        try(var rows=sql.executeQuery("SELECT count(*) FROM (SELECT * FROM bounds EXCEPT SELECT * FROM eager)")) {assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
        try(var rows=sql.executeQuery("SELECT source_id,geom FROM features")) {
          assertTrue(rows.next());assertEquals(9007199254740991L,rows.getLong(1));assertArrayEquals(new WKBWriter().write(geometry),rows.getBytes(2));
        }
      }
      store.add("road",2,Map.of(),geometry); // Later cascades still maintain their indexes.
      store.update(1,Map.of(),new WKTReader().read("POINT(5 6)"));
      store.delete(2);
      try(var sql=store.connection().createStatement();var rows=sql.executeQuery("SELECT fid,xmin,xmax,ymin,ymax FROM bounds")) {
        assertTrue(rows.next());assertEquals(1,rows.getLong(1));assertEquals(5,rows.getDouble(2));assertEquals(5,rows.getDouble(3));assertEquals(6,rows.getDouble(4));assertEquals(6,rows.getDouble(5));assertFalse(rows.next());
      }
    }
  }
  @Test void sourceCommitWindowsAndConcurrentWritersConserveAllRecordsAtClose() throws Exception {
    Path path=temporary.resolve("windows.sqlite");
    try(var store=new SpatialStore(path);var pool=java.util.concurrent.Executors.newFixedThreadPool(2)) {
      var futures=new java.util.ArrayList<java.util.concurrent.Future<?>>();
      for(int thread=0;thread<2;thread++) {
        int offset=thread*6000;
        futures.add(pool.submit(()->{
          var factory=new org.locationtech.jts.geom.GeometryFactory();
          for(int i=0;i<6000;i++)store.add("water",offset+i,Map.of("id",offset+i),factory.createPoint(new org.locationtech.jts.geom.Coordinate((offset+i)*.001,-50.00003)));
        }));
      }
      for(var future:futures)future.get();
    }
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+path);var sql=db.createStatement()) {
      try(var rows=sql.executeQuery("SELECT count(*),count(DISTINCT source_id) FROM features")) {assertTrue(rows.next());assertEquals(12000,rows.getInt(1));assertEquals(12000,rows.getInt(2));}
      try(var rows=sql.executeQuery("SELECT count(*) FROM bounds")) {assertTrue(rows.next());assertEquals(12000,rows.getInt(1));}
      try(var rows=sql.executeQuery("SELECT count(*) FROM features f JOIN bounds b USING(fid) WHERE b.xmin>f.xmin OR b.xmax<f.xmax OR b.ymin>f.ymin OR b.ymax<f.ymax")) {assertTrue(rows.next());assertEquals(0,rows.getInt(1));}
    }
  }

  @Test void repeatedCascadeMutationsKeepBindingsAndRtreeRowsInSync() throws Exception {
    Path path = temporary.resolve("updated.sqlite");
    var reader = new WKTReader();
    var original = reader.read("POINT(0 0)");
    var replacement = reader.read("POLYGON ((1 2,4 2,4 6,1 6,1 2))");
    try (var store = new SpatialStore(path)) {
      store.add("landcover_source", 91, Map.of("step", 0), original);
      store.add("landcover_source", 92, Map.of("step", 0), original);
      store.add("landcover_parts", 93, Map.of(), original);
      store.connection();
      store.update(1, Map.of("step", 1), replacement);
      store.update(2, Map.of("step", 2), original);
      store.delete(2);
      store.delete(33);
      store.deleteFamily("landcover_parts");
      store.deleteFamily("missing_family");
      store.update(1, Map.of("step", 3), replacement);
    }
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + path); var sql = db.createStatement();
         var rows = sql.executeQuery("SELECT source_id,json_extract(attrs,'$.step'),geom,b.xmin,b.xmax,b.ymin,b.ymax,(SELECT count(*) FROM bounds) FROM features f JOIN bounds b USING(fid)")) {
      assertTrue(rows.next());
      assertEquals(91, rows.getLong(1));
      assertEquals(3, rows.getInt(2));
      assertArrayEquals(new WKBWriter().write(replacement), rows.getBytes(3));
      assertEquals(1, rows.getDouble(4));
      assertEquals(4, rows.getDouble(5));
      assertEquals(2, rows.getDouble(6));
      assertEquals(6, rows.getDouble(7));
      assertEquals(1, rows.getInt(8));
      assertFalse(rows.next());
    }
  }
}
