package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;

/** Verify a caller's immutable PBF and bind it to a local build receipt. */
public final class ImportOsmSource {
  private static final String SCHEMA = "bst.rbt.osm-import/v1";
  private static final long LOG_BUDGET = 64 * MIB;
  private static final Set<String> REBIND_FIELDS = Set.of("schema", "scope", "input", "receipt", "fromReceipt",
    "fromReceiptSha256");

  private ImportOsmSource() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage: import-osm --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(importSource(read(Path.of(args[1])))));
  }

  static ObjectNode importSource(JsonNode request) throws Exception {
    require(SCHEMA.equals(text(request, "schema")), "Versioned OSM import request required");
    String scope = text(request, "scope");
    require(Set.of("planet", "regional").contains(scope), "OSM scope must be planet or regional");
    boolean planet = scope.equals("planet");
    Path input = absolute(request, "input").toRealPath();
    Path output = request.has("receipt") ? absolute(request, "receipt") : Path.of(input + ".source.json");
    if (request.has("fromReceipt") || request.has("fromReceiptSha256")) {
      return rebind(request, input, output, scope);
    }
    Path work = absolute(request, "workDirectory");
    Path osmium = absolute(request, "osmium").toRealPath();
    require(Files.isRegularFile(input) && Files.size(input) > 0 && Files.isRegularFile(osmium),
      "Nonempty PBF and Osmium executable required");
    require(!output.equals(input) && !output.equals(osmium) && !input.startsWith(work)
      && !osmium.startsWith(work) && !output.startsWith(work) && !work.equals(work.getRoot()),
      "OSM input, receipt and work directory must be disjoint");
    Files.createDirectories(work);
    Files.createDirectories(output.getParent());
    require(work.equals(work.toRealPath()) && output.getParent().equals(output.getParent().toRealPath()),
      "OSM work directory and receipt location must be physical paths");
    child(output.getParent(), output.getFileName().toString());
    child(output.getParent(), output.getFileName() + ".lock");
    child(work, "import.lock");
    String expectedSha = checksum(request, "sha256", 64);
    String expectedMd5 = checksum(request, "providerMd5", 32);
    String referenceCheck = request.path("checkReferences").asText("none");
    require(Set.of("none", "nodes", "all").contains(referenceCheck), "checkReferences must be none, nodes or all");
    String sourceUrl = request.has("sourceUrl") ? text(request, "sourceUrl") : "";
    if (!sourceUrl.isEmpty()) {
      URI uri = URI.create(sourceUrl);
      require("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null,
        "OSM sourceUrl must be an HTTPS publisher URL");
    }
    require(!planet || (!sourceUrl.isEmpty() && (!expectedSha.isEmpty() || !expectedMd5.isEmpty())),
      "A planet import requires its publisher URL and a pinned SHA-256 or publisher MD5");
    long reserve = number(request, "reserveBytes", 1024 * MIB);
    require(reserve >= 0, "OSM import reserve must be nonnegative");

    try (var owner = new Locked(work.resolve("import.lock"));
         var receiptLock = new Locked(Path.of(output + ".lock"));
         var source = new SourceAcquisitionSupport.SourceGuard(input);
         var tool = new SourceAcquisitionSupport.SourceGuard(osmium)) {
      String toolDigest = sha(osmium);
      ObjectNode binding = object().put("scope", scope).put("path", input.toString())
        .put("expectedSha256", expectedSha).put("expectedProviderMd5", expectedMd5)
        .put("sourceUrl", sourceUrl).put("osmiumSha256", toolDigest).put("checkReferences", referenceCheck);
      if (Files.exists(output)) {
        JsonNode existing = read(output);
        require(SCHEMA.equals(existing.path("schema").asText())
          && existing.path("status").asText().equals(planet ? "verified-planet-source" : "complete")
          && existing.path("validation").path("full_parse").asBoolean()
          && same(binding, existing.path("import")) && SourceAcquisitionSupport.matchesIdentity(input, existing.path("source_stamp")),
          "OSM import receipt belongs to a different source or request. Choose a new receipt path.");
        return (ObjectNode) existing;
      }

      var hashes = hash(input, !expectedMd5.isEmpty());
      require(expectedSha.isEmpty() || expectedSha.equals(hashes.sha256()), "OSM SHA-256 differs from the provided pin");
      require(expectedMd5.isEmpty() || expectedMd5.equals(hashes.md5()), "OSM checksum differs from the publisher MD5");
      var stages = new NativeInputStages(work, LOG_BUDGET, reserve);
      var inspection = List.of(osmium.toString(), "fileinfo", "--input-format=pbf", "--extended", "--json", "--no-crc", input.toString());
      stages.run("inspect-osm", inspection, List.of());
      JsonNode terminal = read(work.resolve("logs/inspect-osm/native-run.json"));
      JsonNode info = JSON.readTree(readBytes(Path.of(text(terminal, "stdout")), 2 * MIB));
      validateInfo(info, Files.size(input), planet);
      if (!referenceCheck.equals("none")) stages.run("check-references", referenceCommand(osmium, input, referenceCheck), List.of());

      ObjectNode receipt = object().put("schema", SCHEMA).put("schema_version", 1)
        .put("status", planet ? "verified-planet-source" : "complete").put("path", input.toString())
        .put("size", Files.size(input)).put("bytes", Files.size(input)).put("sha256", hashes.sha256())
        .put("source_url", sourceUrl).put("verified_at_utc", Instant.now().toString())
        .put("license", "ODbL 1.0").put("attribution", "© OpenStreetMap contributors");
      if (!expectedMd5.isEmpty()) receipt.put("provider_md5", hashes.md5());
      JsonNode identity = JSON.valueToTree(SourceAcquisitionSupport.identity(input));
      receipt.set("source_stamp", identity);
      receipt.set("fileIdentity", identity);
      receipt.set("import", binding);
      ObjectNode validation = receipt.putObject("validation").put("full_parse", true)
        .put("references_checked", referenceCheck).put("tool_sha256", toolDigest);
      validation.set("command", JSON.valueToTree(inspection));
      validation.set("object_counts", info.path("data").path("count"));
      validation.set("data_bounds", info.path("data").path("bbox"));
      validation.set("header_bounds", info.path("header").path("boxes"));
      validation.put("replication_timestamp", info.path("header").path("option").path("osmosis_replication_timestamp").asText());
      source.recheck();
      tool.recheck();
      publish(output, receipt);
      return receipt;
    }
  }

  private static ObjectNode rebind(JsonNode request, Path input, Path output, String scope) throws Exception {
    for (var field : request.properties()) {
      require(REBIND_FIELDS.contains(field.getKey()), "Field is unavailable when rebinding a verified OSM receipt: " + field.getKey());
    }
    Path original = absolute(request, "fromReceipt").toRealPath();
    String proofSha = checksum(request, "fromReceiptSha256", 64);
    require(!proofSha.isEmpty(), "Rebinding requires the original receipt SHA-256 from a trusted source");
    require(output.getParent() != null && !output.equals(input) && !output.equals(original) && !input.equals(original)
      && Files.isRegularFile(input) && Files.size(input) > 0 && Files.isRegularFile(original),
      "Use separate paths for the copied PBF, original receipt and new local receipt");
    Files.createDirectories(output.getParent());
    require(output.getParent().equals(output.getParent().toRealPath()), "OSM receipt location must be a physical path");
    child(output.getParent(), output.getFileName().toString());
    Path lock = child(output.getParent(), output.getFileName() + ".lock");

    try (var locked = new Locked(lock);
         var source = new SourceAcquisitionSupport.SourceGuard(input);
         var evidence = new SourceAcquisitionSupport.SourceGuard(original)) {
      byte[] proof = readBytes(original, 16 * MIB);
      require(proofSha.equals(sha(proof)), "Original OSM receipt differs from the provided SHA-256");
      JsonNode saved = JSON.readTree(proof);
      require(saved != null && saved.isObject(), "Expected a completed OSM receipt");
      boolean planet = scope.equals("planet");
      boolean imported = SCHEMA.equals(saved.path("schema").asText())
        && scope.equals(saved.path("import").path("scope").asText());
      boolean extracted = !planet && ExtractOsmSource.SCHEMA.equals(saved.path("schema").asText());
      String references = saved.path("validation").path("references_checked").asText();
      require((imported || extracted) && (planet ? "verified-planet-source" : "complete").equals(saved.path("status").asText())
        && saved.path("validation").path("full_parse").asBoolean() && Set.of("none", "nodes", "all").contains(references),
        "Original receipt must record a completed import or regional extract with a full parse and matching scope");
      long size = Files.size(input);
      String digest = text(saved, "sha256");
      require(digest.matches("[a-f0-9]{64}") && number(saved, "bytes", -1) == size && number(saved, "size", -1) == size,
        "Copied OSM file length or recorded SHA-256 differs from the original receipt");
      ObjectNode rebound = ((ObjectNode) saved).deepCopy();
      rebound.put("path", input.toString());
      if (extracted) rebound.put("receipt", output.toString());
      JsonNode identity = JSON.valueToTree(SourceAcquisitionSupport.identity(input));
      rebound.set("fileIdentity", identity);
      rebound.set("source_stamp", identity);
      rebound.putObject("rebind").put("receiptSha256", proofSha).put("previousPath", text(saved, "path"));
      if (Files.exists(output)) {
        require(same(rebound, read(output)), "OSM receipt belongs to a different source or request. Choose a new receipt path.");
        return rebound;
      }
      require(digest.equals(sha(input)), "Copied OSM file differs from the original receipt SHA-256");
      source.recheck();
      evidence.recheck();
      publish(output, rebound);
      return rebound;
    }
  }

  static List<String> referenceCommand(Path osmium, Path input, String mode) {
    var argv = new java.util.ArrayList<>(List.of(osmium.toString(), "check-refs", "--input-format=pbf"));
    if (mode.equals("all")) argv.add("--check-relations");
    argv.add(input.toString());
    return argv;
  }

  static void validateInfo(JsonNode info, long bytes, boolean planet) throws Exception {
    var file = info.path("file");
    var data = info.path("data");
    require(file.path("format").asText().equals("PBF") && file.path("size").asLong(-1) == bytes,
      "Osmium did not inspect the expected PBF bytes");
    require(info.path("header").path("with_history").isBoolean() && !info.path("header").path("with_history").booleanValue()
      && data.path("objects_ordered").asBoolean(false) && data.path("multiple_versions").isBoolean()
      && !data.path("multiple_versions").booleanValue() && data.path("count").path("nodes").asLong(0) > 0,
      "Expected a nonempty, ordered current OSM snapshot");
    if (planet) {
      var bounds = data.path("bbox");
      require(bounds.isArray() && bounds.size() == 4 && bounds.get(0).asDouble(0) < -179
        && bounds.get(1).asDouble(0) < -80 && bounds.get(2).asDouble(0) > 179 && bounds.get(3).asDouble(0) > 80,
        "OSM data does not span the globe. Use the complete publisher planet or select regional scope.");
    }
  }

  private static Path absolute(JsonNode request, String name) throws Exception {
    Path path = Path.of(text(request, name));
    require(path.isAbsolute(), "Absolute path required for " + name);
    return path.normalize();
  }

  private static String checksum(JsonNode request, String name, int digits) throws Exception {
    if (!request.has(name)) return "";
    String value = text(request, name).toLowerCase(java.util.Locale.ROOT);
    require(value.matches("[0-9a-f]{" + digits + "}"), "Invalid checksum " + name);
    return value;
  }

}
