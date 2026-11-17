package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

/** Bounded complete source-outcome reconciliation used by family and dam admission. */
final class RegionalSourceGeometry {
  private RegionalSourceGeometry() {}
  private static final List<String> PREFIXES = List.of("feature_point_", "feature_line_", "feature_partial_line_", "feature_polygon_", "feature_centroid_", "feature_centroid_if_convex_", "feature_point_on_surface_", "feature_innermost_point_", "feature_line_midpoint_", "feature_point_along_line_", "min_zoom_for_size_failure", "source_feature_pixel_size_at_zoom_failure", "slice_line_or_polygon_", "write_tile_features_");

  static long integer(JsonNode value, long minimum, long maximum) throws Exception {
    require(value.isIntegralNumber() && value.canConvertToLong() && value.longValue() >= minimum && value.longValue() <= maximum, "Finite integer source-outcome field required");
    return value.longValue();
  }

  private static Set<String> keys(JsonNode value) { Set<String> result = new HashSet<>(); value.fieldNames().forEachRemaining(result::add); return result; }
  private static boolean emptyArray(JsonNode node) { return node.isArray() && node.isEmpty(); }
  private static boolean emptyObject(JsonNode node) { return node.isObject() && node.isEmpty(); }

  static ObjectNode verify(JsonNode build, Path archive, String inputSha, String profileSha) throws Exception {
    require(emptyArray(build.path("failureExamples")), "Missing/nonempty unexpected processing diagnostics");
    JsonNode policy = build.path("sourceGeometryPolicy");
    if (policy.path("osmAuditRequired").isBoolean() && !policy.path("osmAuditRequired").booleanValue()) {
      require(same(policy, object().put("policy", "repair").put("osmAuditRequired", false)) && build.path("osmPbfSourceRead").isBoolean() && !build.path("osmPbfSourceRead").booleanValue() && emptyArray(build.path("partialSourceGeometryAudit")), "Explicit clean non-OSM source policy required");
      return null;
    }
    if (!policy.path("policy").asText().equals("repair")) { require(emptyArray(build.path("partialSourceGeometryAudit")), "Nonempty legacy partial diagnostics"); return null; }
    require(policy.path("formatVersion").asInt() == 1 && policy.path("algorithm").asText().equals("complete-source-imposm-recovery-v1") && policy.path("sourceStageStatus").asText().equals("complete-source-stage") && policy.path("sourceStageSealed").asBoolean() && policy.path("failure").isNull(), "Complete sealed general source policy required");
    JsonNode provenance = policy.path("provenance");
    require(provenance.path("inputSha256").asText().equals(inputSha) && provenance.path("profileIdentity").asText().equals(profileSha), "Source-outcome input/profile provenance differs");
    integer(provenance.path("inputBytes"), 1, 1_000_000_000_000_000L);
    long maxUnusable = integer(policy.path("maximumUnusablePolygons"), 1, 100000), maxPartial = integer(policy.path("maximumPartialPolygons"), 1, 100000);
    long unusableCount = integer(policy.path("unusablePolygonCount"), 0, maxUnusable), partialCount = integer(policy.path("partialPolygonCount"), 0, maxPartial);
    long maximumBytes = integer(policy.path("maximumJournalBytes"), MIB, 1024 * MIB), length = integer(policy.path("journalBytes"), 0, maximumBytes);
    Path journal = Path.of(archive.toAbsolutePath() + ".source-geometry.jsonl"), summary = Path.of(archive.toAbsolutePath() + ".source-geometry.json");
    RegionalNamespace.physical(journal); RegionalNamespace.physical(summary);
    require(Path.of(text(policy, "journal")).toAbsolutePath().equals(journal) && Path.of(text(policy, "summary")).toAbsolutePath().equals(summary) && Files.size(journal) == length && Files.size(summary) <= MIB, "Source-outcome evidence path/size differs");
    var digest = MessageDigest.getInstance("SHA-256"); Set<Long> unusable = new HashSet<>(); var partial = new HashMap<Long, List<Long>>();
    try (var guard = new SourceAcquisitionSupport.SourceGuard(journal); var input = new java.io.BufferedInputStream(Files.newInputStream(journal))) {
      int next;
      while ((next = input.read()) != -1) {
        var line = new ByteArrayOutputStream(); line.write(next);
        while (next != '\n' && line.size() <= 4096 && (next = input.read()) != -1) line.write(next);
        require(line.size() <= 4096 && next == '\n', "Truncated/oversized source-outcome record");
        byte[] bytes = line.toByteArray(); digest.update(bytes); JsonNode row = JSON.readTree(bytes);
        long id = integer(row.path("id"), 1, Long.MAX_VALUE);
        require(row.path("source").asText().equals("osm") && row.path("type").asText().equals("relation") && !unusable.contains(id) && !partial.containsKey(id), "Duplicate/contradictory/non-relation source outcome");
        switch (row.path("kind").asText()) {
          case "unusable-polygon" -> {
            require(keys(row).equals(Set.of("kind", "source", "type", "id", "reason", "referencesComplete")) && row.path("reason").asText().equals("osm_source_polygon_unusable") && row.path("referencesComplete").asBoolean(), "Only complete-source typed unusable polygons may be omitted"); unusable.add(id);
          }
          case "retained-partial" -> {
            require(keys(row).equals(Set.of("kind", "source", "type", "id", "unclosedRings", "closedRings")), "Unexpected retained-partial fields");
            partial.put(id, List.of(integer(row.path("unclosedRings"), 1, 2000000), integer(row.path("closedRings"), 1, 2000000)));
          }
          default -> throw new java.io.IOException("Unknown source-outcome category");
        }
        require(unusable.size() <= maxUnusable && partial.size() <= maxPartial, "Source outcome budget exceeded");
      }
      guard.recheck();
    }
    String journalSha = HexFormat.of().formatHex(digest.digest());
    require(unusable.size() == unusableCount && partial.size() == partialCount && journalSha.equals(policy.path("journalSha256").asText()), "Full source journal count/hash differs");
    JsonNode audit = JSON.readTree(readBytes(summary, MIB));
    require(audit.path("status").asText().equals("complete-source-stage") && integer(audit.path("processingFailures"), 0, 0) == 0 && emptyObject(audit.path("unexpectedSdkLosses")) && integer(audit.path("unclassifiedPartialCount"), 0, 0) == 0, "Source-stage summary has unexpected losses");
    for (var fields = policy.fields(); fields.hasNext();) { var field = fields.next(); require(same(audit.path(field.getKey()), field.getValue()), "Source-stage summary differs from producer policy"); }
    JsonNode rows = build.path("partialSourceGeometryAudit"); require(rows.isArray() && rows.size() == partialCount, "Partial metadata/journal coverage differs");
    Set<Long> observed = new HashSet<>();
    for (JsonNode row : rows) {
      long id = integer(row.path("id"), 1, Long.MAX_VALUE);
      require(row.path("source").asText().equals("osm") && row.path("type").asText().equals("relation") && observed.add(id) && row.path("handledByPolicy").asBoolean() && row.path("reviewed").isBoolean() && !row.path("reviewed").booleanValue()
        && List.of(integer(row.path("unclosedRings"), 1, 2000000), integer(row.path("closedRings"), 1, 2000000)).equals(partial.get(id)), "Unclassified/inconsistent partial source geometry");
    }
    require(observed.equals(partial.keySet()) && emptyArray(build.path("diagnosedSourceGeometryFailures")), "Per-input relation reviews cannot substitute for general policy");
    JsonNode known = policy.path("classifiedSdkLosses"), counters = build.path("geometryDiagnostics"); require(known.isObject() && counters.isObject(), "Complete source-counter reconciliation required");
    for (JsonNode count : counters) integer(count, 0, Long.MAX_VALUE);
    for (var fields = known.fields(); fields.hasNext();) {
      var field = fields.next(); long count = integer(field.getValue(), 1, 1000000000);
      require(field.getKey().endsWith("_osm_source_polygon_unusable") && !unusable.isEmpty() && integer(counters.path(field.getKey()), 0, Long.MAX_VALUE) >= count, "Unbound classified SDK failure");
    }
    for (var fields = counters.fields(); fields.hasNext();) {
      var field = fields.next();
      if (PREFIXES.stream().anyMatch(field.getKey()::startsWith)) require(field.getValue().longValue() <= known.path(field.getKey()).asLong(), "Unexpected SDK geometry loss " + field.getKey());
    }
    require(emptyObject(build.path("sdkGeometryFailures")) && integer(build.path("sdkGeometryFailureCount"), 0, 0) == 0, "Unexpected SDK geometry losses remain fatal");
    ObjectNode result = object().put("policy", "repair").put("unusable_polygons", unusableCount).put("partial_polygons", partialCount);
    result.set("journal", object().put("path", journal.toString()).put("bytes", length).put("sha256", journalSha));
    result.set("summary", object().put("path", summary.toString()).put("bytes", Files.size(summary)).put("sha256", sha(summary))); return result;
  }

  static ObjectNode dam(JsonNode receipt, Path index, String profileSha) throws Exception {
    JsonNode policy = receipt.path("sourceGeometryPolicy"), audit = receipt.path("sourceGeometryAudit");
    require(policy.path("policy").asText().equals("repair") && audit.path("status").asText().equals("pass") && integer(audit.path("targetFailureCount"), 0, 0) == 0 && same(audit.path("sourceGeometryPolicy"), policy) && same(audit.path("partialSourceGeometryAudit"), receipt.path("partialSourceGeometryAudit")) && same(audit.path("geometryDiagnostics"), receipt.path("geometryDiagnostics")), "Dam source audit differs from receipt");
    ObjectNode view = object(); view.set("sourceGeometryPolicy", policy); view.set("failureExamples", audit.path("targetFailures")); view.set("partialSourceGeometryAudit", receipt.path("partialSourceGeometryAudit")); view.set("diagnosedSourceGeometryFailures", audit.path("diagnosedSourceGeometryFailures")); view.set("geometryDiagnostics", receipt.path("geometryDiagnostics")); view.set("sdkGeometryFailures", audit.path("sdkGeometryFailures"));
    long failures = 0; for (JsonNode count : audit.path("sdkGeometryFailures")) failures = Math.addExact(failures, integer(count, 0, Long.MAX_VALUE)); view.put("sdkGeometryFailureCount", failures);
    return verify(view, index, text(receipt, "targetInputSha256"), profileSha);
  }
}
