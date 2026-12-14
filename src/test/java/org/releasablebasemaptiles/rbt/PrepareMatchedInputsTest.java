package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmInputFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.sql.DriverManager;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;

class PrepareMatchedInputsTest {
  @TempDir Path root;

  @Test void overlappingRectanglesPreserveUncutReferencesAndShareWholeRows() throws Exception {
    ObjectNode plan = fixture("rectangles");
    var regions = plan.putArray("regions");
    regions.addObject().put("id", "west").set("bounds", JSON.valueToTree(List.of(18.0, 59.0, 19.0, 60.0)));
    regions.addObject().put("id", "east").set("bounds", JSON.valueToTree(List.of(18.5, 59.2, 19.5, 60.2)));
    Path request = root.resolve("rectangles-plan.json"); publish(request, plan);
    JsonNode result = PrepareMatchedInputs.stage(request);
    assertEquals("complete", result.path("status").asText()); assertEquals(2, result.path("regions").size());
    JsonNode west = read(Path.of(result.path("regions").get(0).path("path").asText()));
    JsonNode east = read(Path.of(result.path("regions").get(1).path("path").asText()));
    assertEquals(3, west.path("osm").size()); assertEquals(west.path("landcover"), east.path("landcover"));
    Path sourceReceipt = Path.of(west.path("osm").path("path").asText() + ".source.json");
    assertFalse(read(sourceReceipt).has("fileIdentity"));
    Set<Long> ways = new HashSet<>();
    try (var blocks = OsmInputFile.readFrom(Path.of(west.path("osm").path("path").asText()))) {
      blocks.forEachBlock(block -> { for (OsmElement item : block) if (item instanceof OsmElement.Way way) ways.add(way.id()); });
    }
    assertTrue(ways.containsAll(Set.of(10L, 11L)), "Referenced way outside AOI must remain complete");
    try (var gdal = new GdalVectorIo(configuration())) { assertEquals(2, gdal.inspect(Path.of(west.path("landcover").path("path").asText()), null).path("featureCount").asInt()); }
    try (var db = database(); var sql = db.createStatement(); var rows = sql.executeQuery("SELECT count(*),max(height),max(bbox.xmax) FROM read_parquet(" + literal(west.path("buildings").path("path").asText()) + ")")) {
      assertTrue(rows.next()); assertEquals(2, rows.getInt(1)); assertEquals(12.75, rows.getDouble(2)); assertEquals(19.2, rows.getDouble(3));
    }
    String originalDigest = sha(Path.of(west.path("buildings").path("path").asText()));
    JsonNode repeated = PrepareMatchedInputs.stage(request); assertEquals("complete", repeated.path("status").asText());
    for (JsonNode command : repeated.path("commands")) assertTrue(command.path("reused").asBoolean());
    assertEquals(originalDigest, sha(Path.of(west.path("buildings").path("path").asText())));
  }

  @Test void polygonSelectionPreservesGeometryPinsAndProducesSeparateGraphInput() throws Exception {
    ObjectNode plan = fixture("polygon");
    JsonNode geometry = JSON.readTree("{\"type\":\"Polygon\",\"coordinates\":[[[18,59],[19,59],[18,60],[18,59]]]}");
    Path source = root.resolve("region.geojson"); ObjectNode feature = object().put("type", "Feature"); feature.set("geometry", geometry); feature.putObject("properties"); publish(source, feature);
    ObjectNode region = plan.putArray("regions").addObject().put("id", "triangle"); region.set("bounds", JSON.valueToTree(List.of(18, 59, 19, 60)));
    region.set("geometry", geometry); region.set("geometry_source", pin(source));
    Path request = root.resolve("polygon-plan.json"); publish(request, plan);
    JsonNode result = PrepareMatchedInputs.stage(request), matched = read(Path.of(result.path("regions").get(0).path("path").asText()));
    assertTrue(matched.has("graph_osm")); assertTrue(matched.path("osm").has("source_stamp"));
    Path sourceReceipt = Path.of(matched.path("osm").path("path").asText() + ".source.json");
    assertTrue(same(matched.path("osm").path("source_stamp"), read(sourceReceipt).path("fileIdentity")));
    assertTrue(SourceAcquisitionSupport.matchesIdentity(Path.of(matched.path("graph_osm").path("path").asText()), matched.path("graph_osm").path("source_stamp")));
    assertTrue(same(geometry, matched.path("geometry")));
    try (var db = database(); var sql = db.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM read_parquet(" + literal(matched.path("buildings").path("path").asText()) + ")")) {
      assertTrue(rows.next()); assertEquals(1, rows.getInt(1), "BBox-only building outside exact polygon must be excluded");
    }
  }

  @Test void emptySeedUsesCatAndProducesEmptyMatchedInputs() throws Exception {
    ObjectNode plan = fixture("empty");
    plan.putArray("regions").addObject().put("id", "empty").set("bounds", JSON.valueToTree(List.of(30.0, 50.0, 31.0, 51.0)));
    Path request = root.resolve("empty-plan.json"); publish(request, plan);
    JsonNode result = PrepareMatchedInputs.stage(request);
    assertEquals("complete", result.path("status").asText());
    assertTrue(result.path("commands").toString().contains("cat"));
    JsonNode matched = read(Path.of(result.path("regions").get(0).path("path").asText()));
    assertFalse(NativeInputStages.hasObjects(Path.of(matched.path("osm").path("path").asText())));
    try (var db = database(); var sql = db.createStatement(); var rows = sql.executeQuery("SELECT count(*) FROM read_parquet(" + literal(matched.path("buildings").path("path").asText()) + ")")) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
  }

  @Test void matchedOsmCompanionSealsNativeIdentityAndPreservesMatchingReceipts() throws Exception {
    Path osm = Files.writeString(root.toRealPath().resolve("selected.osm.pbf"), "selected fixture");
    ObjectNode pin = NativeInputStages.outputPin(osm), matched = matchedOsm(pin);
    JsonNode stamp = pin.path("source_stamp");
    Path target = Path.of(osm + ".source.json");
    PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp);
    var reader = object().put("schema", "bst.abt220.matched-osm-source/v1").put("status", "complete")
      .put("bytes", Files.size(osm)).put("sha256", sha(osm)).put("source_kind", "derived-neutral-regional-selection");
    reader.set("parent_planet_receipt", matched.path("parent_planet_receipt"));
    reader.set("selection_evidence", matched.path("input_selection_receipt"));
    var sealed = reader.deepCopy().set("fileIdentity", stamp);
    assertTrue(same(sealed, read(target)));

    for (JsonNode expected : List.of(sealed, reader)) {
      checkpoint(target, expected);
      Files.setLastModifiedTime(target, FileTime.fromMillis(946684800000L));
      FileTime before = Files.getLastModifiedTime(target);
      PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp);
      assertEquals(before, Files.getLastModifiedTime(target));
      assertTrue(same(expected, read(target)));
    }

    checkpoint(target, reader.deepCopy().put("sha256", "a".repeat(64)));
    assertTrue(assertThrows(IOException.class, () -> PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp))
      .getMessage().contains("source receipt changed"));
    Files.writeString(osm, "changed despite old metadata");
    assertTrue(assertThrows(IOException.class, () -> PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp))
      .getMessage().contains("source identity changed"));
  }

  @Test void matchedOsmCompanionCanPublishWithoutEmbeddedIdentityAndRejectsLinkedDestination() throws Exception {
    Path osm = Files.writeString(root.toRealPath().resolve("selected.osm.pbf"), "selected fixture");
    ObjectNode pin = NativeInputStages.outputPin(osm);
    JsonNode stamp = pin.remove("source_stamp");
    ObjectNode matched = matchedOsm(pin);
    Path target = Path.of(osm + ".source.json");
    PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp);
    assertFalse(read(target).has("fileIdentity"));
    Path existing = Files.move(target, root.resolve("untouched.json"));
    String digest = sha(existing);
    Files.createDirectory(target);
    assertThrows(IOException.class, () -> PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp));
    Files.delete(target);
    Files.createLink(target, existing);
    assertTrue(assertThrows(IOException.class, () -> PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp))
      .getMessage().contains("Hard-linked"));
    Files.delete(target);
    try { Files.createSymbolicLink(target, existing); }
    catch (IOException | UnsupportedOperationException unavailable) { return; }
    assertThrows(IOException.class, () -> PrepareMatchedInputs.publishOsmSourceReceipt(osm, matched, stamp));
    assertTrue(Files.isSymbolicLink(target));
    assertEquals(digest, sha(existing));
  }

  private static ObjectNode matchedOsm(ObjectNode pin) {
    ObjectNode matched = object();
    matched.set("osm", pin);
    matched.putObject("parent_planet_receipt").put("path", "parent.json");
    matched.putObject("input_selection_receipt").put("path", "input-selection.json");
    return matched;
  }

  private ObjectNode fixture(String name) throws Exception {
    String osmium = System.getProperty("rbt.test.osmium"), extension = System.getProperty("rbt.test.spatialExtension");
    Assumptions.assumeTrue(osmium != null && extension != null);
    Path planet = root.resolve("planet.osm.pbf"), xml = root.resolve("planet.osm");
    Files.writeString(xml, "<osm version='0.6'><node id='1' lat='59.1' lon='18.1'/><node id='2' lat='59.1' lon='19.2'/><node id='3' lat='59.2' lon='18.2'/>"
      + "<node id='4' lat='61' lon='20'/><node id='5' lat='61' lon='20.2'/><node id='6' lat='61.2' lon='20.2'/>"
      + "<way id='10'><nd ref='1'/><nd ref='2'/><nd ref='3'/><nd ref='1'/><tag k='waterway' v='dam'/></way>"
      + "<way id='11'><nd ref='4'/><nd ref='5'/><nd ref='6'/><nd ref='4'/></way>"
      + "<relation id='20'><member type='way' ref='10' role='outer'/><member type='way' ref='11' role='outer'/><tag k='type' v='multipolygon'/><tag k='waterway' v='dam'/></relation></osm>");
    Process process = new ProcessBuilder(osmium, "cat", xml.toString(), "-o", planet.toString()).redirectError(root.resolve("osmium.log").toFile()).start(); assertEquals(0, process.waitFor());
    Path receipt = Path.of(planet + ".source.json"); ObjectNode parent = object().put("status", "verified-planet-source").put("path", planet.toString()).put("size", Files.size(planet)).put("sha256", sha(planet));
    parent.putObject("validation").put("full_parse", true); parent.set("source_stamp", JSON.valueToTree(SourceAcquisitionSupport.identity(planet))); publish(receipt, parent);
    Path buildings = root.resolve("buildings.parquet"), landcover = root.resolve("landcover.parquet");
    String geo = "{\"version\":\"1.0.0\",\"primary_column\":\"geometry\",\"columns\":{\"geometry\":{\"encoding\":\"WKB\",\"geometry_types\":[\"Polygon\"]}}}";
    try (var db = database(); var sql = db.createStatement()) {
      sql.execute("LOAD " + literal(extension));
      sql.execute("COPY (SELECT * FROM (VALUES ('crossing',ST_AsWKB(ST_GeomFromText('POLYGON((18.1 59.1,19.2 59.1,19.2 59.3,18.1 59.1))')),struct_pack(xmin:=18.1,ymin:=59.1,xmax:=19.2,ymax:=59.3),12.75,'Å crossing'),"
        + "('bbox-only',ST_AsWKB(ST_GeomFromText('POLYGON((18.8 59.8,18.9 59.8,18.9 59.9,18.8 59.8))')),struct_pack(xmin:=18.8,ymin:=59.8,xmax:=18.9,ymax:=59.9),10.5,'outside triangle'),"
        + "('outside',ST_AsWKB(ST_GeomFromText('POLYGON((20 61,21 61,21 62,20 61))')),struct_pack(xmin:=20.0,ymin:=61.0,xmax:=21.0,ymax:=62.0),8.0,'outside')) t(id,geometry,bbox,height,name)) TO "
        + literal(buildings) + " WITH (FORMAT PARQUET,KV_METADATA {geo:" + literal(geo) + "})");
      sql.execute("COPY (SELECT * FROM (VALUES ('urban',ST_AsWKB(ST_GeomFromText('POLYGON((18.1 59.1,19.2 59.1,19.2 59.3,18.1 59.1))')),struct_pack(min_zoom:=8,max_zoom:=10)),"
        + "('grass',ST_AsWKB(ST_GeomFromText('POLYGON((18 59,19.5 59,19.5 60.2,18 59))')),struct_pack(min_zoom:=3,max_zoom:=7))) t(subtype,geometry,cartography)) TO "
        + literal(landcover) + " WITH (FORMAT PARQUET,KV_METADATA {geo:" + literal(geo) + "})");
    }
    ObjectNode plan = object().put("schema", "bst.abt220.neutral-input-plan/v1").put("run_id", name).put("output", root.resolve(name).toString())
      .put("overture_release", "2026-11-17.0").put("spatial_extension", extension);
    plan.set("parent_planet_receipt", pin(receipt)); plan.set("osmium", pin(Path.of(osmium)));
    plan.putArray("buildings").add(rawPin(buildings)); plan.putArray("landcover").add(rawPin(landcover)); plan.putArray("auxiliary");
    plan.putObject("limits").put("maximum_bytes", 128 * MIB).put("maximum_seconds", 1).put("duckdb_memory_bytes", 256 * MIB).put("duckdb_threads", 1).put("reserve_free_gib", 0);
    return plan;
  }

  private ObjectNode rawPin(Path path) throws Exception {
    ObjectNode pin = pin(path), receipt = pin.deepCopy().put("status", "complete"); receipt.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
    publish(Path.of(path + ".source.json"), receipt); return pin;
  }
  private ObjectNode pin(Path path) throws Exception { return object().put("path", path.toRealPath().toString()).put("bytes", Files.size(path)).put("sha256", sha(path)); }
  private Path configuration() { String value = System.getProperty("rbt.test.gdalConfiguration"); Assumptions.assumeTrue(value != null); return Path.of(value); }
  private java.sql.Connection database() throws Exception {
    Class.forName("org.duckdb.DuckDBDriver"); Properties options = new Properties(); options.setProperty("autoload_known_extensions", "false"); options.setProperty("autoinstall_known_extensions", "false"); return DriverManager.getConnection("jdbc:duckdb:", options);
  }
  private String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }
}
