package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;

/** Cross-implementation qualification uses the installed pinned Go converter and upstream Python reader. */
class DirectPmtilesIndependentTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  @TempDir Path root;

  private record Tile(int z, int x, int tms, byte[] bytes) {}

  private static byte[] gzip(byte[] plain) throws Exception {
    var out = new ByteArrayOutputStream();
    try (var stream = new GZIPOutputStream(out)) {
      stream.write(plain);
    }
    return out.toByteArray();
  }

  @Test void centreForEasternAndWesternBoundsUsesWideArithmetic() throws Exception {
    for (int sign : List.of(-1, 1)) {
      int west = sign < 0 ? -179 : 160;
      int east = sign < 0 ? -160 : 179;
      var metadata = JSON.createObjectNode().put("format", "pbf")
        .put("bounds", west + ",-10," + east + ",20");
      Path output = root.resolve(sign + ".pmtiles");
      BoundedPmtiles.write(output, root.resolve("scratch" + sign), metadata, 0,
        sink -> sink.put(2, sign > 0 ? 3 : 0, 2, gzip(new byte[0])));
      try (var input = Files.newInputStream(output)) {
        var header = ByteBuffer.wrap(input.readNBytes(127)).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(sign * 1_695_000_000, header.getInt(119));
        assertEquals(50_000_000, header.getInt(123));
      }
    }
  }

  @Test void specCoordinatesAgreeWithIndependentHilbertVectors() throws Exception {
    // XYZ vectors from pmtiles.tile.zxy_to_tileid 3.8.1, including extreme corners at max RBT zoom.
    int[][] vectors = {
      {2, 0, 0, 5}, {2, 0, 3, 10}, {2, 3, 3, 15}, {2, 3, 0, 20},
      {8, 0, 128, 38_229}, {8, 255, 127, 70_997}, {13, 8_191, 0, 89_478_484},
      {13, 0, 8_191, 44_739_242}, {13, 8_191, 8_191, 67_108_863}
    };
    for (int[] v : vectors) {
      assertEquals(v[3], DirectPmtilesFormat.id(v[0], v[1], (1 << v[0]) - 1 - v[2]));
    }
  }

  @Test void finalSharedContentAcrossZoomBoundaryHasTwoEntryStarts() throws Exception {
    Path output = root.resolve("zoom-edge.pmtiles");
    var metadata = JSON.createObjectNode().put("format", "pbf").put("json", "{\"vector_layers\":[]}");
    byte[] same = gzip(new byte[0]);
    BoundedPmtiles.write(output, root.resolve("scratch"), metadata, 0, sink -> {
      sink.put(2, 0, 3, same);  // TileID 5
      sink.put(1, 1, 1, same);  // TileID 4
    });
    try (var input = Files.newInputStream(output)) {
      var header = ByteBuffer.wrap(input.readNBytes(127)).order(ByteOrder.LITTLE_ENDIAN);
      assertEquals(2, header.getLong(72));
      // Native v1.31.2 verify infers the highest zoom from the last directory entry's start.
      assertEquals(2, header.getLong(80));
      assertEquals(1, header.getLong(88));
      assertEquals(1, header.get(100));
      assertEquals(2, header.get(101));
    }
  }

  @Test void interruptedFamilyMergeRetainsInputsAndRetriesFromOwnedStaging() throws Exception {
    var metadata = JSON.createObjectNode().put("format", "pbf").put("json", "{\"vector_layers\":[]}");
    byte[] layerA = {26, 8, 10, 1, 97, 40, -128, 32, 120, 2};
    byte[] layerB = {26, 8, 10, 1, 98, 40, -128, 32, 120, 2};
    Path a = root.resolve("a.mbtiles"), b = root.resolve("b.mbtiles");
    writeMbtiles(a, List.of(new Tile(0, 0, 0, layerA), new Tile(1, 0, 0, layerA)), metadata);
    writeMbtiles(b, List.of(new Tile(1, 0, 0, layerB)), metadata);
    byte[] retainedA = Files.readAllBytes(a), retainedB = Files.readAllBytes(b);
    Path output = root.resolve("published.pmtiles"), report = root.resolve("published.json");
    var plan = JSON.createObjectNode().put("schema", "bst.rbt.owned-layer-merge/v1")
      .put("ownedRoot", root.toString()).put("output", output.toString()).put("report", report.toString())
      .put("archiveFormat", "pmtiles").put("minimumFreeBytes", 0).put("maximumOutputBytes", 1024 * 1024)
      .put("verificationMode", "deep");
    plan.set("metadata", metadata);
    plan.putObject("mergeOptions").put("compressionWorkers", 1);
    var sources = plan.putArray("sources");
    sources.addObject().put("archive", a.toString()).put("expectedTiles", 2).putArray("layers").add("a");
    sources.addObject().put("archive", b.toString()).put("expectedTiles", 1).putArray("layers").add("b");
    assertThrows(IOException.class, () -> MergeOwnedArchives.merge(plan, raw -> {
      throw new IOException("interrupted at overlapping address");
    }));
    assertFalse(Files.exists(output));
    assertFalse(Files.exists(report));
    Path recovery = root.resolve("merge-recovery").resolve(
      SourceAcquisitionSupport.fingerprint(MergeOwnedArchives.materializedPlan(plan)));
    assertTrue(Files.exists(recovery.resolve("direct-scratch/payloads.bin")));
    Files.writeString(output, "already belongs to another operation");
    assertThrows(IOException.class, () -> MergeOwnedArchives.merge(plan));
    assertEquals("already belongs to another operation", Files.readString(output));
    Files.delete(output);
    assertEquals("pass", MergeOwnedArchives.merge(plan).get("status"));
    assertFalse(Files.exists(recovery.resolve("direct-scratch")));
    assertTrue(Files.exists(recovery.resolve("retired.jsonl")));
    byte[] accepted = Files.readAllBytes(output);
    assertEquals("pass", MergeOwnedArchives.merge(plan).get("status"));
    assertArrayEquals(accepted, Files.readAllBytes(output));
    assertArrayEquals(retainedA, Files.readAllBytes(a));
    assertArrayEquals(retainedB, Files.readAllBytes(b));
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "RBT_PMTILES_QUALIFICATION_CLI", matches = ".+")
  void compareAgainstPinnedConverterAndIndependentReader() throws Exception {
    compareFixture(2);
  }

  @Test
  @EnabledIfEnvironmentVariable(named = "RBT_PMTILES_QUALIFICATION_CLI", matches = ".+")
  void compareThirdTierAgainstPinnedConverterAndIndependentReader() throws Exception {
    compareFixture(3);
  }

  private void compareFixture(int expectedDirectoryDepth) throws Exception {
    var metadata = JSON.createObjectNode().put("format", "pbf").put("name", "Coastal islands")
      .put("attribution", "Fixture").put("scheme", "tms").put("minzoom", "1").put("maxzoom", "13")
      .put("json", "{\"vector_layers\":[{\"id\":\"a\",\"fields\":{}},{\"id\":\"b\",\"fields\":{}}]}")
      .put("bounds", "-180,-85,180,85").put("center", "179.5,-16.4,5");
    // Valid empty MVT layers, equal source lengths and deliberately distinct payload bytes.
    byte[] a = {26, 5, 10, 1, 97, 120, 2};
    byte[] b = {26, 5, 10, 1, 98, 120, 2};
    byte[] gzA = gzip(a), gzEmpty = gzip(new byte[0]);
    var tiles = new ArrayList<Tile>();
    int tileCount = expectedDirectoryDepth == 2 ? 4102 : 30;
    for (int i = tileCount - 1; i >= 0; i--) {
      int x = i % 2 == 0 ? i % 4096 : 8191 - i % 4096;
      tiles.add(new Tile(13, x, 511 + 2 * (i / 4096), i % 3 == 0 ? gzA : i % 3 == 1 ? a : b));
    }
    tiles.addAll(List.of(new Tile(0, 0, 0, new byte[0]), new Tile(1, 0, 1, a),
      new Tile(1, 0, 0, a), new Tile(1, 1, 1, gzEmpty), new Tile(8, 255, 128, b),
      new Tile(3, 7, 7, gzA), new Tile(4, 0, 15, gzA))); // IDs 84 and 85 share one payload
    Path source = root.resolve("reference.mbtiles");
    writeMbtiles(source, tiles, metadata);
    byte[] original = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source));
    Path direct = root.resolve("direct.pmtiles");
    BoundedPmtiles.TileProducer producer = sink -> {
      for (var tile : tiles) sink.put(tile.z, tile.x, tile.tms, tile.bytes);
    };
    if (expectedDirectoryDepth == 2) {
      BoundedPmtiles.write(direct, root.resolve("scratch"), metadata, 0, producer, data -> new byte[]{1});
    } else {
      BoundedPmtiles.write(direct, root.resolve("scratch"), metadata, 0, producer, 4, 3);
    }
    String python = System.getenv().getOrDefault("RBT_PMTILES_QUALIFICATION_PYTHON", "python");
    Path oracle = Path.of(getClass().getResource("/fixtures/verify_direct_pmtiles.py").toURI());
    Path log = root.resolve("oracle.log");
    var process = new ProcessBuilder(python, "-B", oracle.toString(),
      System.getenv("RBT_PMTILES_QUALIFICATION_CLI"), source.toString(), direct.toString(),
      Integer.toString(expectedDirectoryDepth))
      .directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    int status = process.waitFor();
    String evidence = Files.readString(log);
    assertEquals(0, status, evidence);
    System.out.println(evidence.lines().reduce((prior, last) -> last).orElseThrow());
    assertArrayEquals(original, MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source)));
    assertFalse(Files.exists(root.resolve("scratch")));
  }

  private static void writeMbtiles(Path source, List<Tile> tiles, ObjectNode metadata) throws Exception {
    try (var db = DriverManager.getConnection("jdbc:sqlite:" + source); var sql = db.createStatement()) {
      db.setAutoCommit(false);
      sql.execute("CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT)");
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB," +
        "PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");
      try (var insert = db.prepareStatement("INSERT INTO metadata VALUES(?,?)")) {
        for (var entry : metadata.properties()) {
          insert.setString(1, entry.getKey());
          insert.setString(2, entry.getValue().asText());
          insert.executeUpdate();
        }
      }
      try (var insert = db.prepareStatement("INSERT INTO tiles VALUES(?,?,?,?)")) {
        for (var tile : tiles) {
          insert.setInt(1, tile.z); insert.setInt(2, tile.x); insert.setInt(3, tile.tms);
          insert.setBytes(4, tile.bytes); insert.executeUpdate();
        }
      }
      db.commit();
    }
  }
}
