package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/** Fresh ABT land-cover extraction from the producer's verified acquisition plan using JDBC. */
public final class PrepareOvertureLandcover {
  static final String PREDICATE = "(subtype = 'urban' AND cartography.min_zoom = 8) OR cartography.max_zoom <= 7";
  static final String UPSTREAM = "9f1f2a3e90176be19f5b8acc398a1123bb140654";
  private static final boolean WINDOWS = System.getProperty("os.name").startsWith("Windows");
  private static final ObjectMapper JSON = new ObjectMapper();
  private PrepareOvertureLandcover() {}

  public static void main(String[] arguments) throws Exception {
    require(arguments.length == 2 && List.of("--request", "--request-json").contains(arguments[0]),
      "Usage: PrepareOvertureLandcover --request REQUEST.json or --request-json JSON");
    String document = arguments[0].equals("--request") ? Files.readString(Path.of(arguments[1])) : arguments[1];
    require(document.length() <= 2 * 1024 * 1024, "Bounded land-cover request required");
    System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(extract(JSON.readTree(document))));
  }

  public static ObjectNode extract(JsonNode request) throws Exception {
    require(request.path("schema").asText().equals("bst.overture-landcover-jdbc/v1"), "Explicit Java land-cover extraction request required");
    Path planFile = physical(Path.of(text(request, "plan")), true);
    Path receiptFile = physical(Path.of(text(request, "sync_receipt")), true);
    Path store = physical(Path.of(text(request, "store")), true);
    Path output = physical(Path.of(text(request, "output")), false);
    Path requestedExtension = request.has("spatial_extension") ? Path.of(text(request, "spatial_extension")) : null;
    Path extension = physical(SpatialExtensionBinding.select(requestedExtension), true);
    int memory = Math.toIntExact(integer(request, "memory_mb"));
    long scratchBytes = integer(request, "scratch_bytes"), reserve = integer(request, "reserve_bytes");
    require(memory >= 64 && memory <= 1024 && scratchBytes > 0 && reserve >= 0, "Bounded extraction memory/scratch/reserve required");
    require(output.toString().endsWith(".fgb") && !Files.exists(output) && !Files.exists(Path.of(output + ".source.json")), "Fresh .fgb output required");
    require(!output.startsWith(store), "Extraction output must be disjoint from retained raw sources");
    Files.createDirectories(output.getParent());
    require(Files.getFileStore(output.getParent()).getUsableSpace() >= Math.addExact(scratchBytes, reserve), "Insufficient extraction scratch/reserve admission");
    Path partial = output.resolveSibling(output.getFileName() + ".partial");
    Files.createDirectory(partial);
    Path scratch = Files.createDirectory(partial.resolve("scratch")), staging = partial.resolve(output.getFileName());
    var started = Instant.now();
    Map<Path, List<Object>> metadata = identities(List.of(planFile, receiptFile, extension));
    String planHash = sha(planFile), receiptHash = sha(receiptFile), extensionHash = sha(extension);
    try (var lockChannel = FileChannel.open(store.resolve(".update.lock"), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
      if (lockChannel.size() == 0) lockChannel.write(ByteBuffer.wrap(new byte[]{'0'}), 0);
      try (var lock = lockChannel.tryLock(0, 1, false)) {
        require(lock != null, "Another Overture updater holds this store lock");
        try (VerifiedSources verified = verifySources(planFile, store, receiptFile)) {
          var properties = new Properties();
          properties.setProperty("threads", "1");
          properties.setProperty("memory_limit", memory + "MB");
          properties.setProperty("temp_directory", scratch.toString());
          properties.setProperty("max_temp_directory_size", scratchBytes + "B");
          properties.setProperty("autoload_known_extensions", "false");
          properties.setProperty("autoinstall_known_extensions", "false");
          Class.forName("org.duckdb.DuckDBDriver");
          long count;
          try (var database = DriverManager.getConnection("jdbc:duckdb:", properties);
               var statement = database.createStatement()) {
            try (var version = statement.executeQuery("SELECT version()")) {
              require(version.next() && version.getString(1).equals("v1.5.6"), "Pinned extraction DuckDB version differs");
            }
            statement.execute("LOAD " + literal(extension));
            statement.execute("SET geometry_always_xy=true");
            String paths = "[" + String.join(",", verified.sources.stream().map(row -> literal(row.path())).toList()) + "]";
            String query = "SELECT subtype, cartography.min_zoom AS min_zoom, cartography.max_zoom AS max_zoom, geometry FROM read_parquet(" + paths + ") WHERE " + PREDICATE;
            System.err.println("Extracting ABT land-cover from " + verified.sources.size() + " retained partitions");
            count = writeFlatGeobuf(statement, query, staging);
          }
          verified.recheck();
          require(metadata.equals(identities(new ArrayList<>(metadata.keySet()))), "Extraction metadata/runtime changed");
          ObjectNode state = JSON.createObjectNode();
          state.put("schema", "abt.overture-landcover-extract/v1").put("status", "complete").put("source", "fresh-raw-parquet")
            .put("upstreamCommit", UPSTREAM).put("overtureRelease", verified.plan.path("release").asText()).put("product", "base/land_cover")
            .put("predicate", PREDICATE).put("crs", "EPSG:4326").put("axisOrder", "longitude-latitude").put("rows", count)
            .put("path", output.toString()).put("bytes", Files.size(staging)).put("sha256", sha(staging))
            .put("seconds", java.time.Duration.between(started, Instant.now()).toMillis() / 1000.0).put("completedUtc", Instant.now().toString())
            .put("rawInputsRetained", true).put("implementation", "java-jdbc").put("validation_mode", "routine");
          state.put("inheritedSourceDigests", verified.inheritedDigests).put("rehashedSourceBytes", verified.rehashedBytes);
          state.putArray("columns").add("subtype").add("min_zoom").add("max_zoom").add("geometry");
          ObjectNode pins = state.putObject("sourcePins");
          pins.put("plan", planHash).put("receipt", receiptHash).put("adapter", classSha(PrepareOvertureLandcover.class))
            .put("sourceIdentityAdapter", classSha(WINDOWS ? WindowsFileIdentity.class : SourceAcquisitionSupport.class)).put("planFingerprintAdapter", classSha(SourceJson.class))
            .put("spatialExtension", extensionHash);
          var sources = state.putArray("sources");
          for (Source row : verified.sources) {
            var item = sources.addObject();
            item.put("path", row.path().toString()).put("bytes", row.bytes()).put("sha256", row.digest());
            if (WINDOWS) item.putArray("identity").add(row.identity().path("inode")).add(row.bytes()).add(row.identity().path("mtime_ns"));
            else item.set("identity", row.identity());
          }
          Files.move(staging, output);
          state.set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(output)));
          publish(Path.of(output + ".source.json"), state);
          PrepareHydrographic.deleteScratch(scratch);
          Files.delete(partial);
          return state;
        }
      }
    } catch (Exception | Error error) {
      ObjectNode failure = JSON.createObjectNode();
      failure.put("status", "failed-no-ready-receipt").put("error", error.toString()).put("rawInputsRetained", true)
        .put("scratchRetention", "Inspect owned partial then retire after process closure");
      try { if (Files.exists(partial)) publish(partial.resolve("failure.json"), failure); }
      catch (Exception reportError) { error.addSuppressed(reportError); }
      throw error;
    }
  }

  static long writeFlatGeobuf(Statement statement, String query, Path staging) throws Exception {
    long count = statement.executeLargeUpdate("COPY (" + query + ") TO " + literal(staging)
      + " WITH (FORMAT GDAL, DRIVER 'FlatGeobuf', SRS 'EPSG:4326')");
    require(count >= 0, "Extraction row accounting missing");
    try (var meta = statement.executeQuery("SELECT driver_short_name,layers[1].feature_count,"
        + "layers[1].geometry_fields[1].crs.auth_name,layers[1].geometry_fields[1].crs.auth_code,"
        + "list_transform(layers[1].fields,x -> x.name) = ['subtype','min_zoom','max_zoom'] FROM ST_Read_Meta(" + literal(staging) + ")")) {
      require(meta.next() && meta.getString(1).equals("FlatGeobuf") && meta.getLong(2) == count
        && "EPSG".equals(meta.getString(3)) && "4326".equals(meta.getString(4)) && meta.getBoolean(5), "Extracted FlatGeobuf schema/CRS/count differs");
    }
    return count;
  }

  record Source(Path path, String digest, long bytes, JsonNode identity) {}

  static final class VerifiedSources implements AutoCloseable {
    final JsonNode plan;
    final List<Source> sources = new ArrayList<>();
    final List<SourceAcquisitionSupport.SourceGuard> handles = new ArrayList<>();
    int inheritedDigests;
    long rehashedBytes;
    VerifiedSources(JsonNode plan) { this.plan = plan; }
    void recheck() throws Exception {
      for (int index = 0; index < sources.size(); index++) {
        var source = sources.get(index);
        handles.get(index).recheck();
        if (!WINDOWS) {
          require(sha(source.path()).equals(source.digest()), "Raw source SHA-256 changed during extraction");
          handles.get(index).recheck();
          rehashedBytes = Math.addExact(rehashedBytes, source.bytes());
        }
      }
    }
    @Override public void close() throws Exception {
      Exception failure = null;
      for (int index = handles.size() - 1; index >= 0; index--) {
        try { handles.get(index).close(); }
        catch (Exception error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
      }
      if (failure != null) throw failure;
    }
  }

  static VerifiedSources verifySources(Path planFile, Path store, Path receiptFile) throws Exception {
    return verifySources(planFile, store, receiptFile, true);
  }

  static VerifiedSources verifySources(Path planFile, Path store, Path receiptFile, boolean allowRehash) throws Exception {
    ObjectNode plan = (ObjectNode) read(planFile);
    JsonNode signature = plan.remove("planSha256");
    require(plan.path("kind").asText().equals("overture-update-plan-v2") && signature != null
      && SourceJson.fingerprint(plan).equals(signature.asText()), "Plan digest/kind differs");
    plan.set("planSha256", signature);
    JsonNode catalog = read(planFile.getParent().resolve("catalog.json"));
    require(SourceJson.fingerprint(catalog).equals(plan.path("catalogSha256").asText()), "Planned catalog differs");
    String release = plan.path("release").asText();
    require(release.matches("\\d{4}-\\d{2}-\\d{2}\\.\\d+") && plan.path("files").isArray() && !plan.path("files").isEmpty(), "Invalid planned release");
    var selectedCatalog = JSON.createArrayNode();
    for (JsonNode entry : catalog.path("entries")) if (entry.path("id").asText().startsWith("overture/")) selectedCatalog.add(entry);
    var plannedEntries = JSON.createArrayNode();
    for (JsonNode item : plan.path("files")) plannedEntries.add(item.path("entry"));
    require(selectedCatalog.equals(plannedEntries), "Plan/catalog selection differs");
    JsonNode receipt = read(receiptFile);
    require(receipt.path("kind").asText().equals("overture-sync-receipt-v2") && receipt.path("status").asText().equals("complete")
      && receipt.path("errors").isArray() && receipt.path("errors").isEmpty() && receipt.path("planSha256").equals(signature)
      && receipt.path("release").asText().equals(release) && Path.of(receipt.path("store").asText()).toRealPath().equals(store)
      && receipt.path("products").equals(plan.path("products")), "Verified raw release receipt required");
    var observed = new HashMap<String, JsonNode>();
    for (JsonNode row : receipt.path("files")) require(observed.put(row.path("path").asText(), row) == null, "Duplicate raw release receipt object");
    var paths = new HashSet<String>();
    var counts = new HashMap<String, Long>();
    VerifiedSources result = new VerifiedSources(plan);
    try {
      for (JsonNode item : plan.path("files")) {
        JsonNode entry = item.path("entry");
        String relative = item.path("relativePath").asText(), product = entry.path("product").asText();
        require(List.of("base/land_cover", "buildings/building").contains(product), "Unsupported planned Overture product");
        String name = Path.of(relative).getFileName().toString();
        require(paths.add(relative) && relative.equals(release + "/products/" + product + "/" + name) && name.endsWith(".parquet")
          && entry.path("path").asText().equals("overture/" + relative) && entry.path("id").asText().equals("overture/" + product + "/" + name), "Invalid planned object path");
        String[] parts = product.split("/");
        String expectedUrl = "https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/release/" + release
          + "/theme%3D" + parts[0] + "/type%3D" + parts[1] + "/" + escaped(name);
        require(entry.path("url").asText().equals(expectedUrl), "Planned URL differs from release object path");
        counts.merge(product, 1L, Long::sum);
        JsonNode row = observed.get(relative);
        require(row != null, "Incomplete raw release receipt");
        if (!product.equals("base/land_cover")) continue;
        JsonNode readable = row.path("parquet");
        require(row.path("product").asText().equals(product) && List.of("full-parquet-decode-v1", "parquet-footer-sample-v1").contains(readable.path("kind").asText())
          && readable.path("product").asText().equals(product) && readable.path("crs").asText().equals("OGC:CRS84")
          && readable.path("axisOrder").asText().equals("longitude-latitude")
          && readable.path("schema").has("id") && readable.path("schema").has("geometry")
          && readable.path("schema").has("subtype") && readable.path("schema").has("cartography"), "Land-cover readability proof missing");
        Path path = physical(store.resolve(relative), true);
        require(path.startsWith(store), "Source escapes its Overture store");
        JsonNode state = read(Path.of(path + ".source.json"));
        long bytes = integer(entry, "expectedBytes");
        String digest = state.path("sha256").asText();
        String etag = state.has("etag") ? state.path("etag").asText() : state.path("remote").path("etag").asText();
        require(state.path("status").asText().equals("complete") && state.path("url").equals(entry.path("url"))
          && integer(state, "bytes") == bytes && etag.equals(entry.path("etag").asText()) && digest.matches("[a-f0-9]{64}")
          && row.path("sha256").asText().equals(digest), "Raw source differs from complete receipt");
        if (entry.hasNonNull("expectedSha256")) require(entry.path("expectedSha256").asText().equals(digest), "Provider source checksum differs");
        var handle = new SourceAcquisitionSupport.SourceGuard(path);
        result.handles.add(handle);
        JsonNode identity = JSON.valueToTree(SourceAcquisitionSupport.identity(path));
        require(identity.path("size").asLong(-1) == bytes, "Object length differs");
        // Windows holds a read-sharing handle that excludes writes and deletion.
        // Linux holds the managed store lock and hashes again after extraction.
        boolean bound = WINDOWS && SourceAcquisitionSupport.matchesIdentity(path, state.path("fileIdentity"));
        Path binding = Path.of(path + ".identity.json");
        if (WINDOWS && !bound && Files.exists(binding)) {
          JsonNode saved = read(binding);
          bound = saved.path("sha256").asText().equals(digest) && SourceAcquisitionSupport.matchesIdentity(path, saved.path("fileIdentity"));
        }
        if (bound) result.inheritedDigests++;
        else {
          require(allowRehash, "Qualification requires an existing unchanged local source identity binding");
          require(sha(path).equals(digest), "Local source SHA-256 differs");
          result.rehashedBytes = Math.addExact(result.rehashedBytes, bytes);
          if (WINDOWS) checkpointIdentity(binding, digest, identity);
        }
        handle.recheck();
        result.sources.add(new Source(path, digest, bytes, identity));
      }
      require(paths.equals(observed.keySet()) && !result.sources.isEmpty(), "Incomplete raw release receipt");
      var products = new ArrayList<>(counts.keySet());
      products.sort(String::compareTo);
      require(JSON.valueToTree(products).equals(plan.path("products")) && plan.path("listings").size() == counts.size(), "Incomplete product inventory");
      var listed = new HashSet<String>();
      for (JsonNode listing : plan.path("listings")) {
        String product = listing.path("product").asText();
        require(listed.add(product) && counts.containsKey(product) && integer(listing, "objects") == counts.get(product)
          && listing.path("complete").asBoolean() && listing.path("pages").isArray() && !listing.path("pages").isEmpty(), "Incomplete listing proof");
        for (JsonNode page : listing.path("pages")) {
          String name = page.path("path").asText();
          require(!name.isEmpty() && Path.of(name).getFileName().toString().equals(name)
            && sha(planFile.getParent().resolve(name)).equals(page.path("sha256").asText()), "Listing proof changed/missing");
        }
      }
      return result;
    } catch (Exception | Error error) {
      try { result.close(); } catch (Exception closeError) { error.addSuppressed(closeError); }
      throw error;
    }
  }

  private static String escaped(String value) {
    var result = new StringBuilder();
    for (byte raw : value.getBytes(java.nio.charset.StandardCharsets.UTF_8)) {
      int character = Byte.toUnsignedInt(raw);
      if (character >= 'a' && character <= 'z' || character >= 'A' && character <= 'Z'
        || character >= '0' && character <= '9' || "-._~".indexOf(character) >= 0) result.append((char) character);
      else result.append('%').append("0123456789ABCDEF".charAt(character >>> 4)).append("0123456789ABCDEF".charAt(character & 15));
    }
    return result.toString();
  }
  private static Path physical(Path path, boolean existing) throws Exception { return PrepareNgaSnapshot.physical(path, existing); }
  private static JsonNode read(Path path) throws Exception { return JSON.readTree(path.toFile()); }
  private static String sha(Path path) throws Exception { return PreparePlaceIndex.sha256(path); }
  private static String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }
  private static String text(JsonNode object, String name) {
    require(object.path(name).isTextual() && !object.path(name).asText().isEmpty(), "Extraction text field required: " + name);
    return object.path(name).asText();
  }
  private static long integer(JsonNode object, String name) {
    JsonNode value = object.path(name);
    require(value.isIntegralNumber() && value.canConvertToLong(), "Extraction integer required: " + name);
    return value.longValue();
  }
  private static Map<Path, List<Object>> identities(List<Path> paths) throws Exception {
    var result = new LinkedHashMap<Path, List<Object>>();
    for (Path path : paths) {
      var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, java.nio.file.LinkOption.NOFOLLOW_LINKS);
      require(attributes.isRegularFile(), "Regular extraction metadata/runtime file required");
      result.put(path, List.of(String.valueOf(attributes.fileKey()), attributes.size(), attributes.lastModifiedTime()));
    }
    return result;
  }
  private static String classSha(Class<?> type) throws Exception {
    try (var stream = type.getResourceAsStream(type.getSimpleName() + ".class")) {
      return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()));
    }
  }
  private static void checkpointIdentity(Path path, String digest, JsonNode stamp) throws Exception {
    physical(path, false);
    ObjectNode document = JSON.createObjectNode();
    document.put("sha256", digest);
    document.putObject("fileIdentity").setAll(Map.of("device", stamp.path("device"), "inode", stamp.path("inode"),
      "bytes", stamp.path("size"), "mtimeNs", stamp.path("mtime_ns")));
    Path temporary = Path.of(path + ".tmp-" + java.util.UUID.randomUUID());
    try {
      Files.writeString(temporary, document.toString(), StandardOpenOption.CREATE_NEW);
      Files.move(temporary, path, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    } finally { Files.deleteIfExists(temporary); }
  }
  private static void publish(Path path, JsonNode value) throws Exception {
    Path pending = Path.of(path + ".partial");
    Files.writeString(pending, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value) + "\n", StandardOpenOption.CREATE_NEW);
    Files.move(pending, path);
  }
  private static void require(boolean condition, String message) { if (!condition) throw new IllegalArgumentException(message); }
}
