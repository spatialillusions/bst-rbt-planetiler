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
      Path recovery=root.resolve("merge-recovery").resolve(SourceAcquisitionSupport.fingerprint(MergeOwnedArchives.materializedPlan(plan)));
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

  @Test void recoveryBindsNestedTransactionAndReaderImplementations() throws Exception {
    var classes=new ArrayList<Class<?>>();classes.add(MergeOwnedArchives.class);
    classes.addAll(List.of(MergeOwnedArchives.class.getDeclaredClasses()));
    assertTrue(classes.stream().anyMatch(type->type.getSimpleName().equals("Transactions")));
    assertEquals(SourceAcquisitionSupport.codeIdentity(classes.toArray(Class<?>[]::new)),MergeOwnedArchives.implementationIdentity());
    assertNotEquals(SourceAcquisitionSupport.codeIdentity(MergeOwnedArchives.class),MergeOwnedArchives.implementationIdentity());
    Path a=source("bound-a","alpha",false),b=source("bound-b","beta",false);
    var request=plan("bound",a,b);MergeOwnedArchives.merge(request);
    Path binding=root.resolve("merge-recovery").resolve(SourceAcquisitionSupport.fingerprint(MergeOwnedArchives.materializedPlan(request))).resolve("binding.json");
    var stale=(com.fasterxml.jackson.databind.node.ObjectNode)JSON.readTree(binding.toFile());
    stale.put("code",SourceAcquisitionSupport.codeIdentity(MergeOwnedArchives.class));
    JSON.writeValue(binding.toFile(),stale);
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.merge(request));
  }

  private com.fasterxml.jackson.databind.node.ObjectNode plan(String name,Path a,Path b) {
    var plan=JSON.createObjectNode().put("schema","bst.rbt.owned-layer-merge/v1").put("ownedRoot",root.toString())
      .put("output",root.resolve(name+".mbtiles").toString()).put("report",root.resolve(name+".json").toString())
      .put("maximumOutputBytes",16*1024*1024).put("verificationMode","deep");
    var sources=plan.putArray("sources");
    sources.addObject().put("archive",a.toString()).putArray("layers").add("alpha");
    sources.addObject().put("archive",b.toString()).putArray("layers").add("beta");
    plan.putObject("metadata").put("format","pbf");return plan;
  }

  @Test void qualificationBoundsPreserveSingletonBytesAndDeepConservation() throws Exception {
    Path a=source("a","alpha",false),b=source("b","beta",false);
    // 1001 output addresses: one combined, 999 single payloads and one empty container.
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+a);var insert=db.prepareStatement("INSERT INTO tiles VALUES(10,?,?,?)")) {
      db.setAutoCommit(false);
      for(int x=0;x<1000;x++){insert.setInt(1,x);insert.setInt(2,0);insert.setBytes(3,x==999?new byte[0]:tile("alpha"));insert.executeUpdate();}db.commit();
    }
    Map<?,?> reference=null;
    for(int rows:List.of(500,2000,8000)) {
      var plan=plan("rows"+rows,a,b);
      plan.putObject("mergeQualification").put("enabled",true).put("transactionRows",rows).put("transactionBytes",128*1024*1024).put("compressionWorkers",1);
      var result=MergeOwnedArchives.merge(plan);var metric=(Map<?,?>)result.get("mergeQualification");
      assertEquals(1001L,result.get("tiles"));assertEquals(1000L,result.get("copiedTiles"));assertEquals(1L,result.get("combinedTiles"));
      assertEquals(rows==500?3L:1L,metric.get("commits"));assertEquals("FULL",metric.get("durability"));
      assertTrue(((Number)metric.get("payloadBytes")).longValue()>0);assertTrue(((Number)metric.get("maxRollbackJournalBytes")).longValue()>0);
      if(reference==null)reference=(Map<?,?>)result.get("layerPayloadSha256");else assertEquals(reference,result.get("layerPayloadSha256"));
      try(var db=DriverManager.getConnection("jdbc:sqlite:"+plan.path("output").asText());var sql=db.createStatement();var data=sql.executeQuery("SELECT tile_data FROM tiles WHERE zoom_level=10 AND tile_column=0")) {
        assertTrue(data.next());assertArrayEquals(tile("alpha"),data.getBytes(1));
      }
    }
    var bounded=plan("byte-bound",a,b);bounded.putObject("mergeQualification").put("enabled",true).put("transactionRows",8000).put("transactionBytes",50).put("compressionWorkers",1);
    var metric=(Map<?,?>)MergeOwnedArchives.merge(bounded).get("mergeQualification");
    assertTrue(((Number)metric.get("commits")).longValue()>100);
    assertTrue(((Number)metric.get("maxTransactionPayloadBytes")).longValue()<=50);
  }

  @Test void unfinishedCommittedDatabaseIsRetiredAndPublicationIsIdempotent() throws Exception {
    Path a=source("a","alpha",false),b=source("b","beta",false);var plan=plan("restart",a,b);
    Path recovery=root.resolve("merge-recovery").resolve(SourceAcquisitionSupport.fingerprint(MergeOwnedArchives.materializedPlan(plan)));Files.createDirectories(recovery);
    Path partial=recovery.resolve("output.mbtiles");
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+partial);var sql=db.createStatement()) {
      sql.execute("CREATE TABLE incomplete(value INTEGER)");sql.execute("INSERT INTO incomplete VALUES(1)");
    }
    Files.writeString(Path.of(partial+"-journal"),"unfinished attempt");
    var result=MergeOwnedArchives.merge(plan);assertFalse(result.containsKey("mergeQualification"));
    byte[] published=Files.readAllBytes(Path.of(plan.path("output").asText()));
    assertEquals("pass",MergeOwnedArchives.merge(plan).get("status"));assertArrayEquals(published,Files.readAllBytes(Path.of(plan.path("output").asText())));
    assertTrue(Files.readString(recovery.resolve("retired.jsonl")).contains("closed incomplete merge attempt"));
    Files.write(a,new byte[]{1},StandardOpenOption.APPEND);
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.merge(plan));
  }

  @Test void invalidQualificationAndForeignOwnersFailBeforePublication() throws Exception {
    Path a=source("a","alpha",false),b=source("b","beta",false);var plan=plan("invalid",a,b);
    plan.putObject("mergeQualification").put("enabled",true).put("transactionRows",501).put("transactionBytes",100);
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.merge(plan));assertFalse(Files.exists(root.resolve("merge-recovery")));
    plan.remove("mergeQualification");((com.fasterxml.jackson.databind.node.ObjectNode)plan.path("sources").get(1)).putArray("layers").add("alpha");
    assertThrows(java.io.IOException.class,()->MergeOwnedArchives.merge(plan));assertFalse(Files.exists(Path.of(plan.path("output").asText())));
  }
}
