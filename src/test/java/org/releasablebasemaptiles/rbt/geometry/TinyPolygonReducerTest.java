package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

class TinyPolygonReducerTest {
  private static List<TinyPolygonReducer.Command> commands(JsonNode array) {
    var result = new ArrayList<TinyPolygonReducer.Command>();
    for (var point : array) result.add(new TinyPolygonReducer.Command(point.get(0).asInt(),point.get(1).asLong(),point.get(2).asLong()));
    return result;
  }
  private static List<TinyPolygonReducer.Command> rectangle(long x, long y, long size) {
    return List.of(new TinyPolygonReducer.Command(1,x,y),new TinyPolygonReducer.Command(2,x+size,y),
      new TinyPolygonReducer.Command(2,x+size,y+size),new TinyPolygonReducer.Command(2,x,y+size),new TinyPolygonReducer.Command(2,x,y));
  }

  @Test void matchesAllFrozenOriginalCppFunctionControlsWithoutFetchingOrCompiling() throws Exception {
    var json = new ObjectMapper(); var path = Path.of("src/test/resources/fixtures/tiny-polygon-original-kernel.json.gz");
    var metadata = json.readTree(Path.of("src/test/resources/fixtures/tiny-polygon-original-kernel.metadata.json").toFile());
    assertEquals(metadata.path("fixtureSha256").asText(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))));
    JsonNode fixture;
    try (var stream = new GZIPInputStream(Files.newInputStream(path))) { fixture = json.readTree(stream); }
    var pin = json.readTree(Path.of("config/tiny-polygon-oracle.json").toFile());
    assertEquals(pin.path("tippecanoeCommit"),fixture.path("upstreamCommit"));
    assertEquals(pin.path("extractedSha256"),fixture.path("originalExtractedSha256"));
    assertEquals(280,fixture.path("cases").size());
    for (var test : fixture.path("cases")) {
      String id = test.path("id").asText();
      var reducer = new TinyPolygonReducer(test.path("zoom").asInt(),test.path("detail").asInt(),test.path("tinySize").asDouble(),test.path("initialArea").asDouble());
      double finalArea = test.path("initialArea").asDouble();
      for (int index=0;index<test.path("features").size();index++) {
        var input = commands(test.path("features").get(index)); var expected = test.path("expected").path("features").get(index);
        int ring = 0;
        for (int start=0;start<input.size();) {
          int end = start+1; while (end<input.size() && input.get(end).operation()==2) end++;
          assertEquals(expected.path("inputRingAreas").get(ring++).asDouble(),TinyPolygonReducer.signedArea(input,start,end),id+" input signed area");
          start = end;
        }
        var result = reducer.reduce(input); finalArea = result.accumulatedArea();
        assertEquals(commands(expected.path("commands")),result.commands(),id+" feature "+index+" coordinates");
        assertEquals(expected.path("stillNeedsSimplification").asBoolean(),result.stillNeedsSimplification(),id+" simplify flag");
        assertEquals(expected.path("reducedAway").asBoolean(),result.reducedAway(),id+" reduction flag");
        assertEquals(expected.path("accumulatedArea").asDouble(),result.accumulatedArea(),id+" running accumulator");
      }
      assertEquals(test.path("expected").path("finalAccumulatedArea").asDouble(),finalArea,id+" final accumulator");
    }
  }

  @Test void equalityWaitsForAnotherFeatureAndTheCrossingFeatureSuppliesTheSquareLocation() {
    var reducer = new TinyPolygonReducer(20,12,2,0);
    var first = reducer.reduce(rectangle(0,0,2));
    assertTrue(first.commands().isEmpty()); assertEquals(4,first.accumulatedArea());
    var crossed = reducer.reduce(rectangle(10,10,1));
    assertEquals(rectangle(9,9,2),crossed.commands()); assertEquals(1,crossed.accumulatedArea());
    assertTrue(crossed.reducedAway()); assertFalse(crossed.stillNeedsSimplification());
  }

  @Test void freshStreamDoesNotInheritAnotherTilesAreaAndValidInputsAreBounded() {
    var first = new TinyPolygonReducer(20,12,2,0); first.reduce(rectangle(0,0,2));
    assertTrue(new TinyPolygonReducer(20,12,2,0).reduce(rectangle(10,10,1)).commands().isEmpty());
    assertThrows(IllegalArgumentException.class,() -> new TinyPolygonReducer(21,12,2,0));
    assertThrows(IllegalArgumentException.class,() -> new TinyPolygonReducer(13,14,0,0));
    assertThrows(IllegalArgumentException.class,() -> new TinyPolygonReducer.Command(7,0,0));
    assertThrows(IllegalArgumentException.class,() -> new TinyPolygonReducer.Command(1,1L<<39,0));
    assertThrows(IllegalArgumentException.class,() -> first.reduce(List.of(new TinyPolygonReducer.Command(2,0,0))));
  }

  @Test void originalLicenseIsPackagedWithTheDerivedKernel() throws Exception {
    var config = new ObjectMapper().readTree(Path.of("config/tiny-polygon-oracle.json").toFile());
    String expected = null; for (var entry : config.path("sourceFiles")) if (entry.path("path").asText().equals("LICENSE.md")) expected = entry.path("sha256").asText();
    try (InputStream stream = getClass().getResourceAsStream("/META-INF/licenses/tippecanoe-LICENSE.md")) {
      assertNotNull(stream); assertEquals(expected,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes())));
    }
  }
}
