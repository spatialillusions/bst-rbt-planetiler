package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MergeOwnedArchivesTest {
  @TempDir Path root;
  private static final ObjectMapper JSON=new ObjectMapper();

  private byte[] tile(String name) {
    byte[] bytes=name.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    byte[] layer=new byte[bytes.length+7];int i=0;
    layer[i++]=10;layer[i++]=(byte)bytes.length;System.arraycopy(bytes,0,layer,i,bytes.length);i+=bytes.length;
    layer[i++]=40;layer[i++]=(byte)128;layer[i++]=32;layer[i++]=120;layer[i]=2;
    byte[] result=new byte[layer.length+2];result[0]=26;result[1]=(byte)layer.length;System.arraycopy(layer,0,result,2,layer.length);return result;
  }

  private Path source(String name,String layer,boolean empty) throws Exception {
    Path path=root.resolve(name+".mbtiles");Class.forName("org.sqlite.JDBC");
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+path);var sql=db.createStatement()) {
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");
      try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(0,0,0,?)")){insert.setBytes(1,empty?new byte[0]:tile(layer));insert.executeUpdate();}
    }
    return path;
  }

  @Test void routineAndDeepMergePreserveLayerOwnershipAndEmptyContainers() throws Exception {
    Path a=source("a","alpha",false),b=source("b","beta",false),empty=source("empty","gamma",true);
    for(String mode:List.of("routine","deep")) {
      var plan=JSON.createObjectNode().put("schema","bst.rbt.owned-layer-merge/v1").put("ownedRoot",root.toString())
        .put("output",root.resolve(mode+".mbtiles").toString()).put("report",root.resolve(mode+".json").toString()).put("maximumOutputBytes",1024*1024).put("verificationMode",mode);
      var sources=plan.putArray("sources");
      for(var entry:List.of(Map.entry(a,"alpha"),Map.entry(b,"beta"),Map.entry(empty,"gamma")))sources.addObject().put("archive",entry.getKey().toString()).put("expectedTiles",1).putArray("layers").add(entry.getValue());
      plan.putObject("metadata").put("format","pbf");
      var result=MergeOwnedArchives.merge(plan);assertEquals(1L,result.get("tiles"));assertEquals(3,result.get("completedSources"));
      assertEquals("pass",result.get("status"));assertTrue(Files.size(root.resolve(mode+".mbtiles"))>0);
      assertEquals("pass",MergeOwnedArchives.merge(plan).get("status"));
      Path recovery=root.resolve("merge-recovery").resolve(SourceAcquisitionSupport.fingerprint(plan));
      Files.move(root.resolve(mode+".json"),recovery.resolve("report.json"));
      assertEquals("pass",MergeOwnedArchives.merge(plan).get("status"));
      assertTrue(Files.exists(root.resolve(mode+".json")));
    }
  }

  @Test void invalidExtentAndUndeclaredLayersFailInline() throws Exception {
    byte[] data=tile("alpha");
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.layers(data,0,Set.of("beta")));
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.layers(data,13,Set.of("alpha")));
    assertEquals(0,MergeOwnedArchives.layers(new byte[0],0,Set.of("alpha")).size());
  }
}
