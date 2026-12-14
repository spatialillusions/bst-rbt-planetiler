package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ImportOvertureLandcoverTest {
  @TempDir Path root;

  @Test void refusesPlanetAndWrappingCoverageBeforeOpeningInputs() {
    var request = object().put("schema", ImportOvertureLandcover.SCHEMA);
    request.set("processingBounds", JSON.valueToTree(List.of(-180, -90, 180, 90)));
    assertTrue(assertThrows(IOException.class, () -> ImportOvertureLandcover.importSources(request))
      .getMessage().contains("smaller than the world"));
    request.set("processingBounds", JSON.valueToTree(List.of(179, -2, -179, 2)));
    assertTrue(assertThrows(IOException.class, () -> ImportOvertureLandcover.importSources(request))
      .getMessage().contains("nonwrapping"));
  }

  @Test void importsOnlyFeaturesThatPassTheAbtPredicateAndIntersectWithoutClipping() throws Exception {
    Path input = fixture("official region's sample.parquet", "land_cover");
    ObjectNode request = request(input);
    Path output = Path.of(request.path("output").asText());
    var result = ImportOvertureLandcover.importSources(request);
    assertEquals(2, result.path("rows").asLong());
    assertEquals(5, result.path("inputRows").asLong());
    assertEquals("caller-declared", result.path("coverageEvidence").asText());
    assertEquals("regional", result.path("scope").asText());
    assertEquals("base/land_cover", result.path("product").asText());
    assertEquals("2026-11-18.0", result.path("overtureRelease").asText());
    assertEquals(request.path("processingBounds"), result.path("processingBounds"));
    assertEquals(PrepareOvertureLandcover.PREDICATE, result.path("predicate").asText());
    assertEquals(PrepareOvertureLandcover.UPSTREAM, result.path("upstreamCommit").asText());
    assertEquals(sha(output), result.path("sha256").asText());
    assertEquals(sha(input), result.path("sources").get(0).path("sha256").asText());
    assertTrue(same(result, read(Path.of(output + ".source.json"))));
    try (var db = database(); var sql = db.createStatement()) {
      load(sql);
      try (var rows = sql.executeQuery("SELECT subtype, min_zoom, max_zoom, ST_XMin(geom) FROM ST_Read("
        + literal(output) + ") ORDER BY subtype")) {
        var features = new ArrayList<String>();
        while (rows.next()) {
          features.add(rows.getString(1));
          if ("urban".equals(rows.getString(1))) assertEquals(-1.0, rows.getDouble(4));
          if ("forest".equals(rows.getString(1))) assertEquals(7, rows.getInt(3));
        }
        assertEquals(List.of("forest", "urban"), features);
      }
    }
  }

  @Test void rejectsWrongProductAndOutputBudgetWithoutPublishing() throws Exception {
    ObjectNode wrongProduct = request(fixture("wrong.parquet", "land_use"));
    assertTrue(assertThrows(IOException.class, () -> ImportOvertureLandcover.importSources(wrongProduct))
      .getMessage().contains("different Overture product"));
    ObjectNode budget = request(fixture("bounded.parquet", "land_cover")).put("maximumOutputBytes", 256);
    assertTrue(assertThrows(IOException.class, () -> ImportOvertureLandcover.importSources(budget))
      .getMessage().contains("output budget"));
    Path output = Path.of(budget.path("output").asText());
    assertFalse(Files.exists(output));
    assertFalse(Files.exists(Path.of(output + ".source.json")));
    try (var files = Files.list(output.getParent())) {
      assertTrue(files.noneMatch(path -> path.getFileName().toString().startsWith(".landcover-import-")));
    }
    assertEquals(2, ImportOvertureLandcover.importSources(budget.put("maximumOutputBytes", MIB)).path("rows").asLong());
  }

  private ObjectNode request(Path input) throws Exception {
    var request = object().put("schema", ImportOvertureLandcover.SCHEMA).put("release", "2026-11-18.0")
      .put("sourceDescription", "synthetic regional source").put("output", root.toRealPath().resolve("landcover.fgb").toString())
      .put("minimumFreeBytes", 0).put("scratchBytes", 16 * MIB).put("maximumOutputBytes", MIB);
    request.set("processingBounds", JSON.valueToTree(List.of(0, 0, 2, 2)));
    request.putArray("files").addObject().put("path", input.toRealPath().toString()).put("sha256", sha(input));
    return request;
  }

  private Path fixture(String filename, String product) throws Exception {
    Assumptions.assumeTrue(System.getProperty("rbt.spatial_extension") != null, "Set rbt.spatial_extension for spatial JDBC qualification");
    Path output = root.resolve(filename);
    String geo = "{\"version\":\"1.0.0\",\"primary_column\":\"geometry\",\"columns\":{\"geometry\":{\"encoding\":\"WKB\",\"geometry_types\":[\"Polygon\"]}}}";
    try (var db = database(); var sql = db.createStatement()) {
      load(sql);
      sql.execute("COPY (SELECT id, subtype, 'base' AS theme, " + literal(product) + " AS type,"
        + " struct_pack(min_zoom := lo, max_zoom := hi) AS cartography, ST_AsWKB(ST_GeomFromText(wkt)) AS geometry FROM (VALUES"
        + " ('crosses','urban',8,15,'POLYGON((-1 0,1.5 0,1.5 1,-1 1,-1 0))'),"
        + " ('overview','forest',NULL,7,'POLYGON((0 0,1 0,1 1,0 1,0 0))'),"
        + " ('detailed','grass',8,15,'POLYGON((0 0,1 0,1 1,0 1,0 0))'),"
        + " ('outside','urban',8,15,'POLYGON((10 10,11 10,11 11,10 11,10 10))'),"
        + " ('bbox-only','urban',8,15,'POLYGON((1.5 3,3 1.5,3 3,1.5 3))')) t(id,subtype,lo,hi,wkt)) TO "
        + literal(output) + " WITH (FORMAT PARQUET, KV_METADATA {geo:" + literal(geo) + "})");
    }
    return output;
  }

  private static java.sql.Connection database() throws Exception {
    Class.forName("org.duckdb.DuckDBDriver");
    var properties = new Properties();
    properties.setProperty("autoinstall_known_extensions", "false");
    properties.setProperty("autoload_known_extensions", "false");
    return DriverManager.getConnection("jdbc:duckdb:", properties);
  }

  private static void load(Statement sql) throws Exception {
    sql.execute("LOAD " + literal(System.getProperty("rbt.spatial_extension")));
  }

  private static String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }
}
