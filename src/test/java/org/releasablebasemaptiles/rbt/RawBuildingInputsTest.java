package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Envelope;

class RawBuildingInputsTest {
  @TempDir Path root;
  final ObjectMapper json=new ObjectMapper();
  Path manifest,source,catalog;
  ObjectNode state;
  static String sha(Path path) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));}
  void write(Path path,Object value) throws Exception {Files.createDirectories(path.getParent());json.writeValue(path.toFile(),value);}
  void fixture() throws Exception {
    source=root.resolve("test-data/overture/a.parquet");Files.createDirectories(source.getParent());Files.writeString(source,"synthetic raw identity fixture");
    String url="https://example.invalid/frozen-a";
    catalog=root.resolve("config/auxiliary-sources.json");
    write(catalog,Map.of("overtureRelease","frozen", "entries",List.of(Map.of("id","a","path","overture/a.parquet","format","geoparquet","expectedBytes",Files.size(source),"url",url))));
    Path downloaded=Path.of(source+".source.json");write(downloaded,Map.of("status","complete","url",url,"bytes",Files.size(source),"sha256",sha(source)));
    var file=Map.of("id","a","path",source.toString(),"bytes",Files.size(source),"mtimeNs",Files.getLastModifiedTime(source).to(java.util.concurrent.TimeUnit.NANOSECONDS),"sha256",sha(source),"downloadManifestSha256",sha(downloaded));
    state=json.valueToTree(Map.of("status","complete","id","overture-raw-inputs","formatVersion",1,"scope","region","processingBounds",List.of(0,0,10,10),"pins",Map.of("catalogSha256",sha(catalog)),"overtureRelease","frozen","bytes",Files.size(source),"files",List.of(file)));
    manifest=root.resolve("prepared.json");write(manifest,state);
  }
  @Test void acceptsCoveredRegionAndDetectsPostRegistrationDataOrManifestChanges() throws Exception {
    fixture();var selection=RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root);
    assertEquals(List.of(source.toRealPath()),selection.paths());RawBuildingInputs.verifyUnchanged(List.of(selection.provenance()));
    Files.writeString(source,"changed");assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.verifyUnchanged(List.of(selection.provenance())));
    fixture();var frozen=RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root);
    Files.writeString(manifest,"{}");assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.verifyUnchanged(List.of(frozen.provenance())));
  }
  @Test void rejectsScopeExpansionDuplicatesAndCatalogDrift() throws Exception {
    fixture();assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.load(manifest,new Envelope(-1,2,1,2),root));
    state.withArray("files").add(state.path("files").get(0).deepCopy());write(manifest,state);
    assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root));
    fixture();Files.writeString(catalog,"{}");assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root));
  }
  @Test void globalScopeRequiresEveryFrozenCatalogObject() throws Exception {
    fixture();var catalogState=(ObjectNode)json.readTree(catalog.toFile());
    catalogState.withArray("entries").add(MapToNode(Map.of("id","b","path","overture/b.parquet","format","geoparquet")));
    write(catalog,catalogState);state.withObject("pins").put("catalogSha256",sha(catalog));state.put("scope","global");state.set("processingBounds",json.valueToTree(List.of(-180,-90,180,90)));write(manifest,state);
    assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.load(manifest,new Envelope(-180,180,-85,85),root));
  }
  @Test void configuredStoreWorksWithoutLegacyAliasAcrossUpdatedReleases() throws Exception {
    fixture();
    Path store=root.resolve("configured-store"), member=store.resolve("2030-03-01.0/buildings/a.parquet");
    Files.createDirectories(member.getParent());
    Files.move(source,member);Files.move(Path.of(source+".source.json"),Path.of(member+".source.json"));
    Files.delete(root.resolve("test-data/overture"));
    var frozen=(ObjectNode)json.readTree(catalog.toFile());
    frozen.put("overtureRelease","2030-03-01.0");
    ((ObjectNode)frozen.withArray("entries").get(0)).put("path","overture/2030-03-01.0/buildings/a.parquet");
    write(catalog,frozen);state.put("store",store.toString()).put("overtureRelease","2030-03-01.0");
    state.withObject("pins").put("catalogSha256",sha(catalog));
    ((ObjectNode)state.withArray("files").get(0)).put("path",member.toString());write(manifest,state);
    var selection=RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root);
    assertEquals(List.of(member.toRealPath()),selection.paths());
    assertFalse(Files.exists(root.resolve("test-data/overture")));
  }
  @Test void acceptsSharedOvertureRootAndRejectsCatalogTraversal() throws Exception {
    fixture();Path original=root.resolve("test-data/overture"),shared=root.resolve("shared/Overture");
    Files.createDirectories(shared.getParent());Files.move(original,shared);
    if(System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("win")) {
      String quoteOriginal="'"+original.toString().replace("'","''")+"'";
      String quoteShared="'"+shared.toString().replace("'","''")+"'";
      var process=new ProcessBuilder("powershell.exe","-NoProfile","-Command",
          "New-Item -ItemType Junction -Path "+quoteOriginal+" -Target "+quoteShared+" | Out-Null").redirectErrorStream(true).start();
      String output=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
      assertEquals(0,process.waitFor(),output);
    } else Files.createSymbolicLink(original,shared);
    var selected=RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root);
    assertEquals(List.of(shared.resolve("a.parquet").toRealPath()),selected.paths());
    RawBuildingInputs.verifyUnchanged(List.of(selected.provenance()));
    var modified=(ObjectNode)json.readTree(catalog.toFile());
    ((ObjectNode)modified.withArray("entries").get(0)).put("path","overture/../../shared/Overture/a.parquet");
    write(catalog,modified);state.withObject("pins").put("catalogSha256",sha(catalog));write(manifest,state);
    assertTrue(assertThrows(IllegalArgumentException.class,()->RawBuildingInputs.load(manifest,new Envelope(1,2,1,2),root)).getMessage().contains("escapes"));
  }
  com.fasterxml.jackson.databind.JsonNode MapToNode(Map<String,Object> value){return json.valueToTree(value);}
}
