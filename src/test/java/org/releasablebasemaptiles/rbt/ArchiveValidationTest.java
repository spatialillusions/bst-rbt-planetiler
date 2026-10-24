package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ArchiveValidationTest {
  @org.junit.jupiter.api.io.TempDir Path temporary;
  @Test void parallelScanPreservesAllErrorsAndFirstFiftyExamplesInTileOrder() throws Exception {
    var archive=temporary.resolve("damaged.mbtiles");
    var invalid=new org.locationtech.jts.io.WKTReader().read("POLYGON((10 10,12 12,10 12,12 10,10 10))");
    var badTile=new com.onthegomap.planetiler.VectorTile(2);badTile.addLayerFeatures("park_polygon",List.of(new com.onthegomap.planetiler.VectorTile.Feature("park_polygon",0,com.onthegomap.planetiler.VectorTile.encodeGeometry(invalid,2),Map.of("unknown","bad"))));
    try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive);var sql=db.createStatement()){
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)");
      try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(?,?,?,?)")){
        for(int i=99;i>=0;i--){insert.setInt(1,7);insert.setInt(2,i);insert.setInt(3,20);insert.setBytes(4,i==7?badTile.encode():new byte[]{31,-117,0,(byte)i});insert.executeUpdate();}
        insert.setInt(1,-1);insert.setInt(2,1);insert.setInt(3,1);insert.setBytes(4,null);insert.executeUpdate();
        insert.setInt(1,7);insert.setInt(2,7);insert.setInt(3,20);insert.setBytes(4,new byte[]{31,-117,0});insert.executeUpdate();
      }
    }
    var contract=new LayerContract(Path.of("config/layer-contract.json"));var one=ValidateArchive.scan(archive,contract,false,1,"coordinate");var four=ValidateArchive.scan(archive,contract,false,4,"physical");
    for(String key:List.of("status","tiles","features","errors","layers","categories","errorsByLayer","examples"))assertEquals(one.get(key),four.get(key),key);
    assertEquals("fail",four.get("status"));assertEquals(104L,four.get("errors"));assertEquals(50,((List<?>)four.get("examples")).size());
    var examples=(List<?>)four.get("examples");assertEquals("tile-address",((Map<?,?>)examples.getFirst()).get("category"));
    var expectedColumns=new java.util.ArrayList<Integer>();for(int x=0;x<47;x++){expectedColumns.add(x);if(x==7){expectedColumns.add(x);expectedColumns.add(x);expectedColumns.add(x);}}
    for(int i=1;i<50;i++)assertEquals(expectedColumns.get(i-1),((List<?>)((Map<?,?>)examples.get(i)).get("xyz")).get(1));
    try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive);var sql=db.createStatement()){sql.execute("ALTER TABLE tiles RENAME TO physical_tiles");sql.execute("CREATE VIEW tiles AS SELECT * FROM physical_tiles");}
    var view=ValidateArchive.scan(archive,contract,false,4,"physical");
    for(String key:List.of("status","tiles","features","errors","layers","categories","errorsByLayer","examples"))assertEquals(one.get(key),view.get(key),"view "+key);
  }
  @Test void fullTileAuditDetectsWrongExtentAndInvalidPolygonInsteadOfAcceptingReadableMvt() throws Exception {
    var contract=new LayerContract(Path.of("config/layer-contract.json"));var reader=new org.locationtech.jts.io.WKTReader();
    var invalid=reader.read("POLYGON((10 10,12 12,10 12,12 10,10 10))");
    var tile=new com.onthegomap.planetiler.VectorTile();tile.addLayerFeatures("park_polygon",List.of(new com.onthegomap.planetiler.VectorTile.Feature("park_polygon",0,com.onthegomap.planetiler.VectorTile.encodeGeometry(invalid),Map.of("name","bad","area",1.0))));
    var audit=new ValidateArchive.Audit();ValidateArchive.inspectTile(tile.encode(),13,0,0,contract,audit);
    assertEquals(1,audit.tiles);assertEquals(1,audit.features);assertTrue(audit.categories.containsKey("extent"));assertTrue(audit.categories.containsKey("invalid-polygon"));
    var good=new com.onthegomap.planetiler.VectorTile(2);good.addLayerFeatures("park_polygon",List.of(new com.onthegomap.planetiler.VectorTile.Feature("park_polygon",0,com.onthegomap.planetiler.VectorTile.encodeGeometry(reader.read("POLYGON((10 10,12 10,12 12,10 10))"),2),Map.of("name","good","area",1.0))));
    var valid=new ValidateArchive.Audit();ValidateArchive.inspectTile(good.encode(),13,0,0,contract,valid);assertEquals(0,valid.errors);
  }
}
