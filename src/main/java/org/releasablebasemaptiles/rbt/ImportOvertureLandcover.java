package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import org.releasablebasemaptiles.rbt.acquisition.ParquetVerification;

/** Prepare the ABT extract from identified regional GeoParquet while preserving complete overlapping features. */
public final class ImportOvertureLandcover {
  static final String SCHEMA = "bst.rbt.overture-regional-landcover/v1";
  static final String SOURCE = "regional-geoparquet-import";
  private static final String PRODUCT = "base/land_cover";
  private static final long GIB = 1024 * MIB;
  private ImportOvertureLandcover() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage: import-overture-landcover --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(importSources(JSON.readTree(readBytes(Path.of(args[1]), 2 * MIB)))));
  }

  static ObjectNode importSources(JsonNode request) throws Exception {
    require(SCHEMA.equals(text(request, "schema")), "Versioned regional Overture land-cover request required");
    JsonNode coverage = request.path("processingBounds");
    String area = extent(coverage);
    String release = text(request, "release");
    require(release.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}\\.[0-9]+"), "An explicit Overture release date and revision is required");
    String lineage = text(request, "sourceDescription");
    require(lineage.length() <= 4096, "Regional Overture source description is too long");
    require(!request.has("scope") || "regional".equals(text(request, "scope")), "Regional Overture land cover requires regional scope");
    require(!request.has("product") || PRODUCT.equals(text(request, "product")), "Expected Overture product base/land_cover");
    JsonNode selected = request.path("files");
    require(selected.isArray() && !selected.isEmpty() && selected.size() <= 128, "Supply 1 to 128 regional land-cover files");
    long maxInput = budget(request, "maximumInputBytes", 2 * GIB, 1, 16 * GIB);
    long maxOutput = budget(request, "maximumOutputBytes", GIB, 1, 4 * GIB);
    long scratchBytes = budget(request, "scratchBytes", 512 * MIB, 1, 4 * GIB);
    long reserve = budget(request, "minimumFreeBytes", GIB, 0, Long.MAX_VALUE / 4);
    long maxRows = budget(request, "maximumRows", 2_000_000, 1, 10_000_000);

    Path output = localPath(text(request, "output"), false);
    require(output.toString().endsWith(".fgb"), "Regional Overture land-cover output must be a .fgb file");
    Path sidecar = Path.of(output + ".source.json");
    Path extension = localPath(SpatialExtensionBinding.select(null).toString(), true);
    require(Files.isRegularFile(extension), "Installed DuckDB spatial extension required");
    Files.createDirectories(output.getParent());
    Path lockFile = child(output.getParent(), output.getFileName() + ".lock");
    try (var lock = new Locked(lockFile)) {
      require(!Files.exists(output) && !Files.exists(sidecar), "Use a fresh regional land-cover .fgb output and receipt");
      require(Files.getFileStore(output.getParent()).getUsableSpace() >= reserve + maxOutput + scratchBytes,
        "Insufficient free space for regional Overture land-cover output and scratch");
      Path staging = Files.createTempDirectory(output.getParent(), ".landcover-import-");
      try {
        ObjectNode result = object().put("schema", "abt.overture-landcover-extract/v1").put("status", "complete")
          .put("source", SOURCE).put("scope", "regional").put("coverageEvidence", "caller-declared")
          .put("sourceDescription", lineage).put("overtureRelease", release).put("product", PRODUCT)
          .put("upstreamCommit", PrepareOvertureLandcover.UPSTREAM).put("predicate", PrepareOvertureLandcover.PREDICATE)
          .put("crs", "EPSG:4326").put("axisOrder", "longitude-latitude").put("rawInputsRetained", true)
          .put("implementation", "java-jdbc").put("path", output.toString());
        result.set("processingBounds", coverage);
        result.putArray("columns").add("subtype").add("min_zoom").add("max_zoom").add("geometry");
        Path payload = staging.resolve(output.getFileName());
        var properties = new Properties();
        properties.setProperty("threads", "1");
        properties.setProperty("memory_limit", budget(request, "memoryMb", 256, 64, 1024) + "MB");
        properties.setProperty("temp_directory", Files.createDirectory(staging.resolve("scratch")).toString());
        properties.setProperty("max_temp_directory_size", scratchBytes + "B");
        properties.setProperty("autoload_known_extensions", "false");
        properties.setProperty("autoinstall_known_extensions", "false");
        convert(selected, result, extension, properties, area, maxInput, maxRows, maxOutput, payload);
        result.put("bytes", Files.size(payload)).put("sha256", sha(payload)).put("completedUtc", Instant.now().toString());
        Files.move(payload, output);
        try {
          result.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(output)));
          publish(sidecar, result);
        } catch (Exception | Error failure) {
          try { Files.delete(output); } catch (Exception cleanup) { failure.addSuppressed(cleanup); }
          throw failure;
        }
        return result;
      } finally { PrepareHydrographic.deleteScratch(staging); }
    }
  }

  private static void convert(JsonNode selected, ObjectNode result, Path extension, Properties properties, String area,
    long maxInput, long maxRows, long maxOutput, Path payload) throws Exception {
    var sources = result.putArray("sources");
    var paths = new HashSet<Path>();
    var digests = new HashSet<String>();
    var scans = new ArrayList<String>();
    var guards = new ArrayList<SourceAcquisitionSupport.SourceGuard>();
    Class.forName("org.duckdb.DuckDBDriver");
    try (AutoCloseable close = () -> closeGuards(guards);
         var spatialGuard = new SourceAcquisitionSupport.SourceGuard(extension);
         var database = DriverManager.getConnection("jdbc:duckdb:", properties);
         var statement = database.createStatement()) {
      try (var version = statement.executeQuery("SELECT version()")) {
        require(version.next() && "v1.5.6".equals(version.getString(1)), "Pinned extraction DuckDB version differs");
      }
      String extensionHash = sha(extension);
      statement.execute("LOAD " + literal(extension));
      statement.execute("SET geometry_always_xy=true");
      long totalBytes = 0, totalRows = 0;
      for (JsonNode member : selected) {
        Path path = localPath(text(member, "path"), true);
        String digest = text(member, "sha256");
        require(path.toString().endsWith(".parquet") && Files.isRegularFile(path) && paths.add(path), "Duplicate or invalid local GeoParquet path");
        require(digest.matches("[0-9a-f]{64}") && digests.add(digest), "Each regional GeoParquet file needs a distinct SHA-256 pin");
        guards.add(new SourceAcquisitionSupport.SourceGuard(path));
        long length = Files.size(path);
        require(length <= maxInput - totalBytes, "Regional GeoParquet input byte budget exceeded");
        totalBytes += length;
        require(digest.equals(sha(path)), "Regional GeoParquet SHA-256 differs: " + path);
        ObjectNode proof = ParquetVerification.verify(path, PRODUCT);
        long rows = proof.path("rows").asLong(-1);
        require(rows >= 0 && rows <= maxRows - totalRows, "Regional GeoParquet input row budget exceeded");
        totalRows += rows;
        JsonNode schema = proof.path("schema");
        require("VARCHAR".equals(schema.path("id").asText()) && "VARCHAR".equals(schema.path("subtype").asText()),
          "Land-cover id and subtype must be strings");
        String from = "read_parquet(" + literal(path) + ")";
        checkProduct(statement, schema, from);
        String geometry = "BLOB".equals(schema.path("geometry").asText()) ? "ST_GeomFromWKB(geometry)" : "CAST(geometry AS GEOMETRY)";
        scans.add("SELECT id, subtype, cartography.min_zoom::INTEGER AS min_zoom, cartography.max_zoom::INTEGER AS max_zoom, "
          + geometry + " AS geometry FROM " + from + " WHERE " + PrepareOvertureLandcover.PREDICATE);
        var source = sources.addObject().put("path", path.toString()).put("bytes", length).put("sha256", digest);
        source.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
        source.set("schemaVerification", proof);
      }
      String features = " FROM (" + String.join(" UNION ALL ", scans) + ") WHERE geometry IS NULL OR ST_IsEmpty(geometry)"
        + " OR ST_Intersects(geometry, " + area + ")";
      long count;
      try (var stats = statement.executeQuery("SELECT count(*), count(DISTINCT id),"
        + " count(*) FILTER (WHERE subtype IS NULL OR geometry IS NULL OR ST_IsEmpty(geometry)"
        + " OR ST_GeometryType(geometry) NOT IN ('POLYGON','MULTIPOLYGON')),"
        + " coalesce(sum(octet_length(ST_AsWKB(geometry)) + octet_length(encode(subtype)) + 256), 0)" + features)) {
        require(stats.next() && stats.getLong(1) == stats.getLong(2) && stats.getLong(3) == 0,
          "Regional land-cover rows need unique non-null ids, subtypes and nonempty polygon geometries");
        require(stats.getLong(4) <= maxOutput, "Regional land-cover geometry and feature overhead exceed the output budget");
        count = stats.getLong(1);
      }
      require(PrepareOvertureLandcover.writeFlatGeobuf(statement, "SELECT subtype, min_zoom, max_zoom, geometry" + features, payload) == count,
        "Regional land-cover output row count changed");
      require(Files.size(payload) <= maxOutput, "Regional land-cover FlatGeobuf exceeds the output budget");
      result.put("rows", count).put("inputRows", totalRows).put("inputBytes", totalBytes);
      result.putObject("sourcePins").put("adapter", SourceAcquisitionSupport.codeIdentity(ImportOvertureLandcover.class,
        PrepareOvertureLandcover.class, ParquetVerification.class)).put("spatialExtension", extensionHash);
    }
  }

  private static void checkProduct(Statement statement, JsonNode schema, String from) throws Exception {
    var conflicts = new ArrayList<String>();
    if (schema.has("theme")) conflicts.add("theme IS DISTINCT FROM 'base'");
    if (schema.has("type")) conflicts.add("type IS DISTINCT FROM 'land_cover'");
    if (conflicts.isEmpty()) return;
    try (var mismatch = statement.executeQuery("SELECT 1 FROM " + from + " WHERE " + String.join(" OR ", conflicts) + " LIMIT 1")) {
      require(!mismatch.next(), "GeoParquet rows belong to a different Overture product");
    }
  }

  private static String extent(JsonNode bounds) throws Exception {
    require(bounds.isArray() && bounds.size() == 4, "Four regional land-cover coordinates required");
    var coordinates = new ArrayList<String>();
    for (JsonNode value : bounds) {
      require(value.isNumber() && Double.isFinite(value.asDouble()), "Finite regional land-cover bounds required");
      coordinates.add(Double.toString(value.asDouble()));
    }
    double west = bounds.get(0).asDouble(), south = bounds.get(1).asDouble();
    double east = bounds.get(2).asDouble(), north = bounds.get(3).asDouble();
    require(west >= -180 && west < east && east <= 180 && south >= -90 && south < north && north <= 90
      && east - west < 360, "Regional land-cover bounds must be nonwrapping and smaller than the world");
    return "ST_MakeEnvelope(" + String.join(",", coordinates) + ")";
  }

  private static Path localPath(String value, boolean existing) throws Exception {
    Path path = Path.of(value).normalize();
    require(path.isAbsolute() && !value.matches(".*[?*\\[\\]\\u0000-\\u001f].*"), "An absolute physical path without wildcard characters is required");
    return PrepareNgaSnapshot.physical(path, existing);
  }

  private static long budget(JsonNode request, String name, long standard, long minimum, long maximum) throws Exception {
    long value = number(request, name, standard);
    require(value >= minimum && value <= maximum, "Regional land-cover " + name + " is outside its supported range");
    return value;
  }

  private static String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }

  private static void closeGuards(List<SourceAcquisitionSupport.SourceGuard> guards) throws Exception {
    Exception failure = null;
    for (var guard : guards.reversed()) {
      try { guard.close(); }
      catch (Exception error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
    }
    if (failure != null) throw failure;
  }
}
