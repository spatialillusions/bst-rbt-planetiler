package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Pinned ABT hydrographic SQL preparation through DuckDB JDBC, without a Python process. */
public final class PrepareHydrographic {
  private static final ObjectMapper JSON = new ObjectMapper();
  private PrepareHydrographic() {}

  public static void main(String[] arguments) throws Exception {
    var options = new LinkedHashMap<String, String>();
    for (int index = 0; index < arguments.length; index += 2) {
      if (index + 1 == arguments.length || !List.of("--context", "--spatial-extension", "--region", "--output-directory").contains(arguments[index])
        || options.put(arguments[index], arguments[index + 1]) != null) {
        throw new IllegalArgumentException("Usage: prepare-hydrographic --context ROOT [--spatial-extension LIBRARY] [--region ID] [--output-directory DIR]");
      }
    }
    if (!options.containsKey("--context")) {
      throw new IllegalArgumentException("Explicit hydrographic context required");
    }
    generate(Path.of(options.get("--context")), options.containsKey("--spatial-extension") ? Path.of(options.get("--spatial-extension")) : null,
      options.get("--region"),
      options.containsKey("--output-directory") ? Path.of(options.get("--output-directory")) : null);
  }

  public static ObjectNode generate(Path context, Path extension, String region, Path selectedOutput) throws Exception {
    context = context.toRealPath();
    if (region != null && !region.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}")) {
      throw new IllegalArgumentException("Portable hydrographic region ID required");
    }
    extension = SpatialExtensionBinding.select(extension).toRealPath();
    Path rule = context.resolve("vendor/rbt-schema/carto_sql/006_geonames_hydrographic.sql");
    JsonNode provenance = read(context.resolve("vendor/rbt-schema-provenance.json"));
    String ruleHash = sha(rule);
    boolean pinned = false;
    for (JsonNode file : provenance.path("files")) {
      if (file.path("path").asText().equals("carto_sql/006_geonames_hydrographic.sql")) pinned = file.path("sha256").asText().equals(ruleHash);
    }
    require(pinned, "Pinned hydrographic rule checksum changed");
    Path output = GeneratedPaths.canonical(selectedOutput == null
      ? context.resolve("test-data/prepared/" + (region == null ? "adapters" : "regions/" + region) + "/hydrographic-label") : selectedOutput);
    require(output.startsWith(GeneratedPaths.canonical(context.resolve("test-data/prepared")))
      || output.startsWith(GeneratedPaths.canonical(context.resolve("test-output"))), "Hydrographic output must remain under prepared data or test-output");
    Path ngaManifest = context.resolve("test-data/auxiliary/nga-rest/" + (region == null ? "global" : region) + "/hydrographic/records.source.json");
    JsonNode nga = read(ngaManifest);
    Path ngaData = dataPath(context, nga.path("path").asText());
    require(nga.path("status").asText().equals("complete") && sha(ngaData).equals(nga.path("sha256").asText()), "NGA recovery source is not finalized");
    JsonNode usgs = read(context.resolve("test-data/prepared/auxiliary/usgs_domestic_names/prepared.json"));
    require(usgs.path("status").asText().equals("complete") && !usgs.path("validations").isEmpty(), "Prepare complete USGS metadata first");
    Path usgsManifest = context.resolve("test-data/prepared/auxiliary/usgs_domestic_names/prepared.json");
    JsonNode validation = usgs.path("validations").get(0);
    Path usgsData = dataPath(context, validation.path("path").asText());
    Path neManifest = context.resolve("test-data/prepared/adapters/natural_earth_10m/selected.source.json");
    JsonNode ne = read(neManifest);
    Path neData = dataPath(context, ne.path("path").asText());
    require(ne.path("status").asText().equals("complete") && sha(neData).equals(ne.path("sha256").asText()), "Prepare selected Natural Earth source first");
    var sources = new ArrayList<Map<String, Object>>();
    var ngaSource = new LinkedHashMap<String, Object>();
    ngaSource.put("id", "nga_geonames_hydrographic");
    ngaSource.put("scope", region == null ? "global" : region);
    ngaSource.put("path", ngaData.toString());
    ngaSource.put("sha256", nga.path("sha256").asText());
    ngaSource.put("manifestSha256", sha(ngaManifest));
    ngaSource.put("rows", nga.path("rows").asLong());
    ngaSource.put("requestBounds", nga.hasNonNull("requestBounds") ? JSON.convertValue(nga.path("requestBounds"), Object.class) : null);
    sources.add(ngaSource);
    sources.add(Map.of("id", "usgs_domestic_names", "path", usgsData.toString(), "sha256", sha(usgsData),
      "manifestSha256", sha(usgsManifest), "rows", validation.path("rows").asLong(), "rawValidationMode", usgs.path("deep").asBoolean() ? "deep" : "routine"));
    sources.add(Map.of("id", "natural_earth_10m", "path", neData.toString(), "sha256", ne.path("sha256").asText(), "manifestSha256", sha(neManifest)));
    Map<Path, List<Object>> inputIdentities = identities(List.of(rule, ngaManifest, ngaData, usgsManifest, usgsData, neManifest, neData, extension));
    var signature = JSON.createObjectNode();
    signature.put("ruleSha256", ruleHash).put("adapter", "java-hydrographic/v1").put("adapterSha256", classSha())
      .put("duckdbVersion", "1.5.6").put("spatialExtensionSha256", sha(extension));
    signature.set("sources", JSON.valueToTree(sources));
    // Match Jackson's integer node widths after a receipt has been read back.
    signature = (ObjectNode) JSON.readTree(signature.toString());
    Files.createDirectories(output);
    Path payload = output.resolve("labels.parquet"), manifest = output.resolve("labels.source.json");
    if (Files.exists(payload) && Files.exists(manifest)) {
      ObjectNode previous = (ObjectNode) read(manifest);
      require(previous.path("status").asText().equals("complete") && signature.equals(previous.path("signature"))
        && sha(payload).equals(previous.path("sha256").asText()), "Existing hydrographic adapter has different inputs; retire it before rebuilding");
      System.out.println("CACHED " + payload);
      return previous;
    }
    require(!Files.exists(payload) && !Files.exists(manifest), "Partial hydrographic publication requires explicit recovery");
    Path temporaryRoot = context.resolve("test-output/tmp");
    Files.createDirectories(temporaryRoot);
    Path scratch = Files.createTempDirectory(temporaryRoot, "hydrographic-java-");
    Path partial = output.resolve("labels.part.parquet");
    require(!Files.exists(partial), "Retain or retire the previous failed hydrographic partial before retrying");
    String started = Instant.now().toString();
    long count;
    var properties = new Properties();
    properties.setProperty("threads", "2");
    properties.setProperty("memory_limit", "1GB");
    properties.setProperty("autoload_known_extensions", "false");
    properties.setProperty("autoinstall_known_extensions", "false");
    properties.setProperty("temp_directory", scratch.toString());
    Class.forName("org.duckdb.DuckDBDriver");
    try (Connection database = DriverManager.getConnection("jdbc:duckdb:", properties)) {
      try (var statement = database.createStatement()) {
        try (ResultSet version = statement.executeQuery("SELECT version()")) {
          require(version.next() && version.getString(1).equals("v1.5.6"), "Pinned DuckDB JDBC engine version differs");
        }
        statement.execute("LOAD " + literal(extension));
        statement.execute("CREATE SCHEMA aux_data");
        statement.execute("CREATE VIEW aux_data.nga_geonames_hydrographic AS SELECT *,ST_Point("
          + longitude("long_dd", false) + ",lat_dd::DOUBLE) AS geometry FROM read_csv(" + literal(ngaData)
          + ",delim='\t',header=true,all_varchar=true,nullstr='',strict_mode=true)");
        statement.execute("CREATE VIEW aux_data.usgs_domestic_names AS SELECT *,ST_Point("
          + longitude("prim_long_dec", true) + ",prim_lat_dec::DOUBLE) AS geometry FROM read_csv(" + literal(usgsData)
          + ",delim='|',header=true,all_varchar=true,nullstr='',strict_mode=true)");
        for (String layer : List.of("ne_10m_geography_marine_polys", "ne_10m_lakes")) {
          statement.execute("CREATE VIEW aux_data." + layer + " AS SELECT * EXCLUDE(geom),geom AS geometry FROM ST_Read("
            + literal(neData) + ",layer=" + literal(layer) + ")");
        }
        System.out.println("Executing pinned hydrographic SQL through Java JDBC");
        statement.execute("COPY (" + query(Files.readString(rule)) + ") TO " + literal(partial) + " (FORMAT PARQUET,COMPRESSION ZSTD)");
        try (ResultSet rows = statement.executeQuery("SELECT count(*),count(*) FILTER(WHERE geometry IS NULL OR NOT ST_IsValid(geometry)"
          + " OR ST_X(geometry) NOT BETWEEN -180 AND 180 OR ST_Y(geometry) NOT BETWEEN -90 AND 90) FROM read_parquet(" + literal(partial) + ")")) {
          require(rows.next(), "Hydrographic output count missing");
          count = rows.getLong(1);
          require(count > 0 && rows.getLong(2) == 0, "Invalid or empty hydrographic output");
        }
        try (ResultSet metadata = statement.executeQuery("SELECT value FROM parquet_kv_metadata(" + literal(partial) + ") WHERE key='geo'::BLOB")) {
          require(metadata.next(), "Hydrographic GeoParquet CRS metadata missing");
        }
      }
    } finally {
      // A closed in-memory database leaves only owned spill files in this directory.
      deleteScratch(scratch);
    }
    require(inputIdentities.equals(identities(new ArrayList<>(inputIdentities.keySet()))), "Hydrographic input changed during preparation");
    Files.move(partial, payload);
    ObjectNode result = JSON.createObjectNode();
    result.put("status", "complete").put("path", payload.toString()).put("rows", count).put("bytes", Files.size(payload))
      .put("sha256", sha(payload)).put("geometryAxisOrder", "xy").put("startedUtc", started).put("completedUtc", Instant.now().toString());
    result.set("signature", signature);
    result.set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(payload)));
    result.putArray("knownLimitations").add("Equal-priority NGA rows at identical coordinates have unspecified order in upstream SQL.")
      .add("Actual historical source snapshots differ from the supplied reference.");
    Path pending = output.resolve("labels.source.json.partial");
    Files.writeString(pending, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result) + "\n", StandardOpenOption.CREATE_NEW);
    Files.move(pending, manifest);
    System.out.println("READY " + payload + ": " + count + " label points");
    return result;
  }

  static String query(String sql) {
    sql = sql.replace("\r\n", "\n");
    String start = "WITH geonames_hydro AS (";
    int begin = sql.indexOf(start), end = sql.indexOf("FROM combined c;", begin);
    require(begin >= 0 && end > begin, "Pinned hydrographic SELECT boundaries changed");
    String selected = sql.substring(begin, end + "FROM combined c".length());
    // Review each explicit CRS spelling whenever the upstream rule changes.
    selected = selected.replaceAll("ST_SetSRID\\(ST_MakePoint\\(([^()]*)\\), 4326\\)", "ST_Point($1)");
    selected = selected.replace("ST_MakeEnvelope(-2, -2, 2, 2, 4326)", "ST_MakeEnvelope(-2, -2, 2, 2)");
    selected = selected.replace("ST_MakeEnvelope(-180, -85.0511, 180, 85.0511, 4326)", "ST_MakeEnvelope(-180, -85.0511, 180, 85.0511)");
    selected = selected.replace("3857))).center, 4326)", "'EPSG:4326', 'EPSG:3857', true))).center, 'EPSG:3857', 'EPSG:4326', true)");
    selected = selected.replace("ST_Transform(l.geometry, 3857)", "ST_Transform(l.geometry, 'EPSG:4326', 'EPSG:3857', true)");
    require(!selected.contains("ST_SetSRID") && !java.util.regex.Pattern.compile(",\\s*(3857|4326)\\)").matcher(selected).find(),
      "Unadapted PostGIS CRS expression in pinned hydrographic SQL");
    return selected;
  }

  static String longitude(String column, boolean domestic) {
    require(column.matches("[A-Za-z_][A-Za-z0-9_]*"), "Unknown coordinate column");
    String value = column + "::DOUBLE";
    if (domestic) {
      String bounded = "least(360.0,greatest(-360.0," + value + "))";
      return "CASE WHEN " + value + " IS NULL OR NOT isfinite(" + value + ") THEN " + value + " WHEN " + value
        + " BETWEEN -180 AND 180 THEN " + value + " ELSE ((" + bounded + " + 180) % 360 + 360) % 360 - 180 END";
    }
    return "CASE WHEN " + value + " BETWEEN -180 AND 180 THEN " + value + " ELSE ((" + value + " + 180) % 360 + 360) % 360 - 180 END";
  }

  private static Path dataPath(Path context, String value) throws Exception {
    Path path = Path.of(value);
    return (path.isAbsolute() ? path : context.resolve(path)).toRealPath();
  }

  private static String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }
  private static Map<Path, List<Object>> identities(List<Path> paths) throws Exception {
    var result = new LinkedHashMap<Path, List<Object>>();
    for (Path path : paths) {
      var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
      require(attributes.isRegularFile(), "Regular hydrographic input required");
      result.put(path, List.of(String.valueOf(attributes.fileKey()), attributes.size(), attributes.lastModifiedTime()));
    }
    return result;
  }
  private static String sha(Path path) throws Exception { return PreparePlaceIndex.sha256(path); }
  private static JsonNode read(Path path) throws Exception { return JSON.readTree(path.toFile()); }
  private static String classSha() throws Exception {
    try (var stream = PrepareHydrographic.class.getResourceAsStream("PrepareHydrographic.class")) {
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()));
    }
  }
  private static void require(boolean condition, String message) { if (!condition) throw new IllegalArgumentException(message); }

  static void deleteScratch(Path root) throws Exception {
    Files.walkFileTree(root, new java.nio.file.SimpleFileVisitor<>() {
      @Override public java.nio.file.FileVisitResult preVisitDirectory(Path directory, java.nio.file.attribute.BasicFileAttributes attributes) throws java.io.IOException {
        if (attributes.isSymbolicLink() || attributes.isOther()) throw new java.io.IOException("Unexpected scratch reparse directory");
        return java.nio.file.FileVisitResult.CONTINUE;
      }
      @Override public java.nio.file.FileVisitResult visitFile(Path file, java.nio.file.attribute.BasicFileAttributes attributes) throws java.io.IOException {
        if (!attributes.isRegularFile()) throw new java.io.IOException("Unexpected scratch file type");
        Files.delete(file);
        return java.nio.file.FileVisitResult.CONTINUE;
      }
      @Override public java.nio.file.FileVisitResult postVisitDirectory(Path directory, java.io.IOException error) throws java.io.IOException {
        if (error != null) throw error;
        Files.delete(directory);
        return java.nio.file.FileVisitResult.CONTINUE;
      }
    });
  }
}
