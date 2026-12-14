package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Prepare a bounded OSM input and complete its references from one parent snapshot. */
public final class ExtractOsmSource {
  static final String SCHEMA = "bst.rbt.osm-extract/v1";

  private ExtractOsmSource() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage: extract-osm --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(extract(read(Path.of(args[1])))));
  }

  static ObjectNode extract(JsonNode request) throws Exception {
    require(SCHEMA.equals(text(request, "schema")), "Versioned OSM extract request required");
    Path parent = Path.of(text(request, "input")).toRealPath();
    Path receiptPath = Path.of(text(request, "parentReceipt")).toRealPath();
    Path osmium = Path.of(text(request, "osmium")).toRealPath();
    Path work = Path.of(text(request, "workDirectory")).normalize();
    require(work.isAbsolute() && !work.equals(work.getRoot()) && !parent.startsWith(work)
      && !receiptPath.startsWith(work) && !osmium.startsWith(work), "Disjoint, owned OSM extract workspace required");
    require(request.has("bounds") != request.has("polygon"), "Supply either extract bounds or a polygon file");
    Path polygon = request.has("polygon") ? Path.of(text(request, "polygon")).toRealPath() : null;
    String box = polygon == null ? bounds(request.path("bounds")) : null;
    require(polygon == null || Files.isRegularFile(polygon) && Files.size(polygon) <= 16 * MIB && !polygon.startsWith(work),
      "Supply a separate GeoJSON or Osmosis .poly boundary no larger than 16 MiB");
    String referenceCheck = request.path("checkReferences").asText("all");
    require(Set.of("nodes", "all").contains(referenceCheck), "checkReferences must be nodes or all");
    long budget = number(request, "maximumWorkBytes", 4L * 1024 * MIB);
    long reserve = number(request, "reserveBytes", 2L * 1024 * MIB);
    require(budget > 0 && reserve >= 0, "Finite OSM extract allocation and reserve required");
    Files.createDirectories(work);
    require(work.equals(work.toRealPath()), "Use a physical OSM extract workspace");
    try (var lock = new Locked(child(work, "extract.lock"));
         var parentGuard = new SourceAcquisitionSupport.SourceGuard(parent);
         var receiptGuard = new SourceAcquisitionSupport.SourceGuard(receiptPath);
         var toolGuard = new SourceAcquisitionSupport.SourceGuard(osmium);
         var polygonGuard = polygon == null ? null : new SourceAcquisitionSupport.SourceGuard(polygon)) {
      JsonNode receipt = read(receiptPath);
      require(Set.of("complete", "verified-planet-source").contains(receipt.path("status").asText())
        && receipt.path("validation").path("full_parse").asBoolean() && Files.isSameFile(parent, Path.of(text(receipt, "path")))
        && Files.size(parent) == receipt.path("size").asLong(-1)
        && SourceAcquisitionSupport.matchesIdentity(parent, receipt.path("source_stamp")),
        "OSM extract parent needs a current full-parse receipt. Use import-osm to bind a local copy.");
      ObjectNode inputs = object().put("parent", parent.toString()).put("parentSha256", text(receipt, "sha256"))
        .put("parentReceiptSha256", sha(receiptPath)).put("osmiumSha256", sha(osmium)).put("checkReferences", referenceCheck);
      if (polygon == null) inputs.put("bounds", box);
      else inputs.put("polygon", polygon.toString()).put("polygonSha256", sha(polygon));
      Path seed = child(work, "seed.osm.pbf"), output = child(work, "extract.osm.pbf");
      Path ready = child(work, "extract.osm.pbf.source.json"), bound = child(work, "extract-request.json");
      if (Files.exists(bound)) require(same(inputs, read(bound)), "OSM extract inputs changed. Choose a new workspace.");
      else {
        require(Files.getFileStore(work).getUsableSpace() >= Math.addExact(budget, reserve), "OSM extract disk budget exceeds available space");
        publish(bound, inputs);
      }
      if (Files.exists(ready)) {
        var existing = (ObjectNode) read(ready);
        require(SCHEMA.equals(existing.path("schema").asText()) && same(inputs, existing.path("inputs"))
          && SourceAcquisitionSupport.matchesIdentity(output, existing.path("fileIdentity")), "OSM extract output changed");
        return existing;
      }

      var stages = new NativeInputStages(work, budget, reserve);
      var command = new ArrayList<>(List.of(osmium.toString(), "extract", "--strategy=smart", "--set-bounds"));
      command.add(polygon == null ? "--bbox" : "--polygon");
      command.add(polygon == null ? box : polygon.toString());
      command.addAll(List.of(parent.toString(), "-o", seed.toString(), "--fsync"));
      stages.run("select", command, List.of(seed));
      require(NativeInputStages.hasObjects(seed), "OSM selection produced no objects");
      var closure = List.of(osmium.toString(), "getid", "--verbose", "--add-referenced", "--id-osm-file", seed.toString(),
        parent.toString(), "-o", output.toString(), "--fsync");
      var selected = stages.run("complete-references", closure, List.of(output));
      stages.run("check-references", ImportOsmSource.referenceCommand(osmium, output, referenceCheck), List.of());
      ObjectNode pin = (ObjectNode) selected.path("outputs").get(0);
      ObjectNode result = object().put("schema", SCHEMA).put("status", "complete")
        .put("path", output.toString()).put("receipt", ready.toString()).put("sha256", text(pin, "sha256"))
        .put("size", number(pin, "bytes", -1)).put("bytes", number(pin, "bytes", -1))
        .put("parentSourceSha256", text(receipt, "sha256")).put("completedUtc", Instant.now().toString());
      result.set("fileIdentity", pin.path("source_stamp"));
      result.set("source_stamp", pin.path("source_stamp"));
      result.putObject("validation").put("full_parse", true).put("references_checked", referenceCheck);
      result.set("inputs", inputs);
      result.set("commands", stages.commands);
      parentGuard.recheck();
      receiptGuard.recheck();
      toolGuard.recheck();
      if (polygonGuard != null) polygonGuard.recheck();
      publish(ready, result);
      if (referenceCheck.equals("nodes")) System.err.println("OSM extract: way-node references verified. Relation members have not been verified.");
      return result;
    }
  }

  private static String bounds(JsonNode bounds) throws Exception {
    require(bounds.isArray() && bounds.size() == 4, "Four extract bounds required: west,south,east,north");
    for (JsonNode value : bounds) require(value.isNumber() && Double.isFinite(value.asDouble()), "Finite extract bounds required");
    double west = bounds.get(0).asDouble(), south = bounds.get(1).asDouble();
    double east = bounds.get(2).asDouble(), north = bounds.get(3).asDouble();
    require(west >= -180 && west < east && east <= 180 && south >= -90 && south < north && north <= 90,
      "Extract bounds must be a nonwrapping box. Supply a polygon for multipart selection.");
    return String.join(",", bounds.get(0).asText(), bounds.get(1).asText(), bounds.get(2).asText(), bounds.get(3).asText());
  }
}
