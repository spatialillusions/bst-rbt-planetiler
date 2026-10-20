package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.Map;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;

class SpatialStoreNumbersTest {
  @TempDir Path temporary;
  @Test void float32AreasSurviveGenericJsonDecodingAfterInsertAndCascadeUpdate() throws Exception {
    var geometry=new org.locationtech.jts.io.WKTReader().read("POLYGON((0 0,1 0,1 1,0 0))");
    try(var store=new SpatialStore(temporary.resolve("numbers.sqlite"))) {
      float area=5292.174f;long identifier=9_007_199_254_740_991L;
      store.add("cemetery",1,Map.of("area",area,"id",identifier,"double",1.23456789012345,"flag",true),geometry);
      long fid;
      try(var query=store.connection().createStatement();var rows=query.executeQuery("SELECT fid,attrs FROM features")) {
        assertTrue(rows.next());fid=rows.getLong(1);
        var attrs=new com.fasterxml.jackson.databind.ObjectMapper().readValue(rows.getString(2),Map.class);
        assertEquals((double)area,((Number)attrs.get("area")).doubleValue());assertEquals(identifier,((Number)attrs.get("id")).longValue());assertEquals(1.23456789012345,attrs.get("double"));assertEquals(true,attrs.get("flag"));
      }
      float replacement=99629.76f;store.update(fid,Map.of("area",replacement),geometry);
      try(var query=store.connection().createStatement();var rows=query.executeQuery("SELECT attrs FROM features")) {
        assertTrue(rows.next());var attrs=new com.fasterxml.jackson.databind.ObjectMapper().readValue(rows.getString(1),Map.class);
        assertEquals((double)replacement,((Number)attrs.get("area")).doubleValue());
      }
    }
  }
}
