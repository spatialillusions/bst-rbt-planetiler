package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;

class RbtSourcesTest {
  @TempDir Path directory;
  @Test void originalNativeCurveCasesRetainTheirProjectedFloatAreasAfterLinearization() throws Exception {
    var fixture=new ObjectMapper().readTree(Path.of("src/test/resources/fixtures/military-curved-disdi-native.json").toFile());
    for(var row:fixture.path("cases")) {
      var geometry=new org.locationtech.jts.io.WKBReader().read(HexFormat.of().parseHex(row.path("nativePolygonEwkb").asText()));
      var source=com.onthegomap.planetiler.reader.SimpleFeature.fromLatLonGeometry(geometry);
      assertEquals(row.path("nativeAreaFloat32").floatValue(),(float)OsmMappings.projectedArea(source),row.path("siteName").asText());
    }
  }
  @Test void versionedDisdiRequiresFrozenSourceCompleteCoverageAndUnchangedData() throws Exception {
    Path data=directory.resolve("linear.gpkg"),receipt=directory.resolve("linear.source.json");
    Files.writeString(data,"linearized source identity control");
    var state=new LinkedHashMap<String,Object>();
    state.put("status","complete");state.put("kind","gdal-linearized-disdi-v1");state.put("bytes",Files.size(data));state.put("sha256",DamDependencyIndex.sha256(data));
    state.put("sourceSha256","1b6431806972b7186f6ae5bea099cc1bcb6f095a03f1afb1d625f14362ca832d");state.put("arcStepDegrees",4);
    state.put("layers",List.of(Map.of("layer","MirtaLocations","features",831),Map.of("layer","MirtaLocations_A","features",825)));
    var json=new ObjectMapper();json.writeValue(receipt.toFile(),state);
    assertEquals(data,RbtSources.verifiedDisdi(data,receipt));
    state.put("layers",List.of(Map.of("layer","MirtaLocations","features",831),Map.of("layer","MirtaLocations_A","features",824)));json.writeValue(receipt.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt));
    state.put("layers",List.of(Map.of("layer","MirtaLocations","features",831),Map.of("layer","MirtaLocations_A","features",825)));state.put("arcStepDegrees",8);json.writeValue(receipt.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt));
    state.put("arcStepDegrees",4);json.writeValue(receipt.toFile(),state);Files.writeString(data,"changed source bytes");
    assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt));
  }
}
