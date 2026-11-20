package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vector_tile.VectorTileProto.Tile;

class MergeParallelCompressionTest {
  @TempDir Path root;
  private static final ObjectMapper JSON = new ObjectMapper();

  private static byte[] sourceTile(String name, int x) throws IOException {
    // The only empty coordinate is a singleton with stride three and a combined tile with stride one.
    if (x == 13) return new byte[0];
    var feature = Tile.Feature.newBuilder().setId(x).setType(Tile.GeomType.POINT)
      .addGeometry(9).addGeometry(2 * x).addGeometry(0);
    var layer = Tile.Layer.newBuilder().setVersion(2).setName(name).setExtent(4096).addFeatures(feature);
    byte[] raw = Tile.newBuilder().addLayers(layer).build().toByteArray();
    return x % 2 == 0 ? raw : gzip(raw);
  }

  private static byte[] gzip(byte[] raw) throws IOException {
    var stored = new ByteArrayOutputStream();
    try (var stream = new GZIPOutputStream(stored)) {
      stream.write(raw);
    }
    return stored.toByteArray();
  }

  private Path source(String name, int stride) throws Exception {
    Path path=root.resolve(name+".mbtiles");
    try (var db=DriverManager.getConnection("jdbc:sqlite:"+path); var sql=db.createStatement()) {
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");
      try (var insert=db.prepareStatement("INSERT INTO tiles VALUES(8,?,0,?)")) {
        for (int x=0;x<128;x+=stride) {
          insert.setInt(1,x); insert.setBytes(2,sourceTile(name, x)); insert.executeUpdate();
        }
      }
    }
    return path;
  }

  private static void await(CountDownLatch latch, String event) throws IOException {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) throw new IOException("Timed out waiting for " + event);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new IOException("Interrupted while waiting for " + event, interrupted);
    }
  }

  @Test void laterCombinedResultFinishesBeforeFirstAndKeepsItsAddress() throws Exception {
    Path a = source("a", 1), b = source("b", 1);
    var serial = plan("serial-order", 1, 65536, a, b);
    var baseline = MergeOwnedArchives.merge(serial);
    var candidate = plan("two-workers-order", 2, 65536, a, b);
    var firstStarted = new CountDownLatch(1);
    var thirdStarted = new CountDownLatch(1);
    var result = MergeOwnedArchives.merge(candidate, raw -> {
      var tile = Tile.parseFrom(raw);
      if (tile.getLayersCount() > 0) {
        long x = tile.getLayers(0).getFeatures(0).getId();
        if (x == 0) {
          firstStarted.countDown();
          await(thirdStarted, "the third combined task");
        } else if (x == 1) {
          await(firstStarted, "the first combined task");
        } else if (x == 2) {
          // With one worker held at x=0, x=2 can start only after the x=1 future has completed.
          thirdStarted.countDown();
        }
      }
      return gzip(raw);
    });
    assertEquals(0, firstStarted.getCount());
    assertEquals(0, thirdStarted.getCount());
    assertEquals(contents(serial), contents(candidate));
    assertEquals(128L, ((Number) result.get("combinedTiles")).longValue());
    assertEquals("deep", result.get("verificationMode"));
    assertEquals(baseline.get("layerCounts"), result.get("layerCounts"));
    assertEquals(baseline.get("layerPayloadSha256"), result.get("layerPayloadSha256"));
  }

  private ObjectNode plan(String name,int workers,long bytes,Path a,Path b) {
    var plan=JSON.createObjectNode().put("schema","bst.rbt.owned-layer-merge/v1").put("ownedRoot",root.toString())
      .put("output",root.resolve(name+".mbtiles").toString()).put("report",root.resolve(name+".json").toString())
      .put("maximumOutputBytes",16L<<20).put("verificationMode","deep");
    var sources=plan.putArray("sources");
    sources.addObject().put("archive",a.toString()).putArray("layers").add("a");
    sources.addObject().put("archive",b.toString()).putArray("layers").add("b");
    plan.putObject("metadata").put("format","pbf");
    plan.putObject("mergeQualification").put("enabled",true).put("transactionRows",500).put("transactionBytes",128L<<20)
      .put("compressionWorkers",workers).put("compressionQueueBytes",bytes);
    return plan;
  }

  private List<String> contents(ObjectNode plan) throws Exception {
    var rows=new ArrayList<String>();
    try (var db=DriverManager.getConnection("jdbc:sqlite:"+plan.path("output").asText());var sql=db.createStatement()) {
      try (var data=sql.executeQuery("SELECT zoom_level,tile_column,tile_row,hex(tile_data) FROM tiles ORDER BY 1,2,3")) {
        while(data.next()) rows.add(data.getInt(1)+"/"+data.getInt(2)+"/"+data.getInt(3)+" "+data.getString(4));
      }
      try (var data=sql.executeQuery("SELECT name,value FROM metadata ORDER BY name")) {
        while(data.next()) rows.add(data.getString(1)+"="+data.getString(2));
      }
    }
    return rows;
  }

  private void assertSingletonsUnchanged(ObjectNode plan) throws Exception {
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + plan.path("output").asText());
         var sql = db.createStatement();
         var rows = sql.executeQuery("SELECT tile_column, tile_data FROM tiles WHERE tile_column % 3 <> 0")) {
      int count = 0;
      while (rows.next()) {
        int x = rows.getInt(1);
        assertArrayEquals(sourceTile("a", x), rows.getBytes(2), "singleton at 8/" + x + "/0");
        count++;
      }
      assertEquals(85, count);
    }
  }

  @Test void orderedWorkersMatchAllStoredPayloadsAndHandleTightBudget() throws Exception {
    Path a=source("a",1), b=source("b",3);
    var serial=plan("serial",1,65536,a,b);
    var baseline=MergeOwnedArchives.merge(serial);
    var expected=contents(serial);
    for (int workers : List.of(2,4)) {
      for (long bytes : List.of(1L,65536L)) {
        var candidate=plan("parallel-"+workers+"-"+bytes,workers,bytes,a,b);
        var result=MergeOwnedArchives.merge(candidate);
        assertEquals(expected,contents(candidate));
        assertSingletonsUnchanged(candidate);
        for(String key:List.of("layerPayloadSha256","layerCounts","copiedTiles","combinedTiles"))
          assertEquals(baseline.get(key),result.get(key));
        var metrics=JSON.valueToTree(result).path("mergeQualification").path("compression");
        assertTrue(metrics.path("peakReservedBytes").asLong()<=bytes);
        assertTrue(metrics.path("peakPending").asInt()<=2*workers);
        assertEquals(bytes==1?0:43,metrics.path("submittedCombined").asLong());
        if(bytes==1)assertTrue(metrics.path("serialFallbacks").asLong()>=43);
      }
    }
  }

  @Test void failedWorkerNeverPublishesAndClosedAttemptCanRetry() throws Exception {
    Path a=source("a",1), b=source("b",3);
    var request=plan("retry",2,65536,a,b);
    var calls=new AtomicInteger();
    assertThrows(IOException.class,()->MergeOwnedArchives.merge(request,raw->{
      calls.incrementAndGet(); throw new IOException("fixture compressor failed");
    }));
    assertTrue(calls.get()>0);
    assertFalse(Files.exists(Path.of(request.path("output").asText())));
    assertFalse(Files.exists(Path.of(request.path("report").asText())));
    assertEquals("pass",MergeOwnedArchives.merge(request).get("status"));
  }

  @Test void invalidCompressionSettingsFailBeforeRecoveryWrites() throws Exception {
    var request=plan("invalid",3,65536,root.resolve("a"),root.resolve("b"));
    assertThrows(IOException.class,()->MergeOwnedArchives.merge(request));
    request.withObject("/mergeQualification").put("compressionWorkers",2).put("compressionQueueBytes",0);
    assertThrows(IOException.class,()->MergeOwnedArchives.merge(request));
    assertFalse(Files.exists(root.resolve("merge-recovery")));
  }
}
