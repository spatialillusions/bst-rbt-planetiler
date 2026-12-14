package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.onthegomap.planetiler.archive.TileArchiveMetadata;
import com.onthegomap.planetiler.archive.TileArchives;
import com.onthegomap.planetiler.archive.TileCompression;
import com.onthegomap.planetiler.archive.TileEncodingResult;
import com.onthegomap.planetiler.archive.TileFormat;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.TileOrder;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.OptionalLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;

class DirectTileArchiveTest {
  @TempDir Path temporary;
  private static final String PLAN="a".repeat(64);

  @Test void sdkFactoryStreamsHilbertTilesAndComparesHashCollisionsExactly() throws Exception {
    Path output=temporary.resolve("stream.pmtiles");
    byte[] a=DirectPmtilesFormat.gzip(new byte[]{1,2,3});
    byte[] b=DirectPmtilesFormat.gzip(new byte[]{3,2,1});
    assertEquals(a.length,b.length);
    Path scratch;
    try (var binding=DirectTileArchive.bind(output,1<<20,0,PLAN,data->new byte[32])) {
      scratch=binding.candidate().getParent();
      try (var archive=TileArchives.newWriter(binding.candidate().toUri().toString(),PlanetilerConfig.defaults())) {
        assertInstanceOf(DirectTileArchive.class,archive);
        assertEquals(TileOrder.HILBERT,archive.tileOrder());
        archive.initialize();
        try (var writer=archive.newTileWriter()) {
          writer.write(tile(1,a));
          writer.write(tile(2,a));
          writer.write(tile(3,b));
          writer.write(tile(4,a));
        }
        archive.finish(metadata());
      }
      var result=binding.receipt();
      assertEquals(4L,result.get("addressedTiles"));
      assertEquals(2L,result.get("tileContents"));
      assertEquals(3L,result.get("tileEntries"));
      assertEquals(1L,result.get("repeatCacheHits"));
      assertEquals(3L,result.get("indexLookups"));
      assertEquals(0L,result.get("spoolBytes"));
      assertFalse(Files.exists(output));
      binding.publish(binding.verifiedIdentity());
    }
    assertFalse(Files.exists(scratch));
    try (var reader=new DirectPmtilesReader(output)) {
      assertEquals(PLAN,reader.metadata.path("rbt:public_render_plan_sha256").asText());
      assertEquals("producer-v1",reader.metadata.path("rbt:direct_pmtiles").asText());
      assertEquals("pbf",reader.metadata.path("format").asText());
      assertEquals(reader.locate(1).offset(),reader.locate(4).offset());
      assertNotEquals(reader.locate(1).offset(),reader.locate(3).offset());
    }
  }

  @Test void duplicatesAndByteLimitFailWithoutPublishingOrLeavingScratch() throws Exception {
    byte[] a=DirectPmtilesFormat.gzip(new byte[]{1,2,3});
    Path output=temporary.resolve("duplicate.pmtiles");
    Path scratch;
    try (var binding=DirectTileArchive.bind(output,1<<20,0,"")) {
      scratch=binding.candidate().getParent();
      try (var archive=DirectTileArchive.openIfBound(binding.candidate(),PlanetilerConfig.defaults())) {
        archive.initialize();
        try (var writer=archive.newTileWriter()) {
          writer.write(tile(1,a));
          assertThrows(UncheckedIOException.class,()->writer.write(tile(1,a)));
        }
        assertThrows(IllegalStateException.class,()->archive.finish(metadata()));
      }
    }
    assertFalse(Files.exists(scratch));
    assertFalse(Files.exists(output));
    try (var binding=DirectTileArchive.bind(output,DirectPmtilesFormat.PREFIX+1,0,"");
         var archive=DirectTileArchive.openIfBound(binding.candidate(),PlanetilerConfig.defaults())) {
      archive.initialize();
      try (var writer=archive.newTileWriter()) {
        assertThrows(UncheckedIOException.class,()->writer.write(tile(1,a)));
      }
    }
    assertFalse(Files.exists(output));
    Files.writeString(output,"owned");
    assertThrows(java.nio.file.FileAlreadyExistsException.class,()->DirectTileArchive.bind(output,1<<20,0,""));
    assertEquals("owned",Files.readString(output));
  }

  @Test void cacheRejectsASampledFingerprintCollisionAndCopiesCallerOwnedBytes() throws Exception {
    byte[] original=DirectPmtilesFormat.gzip(new byte[]{1,2,3});
    byte[] mutable=original.clone();
    byte[] changed=original.clone();
    changed[4]=1; // Header timestamp differs outside the sampled payload fragment.
    Path output=temporary.resolve("cache-collision.pmtiles");
    try (var binding=DirectTileArchive.bind(output,1<<20,0,"",data->new byte[32])) {
      try (var archive=DirectTileArchive.openIfBound(binding.candidate(),PlanetilerConfig.defaults())) {
        archive.initialize();
        try (var writer=archive.newTileWriter()) {
          writer.write(tile(1,mutable));
          writer.write(tile(2,mutable)); // Stores an independent cache copy.
          mutable[4]=1;
          writer.write(tile(3,mutable)); // Same sample and SHA in this test, different bytes.
          writer.write(tile(4,original)); // Original cache bytes remain intact.
        }
        archive.finish(metadata());
      }
      assertEquals(2L,binding.receipt().get("tileContents"));
      assertEquals(1L,binding.receipt().get("repeatCacheHits"));
      binding.publish(binding.verifiedIdentity());
    }
    try (var reader=new DirectPmtilesReader(output)) {
      assertArrayEquals(original,reader.tile(1));
      assertArrayEquals(changed,reader.tile(3));
      assertArrayEquals(original,reader.tile(4));
    }
  }

  @ParameterizedTest
  @CsvSource({"15,13,13,13", "2,4,10,4", "7,4,10,7", "0,0,13,0"})
  void metadataCenterZoomUsesTheObservedRange(int requested, int minimum, int maximum, int expected) throws Exception {
    var input = new com.fasterxml.jackson.databind.ObjectMapper().createObjectNode()
      .put("format", "pbf").put("center", "18.05,59.32," + requested);
    var metadata = DirectPmtilesFormat.metadata(input, minimum, maximum);
    assertEquals(expected, metadata.zoom());
    assertEquals(180_500_000, metadata.lon());
    assertEquals(593_200_000, metadata.lat());
  }

  private static TileArchiveMetadata metadata() {
    return new TileArchiveMetadata("test","description","attribution","1","baselayer",TileFormat.MVT,
      new Envelope(-1,1,-1,1),new Coordinate(0,0,1),1,1,null,Map.of("rbt:status","partial-development"),TileCompression.GZIP);
  }

  private static TileEncodingResult tile(long id,byte[] data) {
    return new TileEncodingResult(TileOrder.HILBERT.decode(id),data,OptionalLong.empty());
  }
}
