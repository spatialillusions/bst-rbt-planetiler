package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Producer-owned spatial-index creation and complete prepared-reader inventory. */
public final class PrepareSourceReaders {
  private PrepareSourceReaders() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage PrepareSourceReaders --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(prepare(read(Path.of(args[1])))));
  }

  public static ObjectNode prepare(JsonNode request) throws Exception {
    String action = text(request, "action");
    return action.equals("baseline") ? baseline(request) : spatialIndex(request);
  }

  public static ObjectNode pin(Path path) throws Exception {
    try (var guard = new SourceAcquisitionSupport.SourceGuard(path)) {
      ObjectNode result = object().put("path", path.toRealPath().toString()).put("bytes", Files.size(path)).put("sha256", sha(path));
      guard.recheck(); return result;
    }
  }

  private static ObjectNode payload(Path path, JsonNode expected) throws Exception {
    try (var guard = new SourceAcquisitionSupport.SourceGuard(path)) {
      long bytes = Files.size(path);
      if (expected.has("bytes")) require(expected.path("bytes").asLong() == bytes, "Prepared source length differs");
      String digest;
      if (expected.has("sha256")) {
        ObjectNode state = ((ObjectNode) expected).deepCopy(); state.put("bytes", bytes);
        digest = SourceAcquisitionSupport.verifiedDigest(path, state);
      } else digest = sha(path);
      guard.recheck();
      return object().put("path", path.toRealPath().toString()).put("bytes", bytes).put("sha256", digest);
    }
  }

  public static ObjectNode spatialIndex(JsonNode request) throws Exception {
    String action = text(request, "action");
    require(Set.of("ocean-index", "ice-sheet-index").contains(action), "Supported spatial-index action required");
    String id = action.equals("ocean-index") ? "osm_ocean" : "osm_icesheet";
    Path context = Path.of(text(request, "context")).toRealPath(), output = Path.of(text(request, "output")).toAbsolutePath().normalize();
    Path manifest = context.resolve("test-data/prepared/auxiliary/" + id + "/prepared.json");
    JsonNode state = read(manifest);
    require(state.path("status").asText().equals("complete") && state.path("validations").size() == 1, "Validated shapefile source required");
    Path source = PrepareRawSources.resolve(context, state.path("validations").get(0).path("path").asText()).toRealPath();
    require(source.startsWith(context) && source.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".shp"), "Owned physical context shapefile required");
    child(context, context.relativize(source).toString().replace('\\', '/'));
    Path qix = suffix(source, ".qix");
    String mode = request.path("validationMode").asText("routine"); require(Set.of("routine", "deep").contains(mode), "Use routine or deep validation");
    ArrayNode members = JSON.createArrayNode(), identities = JSON.createArrayNode();
    List<Path> paths = new ArrayList<>();
    for (String extension : List.of(".shp", ".shx", ".dbf", ".prj", ".cpg")) {
      Path member = suffix(source, extension); paths.add(member);
      JsonNode expected = object();
      for (JsonNode item : state.path("members")) if (PrepareRawSources.resolve(context, item.path("path").asText()).equals(member)) expected = item;
      members.add(payload(member, expected)); identities.add(JSON.valueToTree(SourceAcquisitionSupport.identity(member)));
    }
    ObjectNode binding = object().put("sourceManifestSha256", sha(manifest)).put("implementationSha256", SourceAcquisitionSupport.codeIdentity(PrepareSourceReaders.class, GdalVectorIo.class));
    binding.set("members", members);
    Path pending = Path.of(qix + ".pending.json");
    try (var lock = new Locked(Path.of(qix + ".prepare.lock")); var gdal = new GdalVectorIo(Path.of(text(request, "gdalConfiguration")))) {
      if (Files.exists(output)) {
        ObjectNode old = (ObjectNode) read(output);
        require(same(old.path("signature"), binding) && same(old.path("source_members"), members)
          && old.path("index").path("sha256").asText().equals(sha(qix)), "Existing spatial-index receipt differs");
        require(gdal.spatialIndex(source, false) == old.path("features").asLong(), "Indexed count changed"); return old;
      }
      if (Files.exists(pending)) require(same(read(pending), binding), "Pending spatial index belongs to different input/code");
      else { require(!Files.exists(qix), "Unbound existing spatial index"); publish(pending, binding); }
      long count = gdal.spatialIndex(source, !Files.exists(qix));
      require(Files.isRegularFile(qix) && Files.size(qix) >= 16 && Files.size(qix) <= 256 * MIB, "Spatial index missing/oversized");
      for (int i = 0; i < paths.size(); i++) {
        require(same(identities.get(i), JSON.valueToTree(SourceAcquisitionSupport.identity(paths.get(i)))), "Shapefile member changed during index creation");
        if (mode.equals("deep")) require(same(members.get(i), pin(paths.get(i))), "Shapefile bytes changed during index creation");
      }
      require(gdal.spatialIndex(source, false) == count, "Spatial index changed feature count");
      ObjectNode result = object().put("schema", id.equals("osm_ocean") ? "bst.fresh-ocean-spatial-index/v1" : "bst.fresh-ice-sheet-spatial-index/v1")
        .put("status", "fresh-index-created-original-shapefile-members-unchanged").put("context", context.toString()).put("validation_mode", mode)
        .put("features", count).put("numerical_work_executed", true).put("completedUtc", Instant.now().toString()).put("implementation", "java");
      result.set("source_manifest", pin(manifest)); result.set("source_members", members); result.set("index", pin(qix));
      result.set("signature", binding);
      publish(output, result); Files.delete(pending); return result;
    }
  }

  public static ObjectNode baseline(JsonNode request) throws Exception {
    Path context = Path.of(text(request, "context")).toRealPath(), output = Path.of(text(request, "output"));
    Map<String, String> manifests = manifests();
    boolean abt = request.path("abtRelease").asText().equals("2.2.0");
    if (abt) manifests.put("abt220_auxiliary", "test-data/prepared/adapters/abt220/prepared.json");
    ObjectNode result = object().put("schema", abt ? "bst.rbt.prepared-auxiliary-baseline/v2" : "bst.rbt.prepared-auxiliary-baseline/v1")
      .put("context", context.toString()).put("createdUtc", Instant.now().toString()).put("implementation", "java")
      .put("scope", "Prepared reader and provenance inventory; generation and native lifecycle have enclosing stage evidence");
    result.put("implementationSha256", SourceAcquisitionSupport.codeIdentity(PrepareSourceReaders.class, SourceAcquisitionSupport.class));
    var groups = result.putArray("groups");
    for (var item : manifests.entrySet()) {
      String id = item.getKey(); Path manifest = context.resolve(item.getValue()); JsonNode state = read(manifest);
      require(state.path("status").asText().equals("complete"), "Incomplete prepared source " + id);
      List<JsonNode> expected = new ArrayList<>();
      if (id.equals("admin") || id.equals("abt220_auxiliary")) {
        state.path("outputs").forEach(expected::add);
        Set<String> required = id.equals("admin") ? Set.of("adm0_line", "adm0_label", "adm1_line", "adm1_label", "adm2_line", "adm2_label")
          : Set.of("builtup_polygon", "landcover_small_polygon", "bathymetry_polygon");
        require(expected.size() == required.size() && new java.util.HashSet<>(expected.stream().map(row -> row.path("layer").asText()).toList()).equals(required), "Complete layer output inventory required");
      } else if (!state.path("members").isEmpty()) state.path("members").forEach(expected::add);
      else if (state.has("path")) expected.add(state);
      else if (state.has("rawPath")) expected.add(object().put("path", state.path("rawPath").asText()).put("sha256", state.path("rawSha256").asText()));
      else throw new java.io.IOException("Missing prepared member inventory " + id);
      var files = new LinkedHashMap<String, ObjectNode>(); boolean iceIndexed = false;
      for (JsonNode row : expected) {
        Path path = PrepareRawSources.resolve(context, text(row, "path")); ObjectNode pin = payload(path, row); files.put(pin.path("path").asText(), pin);
        if (!path.toString().toLowerCase(java.util.Locale.ROOT).endsWith(".shp")) continue;
        for (String extension : List.of(".qix", ".sbn", ".sbx", ".qpj")) {
          Path sidecar = suffix(path, extension); if (Files.exists(sidecar)) { ObjectNode proof = pin(sidecar); files.put(proof.path("path").asText(), proof); }
        }
        if (id.equals("osm_ocean")) require(Files.isRegularFile(suffix(path, ".qix")), "Ocean index must precede baseline");
        if (id.equals("osm_icesheet")) iceIndexed |= Files.isRegularFile(suffix(path, ".qix"));
      }
      if (id.equals("osm_icesheet") && request.path("requireIceSheetIndex").asBoolean(false)) require(iceIndexed, "Ice-sheet index must precede baseline");
      ObjectNode group = groups.addObject().put("id", id); group.set("manifest", pin(manifest)); group.set("files", JSON.valueToTree(files.values()));
    }
    if (Files.exists(output)) {
      ObjectNode old = (ObjectNode) read(output);
      require(same(old.path("groups"), groups) && old.path("schema").equals(result.path("schema"))
        && old.path("implementationSha256").equals(result.path("implementationSha256")), "Existing reader baseline differs");
      return old;
    }
    publish(output, result); return result;
  }

  private static Path suffix(Path path, String extension) { return path.resolveSibling(path.getFileName().toString().replaceFirst("\\.[^.]+$", extension)); }
  static Map<String, String> manifests() {
    Map<String, String> result = new LinkedHashMap<>();
    result.put("natural_earth_10m", "test-data/prepared/adapters/natural_earth_10m/selected.source.json");
    result.put("disdi", "test-data/prepared/adapters/disdi-raw-linear-v1/selected.source.json");
    result.put("ne_physical_centerlines", "test-data/prepared/adapters/ne_physical_centerlines/selected.source.json");
    result.put("admin", "test-data/prepared/adapters/admin/admin.source.json");
    result.put("hydrographic_labels", "test-data/prepared/adapters/hydrographic-label/labels.source.json");
    result.put("nga_geonames_populated_places", "test-data/auxiliary/nga-rest/global/populated_places/records.source.json");
    result.put("nga_places_index", "test-data/prepared/indexes/nga-places-global.sqlite.source.json");
    for (String name : List.of("osm_ocean", "osm_icesheet", "ourairports_airports", "ourairports_runways")) result.put(name, "test-data/prepared/auxiliary/" + name + "/prepared.json");
    result.put("nga_geonames_hydrographic_context", "test-data/auxiliary/nga-rest/global/hydrographic/records.source.json");
    result.put("nga_geonames_administrative_regions_context", "test-data/auxiliary/nga-rest/global/administrative_regions/records.source.json");
    return result;
  }
}
