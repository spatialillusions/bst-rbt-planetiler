package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.sql.DriverManager;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class MergeDirectPmtilesTest {
  @TempDir Path root;
  static final ObjectMapper JSON=new ObjectMapper();
  // A valid empty MVT layer with its name, extent 4096 and version 2.
  private static byte[] layer(String name){
    byte[] chars=name.getBytes(java.nio.charset.StandardCharsets.US_ASCII), data=new byte[chars.length+9];
    data[0]=26;data[1]=(byte)(data.length-2);data[2]=10;data[3]=(byte)chars.length;
    System.arraycopy(chars,0,data,4,chars.length);
    int i=4+chars.length;data[i++]=40;data[i++]=(byte)128;data[i++]=32;data[i++]=120;data[i]=2;
    return data;
  }
  private Path source(String name,int x) throws Exception {
    Path p=root.resolve(name+".mbtiles");
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+p);var stmt=db.createStatement()){
      stmt.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");
      try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(4,?,0,?)")){
        insert.setInt(1,0);insert.setBytes(2,layer(name));insert.executeUpdate();
        insert.setInt(1,x);insert.setBytes(2,x==1?new byte[0]:DirectPmtilesFormat.gzip(layer(name)));insert.executeUpdate();
      }
    }
    return p;
  }
  @Test void bothSinksPreserveStoredTilesAndDirectQaCountsRealAddresses() throws Exception {
    String first="water_polygon",second="building_polygon";
    var p=JSON.createObjectNode().put("schema","bst.rbt.owned-layer-merge/v1").put("ownedRoot",root.toString())
      .put("maximumOutputBytes",16<<20).put("verificationMode","deep");
    var src=p.putArray("sources");
    src.addObject().put("archive",source(first,1).toString()).putArray("layers").add(first);
    src.addObject().put("archive",source(second,2).toString()).putArray("layers").add(second);
    p.putObject("metadata").put("format","pbf").put("minzoom","0").put("maxzoom","13").put("json","{\"vector_layers\":[]}")
      .put("rbt:implemented_layers",first+","+second).put("rbt:source_scope","Reference-complete buffered regional context; not global ranks");
    p.put("output",root.resolve("merged.mbtiles").toString()).put("report",root.resolve("legacy.json").toString());
    var legacy=MergeOwnedArchives.merge(p);
    Path out=root.resolve("merged.pmtiles"),report=root.resolve("direct.json");
    p.put("output",out.toString()).put("report",report.toString()).put("archiveFormat","pmtiles").put("minimumFreeBytes",0);
    var direct=MergeOwnedArchives.merge(p);
    assertEquals(legacy.get("layerCounts"),direct.get("layerCounts"));
    assertEquals(legacy.get("layerPayloadSha256"),direct.get("layerPayloadSha256"));
    assertTrue(org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(direct),JSON.valueToTree(MergeOwnedArchives.merge(p))));
    try(var reader=new DirectPmtilesReader(out);var db=DriverManager.getConnection("jdbc:sqlite:"+root.resolve("merged.mbtiles"));var stmt=db.createStatement();
        var rows=stmt.executeQuery("SELECT tile_column,tile_data FROM tiles ORDER BY tile_column")){
      while(rows.next()){
        byte[] tile=rows.getBytes(2), actual=reader.tile(DirectPmtilesFormat.id(4,rows.getInt(1),0));
        if(tile.length==0)assertNull(actual);else assertArrayEquals(tile,actual);
      }
    }
    var qa=DirectPmtilesValidation.verify(out,report,Set.of(first,second),"regional","deep",new LayerContract(Path.of("config/layer-contract.json")));
    assertEquals(2L,qa.get("tiles"));assertEquals(1L,qa.get("omittedEmptyTiles"));assertEquals("pass",qa.get("status"));
    Files.delete(report);
    assertThrows(Exception.class,()->MergeOwnedArchives.merge(p));
    assertTrue(Files.exists(out));assertTrue(Files.exists(root.resolve(first+".mbtiles")));
  }
}
