package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;

class RbtSourcesTest {
  @Test void rawDisdiRequiresAuthenticatedRecipeFingerprintSignatureAndActualData() throws Exception {
    var json=new ObjectMapper();var lock=json.readTree(Path.of("config/disdi-source-preparation.json").toFile());
    Path data=directory.resolve("raw-linear.gpkg"),receipt=directory.resolve("raw-linear.source.json");Files.writeString(data,"raw source identity fixture");
    var state=new LinkedHashMap<String,Object>();String configSha=DamDependencyIndex.sha256(Path.of("config/disdi-source-preparation.json"));
    state.put("status","complete");state.put("kind",lock.path("kind").asText());state.put("bytes",Files.size(data));state.put("sha256",DamDependencyIndex.sha256(data));
    state.put("sourceSha256",lock.path("rawArchiveSha256").asText());state.put("configurationSha256",configSha);state.put("gdalVersion",lock.path("gdalVersion").asText());state.put("arcStepDegrees",4);state.put("rawMembers",52);
    var rows=new ArrayList<Map<String,Object>>();for(var row:lock.path("layers"))rows.add(Map.of("layer",row.path("layer").asText(),"features",row.path("features").asLong(),"fingerprintSha256",row.path("fingerprintSha256").asText()));state.put("layers",rows);
    var signature=Map.of("kind",state.get("kind"),"configurationSha256",configSha,"sourceSha256",state.get("sourceSha256"));state.put("signature",signature);
    var canonical=new ObjectMapper().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true);
    state.put("signatureSha256",HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(canonical.writeValueAsBytes(signature))));json.writeValue(receipt.toFile(),state);
    assertEquals(data,RbtSources.verifiedDisdi(data,receipt));
    for(String key:List.of("sourceSha256","configurationSha256","signatureSha256","gdalVersion")) {
      var changed=new LinkedHashMap<>(state);changed.put(key,"changed");json.writeValue(receipt.toFile(),changed);assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt),key);
    }
    var changed=new LinkedHashMap<>(state);changed.put("rawMembers",51);json.writeValue(receipt.toFile(),changed);assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt));
    changed=new LinkedHashMap<>(state);changed.put("layers",List.of(Map.of("layer","MirtaLocations","features",831,"fingerprintSha256","0".repeat(64)),rows.get(1)));json.writeValue(receipt.toFile(),changed);assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt));
    var normalized=new ArrayList<Map<String,Object>>();
    for(var row:lock.path("layers"))normalized.add(new LinkedHashMap<>(Map.of("layer",row.path("layer").asText(),"features",row.path("features").asLong(),
      "comparison","canonical-geometry","fingerprintSha256",row.path("normalizedFingerprintSha256").asText(),
      "referenceFingerprintSha256",row.path("fingerprintSha256").asText(),"actualFingerprintSha256","a".repeat(64))));
    var canonicalState=new LinkedHashMap<>(state);canonicalState.put("layers",normalized);json.writeValue(receipt.toFile(),canonicalState);
    assertEquals(data,RbtSources.verifiedDisdi(data,receipt));
    for(String key:List.of("fingerprintSha256","referenceFingerprintSha256","actualFingerprintSha256","comparison")) {
      var original=normalized.get(0).put(key,"changed");json.writeValue(receipt.toFile(),canonicalState);
      assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt),key);normalized.get(0).put(key,original);
    }
    json.writeValue(receipt.toFile(),state);Files.writeString(data,"changed raw data");assertThrows(IllegalArgumentException.class,()->RbtSources.verifiedDisdi(data,receipt));
  }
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
