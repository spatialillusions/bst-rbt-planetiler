package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.locationtech.jts.geom.Geometry;
import com.onthegomap.planetiler.reader.geojson.GeoJson;

/** Matched regional OSM/Overture selection with complete references and whole source geometries. */
public final class PrepareMatchedInputs {
  private PrepareMatchedInputs() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage PrepareMatchedInputs --request PLAN.json");
    System.out.println(JSON.writeValueAsString(stage(Path.of(args[1]))));
  }

  public static ObjectNode stage(Path planPath) throws Exception {
    JsonNode plan = read(planPath); validate(plan);
    Path root = Path.of(text(plan, "output")).toAbsolutePath().normalize();
    require(!root.equals(root.getRoot()), "Owned matched-input directory required");
    Files.createDirectories(root);
    require(root.toRealPath().equals(root), "Physical matched-input namespace required");
    long maximum = number(plan.path("limits"), "maximum_bytes", -1);
    long reserve = Math.multiplyExact(number(plan.path("limits"), "reserve_free_gib", 0), 1024L * MIB);
    var nativeStages = new NativeInputStages(root, maximum, reserve);
    require(Files.getFileStore(root).getUsableSpace() >= Math.addExact(Math.max(0, maximum - nativeStages.allocatedBytes()), reserve), "Insufficient matched-input admission");
    var guards = new ArrayList<SourceAcquisitionSupport.SourceGuard>();
    try (var owner = new Locked(root.resolve("producer.lock"))) {
      guards.add(new SourceAcquisitionSupport.SourceGuard(planPath));
      JsonNode receiptPin = plan.path("parent_planet_receipt"); checkPin(receiptPin);
      guards.add(new SourceAcquisitionSupport.SourceGuard(Path.of(text(receiptPin, "path"))));
      JsonNode parent = read(Path.of(text(receiptPin, "path")));
      require(parent.path("status").asText().equals("verified-planet-source") && parent.path("validation").path("full_parse").asBoolean(), "Fully verified parent planet required");
      Path planet = Path.of(text(parent, "path")).toRealPath();
      guards.add(new SourceAcquisitionSupport.SourceGuard(planet));
      require(Files.size(planet) == parent.path("size").asLong() && SourceAcquisitionSupport.matchesIdentity(planet, parent.path("source_stamp")), "Parent planet source identity differs");
      JsonNode osmiumPin = plan.path("osmium"); checkPin(osmiumPin); Path osmium = Path.of(text(osmiumPin, "path")).toRealPath();
      guards.add(new SourceAcquisitionSupport.SourceGuard(osmium));
      ObjectNode identities = object(); identities.set("planet", JSON.valueToTree(SourceAcquisitionSupport.identity(planet)));
      ObjectNode rawIdentities = identities.putObject("parquet_and_aux");
      for (String product : List.of("buildings", "landcover", "auxiliary")) {
        for (JsonNode pin : plan.path(product)) {
          Path path = Path.of(text(pin, "path")).toRealPath(); guards.add(new SourceAcquisitionSupport.SourceGuard(path));
          verifyRaw(path, pin); rawIdentities.set(path.toString(), JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
        }
      }
      for (JsonNode region : plan.path("regions")) if (region.has("geometry_source")) guards.add(new SourceAcquisitionSupport.SourceGuard(Path.of(text(region.path("geometry_source"), "path"))));
      String extensionValue = plan.path("spatial_extension").asText(System.getProperty("rbt.spatial_extension", ""));
      require(!extensionValue.isBlank(), "Pinned spatial extension required");
      Path extension = Path.of(extensionValue).toRealPath(); guards.add(new SourceAcquisitionSupport.SourceGuard(extension));
      ObjectNode software = object().put("implementationSha256", SourceAcquisitionSupport.codeIdentity(PrepareMatchedInputs.class, NativeInputStages.class, SourceAcquisitionSupport.class))
        .put("spatialExtensionSha256", sha(extension));
      ensure(root.resolve("software.json"), software);
      ensure(root.resolve("raw-source-identities.json"), identities);
      Path frozen = root.resolve("stage-plan.json");
      if (Files.exists(frozen) && !same(read(frozen), plan)) {
        ObjectNode previous = ((ObjectNode) read(frozen)).deepCopy(), current = ((ObjectNode) plan).deepCopy(); previous.remove("limits"); current.remove("limits");
        require(same(previous, current), "Matched source or selection changed during recovery");
        if (Files.exists(root.resolve("result.json"))) return (ObjectNode) read(root.resolve("result.json"));
        Path revisions = root.resolve("plan-revisions"); Files.createDirectories(revisions);
        Path revision = revisions.resolve(sha(frozen) + ".json"); if (!Files.exists(revision)) Files.copy(frozen, revision);
        checkpoint(frozen, plan);
      } else ensure(frozen, plan);
      Path seeds = root.resolve("seeds"); Files.createDirectories(seeds);
      ObjectNode config = object().put("directory", seeds.toString()); ArrayNode extracts = config.putArray("extracts");
      List<Path> seedPaths = new ArrayList<>();
      for (JsonNode region : plan.path("regions")) {
        String id = text(region, "id"); ObjectNode extract = extracts.addObject().put("output", id + ".osm.pbf");
        if (region.has("geometry")) extract.putObject("polygon").put("file_name", region.path("geometry_source").path("path").asText()).put("file_type", "geojson");
        else extract.set("bbox", region.path("bounds"));
        seedPaths.add(seeds.resolve(id + ".osm.pbf"));
      }
      Path extractionConfig = root.resolve("extracts.json"); ensure(extractionConfig, config);
      ObjectNode result = object().put("schema", "bst.abt220.neutral-input-stage/v1").put("status", "running").put("run_id", text(plan, "run_id"));
      result.putArray("regions");
      try {
        nativeStages.run("batch-extract", List.of(osmium.toString(), "extract", "-c", extractionConfig.toString(), "--strategy", "smart", planet.toString(), "--fsync"), seedPaths);
        Path unionSeed = seedPaths.getFirst();
        if (seedPaths.size() > 1) {
          unionSeed = root.resolve("union-seed.osm.pbf"); List<String> merge = new ArrayList<>(List.of(osmium.toString(), "merge")); seedPaths.forEach(path -> merge.add(path.toString()));
          merge.addAll(List.of("-o", unionSeed.toString(), "--fsync")); nativeStages.run("merge-seeds", merge, List.of(unionSeed));
        }
        Path union = root.resolve("reference-complete-union.osm.pbf");
        nativeStages.run("parent-reference-closure", closure(osmium, unionSeed, planet, union), List.of(union));
        Properties properties = new Properties();
        properties.setProperty("threads", Long.toString(number(plan.path("limits"), "duckdb_threads", 2)));
        properties.setProperty("memory_limit", number(plan.path("limits"), "duckdb_memory_bytes", -1) + "B");
        properties.setProperty("autoload_known_extensions", "false"); properties.setProperty("autoinstall_known_extensions", "false");
        properties.setProperty("temp_directory", root.resolve("duckdb-spill").toString()); properties.setProperty("max_temp_directory_size", maximum + "B");
        Class.forName("org.duckdb.DuckDBDriver");
        try (var db = DriverManager.getConnection("jdbc:duckdb:", properties); var statement = db.createStatement()) {
          statement.execute("LOAD " + literal(extension)); statement.execute("SET geometry_always_xy=true");
          Map<String, Map<String, String>> types = new HashMap<>();
          for (String product : List.of("buildings", "landcover")) {
            List<String> files = new ArrayList<>(); for (JsonNode pin : plan.path(product)) files.add(literal(pin.path("path").asText()));
            statement.execute("CREATE VIEW " + product + "_source AS SELECT * FROM read_parquet([" + String.join(",", files) + "],union_by_name=true)");
            Map<String, String> columns = new HashMap<>(); try (var rows = statement.executeQuery("DESCRIBE " + product + "_source")) { while (rows.next()) columns.put(rows.getString(1), rows.getString(2)); }
            require(columns.containsKey("geometry"), "Raw Overture geometry column missing"); types.put(product, columns);
          }
          List<String> unionPredicates = new ArrayList<>(); for (JsonNode region : plan.path("regions")) unionPredicates.add("(" + predicate("landcover", region, types) + ")");
          String geometry = geometry("landcover", types);
          Path landcover = root.resolve("overture_land_cover.fgb");
          String lcSelect = "SELECT subtype,cartography.min_zoom AS min_zoom,cartography.max_zoom AS max_zoom," + geometry
            + " AS geometry FROM landcover_source WHERE (" + PrepareOvertureLandcover.PREDICATE + ") AND (" + String.join(" OR ", unionPredicates) + ")";
          ObjectNode landcoverPin = derive(db, nativeStages, lcSelect, landcover, "FORMAT GDAL,DRIVER 'FlatGeobuf',SRS 'EPSG:4326'");
          ObjectNode lcReceipt = object().put("schema", "abt.overture-landcover-extract/v1").put("status", "complete").put("source", "fresh-raw-parquet")
            .put("product", "base/land_cover").put("release", text(plan, "overture_release")).put("upstreamCommit", plan.path("upstream_commit").asText("9f1f2a3e90176be19f5b8acc398a1123bb140654"))
            .put("path", landcover.toString()).put("bytes", landcoverPin.path("bytes").asLong()).put("sha256", landcoverPin.path("sha256").asText())
            .put("predicate", PrepareOvertureLandcover.PREDICATE).put("geometry_policy", "Whole rows selected once by union of exact regional intersection predicates");
          lcReceipt.set("input_plan", pin(frozen)); lcReceipt.set("raw_inputs", plan.path("landcover")); lcReceipt.set("fileIdentity", landcoverPin.path("source_stamp"));
          ArrayNode regionBounds = lcReceipt.putArray("region_bounds"); for (JsonNode region : plan.path("regions")) regionBounds.add(region.path("bounds"));
          boolean exactGeometry = false; for (JsonNode region : plan.path("regions")) exactGeometry |= region.has("geometry");
          if (exactGeometry) {
            ArrayNode geometries = lcReceipt.putArray("region_geometries");
            for (JsonNode region : plan.path("regions")) {
              ObjectNode selected = geometries.addObject().put("id", region.path("id").asText());
              selected.set("geometry", region.has("geometry") ? region.path("geometry") : JSON.nullNode());
              selected.set("geometry_source", region.has("geometry_source") ? region.path("geometry_source") : JSON.nullNode());
            }
          }
          metadata(Path.of(landcover + ".source.json"), lcReceipt);
          for (int index = 0; index < plan.path("regions").size(); index++) {
            JsonNode region = plan.path("regions").get(index); String id = text(region, "id"); Path directory = root.resolve(id); Files.createDirectories(directory);
            Path osm = directory.resolve("extract.osm.pbf");
            ObjectNode nativeCheckpoint = nativeStages.run("close-" + id, closure(osmium, seedPaths.get(index), union, osm), List.of(osm));
            nativeStages.run("references-" + id, List.of(osmium.toString(), "check-refs", "-r", osm.toString()), List.of());
            ObjectNode graph = null;
            if (region.has("geometry")) {
              Path graphPath = directory.resolve("graph.osm.pbf");
              ObjectNode graphCheckpoint = nativeStages.run("graph-" + id, List.of(osmium.toString(), "extract", "--polygon", region.path("geometry_source").path("path").asText(),
                "--strategy", "complete_ways", "-S", "relations=false", osm.toString(), "-o", graphPath.toString(), "--fsync"), List.of(graphPath));
              nativeStages.run("graph-references-" + id, List.of(osmium.toString(), "check-refs", "-r", graphPath.toString()), List.of()); graph = (ObjectNode) graphCheckpoint.path("outputs").get(0);
            }
            Path buildingPath = directory.resolve("buildings.parquet"); String buildingSelect = "SELECT * FROM buildings_source WHERE " + predicate("buildings", region, types);
            ObjectNode buildings = derive(db, nativeStages, buildingSelect, buildingPath, "FORMAT PARQUET");
            ObjectNode selection = object().put("source_release", text(plan, "overture_release"))
              .put("geometry_policy", "Whole intersecting input geometries and original building attributes preserved. Shared land cover contains the AOI union with each source row once.");
            selection.set("bounds", region.path("bounds")); selection.set("stage_plan", pin(frozen)); selection.set("raw_buildings", plan.path("buildings")); selection.set("raw_landcover", plan.path("landcover"));
            selection.putArray("sql").add(copySql(buildingSelect, buildingPath, "FORMAT PARQUET")).add(copySql(lcSelect, landcover, "FORMAT GDAL,DRIVER 'FlatGeobuf',SRS 'EPSG:4326'"));
            if (region.has("geometry")) { selection.set("geometry", region.path("geometry")); selection.set("geometry_source", region.path("geometry_source")); }
            Path selectionReceipt = directory.resolve("input-selection.json"); metadata(selectionReceipt, selection);
            ObjectNode matched = object().put("schema", "bst.abt220.matched-regional-inputs/v1").put("run_id", text(plan, "run_id"))
              .put("region_id", id).put("overture_release", text(plan, "overture_release"));
            matched.set("bounds", region.path("bounds")); matched.set("parent_planet_receipt", receiptPin);
            ObjectNode osmPin = (ObjectNode) nativeCheckpoint.path("outputs").get(0);
            matched.set("osm", graph == null ? threeFieldPin(osmPin) : osmPin);
            matched.set("buildings", graph == null ? threeFieldPin(buildings) : buildings);
            matched.set("landcover", graph == null ? threeFieldPin(landcoverPin) : landcoverPin);
            matched.set("auxiliary", plan.has("auxiliary") ? plan.path("auxiliary") : JSON.createArrayNode()); matched.set("input_selection_receipt", pin(selectionReceipt));
            if (graph != null) { matched.set("graph_osm", graph); matched.set("geometry", region.path("geometry")); matched.set("geometry_source", region.path("geometry_source")); }
            publishOsmSourceReceipt(osm, matched, osmPin.path("source_stamp"));
            Path manifest = directory.resolve("matched-inputs.json"); metadata(manifest, matched); ((ArrayNode) result.path("regions")).add(pin(manifest));
          }
        }
        for (var guard : guards) guard.recheck();
        nativeStages.guard();
        for (JsonNode region : plan.path("regions")) selectedGeometry(region);
        result.put("status", "complete").put("parent_planet", parent.path("sha256").asText()).put("completed_utc", Instant.now().toString()); result.set("commands", nativeStages.commands);
        checkpoint(root.resolve("result.json"), result); return result;
      } catch (Exception error) {
        result.put("status", "failed").put("error", error.toString()); result.set("commands", nativeStages.commands); checkpoint(root.resolve("result.failed.json"), result); throw error;
      }
    } finally {
      Exception failure = null;
      for (int index = guards.size() - 1; index >= 0; index--) try { guards.get(index).close(); } catch (Exception error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
      if (failure != null) throw failure;
    }
  }

  static void publishOsmSourceReceipt(Path osm, JsonNode matched, JsonNode nativeStamp) throws Exception {
    JsonNode pin = matched.path("osm");
    long bytes = number(pin, "bytes", -1);
    String digest = text(pin, "sha256");
    require(osm.equals(Path.of(text(pin, "path"))) && osm.isAbsolute() &&
        Files.isRegularFile(osm, LinkOption.NOFOLLOW_LINKS) && osm.equals(osm.toRealPath()) &&
        bytes >= 0 && digest.matches("[a-f0-9]{64}"), "Qualified matched OSM output required");
    Path target = osm.resolveSibling(osm.getFileName() + ".source.json");
    ObjectNode legacy = object().put("schema", "bst.abt220.matched-osm-source/v1").put("status", "complete")
      .put("bytes", bytes).put("sha256", digest).put("source_kind", "derived-neutral-regional-selection");
    require(matched.path("parent_planet_receipt").isObject() && matched.path("input_selection_receipt").isObject(),
        "Matched OSM parent and selection evidence required");
    legacy.set("parent_planet_receipt", matched.path("parent_planet_receipt"));
    legacy.set("selection_evidence", matched.path("input_selection_receipt"));
    try (var source = new SourceAcquisitionSupport.SourceGuard(osm)) {
      // The native checkpoint also carries an identity for plain bounding-box selections.
      require(Files.size(osm) == bytes && SourceAcquisitionSupport.matchesIdentity(osm, nativeStamp),
          "Matched OSM source identity changed");
      ObjectNode value = legacy;
      if (pin.has("source_stamp")) {
        require(same(pin.path("source_stamp"), nativeStamp), "Matched OSM source stamp differs from the native checkpoint");
        value = legacy.deepCopy().set("fileIdentity", nativeStamp);
      }
      if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
        require(Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && target.equals(target.toRealPath()),
            "Linked or special matched OSM source receipt " + target);
        try (var receipt = new SourceAcquisitionSupport.SourceGuard(target)) {
          require(singleLink(target), "Hard-linked matched OSM source receipt " + target);
          JsonNode previous = read(target);
          require(previous != null && (same(previous, value) || same(previous, legacy)),
              "Matched OSM source receipt changed " + target);
        }
      } else {
        source.recheck();
        publish(target, value);
      }
    }
  }

  private static boolean singleLink(Path path) throws Exception {
    if (System.getProperty("os.name").startsWith("Windows")) {
      try (var handle = new WindowsFileIdentity(path)) { return handle.linkCount() == 1; }
    }
    return !Files.getFileStore(path).supportsFileAttributeView("unix") ||
        Integer.valueOf(1).equals(Files.getAttribute(path, "unix:nlink", LinkOption.NOFOLLOW_LINKS));
  }

  private static ObjectNode derive(Connection db, NativeInputStages stages, String select, Path target, String format) throws Exception {
    Path completed = Path.of(target + ".completed.json"); String sql = copySql(select, target, format);
    if (Files.exists(completed)) {
      JsonNode saved = read(completed); require(saved.path("sql").asText().equals(sql), "Completed matched SQL selection changed");
      require(SourceAcquisitionSupport.matchesIdentity(target, saved.path("pin").path("source_stamp")), "Completed matched output changed"); return (ObjectNode) saved.path("pin");
    }
    if (Files.exists(target)) Files.move(target, target.resolveSibling(target.getFileName() + ".failed-" + java.util.UUID.randomUUID()));
    String filename = target.getFileName().toString(); int extension = filename.lastIndexOf('.');
    Path partial = target.resolveSibling(filename.substring(0, extension) + ".part-" + java.util.UUID.randomUUID() + filename.substring(extension));
    var failure = new AtomicReference<Exception>();
    var watcher = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().factory());
    long count;
    try (var statement = db.createStatement()) {
      watcher.scheduleWithFixedDelay(() -> {
        try { stages.guard(); } catch (Exception error) { failure.compareAndSet(null, error); try { statement.cancel(); } catch (Exception ignored) {} }
      }, 0, 500, TimeUnit.MILLISECONDS);
      count = statement.executeLargeUpdate(copySql(select, partial, format)); require(count >= 0, "Matched writer row accounting missing"); stages.guard();
      if (failure.get() != null) throw failure.get();
    } finally { watcher.shutdownNow(); watcher.awaitTermination(10, TimeUnit.SECONDS); }
    require(Files.isRegularFile(partial), "Matched writer must produce a single regular file");
    Files.move(partial, target);
    ObjectNode pin = NativeInputStages.outputPin(target), state = object().put("sql", sql).put("rows", count); state.set("pin", pin); state.set("identity", pin.path("identity"));
    publish(completed, state); return pin;
  }

  private static String copySql(String select, Path target, String format) { return "COPY (" + select + ") TO " + literal(target) + " WITH (" + format + ")"; }
  private static String geometry(String product, Map<String, Map<String, String>> types) { return types.get(product).get("geometry").startsWith("GEOMETRY") ? "geometry" : "ST_GeomFromWKB(geometry)"; }
  private static String predicate(String product, JsonNode region, Map<String, Map<String, String>> types) {
    JsonNode bounds = region.path("bounds"); String w = bounds.get(0).asText(), s = bounds.get(1).asText(), e = bounds.get(2).asText(), n = bounds.get(3).asText();
    String bbox = types.get(product).containsKey("bbox") ? "bbox.xmin<=" + e + " AND bbox.xmax>=" + w + " AND bbox.ymin<=" + n + " AND bbox.ymax>=" + s : "true";
    String mask = region.has("geometry") ? "ST_GeomFromGeoJSON(" + literal(SourceAcquisitionSupport.canonical(region.path("geometry"))) + ")" : "ST_MakeEnvelope(" + w + "," + s + "," + e + "," + n + ")";
    return "(" + bbox + ") AND ST_Intersects(" + geometry(product, types) + "," + mask + ")";
  }
  private static List<String> closure(Path osmium, Path seed, Path source, Path output) throws Exception {
    return NativeInputStages.hasObjects(seed) ? List.of(osmium.toString(), "getid", "--add-referenced", "--id-osm-file", seed.toString(), source.toString(), "-o", output.toString(), "--fsync")
      : List.of(osmium.toString(), "cat", seed.toString(), "-o", output.toString(), "--fsync");
  }
  private static void ensure(Path path, JsonNode value) throws Exception { if (Files.exists(path)) require(same(read(path), value), "Matched checkpoint changed " + path); else publish(path, value); }
  private static void metadata(Path path, JsonNode value) throws Exception { if (!Files.exists(path) || !same(read(path), value)) checkpoint(path, value); }
  private static ObjectNode pin(Path path) throws Exception { return threeFieldPin(NativeInputStages.outputPin(path)); }
  private static ObjectNode threeFieldPin(JsonNode value) { return object().put("path", value.path("path").asText()).put("bytes", value.path("bytes").asLong()).put("sha256", value.path("sha256").asText()); }
  private static void checkPin(JsonNode expected) throws Exception { require(same(pin(Path.of(text(expected, "path"))), expected), "Matched metadata/tool pin changed"); }
  private static void verifyRaw(Path path, JsonNode expected) throws Exception {
    ObjectNode state = ((ObjectNode) expected).deepCopy(); Path receipt = Path.of(path + ".source.json");
    if (Files.exists(receipt)) { JsonNode accepted = read(receipt); if (accepted.path("sha256").equals(expected.path("sha256")) && accepted.has("fileIdentity")) state.set("fileIdentity", accepted.path("fileIdentity")); }
    SourceAcquisitionSupport.verifiedDigest(path, state);
  }
  private static String literal(Object value) { return "'" + value.toString().replace("'", "''") + "'"; }

  static void validate(JsonNode plan) throws Exception {
    require(plan.path("schema").asText().equals("bst.abt220.neutral-input-plan/v1") && Path.of(text(plan, "output")).isAbsolute(), "Versioned matched-input plan with absolute output required");
    Set<String> ids = new HashSet<>();
    require(plan.path("regions").isArray() && !plan.path("regions").isEmpty() && plan.path("regions").size() <= 8, "One through eight regions required");
    for (JsonNode region : plan.path("regions")) {
      String id = text(region, "id"); require(id.matches("[A-Za-z0-9_-]+") && ids.add(id), "Unique portable region IDs required");
      JsonNode bounds = region.path("bounds"); require(bounds.isArray() && bounds.size() == 4, "Regional bounds required");
      for (JsonNode value : bounds) require(value.isNumber() && Double.isFinite(value.asDouble()), "Finite region coordinate required");
      double w = bounds.get(0).asDouble(), s = bounds.get(1).asDouble(), e = bounds.get(2).asDouble(), n = bounds.get(3).asDouble();
      require(w >= -180 && w < e && e <= 180 && s >= -85.051129 && s < n && n <= 85.051129, "Nonwrapping regional bounds required"); selectedGeometry(region);
    }
    for (String name : List.of("maximum_bytes", "maximum_seconds", "duckdb_memory_bytes")) require(number(plan.path("limits"), name, -1) > 0, "Positive matched-input capacity required " + name);
    long threads = number(plan.path("limits"), "duckdb_threads", 2); require(threads >= 1 && threads <= 64, "DuckDB threads must be 1..64");
    require(number(plan.path("limits"), "reserve_free_gib", 0) >= 0, "Nonnegative matched reserve required");
    for (String product : List.of("buildings", "landcover")) require(plan.path(product).isArray() && !plan.path(product).isEmpty(), "Complete raw product inventory required");
    text(plan, "run_id"); text(plan, "overture_release");
  }

  private static void selectedGeometry(JsonNode region) throws Exception {
    if (!region.has("geometry")) return;
    JsonNode inline = region.path("geometry"); require(List.of("Polygon", "MultiPolygon").contains(inline.path("type").asText()), "Polygonal regional geometry required");
    Geometry geometry = readGeometry(inline); require(!geometry.isEmpty() && geometry.isValid(), "Nonempty valid region required");
    var envelope = geometry.getEnvelopeInternal(); JsonNode bounds = region.path("bounds");
    require(envelope.getMinX() == bounds.get(0).asDouble() && envelope.getMinY() == bounds.get(1).asDouble()
      && envelope.getMaxX() == bounds.get(2).asDouble() && envelope.getMaxY() == bounds.get(3).asDouble(), "Geometry envelope differs from bounds");
    JsonNode source = region.path("geometry_source"); checkPin(source); JsonNode document = read(Path.of(text(source, "path")));
    Geometry original = readGeometry(document.path("type").asText().equals("Feature") ? document.path("geometry") : document);
    require(original.norm().equalsExact(geometry.norm(), 0), "Inline geometry differs from pinned source");
  }

  private static Geometry readGeometry(JsonNode geometry) throws Exception {
    ObjectNode feature = object().put("type", "Feature"); feature.set("geometry", geometry); feature.putObject("properties");
    try (var features = GeoJson.from(JSON.writeValueAsString(feature)).iterator()) {
      require(features.hasNext(), "Regional GeoJSON geometry missing"); Geometry result = features.next().geometry();
      require(!features.hasNext() && result != null, "Exactly one regional geometry required"); return result;
    }
  }
}
