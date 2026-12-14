package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.DirectPmtilesFormat.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vector_tile.VectorTileProto.Tile;

class DeepPmtilesValidationTest {
  @Test void verifyRequestsTwoWorkersOnlyForDeepPmtilesWithExplicitPlanetScope() {
    assertEquals(Math.min(2,Runtime.getRuntime().availableProcessors()),
      ValidateArchive.verificationThreads(true,"planet","deep",null));
    assertEquals(1,ValidateArchive.verificationThreads(true,"planet","routine",null));
    assertEquals(1,ValidateArchive.verificationThreads(true,"regional","deep",null));
    assertEquals(1,ValidateArchive.verificationThreads(true,"planet","deep",1));
    assertEquals(4,ValidateArchive.verificationThreads(true,"regional","deep",4));
    assertEquals(Math.min(8,Runtime.getRuntime().availableProcessors()),
      ValidateArchive.verificationThreads(false,"planet","deep",null));
  }

  static final String LAYER = "adm0_label";
  static final Set<String> LAYERS = Set.of(LAYER);
  static final Path CONTRACT = Path.of("config/layer-contract.json");
  @TempDir Path work;

  @Test void auditsTheExtentOfEveryAddressAcrossZooms() throws Exception {
    long firstAt13 = zoomStart(13);
    var fixture = writeFixture(work, "transition", 12, 13, List.of(
      new Run(firstAt13 - 2, 4, gzip(pointTile(LAYER, 4096, 1))),
      new Run(firstAt13 + 2, 1, gzip(pointTile(LAYER, 16384, 2)))));

    var deep = verify(fixture, "deep");
    for (int workers : List.of(2, 4)) assertEquals(deep, verify(fixture, "deep", workers));
    assertEquals("fail", deep.get("status"));
    assertEquals(5L, deep.get("addressedTiles"));
    assertEquals(5L, deep.get("features"));
    assertEquals(Map.of(LAYER, 5L), deep.get("layers"));
    assertEquals(2L, deep.get("errors"));
    assertEquals(Map.of("extent", 2L), deep.get("categories"));
    assertEquals(Map.of(LAYER + ":extent", 2L), deep.get("errorsByLayer"));
    assertEquals(List.of(
      Map.of("category", "extent", "xyz", List.of(13, 0, 0), "layer", LAYER, "detail", "extent=4096"),
      Map.of("category", "extent", "xyz", List.of(13, 0, 1), "layer", LAYER, "detail", "extent=4096")
    ), deep.get("examples"));
    var routine = verify(fixture, "routine");
    assertEquals(4L, routine.get("sampledTiles"));
    assertEquals(1L, routine.get("errors"));
  }

  @Test void repeatedErrorsUseEveryTileCoordinateAndKeepTheExampleLimit() throws Exception {
    var fixture = writeFixture(work, "invalid-point-layer", 4, 4, List.of(
      new Run(zoomStart(4), 55, gzip(pointTile("park_polygon", 4096, 3)))));
    var deep = DirectPmtilesValidation.scanStandalone(fixture.archive(), LAYERS, new LayerContract(CONTRACT));
    assertEquals("fail", deep.get("status"));
    assertEquals(55L, deep.get("features"));
    assertEquals(Map.of("park_polygon", 55L), deep.get("layers"));
    assertEquals(110L, deep.get("errors"));
    assertEquals(Map.of("undeclared-layer", 55L, "geometry-type", 55L), deep.get("categories"));
    var examples = (List<?>) deep.get("examples");
    assertEquals(50, examples.size());
    assertEquals(Map.of("category", "undeclared-layer", "xyz", List.of(4, 0, 0), "layer", "park_polygon",
      "detail", "Layer missing from PMTiles vector_layers metadata"), examples.getFirst());
    assertEquals(Map.of("category", "geometry-type", "xyz", List.of(4, 0, 0), "layer", "park_polygon",
      "detail", "Point"), examples.get(1));
    assertEquals(List.of(4, 6, 2), ((Map<?, ?>) examples.getLast()).get("xyz"));
  }

  @Test void rejectsCorruptGzipAndProtobufInRepeatedAndSingletonRuns() throws Exception {
    for (int count : List.of(1, 3)) {
      byte[] badCrc = gzip(pointTile(LAYER, 4096, 1));
      badCrc[badCrc.length - 8] ^= 1;
      var invalidGzip = writeFixture(work, "gzip-" + count, 3, 3, List.of(new Run(zoomStart(3), count, badCrc)));
      assertThrows(ZipException.class, () -> verify(invalidGzip, "deep"));

      byte[] badProto = gzip(new byte[]{26, 2, 1});
      var invalidMvt = writeFixture(work, "mvt-" + count, 3, 3, List.of(new Run(zoomStart(3), count, badProto)));
      assertThrows(com.google.protobuf.InvalidProtocolBufferException.class, () -> verify(invalidMvt, "deep"));

      var invalidZoom = writeFixture(work, "zoom-" + count, 4, 4, List.of(new Run(zoomStart(3), count, badCrc)));
      var error = assertThrows(IOException.class, () -> verify(invalidZoom, "deep"));
      assertEquals("PMTiles tile lies outside the header zoom range", error.getMessage());
    }
  }

  @Test void parallelBatchesRetainTheFirstFiftyErrorsInDirectoryOrder() throws Exception {
    var runs = new ArrayList<Run>();
    var first = zoomStart(5);
    byte[] stored = gzip(pointTile("park_polygon", 4096, 3));
    for (int i = 0; i < 80; i++) runs.add(new Run(first + 3L * i, 2, stored));
    var fixture = writeFixture(work, "batched-errors", 5, 5, runs);
    var contract = new LayerContract(CONTRACT);
    var serial = DirectPmtilesValidation.scanStandalone(fixture.archive(), LAYERS, contract);
    assertEquals(320L, serial.get("errors"));
    assertEquals(50, ((List<?>) serial.get("examples")).size());
    for (int workers : List.of(2, 4))
      assertEquals(serial, DirectPmtilesValidation.scanStandalone(fixture.archive(), LAYERS, contract, workers));
  }

  @Test void heapAllowanceLimitsParallelLanesAndPreservesSerialVerification() {
    assertEquals(1,DirectPmtilesValidation.effectiveDeepWorkers(4,512L*MIB));
    assertEquals(1,DirectPmtilesValidation.effectiveDeepWorkers(4,959L*MIB));
    assertEquals(2,DirectPmtilesValidation.effectiveDeepWorkers(4,960L*MIB));
    assertEquals(2,DirectPmtilesValidation.effectiveDeepWorkers(4,1024L*MIB));
    assertEquals(3,DirectPmtilesValidation.effectiveDeepWorkers(4,1344L*MIB));
    assertEquals(4,DirectPmtilesValidation.effectiveDeepWorkers(4,1728L*MIB));
    assertEquals(1,DirectPmtilesValidation.effectiveDeepWorkers(1,4096L*MIB));
  }

  @Test void earlierPayloadFailureWinsOverLaterPayloadAndTraversalFailures() throws Exception {
    long first = zoomStart(5);
    byte[] badCrc = gzip(pointTile(LAYER, 4096, 1));
    badCrc[badCrc.length - 8] ^= 1;
    var fixture = writeFixture(work, "competing-failures", 5, 5, List.of(
      new Run(first, 65, badCrc),
      new Run(first + 65, 1, gzip(new byte[]{26, 2, 1}))));
    // Both runs remain readable, but the final traversal count check will fail.
    try (var file = new RandomAccessFile(fixture.archive().toFile(), "rw")) {
      file.seek(72);
      file.writeLong(Long.reverseBytes(67));
    }
    var contract = new LayerContract(CONTRACT);
    var serial = assertThrows(ZipException.class, () ->
      DirectPmtilesValidation.scanStandalone(fixture.archive(), LAYERS, contract));
    for (int workers : List.of(2, 4)) {
      var parallel = assertThrows(ZipException.class, () ->
        DirectPmtilesValidation.scanStandalone(fixture.archive(), LAYERS, contract, workers));
      assertEquals(serial.getMessage(), parallel.getMessage());
    }
    Files.delete(fixture.archive());
    // Executor termination can be signaled just before the platform thread exits.
    for (Thread thread : Thread.getAllStackTraces().keySet()) {
      if (thread.getName().startsWith("pmtiles-deep-audit-")) {
        thread.join(1000);
        assertFalse(thread.isAlive());
      }
    }
  }

  @Test void verifiesIdentityAndIndependentlyHashesAllBytesOnlyInProducerDeepMode() throws Exception {
    var fixture = writeFixture(work, "hash", 3, 3, List.of(
      new Run(zoomStart(3), 1, gzip(pointTile(LAYER, 4096, 1))),
      new Run(zoomStart(3) + 1, 1, gzip(pointTile(LAYER, 4096, 2)))));
    var deep = verify(fixture, "deep");
    for (int workers : List.of(2, 4)) assertEquals(deep, verify(fixture, "deep", workers));
    assertEquals("pass", deep.get("status"));
    assertEquals(sha(fixture.archive()), deep.get("archiveSha256"));
    assertEquals(true, ((Map<?, ?>) deep.get("coverage")).get("fullArchiveHash"));

    // A changed identity is rejected even when the file bytes and their SHA-256 are identical.
    var originalIdentity = SourceAcquisitionSupport.identity(fixture.archive());
    Path replacement = work.resolve("replacement.pmtiles");
    Files.copy(fixture.archive(), replacement);
    Files.move(replacement, fixture.archive(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    assertNotEquals(originalIdentity, SourceAcquisitionSupport.identity(fixture.archive()));
    assertEquals(deep.get("archiveSha256"), sha(fixture.archive()));
    for (String mode : List.of("routine", "deep")) {
      var mismatch = assertThrows(IOException.class, () -> verify(fixture, mode));
      assertEquals("Producer PMTiles digest or file identity differs", mismatch.getMessage());
    }

    // Refresh only the identity and change padding that tile and metadata reads never use.
    try (var file = new RandomAccessFile(fixture.archive().toFile(), "rw")) {
      file.seek(PREFIX - 1);
      file.writeByte(1);
    }
    var completion = (com.fasterxml.jackson.databind.node.ObjectNode) read(fixture.completion());
    completion.set("outputFileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(fixture.archive())));
    checkpoint(fixture.completion(), completion);
    var routine = verify(fixture, "routine");
    assertEquals("pass", routine.get("status"));
    assertEquals(false, ((Map<?, ?>) routine.get("coverage")).get("fullArchiveHash"));
    assertNotEquals(routine.get("archiveSha256"), sha(fixture.archive()));
    var mismatch = assertThrows(IOException.class, () -> verify(fixture, "deep"));
    assertEquals("Producer PMTiles SHA-256 differs", mismatch.getMessage());
    for (int workers : List.of(2, 4)) {
      var parallel = assertThrows(IOException.class, () -> verify(fixture, "deep", workers));
      assertEquals(mismatch.getMessage(), parallel.getMessage());
    }
  }

  @Test void acceptsTheLastSupportedAddressAndRunsEndingAtTheZoomLimit() throws Exception {
    long limit=zoomStart(14);
    byte[] stored=gzip(pointTile(LAYER,16384,1));
    for (int count : List.of(1,2)) {
      var fixture=writeFixture(work,"last-"+count,13,13,List.of(new Run(limit-count,count,stored)));
      try (var reader=new DirectPmtilesReader(fixture.archive())) {
        assertArrayEquals(stored,reader.tile(limit-1));
        assertNull(reader.tile(limit));
        assertEquals(limit-1,reader.edgeTile(13,false));
        var addresses=new ArrayList<Long>();
        reader.visit((id,data)->addresses.add(id));
        assertEquals(count,addresses.size());
        assertEquals(limit-1,addresses.getLast());
      }
    }
  }

  @Test void rejectsDecodedIdsAndRunsPastTheSupportedZoomRange() throws Exception {
    long limit=zoomStart(14);
    byte[] stored=gzip(pointTile(LAYER,16384,1));
    var id=writeFixture(work,"out-of-range-id",13,13,List.of(new Run(limit-1,1,stored),new Run(limit,1,stored)));
    assertEquals("PMTiles directory ID outside the supported zoom range",
        assertThrows(IOException.class,()->new DirectPmtilesReader(id.archive())).getMessage());
    var run=writeFixture(work,"out-of-range-run",13,13,List.of(new Run(limit-1,2,stored)));
    assertEquals("PMTiles directory run exceeds the supported zoom range",
        assertThrows(IOException.class,()->new DirectPmtilesReader(run.archive())).getMessage());
  }

  @Test void acceptsALeafPointerAtTheLastSupportedAddress() throws Exception {
    long last=zoomStart(14)-1;
    byte[] stored=gzip(pointTile(LAYER,16384,1));
    byte[] leaf=directory(List.of(new Entry(last,0,stored.length,1)));
    byte[] root=directory(List.of(new Entry(last,0,leaf.length,0)));
    var attributes=metadata(object().put("format","pbf"),13,13);
    Path archive=work.resolve("last-leaf.pmtiles");
    try (var file=new RandomAccessFile(archive.toFile(),"rw")) {
      file.seek(PREFIX);
      file.write(stored);
      long metadataOffset=file.getFilePointer();
      file.write(attributes.compressed());
      long leafOffset=file.getFilePointer();
      file.write(leaf);
      file.seek(0);
      file.write(header(root.length,metadataOffset,attributes,leafOffset,leaf.length,stored.length,1,1,1,13,13));
      file.write(root);
    }
    try (var reader=new DirectPmtilesReader(archive)) {
      assertArrayEquals(stored,reader.tile(last));
      assertEquals(last,reader.edgeTile(13,false));
      var addresses=new ArrayList<Long>();
      reader.visit((id,data)->addresses.add(id));
      assertEquals(List.of(last),addresses);
    }
  }

  record Run(long first, int count, byte[] stored) {}
  record Fixture(Path archive, Path completion) {}

  static long zoomStart(int zoom) {
    return ((1L << (2 * zoom)) - 1) / 3;
  }

  static byte[] pointTile(String layer, int extent, int variant) {
    var feature = Tile.Feature.newBuilder().setId(variant).setType(Tile.GeomType.POINT)
      .addGeometry(9).addGeometry(2 * variant).addGeometry(0);
    return Tile.newBuilder().addLayers(Tile.Layer.newBuilder().setVersion(2).setName(layer)
      .setExtent(extent).addFeatures(feature)).build().toByteArray();
  }

  private static Map<String, Object> verify(Fixture fixture, String mode) throws Exception {
    return verify(fixture, mode, 1);
  }

  private static Map<String, Object> verify(Fixture fixture, String mode, int workers) throws Exception {
    return DirectPmtilesValidation.verifyProducer(fixture.archive(), fixture.completion(), LAYERS, "regional", mode,
      new LayerContract(CONTRACT), false, null, null, null, workers);
  }

  // Construct deliberately malformed runs and a valid cross-zoom run, which the producer never emits.
  static Fixture writeFixture(Path work, String name, int minZoom, int maxZoom, List<Run> runs) throws Exception {
    return writeFixture(work, name, minZoom, maxZoom, runs, object());
  }

  static Fixture writeFixture(Path work, String name, int minZoom, int maxZoom, List<Run> runs,
      com.fasterxml.jackson.databind.node.ObjectNode publicMetadata) throws Exception {
    Path archive = work.resolve(name + ".pmtiles");
    Path completion = work.resolve(name + ".build.json");
    var metadataJson = object().put("format", "pbf").put("minzoom", "0").put("maxzoom", "13")
      .put("rbt:direct_pmtiles", "producer-v1").put("rbt:implemented_layers", LAYER).put("rbt:status", "partial-development");
    metadataJson.put("json", object().set("vector_layers", JSON.createArrayNode().add(object().put("id", LAYER))).toString());
    metadataJson.setAll(publicMetadata);
    var metadata = metadata(metadataJson, minZoom, maxZoom);
    var entries = new ArrayList<Entry>();
    long addressed = 0, tileBytes = 0;
    Files.createFile(archive);
    try (var file = new RandomAccessFile(archive.toFile(), "rw")) {
      file.seek(PREFIX);
      for (Run run : runs) {
        file.write(run.stored());
        entries.add(new Entry(run.first(), tileBytes, run.stored().length, run.count()));
        addressed += run.count();
        tileBytes += run.stored().length;
      }
      long metadataOffset = file.getFilePointer();
      file.write(metadata.compressed());
      long leafOffset = file.getFilePointer();
      byte[] directory = directory(entries);
      file.seek(0);
      file.write(header(directory.length, metadataOffset, metadata, leafOffset, 0, tileBytes, addressed,
        entries.size(), entries.size(), minZoom, maxZoom));
      file.write(directory);
    }
    long outputBytes = Files.size(archive);
    var proof = object().put("status", "partial-development").put("completedUtc", "2026-01-01T00:00:00Z")
      .put("processingFailures", 0).put("sdkGeometryFailureCount", 0).put("outputBytes", outputBytes)
      .put("output", archive.toString()).put("outputSha256", sha(archive));
    proof.putArray("enabledLayers").add(LAYER);
    proof.putArray("failureExamples");
    proof.putObject("deferredGeometry");
    proof.set("outputFileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(archive)));
    var direct = proof.putObject("directPmtiles").put("schema", "bst.direct-pmtiles/v1").put("status", "complete")
      .put("addressedTiles", addressed).put("tileEntries", entries.size()).put("tileContents", entries.size())
      .put("omittedEmptyTiles", 0).put("sourceTiles", addressed).put("tileDataBytes", tileBytes)
      .put("leafBytes", 0).put("outputBytes", outputBytes).put("metadataGzipSha256", sha(metadata.compressed()))
      .put("minZoom", minZoom).put("maxZoom", maxZoom);
    direct.putArray("boundsE7").add(metadata.west()).add(metadata.south()).add(metadata.east()).add(metadata.north());
    direct.putArray("center").add(metadata.lon()).add(metadata.lat()).add(metadata.zoom());
    publish(completion, proof);
    return new Fixture(archive, completion);
  }
}

