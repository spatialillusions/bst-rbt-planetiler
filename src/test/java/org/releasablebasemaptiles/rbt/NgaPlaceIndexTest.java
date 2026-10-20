package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.layers.NgaPlaceIndex;
import org.releasablebasemaptiles.rbt.layers.PlaceLayers;

class NgaPlaceIndexTest {
  @TempDir Path temporary;
  private static final String HEADER="ufi\tfull_nm_nd\tlat_dd\tlong_dd\tdisplay\tdesig_cd\tname_rank\tnt\tterm_dt_f\n";
  private Path naturalEarth() throws Exception {
    Path path=temporary.resolve("ne.gpkg");
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+path);var sql=connection.createStatement()) { sql.execute("CREATE TABLE ne_10m_populated_places(name TEXT,nameascii TEXT,rank_max INTEGER,pop_max INTEGER,geom BLOB)"); }
    return path;
  }
  @Test void diskLookupPreservesAliasesPreferredRowsRetirementDistanceAndOrdinalTies() throws Exception {
    Path source=temporary.resolve("source.tsv"),index=temporary.resolve("index.sqlite");
    Files.writeString(source,HEADER+
      "001\tLocal\t10\t10\t1,2\tPPL\t1\tN\t\n"+
      "001\tConventional\t10\t10\t1,3\tPPLC\t1\tC\t2020\n"+
      "002\tLocal\t10\t10\t1,4\tPPLC\t1\tN\t\n"+
      "003\tRetired\t10\t10\t1\tPPL\t1\tN\t2020\n"+
      "004\t\u0130stanbul\t10\t10.5\t\tPPL\t1\tN\t\n"+
      "005\tCorner\t10.5\t10.5\t1\tPPL\t1\tN\t\n"+
      "006\tAlias\t10\t10\t1\tPPL\t2\tV\t\n"+
      "006\tPreferred\t10\t10\t2\tPPL\t1\tN\t\n");
    String hash=PreparePlaceIndex.sha256(source);assertEquals(8,NgaPlaceIndex.build(source,index,hash));
    Path ne=naturalEarth();
    try(var memory=PlaceLayers.load(source,ne);var disk=PlaceLayers.loadIndexed(index,hash,ne)) {
      for(String name:new String[]{"Local","Retired","i\u0307stanbul","Corner","Alias","Missing"}) assertEquals(memory.matchNga(name,"",10,10),disk.matchNga(name,"",10,10),name);
      assertEquals("001",disk.matchNga("Local","",10,10).ufi());
      assertEquals("C",disk.matchNga("Local","",10,10).nameType());
      assertNull(disk.matchNga("Retired","",10,10));assertNull(disk.matchNga("Corner","",10,10));
      assertEquals("004",disk.matchNga("","i\u0307stanbul",10,10).ufi());
      assertEquals("006",disk.matchNga("Alias","",10,10).ufi());
      try(var pool=java.util.concurrent.Executors.newFixedThreadPool(4)) {
        var futures=new java.util.ArrayList<java.util.concurrent.Future<String>>();
        for(int i=0;i<100;i++) futures.add(pool.submit(()->disk.matchNga("Local","",10,10).ufi()));
        for(var future:futures)assertEquals("001",future.get());
      }
    }
    assertThrows(IllegalArgumentException.class,()->NgaPlaceIndex.open(index,"wrong-source"));
    assertThrows(IllegalArgumentException.class,()->NgaPlaceIndex.build(source,index,hash));
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+index);var sql=connection.createStatement();var rows=sql.executeQuery("EXPLAIN QUERY PLAN SELECT ufi,lon,lat,ordinal FROM variants WHERE name='local' AND lon BETWEEN 9.5 AND 10.5 AND lat BETWEEN 9.5 AND 10.5")) {
      assertTrue(rows.next());assertTrue(rows.getString("detail").contains("COVERING INDEX variants_name"));
    }
  }
  @Test void emptyRegionalIndexIsValidAndReadersCloseExplicitly() throws Exception {
    Path source=temporary.resolve("empty.tsv"),index=temporary.resolve("empty.sqlite");Files.writeString(source,HEADER);
    assertEquals(0,NgaPlaceIndex.build(source,index,"empty"));
    var reader=NgaPlaceIndex.open(index,"empty");assertNull(reader.match("Anything","",-77,39));reader.close();
    assertThrows(IllegalStateException.class,()->reader.match("Anything","",-77,39));
  }
  @Test void incompleteSourceSchemaNeverPublishesCompleteMetadata() throws Exception {
    Path source=temporary.resolve("broken.tsv"),index=temporary.resolve("broken.sqlite");Files.writeString(source,"ufi\tname\n001\tBroken\n");
    assertThrows(IllegalArgumentException.class,()->NgaPlaceIndex.build(source,index,"broken"));
    assertThrows(IllegalArgumentException.class,()->NgaPlaceIndex.open(index,"broken"));
  }
}
