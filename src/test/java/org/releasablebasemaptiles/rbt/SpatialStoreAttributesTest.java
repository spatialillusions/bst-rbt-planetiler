package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

class SpatialStoreAttributesTest {
  @TempDir Path temporary;

  @Test void attributesPreserveWkbExactBoundsSpatialIndexAndSourceIdentity() throws Exception {
    var shape=new WKTReader().read("POLYGON((-100000.0003 -50,100000.0004 -50,100000.0004 50,-100000.0003 -50))");
    try(var store=new SpatialStore(temporary.resolve("attributes.sqlite"))) {
      store.add("landcover_source",9_007_199_254_740_991L,Map.of("_key","wood"),shape);
      var connection=store.connection(); byte[] wkb; String bounds; long fid;
      try(var sql=connection.createStatement()) {
        sql.execute("CREATE TABLE bounds_writes(value INTEGER)");
        sql.execute("CREATE TRIGGER count_bounds AFTER UPDATE OF xmin,xmax,ymin,ymax ON features BEGIN INSERT INTO bounds_writes VALUES(1); END");
        try(var rows=sql.executeQuery("SELECT f.fid,f.geom,json_array(f.xmin,f.xmax,f.ymin,f.ymax,b.xmin,b.xmax,b.ymin,b.ymax) FROM features f JOIN bounds b ON b.fid=f.fid")) {
          assertTrue(rows.next());fid=rows.getLong(1);wkb=rows.getBytes(2);bounds=rows.getString(3);
        }
      }
      float area=5292.174f;
      for(int index=0;index<3;index++) store.updateAttributes(fid,Map.of("_key","wood","_cellx",-1,"_currentZoom",13-index,"area",area));
      try(var sql=store.connection().createStatement();var rows=sql.executeQuery("SELECT f.family,f.source_id,f.geom,f.attrs,json_array(f.xmin,f.xmax,f.ymin,f.ymax,b.xmin,b.xmax,b.ymin,b.ymax),(SELECT count(*) FROM bounds_writes) FROM features f JOIN bounds b ON b.fid=f.fid")) {
        assertTrue(rows.next());assertEquals("landcover_source",rows.getString(1));assertEquals(9_007_199_254_740_991L,rows.getLong(2));
        assertArrayEquals(wkb,rows.getBytes(3));assertEquals(bounds,rows.getString(5));assertEquals(0,rows.getInt(6));
        var attrs=new ObjectMapper().readTree(rows.getString(4));assertEquals(11,attrs.path("_currentZoom").asInt());assertEquals((double)area,attrs.path("area").asDouble());
        assertFalse(rows.next());
      }
      // Real geometry changes must still synchronize the RTree, including after attribute-only changes.
      store.update(fid,Map.of("_key","wood"),shape.buffer(100));
      try(var sql=store.connection().createStatement();var rows=sql.executeQuery("SELECT count(*) FROM bounds_writes")) { assertTrue(rows.next());assertEquals(1,rows.getInt(1)); }
      assertThrows(IllegalArgumentException.class,()->store.updateAttributes(-1,Map.of()));
    }
  }
}
