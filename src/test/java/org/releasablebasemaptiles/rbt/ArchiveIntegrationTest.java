package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vector_tile.VectorTileProto;

class ArchiveIntegrationTest {
  @TempDir Path temporary;

  @Test void completeBoundaryRelationBuildsFromARealPbf() throws Exception {
    Path output = temporary.resolve("boundary.mbtiles");
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/complete-reserve.osm.pbf", "--output=" + output,
      "--layers=park_polygon", "--threads=2", "--minzoom=9", "--tmpdir=" + temporary.resolve("boundary-work"), "--bounds=17.4,58.7,18.9,59.8"});
    var manifest = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Path.of(output + ".build.json").toFile());
    assertEquals(0, manifest.path("processingFailures").asLong());
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + output); var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM tiles")) {
      assertTrue(rows.getLong(1) > 0);
    }
  }

  @Test void unknownBadSourceGeometryRejectsTheBuildEvenWhenOtherFeaturesSucceed() throws Exception {
    Path output = temporary.resolve("bad-source.mbtiles");
    assertThrows(IllegalStateException.class, () -> RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/reserves-with-invalid-source.osm.pbf", "--output=" + output, "--source-geometry-policy=strict",
      "--layers=park_polygon", "--threads=2", "--minzoom=9", "--tmpdir=" + temporary.resolve("bad-work"), "--bounds=17.4,58.7,18.9,59.8"}));
    var manifest = new com.fasterxml.jackson.databind.ObjectMapper().readTree(Path.of(output + ".build.json").toFile());
    assertEquals("rejected-processing-failures", manifest.path("status").asText());
    assertEquals(1, manifest.path("processingFailures").asLong());
    assertTrue(manifest.path("outputBytes").asLong() > 0);
  }

  @Test void realPipelinePreservesContractAndExtentAcrossZooms() throws Exception {
    Path output = temporary.resolve("fixture.mbtiles");
    RbtMain.main(new String[]{"--fixture=src/test/resources/fixtures/pilot.geojson", "--output=" + output,
      "--layers=road_line,road_polygon,water_line,water_polygon,inland_water_intermittent_polygon",
      "--threads=2", "--tmpdir=" + temporary.resolve("work"), "--bounds=18.0,59.25,18.2,59.4"});
    boolean checkedRoad = false, checkedCulvert = false;
    Set<String> layers = new HashSet<>();
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + output, Map.of("open_mode", "1").entrySet().stream().collect(java.util.Properties::new, (p, e) -> p.setProperty(e.getKey(), e.getValue()), java.util.Properties::putAll));
         var statement = connection.createStatement();
         var result = statement.executeQuery("SELECT zoom_level,tile_data FROM tiles")) {
      while (result.next()) {
        int zoom = result.getInt(1);
        byte[] bytes;
        try (var gzip = new GZIPInputStream(new java.io.ByteArrayInputStream(result.getBytes(2)))) { bytes = gzip.readAllBytes(); }
        var tile = VectorTileProto.Tile.parseFrom(bytes);
        for (var layer : tile.getLayersList()) {
          layers.add(layer.getName());
          assertEquals(zoom == 13 ? 16384 : 4096, layer.getExtent());
        }
        for (var feature : VectorTile.decode(bytes)) {
          assertTrue(feature.geometry().decode().isValid());
          if (feature.layer().equals("road_line") && "Fixture motorway".equals(feature.tags().get("name"))) {
            checkedRoad = true; assertTrue(zoom >= 6);
            assertEquals("motorway", feature.tags().get("subclass"));
            assertEquals("paved", feature.tags().get("surface"));
            assertEquals("bridge", feature.tags().get("brunnel"));
          }
          if (feature.layer().equals("water_line") && "Fixture stream".equals(feature.tags().get("name"))) {
            checkedCulvert = true; assertTrue(zoom >= 12);
            assertEquals("tunnel", feature.tags().get("brunnel"));
            assertEquals(true, feature.tags().get("culvert"));
            assertEquals("true", feature.tags().get("intermittent"));
          }
        }
      }
    }
    assertEquals(Set.of("road_line", "road_polygon", "water_line", "water_polygon", "inland_water_intermittent_polygon"), layers);
    assertTrue(checkedRoad); assertTrue(checkedCulvert);
    assertTrue(java.nio.file.Files.exists(Path.of(output + ".build.json")));
  }

  @Test void refusesReferenceAndInputPaths() {
    assertThrows(IllegalArgumentException.class, () -> RbtMain.protectInputs(
      Path.of("src/test/resources/fixtures/pilot.geojson"), Path.of("test-data/tileserver-gl/data/RBT.mbtiles")));
  }
  @Test void refusesToLetTheSdkCleanAnExistingNonemptyTemporaryDirectory() throws Exception {
    Path existing = temporary.resolve("existing-work"); java.nio.file.Files.createDirectory(existing);
    Path keep = existing.resolve("keep.txt"); java.nio.file.Files.writeString(keep,"existing data");
    assertThrows(IllegalArgumentException.class,() -> RbtMain.protectTemporaryDirectory(existing,Path.of("src/test/resources/fixtures/pilot.geojson"),temporary.resolve("candidate.mbtiles")));
    assertEquals("existing data",java.nio.file.Files.readString(keep));
  }
}
