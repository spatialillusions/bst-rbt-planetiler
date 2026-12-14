package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.locationtech.jts.geom.Envelope;
import org.releasablebasemaptiles.rbt.acquisition.ParquetVerification;

/** Bind user-selected, regional GeoParquet results without claiming a global provider inventory. */
public final class ImportOvertureBuildings {
  static final String SCHEMA = "bst.rbt.overture-regional-buildings/v1";
  static final String MODE = "raw-regional-import";

  private ImportOvertureBuildings() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage: import-overture-buildings --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(importSources(read(Path.of(args[1])))));
  }

  static ObjectNode importSources(JsonNode request) throws Exception {
    require(SCHEMA.equals(text(request, "schema")), "Versioned regional Overture building request required");
    var coverage = request.path("processingBounds");
    bounds(coverage);
    String release = text(request, "release");
    require(release.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}\\.[0-9]+"), "An explicit Overture release date and revision is required");
    String lineage = text(request, "sourceDescription");
    require(lineage.length() <= 4096, "Regional Overture source description is too long");
    var selected = request.path("files");
    require(selected.isArray() && !selected.isEmpty() && selected.size() <= 1024, "Supply 1 to 1024 regional building files");
    Path output = Path.of(text(request, "output")).normalize();
    require(output.isAbsolute(), "Absolute Overture import receipt path required");
    Files.createDirectories(output.getParent());
    require(output.getParent().equals(output.getParent().toRealPath()), "Use a physical Overture import receipt directory");
    child(output.getParent(), output.getFileName().toString());
    child(output.getParent(), output.getFileName() + ".lock");

    ObjectNode result = object().put("schema", SCHEMA).put("status", "complete").put("product", "buildings/building")
      .put("release", release).put("sourceDescription", lineage).put("coverageEvidence", "caller-declared");
    result.set("processingBounds", coverage);
    var files = result.putArray("files");
    var paths = new HashSet<Path>();
    try (var lock = new Locked(Path.of(output + ".lock"))) {
      if (Files.exists(output)) {
        JsonNode existing = read(output);
        require(SCHEMA.equals(existing.path("schema").asText()) && release.equals(existing.path("release").asText())
          && lineage.equals(existing.path("sourceDescription").asText()) && same(coverage, existing.path("processingBounds"))
          && selected.size() == existing.path("files").size(), "Regional Overture input binding changed");
        for (int i = 0; i < selected.size(); i++) {
          var saved = existing.path("files").get(i);
          require(Path.of(text(selected.get(i), "path")).toRealPath().equals(Path.of(text(saved, "path")))
            && text(selected.get(i), "sha256").equals(saved.path("sha256").asText()), "Regional Overture file binding changed");
          checkIdentity(saved);
        }
        return (ObjectNode) existing;
      }
      for (JsonNode member : selected) {
        Path requestPath = Path.of(text(member, "path"));
        require(requestPath.isAbsolute(), "Absolute Overture GeoParquet input path required");
        Path path = requestPath.toRealPath();
        require(Files.isRegularFile(path) && !path.equals(output) && paths.add(path), "Duplicate or invalid Overture GeoParquet path");
        String digest = text(member, "sha256");
        require(digest.matches("[0-9a-f]{64}"), "Regional Overture file requires a SHA-256 pin");
        try (var guard = new SourceAcquisitionSupport.SourceGuard(path)) {
          require(digest.equals(sha(path)), "Regional Overture file SHA-256 differs: " + path);
          JsonNode schema = ParquetVerification.verify(path, "buildings/building");
          var row = files.addObject().put("path", path.toString()).put("bytes", Files.size(path)).put("sha256", digest);
          row.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
          row.set("schemaVerification", schema);
          guard.recheck();
        }
      }
      result.put("verifiedUtc", Instant.now().toString());
      publish(output, result);
      return result;
    }
  }

  static RawBuildingInputs.Selection load(Path manifest, JsonNode receipt, Envelope requested) throws Exception {
    require("complete".equals(receipt.path("status").asText()) && "buildings/building".equals(receipt.path("product").asText())
      && "caller-declared".equals(receipt.path("coverageEvidence").asText()), "Complete regional building import required");
    require(bounds(receipt.path("processingBounds")).covers(requested), "Imported Overture files do not cover the requested regional bounds");
    var selected = receipt.path("files");
    require(selected.isArray() && !selected.isEmpty() && selected.size() <= 1024, "Empty or invalid regional building file inventory");
    var paths = new ArrayList<Path>();
    for (JsonNode member : selected) {
      var file = checkIdentity(member);
      require(!paths.contains(file), "Duplicate regional building file");
      paths.add(file);
    }
    var provenance = new LinkedHashMap<String,Object>();
    provenance.put("id", "overture_buildings");
    provenance.put("mode", MODE);
    provenance.put("provenanceFile", manifest.toRealPath().toString());
    provenance.put("provenanceSha256", sha(manifest));
    provenance.put("overtureRelease", text(receipt, "release"));
    provenance.put("coverageEvidence", "caller-declared");
    provenance.put("processingBounds", receipt.path("processingBounds"));
    provenance.put("files", selected);
    return new RawBuildingInputs.Selection(List.copyOf(paths), provenance);
  }

  static void verifyUnchanged(Map<String,Object> input) throws Exception {
    Path manifest = Path.of(input.get("provenanceFile").toString());
    require(sha(manifest).equals(input.get("provenanceSha256")), "Regional building import receipt changed");
    for (JsonNode member : (JsonNode) input.get("files")) checkIdentity(member);
  }

  private static Path checkIdentity(JsonNode member) throws Exception {
    Path path = Path.of(text(member, "path")).toRealPath();
    require(Files.size(path) == number(member, "bytes", -1) && SourceAcquisitionSupport.matchesIdentity(path, member.path("fileIdentity")),
      "Regional building file changed or moved. Import the file again: " + path);
    return path;
  }

  private static Envelope bounds(JsonNode bounds) throws Exception {
    require(bounds.isArray() && bounds.size() == 4, "Four regional building coordinates required");
    for (JsonNode value : bounds) require(value.isNumber() && Double.isFinite(value.asDouble()), "Finite regional building bounds required");
    double west = bounds.get(0).asDouble(), south = bounds.get(1).asDouble();
    double east = bounds.get(2).asDouble(), north = bounds.get(3).asDouble();
    require(west >= -180 && west < east && east <= 180 && south >= -90 && south < north && north <= 90
      && east - west < 360, "Regional building bounds must be nonwrapping and smaller than the world");
    return new Envelope(west, east, south, north);
  }
}
