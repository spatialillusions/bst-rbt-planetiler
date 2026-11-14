package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourcePolygonPolicyIntegrationTest {
  @TempDir Path temporary;
  private final ObjectMapper json=new ObjectMapper();
  private void reserve(String fixture,Path output,String policy) throws Exception {
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/"+fixture,"--output="+output,
      "--layers=park_polygon","--threads=2","--minzoom=9","--maxzoom=13","--source-geometry-policy="+policy,
      "--tmpdir="+temporary.resolve(output.getFileName()+"-work"),"--bounds=17.4,58.7,18.9,59.8"});
  }
  private Map<String,byte[]> tiles(Path file) throws Exception {
    var result=new TreeMap<String,byte[]>();
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+file);var query=db.createStatement();var rows=query.executeQuery("SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles")) {
      while(rows.next())result.put(rows.getInt(1)+"/"+rows.getInt(2)+"/"+rows.getInt(3),rows.getBytes(4));
    }
    return result;
  }
  @Test void originalImposmValidEmptyDamRepairDoesNotBecomeAProcessingFailure() throws Exception {
    Path output=temporary.resolve("empty-dam.mbtiles");
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/empty-repaired-dam.osm.pbf",
      "--output="+output,"--tmpdir="+temporary.resolve("empty-dam-work"),"--source-geometry-policy=repair",
      "--layers=dam_polygon","--node-coordinates=imposm","--multipolygon-segments=imposm",
      "--tag-compatibility=reference-2026-09","--threads=2","--bounds=world"});
    var build=json.readTree(Path.of(output+".build.json").toFile());
    assertEquals(0,build.path("processingFailures").asInt());
    assertEquals(0,build.path("sdkGeometryFailureCount").asInt());
    assertEquals(0,build.path("sourceGeometryPolicy").path("unusablePolygonCount").asInt());
    assertTrue(tiles(output).isEmpty());
  }
  @Test void completeSourceDefectDoesNotAlterTheValidReserveTiles() throws Exception {
    Path recovered=temporary.resolve("recovered.mbtiles"),healthy=temporary.resolve("healthy.mbtiles");
    reserve("reserves-with-invalid-source.osm.pbf",recovered,"repair");
    reserve("complete-reserve.osm.pbf",healthy,"strict");
    var build=json.readTree(Path.of(recovered+".build.json").toFile());
    assertEquals(0,build.path("processingFailures").asInt());assertEquals(0,build.path("sdkGeometryFailureCount").asInt());
    assertTrue(build.path("diagnosedSourceGeometryFailures").isEmpty());
    assertEquals(1,build.path("sourceGeometryPolicy").path("unusablePolygonCount").asInt());
    var summary=json.readTree(Path.of(recovered+".source-geometry.json").toFile());
    assertEquals("complete-source-stage",summary.path("status").asText());
    var lines=Files.readAllLines(Path.of(recovered+".source-geometry.jsonl"));assertEquals(1,lines.size());
    assertEquals("unusable-polygon",json.readTree(lines.getFirst()).path("kind").asText());
    assertTrue(json.readTree(lines.getFirst()).path("referencesComplete").asBoolean());
    var before=tiles(healthy);var after=tiles(recovered);assertFalse(before.isEmpty());assertEquals(before.keySet(),after.keySet());
    for(var key:before.keySet())assertArrayEquals(before.get(key),after.get(key),"Valid source tile changed: "+key);
  }
  @Test void originalPartialWoodlandIsAcceptedWithAnExplicitCompleteSourceAudit() throws Exception {
    Path output=temporary.resolve("partial.mbtiles");
    RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/washington-partial-rings.osm.pbf","--output="+output,
      "--layers=landcover_polygon","--threads=2","--minzoom=13","--maxzoom=13","--source-geometry-policy=repair",
      "--multipolygon-segments=imposm","--tmpdir="+temporary.resolve("partial-work"),"--bounds=world"});
    var build=json.readTree(Path.of(output+".build.json").toFile());
    assertEquals(0,build.path("processingFailures").asInt());assertEquals(0,build.path("sdkGeometryFailureCount").asInt());
    assertEquals(1,build.path("sourceGeometryPolicy").path("partialPolygonCount").asInt());
    assertTrue(build.path("partialSourceGeometryAudit").get(0).path("handledByPolicy").asBoolean());
    assertFalse(build.path("partialSourceGeometryAudit").get(0).path("reviewed").asBoolean());
    assertEquals("complete-source-stage",json.readTree(Path.of(output+".source-geometry.json").toFile()).path("status").asText());
    assertFalse(tiles(output).isEmpty());
  }
}
