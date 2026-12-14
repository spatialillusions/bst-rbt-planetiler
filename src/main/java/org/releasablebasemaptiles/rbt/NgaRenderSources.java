package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.onthegomap.planetiler.config.Arguments;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.locationtech.jts.geom.Envelope;
import org.releasablebasemaptiles.rbt.layers.PlaceLayers;

/** Resolves NGA-dependent render inputs before the archive writer opens. */
final class NgaRenderSources {
  private static final String PLACES = "populated_places";
  private static final Path EXTRACTS = Path.of("test-data/extracts");
  private static final Set<String> ADMIN_LAYERS = Set.of("adm0_line", "adm0_label", "adm1_line",
    "adm1_label", "adm2_line", "adm2_label");

  record Places(RbtSources.NgaSource source, String sourceSha256, Path index, JsonNode indexReceipt,
                JsonNode cachedOutage) {
    PlaceLayers load(Path naturalEarth) throws Exception {
      if (source == null) return PlaceLayers.loadNaturalEarthOnly(naturalEarth);
      return index == null ? PlaceLayers.load(source.data(), naturalEarth) :
        PlaceLayers.loadIndexed(index, sourceSha256, naturalEarth);
    }
  }

  record PreparedLayer(String layer, String source, Path data, Path manifest, JsonNode layerReceipt,
                       String lsibAuditSha256) {}
  record Selection(Places places, List<PreparedLayer> layers, Map<String, String> affectedLayers) {}

  private record Coverage(String region, Envelope bounds) {}

  private NgaRenderSources() {}

  static Selection resolve(Arguments args, Set<String> enabled) throws Exception {
    return resolve(args, enabled, Path.of("."));
  }

  static Selection resolve(Arguments args, Set<String> enabled, Path context) throws Exception {
    String policy = args.getString("nga_outage_policy", "Missing NGA render sources: strict or allow-partial", "strict");
    require(Set.of("strict", "allow-partial").contains(policy), "Unknown NGA outage policy " + policy);
    boolean allowPartial = policy.equals("allow-partial");
    Map<String, String> affected = new TreeMap<>();
    List<PreparedLayer> layers = new ArrayList<>();
    boolean needsPlaces = enabled.contains("place_labels");
    boolean needsHydrographic = enabled.contains("hydrographic_label");
    Coverage coverage = needsPlaces || needsHydrographic ? coverage(args, context) : null;
    Places places = null;
    if (needsPlaces) {
      places = places(args, coverage, allowPartial, context);
      if (places.source() == null) affected.put("place_labels", "OSM names and capital tags with Natural Earth ranking because NGA enrichment is unavailable");
    }
    if (needsHydrographic) {
      PreparedLayer hydrographic = hydrographic(args, coverage, allowPartial, context);
      if (hydrographic == null) affected.put("hydrographic_label", "Omitted because the prepared hydrographic source is unavailable");
      else layers.add(hydrographic);
    }
    List<String> admin = enabled.stream().filter(ADMIN_LAYERS::contains).sorted().toList();
    if (!admin.isEmpty()) {
      var selected = admin(args, admin, allowPartial, context);
      if (selected.isEmpty()) for (String layer : admin) affected.put(layer, "Omitted because the prepared administrative source is unavailable");
      else layers.addAll(selected);
    }
    require(places != null || affected.isEmpty() || !affected.keySet().containsAll(enabled),
      "All selected layers require missing NGA preparation outputs");
    return new Selection(places, List.copyOf(layers), java.util.Collections.unmodifiableMap(affected));
  }

  private static Coverage coverage(Arguments args, Path context) throws Exception {
    String region = args.getString("region", "Prepared regional source name", "");
    require(region.isEmpty() || region.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"), "Invalid NGA region");
    Path extracts = context.resolve(EXTRACTS);
    Path osm = Path.of(args.getString("osm_path", "Local OSM PBF input", extracts.resolve("stockholm.osm.pbf").toString()));
    Envelope bounds = args.bounds("bounds", "Output bounds covered by NGA source");
    Path configuration = context.resolve("config/osm-extracts.json");
    if (extracts.toAbsolutePath().normalize().equals(osm.toAbsolutePath().normalize().getParent())
        && Files.isRegularFile(configuration)) {
      for (JsonNode extract : read(configuration).path("extracts")) {
        String id = extract.path("id").asText();
        if (osm.getFileName().toString().equals(id + ".osm.pbf")) {
          if (region.isEmpty()) region = id;
          if (region.equals(id) && bounds == null) bounds = envelope(extract.path("processingBounds"));
        }
      }
    }
    return new Coverage(region, bounds);
  }

  private static Places places(Arguments args, Coverage coverage, boolean allowPartial, Path context) throws Exception {
    String data = args.getString("nga_places_path", "Frozen NGA populated-place records", "");
    String receipt = args.getString("nga_places_manifest", "Frozen NGA populated-place provenance", "");
    String indexPath = args.getString("nga_places_index", "Optional prepared disk-backed NGA place index", "");
    require(data.isEmpty() == receipt.isEmpty(), "Specify both nga_places_path and nga_places_manifest");
    Path configuration = Path.of(args.getString("nga_configuration", "Frozen NGA REST configuration", context.resolve("config/nga-rest-sources.json").toString()));
    RbtSources.NgaSource source = data.isEmpty() ? defaultSource(PLACES, coverage.region(), context) :
      new RbtSources.NgaSource(Path.of(data), Path.of(receipt));
    if (source == null) {
      require(indexPath.isEmpty(), "NGA place index requires matching frozen source records");
      require(allowPartial, "Acquire complete NGA REST populated_places inputs first");
      return new Places(null, null, null, null, null);
    }
    JsonNode state = verifySource(source, PLACES, configuration, coverage);
    String sourceSha = text(state, "sha256");
    Path index = indexPath.isEmpty() ? null : Path.of(indexPath);
    JsonNode indexReceipt = null;
    if (index != null) {
      indexReceipt = read(Path.of(index + ".source.json"));
      require("complete".equals(indexReceipt.path("status").asText()) &&
        sourceSha.equals(indexReceipt.path("sourceSha256").asText()) &&
        Files.size(index) == indexReceipt.path("bytes").asLong(-1) &&
        sha(index).equals(indexReceipt.path("sha256").asText()), "NGA place index/source provenance does not match");
    }
    return new Places(source, sourceSha, index, indexReceipt, cachedOutage(source.manifest(), state));
  }

  static RbtSources.NgaSource legacySource(String family, String region) throws Exception {
    require(family.matches("[a-z_]+"), "Invalid NGA family");
    Path context = Path.of(".");
    Coverage coverage = coverage(Arguments.of("region", region, "osm_path", EXTRACTS.resolve(region + ".osm.pbf")), context);
    var source = defaultSource(family, coverage.region(), context);
    require(source != null, "Acquire complete NGA REST " + family + " inputs first");
    verifySource(source, family, Path.of("config/nga-rest-sources.json"), coverage);
    return source;
  }

  private static RbtSources.NgaSource defaultSource(String family, String region, Path context) throws Exception {
    List<String> scopes = region.isEmpty() || region.equals("global") ? List.of("global") : List.of(region, "global");
    for (String scope : scopes) {
      Path manifest = context.resolve(Path.of("test-data/auxiliary/nga-rest", scope, family, "records.source.json"));
      // Partial downloads keep their own receipts and pages. An orphaned final records.tsv is an error.
      Path siblingData = manifest.resolveSibling("records.tsv");
      if (!exists(manifest) && !exists(siblingData)) continue;
      JsonNode state = read(manifest);
      Path recorded = Path.of(text(state, "path"));
      Path data = exists(siblingData) ? siblingData : recorded;
      require(scope.equals(state.path("scope").asText()), "NGA default snapshot has unexpected scope");
      return new RbtSources.NgaSource(data, manifest);
    }
    return null;
  }

  private static JsonNode verifySource(RbtSources.NgaSource source, String family, Path configuration,
                                       Coverage coverage) throws Exception {
    JsonNode state = read(source.manifest());
    require(state.path("id").asText().equals("nga_geonames_" + family), "Wrong NGA source family");
    require(state.path("configSha256").asText().equals(sha(configuration)), "NGA source configuration differs");
    JsonNode config = read(configuration);
    String base = text(config, "service");
    boolean compatibleService = false;
    for (JsonNode entry : config.path("families")) {
      if (entry.path("id").asText().equals(family)) {
        compatibleService = state.path("service").asText().equals(base + "/" + entry.path("layer").asInt());
        break;
      }
    }
    require(compatibleService && state.path("rows").asLong(-1) > 0, "Invalid NGA service or row count");
    verifyPayload(source.data(), state, "NGA " + family);
    checkCoverage(state, coverage, family.equals(PLACES) ? 0.5 : 0);
    return state;
  }

  private static JsonNode cachedOutage(Path manifest, JsonNode state) throws Exception {
    Path cohort = manifest.toAbsolutePath().resolveSibling("acquisition-cohort.json");
    if (!exists(cohort)) return null;
    JsonNode selected = read(cohort);
    if (!selected.has("ngaFallback")) return null;
    JsonNode fallback = selected.path("ngaFallback");
    JsonNode identity = selected.path("identity");
    String receiptDigest = text(selected, selected.has("materializedReceiptSha256")
      ? "materializedReceiptSha256" : "sourceReceiptSha256");
    require(fallback.path("mode").asText().equals("verified-cache")
      && same(fallback.path("identity"), identity)
      && ("nga_geonames_" + text(identity, "family")).equals(state.path("id").asText())
      && identity.path("configurationSha256").equals(state.path("configSha256"))
      && identity.path("scope").equals(state.path("scope"))
      && same(identity.path("requestBounds"), state.path("requestBounds"))
      && receiptDigest.equals(sha(manifest))
      && fallback.path("selectedReceiptSha256").equals(selected.path("sourceReceiptSha256")), "NGA cached outage provenance differs");
    return fallback;
  }

  private static PreparedLayer hydrographic(Arguments args, Coverage coverage, boolean allowPartial, Path context) throws Exception {
    String override = args.getString("hydrographic_path", "Prepared hydrographic labels GeoParquet", "");
    Path global = context.resolve("test-data/prepared/adapters/hydrographic-label/labels.parquet");
    Path data = !override.isEmpty() ? Path.of(override) : coverage.region().isEmpty() || coverage.region().equals("global")
      ? global : context.resolve(Path.of("test-data/prepared/regions", coverage.region(), "hydrographic-label/labels.parquet"));
    Path manifest = data.resolveSibling("labels.source.json");
    if (override.isEmpty() && !data.equals(global) && !exists(data) && !exists(manifest)) {
      data = global;
      manifest = data.resolveSibling("labels.source.json");
    }
    if (override.isEmpty() && allowPartial && !exists(data) && !exists(manifest)) return null;
    JsonNode state = read(manifest);
    verifyPayload(data, state, "Hydrographic adapter");
    JsonNode nga = preparedDependency(state, "nga_geonames_hydrographic");
    checkCoverage(nga, coverage, 0);
    return new PreparedLayer("hydrographic_label", "hydrographic", data, manifest, null, null);
  }

  private static List<PreparedLayer> admin(Arguments args, List<String> requested, boolean allowPartial, Path context) throws Exception {
    String override = args.getString("admin_path", "Prepared administrative GeoParquet directory", "");
    Path directory = override.isEmpty() ? context.resolve("test-data/prepared/adapters/admin") : Path.of(override);
    Path manifest = directory.resolve("admin.source.json");
    if (override.isEmpty() && allowPartial && !exists(manifest)
        && ADMIN_LAYERS.stream().noneMatch(id -> exists(directory.resolve(id + ".parquet")))) return List.of();
    JsonNode state = read(manifest);
    require("complete".equals(state.path("status").asText()), "Administrative adapter is not finalized");
    // The legacy adapter's NGA dependency only supports the global administrative feed.
    JsonNode nga = preparedDependency(state, "nga_geonames_administrative_regions");
    require(nga.path("scope").asText("global").equals("global") && !nga.hasNonNull("requestBounds"), "Administrative NGA source is not global");
    Map<String, PreparedLayer> selected = new java.util.LinkedHashMap<>();
    for (JsonNode layer : state.path("outputs")) {
      String id = layer.path("layer").asText();
      if (!requested.contains(id)) continue;
      Path data = directory.resolve(id + ".parquet");
      verifyBoundContent(data, layer, "Administrative adapter " + id);
      require(selected.put(id, new PreparedLayer(id, "admin_" + id, data, manifest, layer,
        state.path("lsibAuditSha256").asText())) == null, "Duplicate administrative layer " + id);
    }
    require(selected.size() == requested.size(), "Administrative layer absent from manifest");
    return List.copyOf(selected.values());
  }

  private static JsonNode preparedDependency(JsonNode state, String id) throws Exception {
    JsonNode source = null;
    for (JsonNode entry : state.path("signature").path("sources")) {
      if (!entry.path("id").asText().equals(id)) continue;
      require(source == null, "Duplicate prepared NGA source binding " + id);
      source = entry;
    }
    require(source != null && source.path("sha256").asText().matches("[a-f0-9]{64}") &&
      source.path("manifestSha256").asText().matches("[a-f0-9]{64}"), "Prepared input lacks NGA source provenance: " + id);
    return source;
  }

  private static void verifyPayload(Path data, JsonNode state, String label) throws Exception {
    require(state.path("status").asText().equals("complete"), label + " is not finalized");
    verifyBoundContent(data, state, label);
  }

  private static void verifyBoundContent(Path data, JsonNode state, String label) throws Exception {
    text(state, "path");
    require(Files.isRegularFile(data) && Files.size(data) == state.path("bytes").asLong(-1) &&
      SourceAcquisitionSupport.verifiedDigest(data, state).equals(state.path("sha256").asText()), label + " content differs from its receipt");
  }

  private static void checkCoverage(JsonNode state, Coverage coverage, double halo) throws Exception {
    String scope = text(state, "scope");
    JsonNode bounds = state.path("requestBounds");
    if (scope.equals("global")) {
      require(bounds.isNull(), "Global NGA source must have null requestBounds");
      return;
    }
    require(coverage.region().isEmpty() || scope.equals(coverage.region()), "Regional NGA source does not match the selected region");
    require(coverage.bounds() != null, "Regional NGA source requires explicit build bounds");
    Envelope requested = new Envelope(coverage.bounds());
    requested.expandBy(halo);
    require(envelope(bounds).covers(requested), "Regional NGA source does not cover the build bounds and required lookup halo");
  }

  private static Envelope envelope(JsonNode bounds) throws Exception {
    require(bounds.isArray() && bounds.size() == 4, "Regional NGA source lacks four requestBounds coordinates");
    for (JsonNode value : bounds) require(value.isNumber() && Double.isFinite(value.asDouble()), "Invalid NGA bound");
    double west = bounds.get(0).asDouble(), south = bounds.get(1).asDouble();
    double east = bounds.get(2).asDouble(), north = bounds.get(3).asDouble();
    require(west >= -180 && east <= 180 && west < east && south >= -90 && north <= 90 && south < north, "Invalid NGA bounds coverage");
    return new Envelope(west, east, south, north);
  }

  private static boolean exists(Path path) {
    return Files.exists(path, LinkOption.NOFOLLOW_LINKS);
  }
}
