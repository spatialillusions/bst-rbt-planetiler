package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Administrative preparation using the pinned SQL and OGR C area operation from Java. */
public final class PrepareAdmin {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final List<String> LAYERS = List.of("adm0_line", "adm0_label", "adm1_line", "adm1_label", "adm2_line", "adm2_label");
  private static final List<String> SOURCES = List.of("dos_lsib", "fieldmaps_adm0_lines", "fieldmaps_adm0_points", "fieldmaps_adm0_polygons",
    "fieldmaps_adm1_lines", "fieldmaps_adm1_points", "fieldmaps_adm2_lines", "fieldmaps_adm2_points");
  private PrepareAdmin() {}

  public static void main(String[] arguments) throws Exception {
    var options = new LinkedHashMap<String, String>();
    for (int index = 0; index < arguments.length; index += 2) {
      require(index + 1 < arguments.length && List.of("--context", "--spatial-extension", "--gdal-config", "--output-directory").contains(arguments[index]),
        "Usage: prepare-admin --context ROOT [--spatial-extension LIBRARY] [--gdal-config JSON] [--output-directory DIR]");
      require(options.put(arguments[index], arguments[index + 1]) == null, "Duplicate administrative option");
    }
    require(options.containsKey("--context"), "Explicit administrative context required");
    generate(Path.of(options.get("--context")), options.containsKey("--spatial-extension") ? Path.of(options.get("--spatial-extension")) : null,
      options.containsKey("--gdal-config") ? Path.of(options.get("--gdal-config")) : null,
      options.containsKey("--output-directory") ? Path.of(options.get("--output-directory")) : null);
  }

  public static ObjectNode generate(Path context, Path extension, Path gdalConfig, Path selectedOutput) throws Exception {
    context = context.toRealPath();
    extension = SpatialExtensionBinding.select(extension).toRealPath();
    gdalConfig = GdalVectorIo.selectConfiguration(gdalConfig).toRealPath();
    Path rule = context.resolve("vendor/rbt-schema/carto_sql/027_admin.sql");
    String ruleHash = sha(rule);
    boolean pinned = false;
    for (JsonNode row : read(context.resolve("vendor/rbt-schema-provenance.json")).path("files")) {
      if (row.path("path").asText().equals("carto_sql/027_admin.sql")) pinned = row.path("sha256").asText().equals(ruleHash);
    }
    require(pinned, "Pinned administrative policy checksum changed");
    Path output = GeneratedPaths.canonical(selectedOutput == null ? context.resolve("test-data/prepared/adapters/admin") : selectedOutput);
    require(output.startsWith(GeneratedPaths.canonical(context.resolve("test-data/prepared")))
      || output.startsWith(GeneratedPaths.canonical(context.resolve("test-output"))), "Administrative output must remain under prepared data or test-output");
    var inputs = new LinkedHashMap<String, Path>();
    var sourceRecords = new ArrayList<Map<String, Object>>();
    var identities = new LinkedHashMap<Path, List<Object>>();
    for (Path path : List.of(rule, extension, gdalConfig)) remember(identities, path);
    JsonNode gis = read(gdalConfig);
    Path gdalLibrary = gis.hasNonNull("gdalLibrary") ? Path.of(gis.path("gdalLibrary").asText())
      : Path.of(gis.path("library").asText()).getParent().resolve("gdal.dll");
    remember(identities, gdalLibrary);
    for (String id : SOURCES) {
      Path manifest = context.resolve("test-data/prepared/auxiliary/" + id + "/prepared.json");
      remember(identities, manifest);
      JsonNode state = read(manifest);
      require(state.path("status").asText().equals("complete") && !state.path("validations").isEmpty(), "Prepare complete source metadata first: " + id);
      JsonNode selected = state.path("validations").get(0);
      Path data = sourcePath(context, selected.path("path").asText());
      remember(identities, data);
      inputs.put(id, data);
      sourceRecords.add(Map.of("id", id, "path", data.toString(), "sha256", sha(data), "manifestSha256", sha(manifest),
        "logicalLayer", selected.path("logicalLayer").asText(), "rawValidationMode", state.path("deep").asBoolean() ? "deep" : "routine"));
    }
    Path ngaManifest = context.resolve("test-data/auxiliary/nga-rest/global/administrative_regions/records.source.json");
    Path neManifest = context.resolve("test-data/prepared/adapters/natural_earth_10m/selected.source.json");
    Path nga = preparedSource(context, ngaManifest, "nga_geonames_administrative_regions", sourceRecords, identities);
    Path ne = preparedSource(context, neManifest, "natural_earth_10m", sourceRecords, identities);
    ObjectNode signature = JSON.createObjectNode();
    signature.put("ruleSha256", ruleHash).put("adapter", "java-admin/v1").put("duckdbVersion", "1.5.6")
      .put("spatialExtensionSha256", sha(extension)).put("gdalLibrarySha256", sha(gdalLibrary)).put("gdalConfigurationSha256", sha(gdalConfig))
      .put("adapterSha256", classSha(PrepareAdmin.class)).put("areaAdapterSha256", classSha(GdalPolygonAreas.class));
    signature.set("sources", JSON.valueToTree(sourceRecords));
    signature = (ObjectNode) JSON.readTree(signature.toString());
    Files.createDirectories(output);
    Path manifest = output.resolve("admin.source.json");
    if (Files.exists(manifest)) {
      ObjectNode previous = (ObjectNode) read(manifest);
      require(previous.path("status").asText().equals("complete") && signature.equals(previous.path("signature")), "Existing administrative output has different inputs");
      validateCachedLayers(previous.path("outputs"), output);
      for (JsonNode item : previous.path("outputs")) {
        require(sha(Path.of(item.path("path").asText())).equals(item.path("sha256").asText()), "Administrative output changed");
      }
      System.out.println("CACHED " + output);
      return previous;
    }
    for (String layer : LAYERS) require(!Files.exists(output.resolve(layer + ".parquet")) && !Files.exists(output.resolve(layer + ".part.parquet")),
      "Retain or retire the previous partial administrative output before retrying");
    Path temporaryRoot = context.resolve("test-output/tmp");
    Files.createDirectories(temporaryRoot);
    Path scratch = Files.createTempDirectory(temporaryRoot, "admin-java-");
    String started = Instant.now().toString();
    String sql = Files.readString(rule).replace("\r\n", "\n");
    var properties = new Properties();
    properties.setProperty("threads", "4");
    properties.setProperty("memory_limit", "4GB");
    properties.setProperty("autoload_known_extensions", "false");
    properties.setProperty("autoinstall_known_extensions", "false");
    properties.setProperty("temp_directory", scratch.resolve("spill").toString());
    var outputs = JSON.createArrayNode();
    long areaRows = 0;
    Class.forName("org.duckdb.DuckDBDriver");
    try (var database = DriverManager.getConnection("jdbc:duckdb:" + scratch.resolve("admin.duckdb"), properties);
         var statement = database.createStatement()) {
      try (var version = statement.executeQuery("SELECT version()")) {
        require(version.next() && version.getString(1).equals("v1.5.6"), "Pinned DuckDB JDBC engine version differs");
      }
      statement.execute("LOAD " + literal(extension));
      statement.execute("SET geometry_always_xy=true");
      for (String policy : policy(sql)) statement.execute(policy);
      for (String id : SOURCES) {
        System.out.println("Reading " + id);
        if (id.equals("fieldmaps_adm0_polygons")) {
          statement.execute("CREATE TABLE aux_data.fieldmaps_adm0_polygon(adm0_id VARCHAR,projected_area REAL)");
          areaRows = GdalPolygonAreas.copy(database, inputs.get(id), gdalConfig);
        } else statement.execute("CREATE TABLE aux_data." + id + " AS SELECT * EXCLUDE(geom),geom AS geometry FROM ST_Read(" + literal(inputs.get(id)) + ")");
      }
      statement.execute("CREATE VIEW aux_data.nga_geonames_administrative_regions AS SELECT * FROM read_csv(" + literal(nga) + ",delim='\t',header=true,all_varchar=true,nullstr='',strict_mode=true)");
      statement.execute("CREATE TABLE aux_data.ne_10m_admin_0_countries AS SELECT * EXCLUDE(geom) FROM ST_Read(" + literal(ne) + ",layer='ne_10m_admin_0_countries')");
      for (String layer : LAYERS) {
        System.out.println("Preparing " + layer);
        statement.execute("CREATE TABLE export." + layer + " AS " + selection(sql, layer));
        long count;
        try (var rows = statement.executeQuery("SELECT count(*) FROM export." + layer)) {
          require(rows.next() && rows.getLong(1) > 0, "Empty administrative layer: " + layer);
          count = rows.getLong(1);
        }
        Path partial = output.resolve(layer + ".part.parquet");
        statement.execute("COPY export." + layer + " TO " + literal(partial) + " (FORMAT PARQUET,COMPRESSION ZSTD)");
        var item = outputs.addObject();
        item.put("layer", layer).put("path", output.resolve(layer + ".parquet").toString()).put("rows", count)
          .put("bytes", Files.size(partial)).put("sha256", sha(partial));
      }
    } finally { PrepareHydrographic.deleteScratch(scratch); }
    for (var input : identities.entrySet()) require(input.getValue().equals(identity(input.getKey())), "Administrative input changed during preparation");
    ObjectNode qa = JSON.createObjectNode();
    qa.put("mode", "routine").put("numerical_distance_audit", "omitted")
      .put("areaFeatures", areaRows).put("areaCalculator", "java-ffm-ogr")
      .put("reason", "The numerical LSIB comparison is diagnostic and does not alter the pinned whitelist or exported data.");
    Path audit = output.resolve("lsib-audit.json");
    publish(audit, qa);
    for (String layer : LAYERS) Files.move(output.resolve(layer + ".part.parquet"), output.resolve(layer + ".parquet"));
    for(var item:outputs)((ObjectNode)item).set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(Path.of(item.path("path").asText()))));
    ObjectNode result = JSON.createObjectNode();
    result.put("status", "complete").put("lsibAuditSha256", sha(audit)).put("startedUtc", started).put("completedUtc", Instant.now().toString());
    result.set("signature", signature);
    result.set("outputs", outputs);
    result.set("qa", qa);
    result.putArray("knownLimitations").add("Historical input snapshots differ from the supplied reference.");
    publish(manifest, result);
    return result;
  }

  static String selection(String sql, String layer) {
    require(LAYERS.contains(layer), "Unknown administrative layer");
    String marker = "CREATE MATERIALIZED VIEW export." + layer + " AS";
    int start = sql.indexOf(marker), end = sql.indexOf("\nCREATE INDEX", start);
    require(start >= 0 && end > start, "Pinned administrative SELECT boundaries changed");
    String selected = sql.substring(start + marker.length(), end).strip();
    if (selected.endsWith(";")) selected = selected.substring(0, selected.length() - 1);
    if (layer.equals("adm0_label")) {
      String original = "ST_Area(ST_Transform(poly.geometry, 3857))::real";
      require(selected.indexOf(original) >= 0 && selected.indexOf(original) == selected.lastIndexOf(original), "Country area SQL changed");
      selected = selected.replace(original, "poly.projected_area");
    }
    return selected;
  }

  static void validateCachedLayers(JsonNode outputs, Path output) {
    require(outputs.isArray() && outputs.size() == LAYERS.size(), "Administrative cache lacks its six layers");
    for (int index = 0; index < LAYERS.size(); index++) {
      JsonNode item = outputs.get(index);
      String layer = LAYERS.get(index);
      require(item.path("layer").asText().equals(layer)
        && Path.of(item.path("path").asText()).equals(output.resolve(layer + ".parquet"))
        && item.path("rows").isIntegralNumber() && item.path("rows").asLong() > 0,
        "Administrative cache layer or output binding differs");
    }
  }

  static List<String> policy(String sql) {
    var statements = new ArrayList<String>();
    statements.add("CREATE SCHEMA aux_data");
    statements.add("CREATE SCHEMA export");
    for (String table : List.of("adm0_line_supplements", "nga_country_abbrev")) {
      int start = sql.indexOf("CREATE TABLE aux_data." + table), end = sql.indexOf("COMMIT;", start);
      require(start >= 0 && end > start, "Administrative policy table changed");
      statements.add(sql.substring(start, end));
    }
    String marker = "RETURNS text LANGUAGE sql IMMUTABLE AS $$";
    int start = sql.indexOf(marker), end = sql.indexOf("$$;", start + marker.length());
    require(start >= 0 && end > start, "Administrative abbreviation policy changed");
    statements.add("CREATE MACRO export.fmt_country_abbrev(txt) AS (" + sql.substring(start + marker.length(), end).strip() + ")");
    statements.add("CREATE MACRO regexp_match(txt,pattern) AS CASE WHEN regexp_matches(txt,pattern) THEN [regexp_extract(txt,pattern)] END");
    return statements;
  }

  private static Path preparedSource(Path root, Path manifest, String id, List<Map<String, Object>> sources, Map<Path, List<Object>> identities) throws Exception {
    remember(identities, manifest);
    JsonNode state = read(manifest);
    Path data = sourcePath(root, state.path("path").asText());
    remember(identities, data);
    require(state.path("status").asText().equals("complete") && sha(data).equals(state.path("sha256").asText()), "Prepared source is not finalized: " + id);
    sources.add(Map.of("id", id, "path", data.toString(), "sha256", state.path("sha256").asText(), "manifestSha256", sha(manifest)));
    return data;
  }
  private static List<Object> identity(Path path) throws Exception {
    var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
    require(attributes.isRegularFile(), "Regular administrative input required");
    return List.of(String.valueOf(attributes.fileKey()), attributes.size(), attributes.lastModifiedTime());
  }
  private static void remember(Map<Path, List<Object>> identities, Path path) throws Exception { identities.put(path, identity(path)); }
  private static Path sourcePath(Path root, String name) throws Exception {
    Path path = Path.of(name);
    return (path.isAbsolute() ? path : root.resolve(path)).toRealPath();
  }
  private static String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }
  private static JsonNode read(Path path) throws Exception { return JSON.readTree(path.toFile()); }
  private static String sha(Path path) throws Exception { return PreparePlaceIndex.sha256(path); }
  private static String classSha(Class<?> type) throws Exception {
    try (var stream = type.getResourceAsStream(type.getSimpleName() + ".class")) {
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()));
    }
  }
  private static void publish(Path path, JsonNode value) throws Exception {
    Path pending = Path.of(path + ".partial");
    Files.writeString(pending, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value) + "\n", StandardOpenOption.CREATE_NEW);
    Files.move(pending, path);
  }
  private static void require(boolean condition, String message) { if (!condition) throw new IllegalArgumentException(message); }
}
