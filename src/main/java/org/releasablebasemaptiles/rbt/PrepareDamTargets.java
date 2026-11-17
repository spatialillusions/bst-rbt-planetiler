package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Native Osmium target filtering supervised and verified entirely by Java. */
public final class PrepareDamTargets {
  private PrepareDamTargets() {}
  private static final Set<String> FILTERS = Set.of("nwr/waterway=dam,weir,sluice_gate,flood_gate", "nwr/water=dam,weir,sluice_gate,flood_gate");

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage PrepareDamTargets --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(prepare(read(Path.of(args[1])))));
  }

  public static ObjectNode prepare(JsonNode request) throws Exception {
    Path context = Path.of(text(request, "context")).toRealPath(), source = Path.of(text(request, "input")).toRealPath();
    Path output = Path.of(text(request, "output")).toAbsolutePath().normalize(), work = Path.of(text(request, "workDirectory")).toAbsolutePath().normalize();
    Path osmium = Path.of(text(request, "osmium")).toRealPath();
    require(!source.equals(output) && !output.startsWith(work) && work.startsWith(context) && output.startsWith(context), "Disjoint owned context output and scratch required");
    child(context, context.relativize(work).toString().replace('\\', '/')); child(context, context.relativize(output).toString().replace('\\', '/'));
    long maximum = number(request, "maximumOutputBytes", 2L * 1024 * MIB), database = number(request, "maximumContextBytes", 1024 * MIB);
    long reserve = number(request, "reserveBytes", 64L * 1024 * MIB), additional = number(request, "additionalReservedBytes", 0);
    require(maximum > 0 && maximum <= 16L * 1024 * MIB && database >= MIB && database <= 16L * 1024 * MIB && reserve >= 0 && additional >= 0, "Finite dam preparation budgets required");
    Files.createDirectories(work); Files.createDirectories(output.getParent());
    Path filterPath = context.resolve("config/dam-target-filters.json"), areaPath = context.resolve("config/osm-area-rules.json"), riverPath = context.resolve("config/osm-relation-member-rules.json");
    JsonNode filters = read(filterPath); Set<String> selected = new java.util.HashSet<>(); for (JsonNode value : filters) selected.add(value.asText());
    require(filters.isArray() && filters.size() == 2 && selected.equals(FILTERS), "Dam target predicate differs");
    try (var owner = new Locked(work.resolve("prepare.lock")); var lock = new Locked(Path.of(output + ".prepare.lock"));
         var guard = new SourceAcquisitionSupport.SourceGuard(source)) {
      Path nativeRecord = work.resolve("native-run.json");
      if (Files.exists(nativeRecord)) {
        JsonNode previous = read(nativeRecord);
        var process = ProcessHandle.of(previous.path("pid").asLong(-1));
        if (previous.path("status").asText().equals("running") && process.isPresent() && process.get().isAlive()) {
          String started = process.get().info().startInstant().map(Instant::toString).orElse("");
          require(previous.has("processStartedUtc") && !started.equals(previous.path("processStartedUtc").asText()), "Recorded dam worker is still alive");
        }
      }
      Path parentReceipt = Path.of(source + ".source.json");
      ObjectNode parent;
      if (Files.exists(parentReceipt)) {
        parent = (ObjectNode) read(parentReceipt);
        if (parent.path("status").asText().equals("verified-planet-source")) {
          require(parent.path("validation").path("full_parse").asBoolean() && parent.path("size").asLong() == Files.size(source)
            && Path.of(parent.path("path").asText()).toRealPath().equals(source)
            && SourceAcquisitionSupport.matchesIdentity(source, parent.path("source_stamp")), "Parent planet provenance differs");
          parent.put("bytes", parent.path("size").asLong()); parent.set("fileIdentity", parent.path("source_stamp"));
        } else require(parent.path("status").asText().equals("complete"), "Parent source lacks complete provenance");
      } else parent = object().put("bytes", Files.size(source)).put("sha256", sha(source));
      String parentDigest = SourceAcquisitionSupport.verifiedDigest(source, parent);
      ObjectNode signature = object().put("parentSourceSha256", parentDigest).put("parentBytes", Files.size(source))
        .put("filterSha256", sha(filterPath)).put("areaRulesSha256", sha(areaPath)).put("riverRulesSha256", sha(riverPath))
        .put("osmiumSha256", sha(osmium)).put("implementationSha256", SourceAcquisitionSupport.codeIdentity(PrepareDamTargets.class, DamReferenceCheck.class));
      signature.set("filters", filters);
      String signatureDigest = SourceAcquisitionSupport.fingerprint(signature);
      Path receipt = Path.of(output + ".source.json"), pending = work.resolve("completed.source.json"), staging = work.resolve("targets.partial.osm.pbf");
      if (Files.exists(receipt)) {
        ObjectNode state = (ObjectNode) read(receipt);
        require(state.path("signatureSha256").asText().equals(signatureDigest), "Existing target selection differs");
        SourceAcquisitionSupport.verifiedDigest(output, state); validateReports(state); sidecars(output, state); return state;
      }
      if (Files.exists(pending)) {
        ObjectNode state = (ObjectNode) read(pending); require(state.path("signatureSha256").asText().equals(signatureDigest), "Pending target selection differs");
        Path accepted = Files.exists(output) ? output : staging; SourceAcquisitionSupport.verifiedDigest(accepted, state); validateReports(state);
        if (!Files.exists(output)) Files.move(staging, output);
        publish(receipt, state); Files.delete(pending); sidecars(output, state); return state;
      }
      require(!Files.exists(output), "Unreceipted target output retained");
      long required = Math.addExact(Math.addExact(maximum, Math.multiplyExact(2, database)), Math.addExact(reserve, additional));
      ObjectNode capacity = object().put("checkedUtc", Instant.now().toString()).put("freeBytes", Files.getFileStore(work).getUsableSpace())
        .put("maximumOutputBytes", maximum).put("contextDatabaseBytes", database).put("reserveFreeBytes", reserve).put("additionalReservedBytes", additional).put("requiredBytes", required);
      checkpoint(work.resolve("capacity.json"), capacity); require(capacity.path("freeBytes").asLong() >= required, "Dam capacity admission failed");
      if (Files.exists(staging)) Files.move(staging, work.resolve("abandoned-" + java.util.UUID.randomUUID() + ".osm.pbf"));
      Path expression = work.resolve("filters.txt"); write(expression, (String.join("\n", selected.stream().sorted().toList()) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8), true);
      String started = Instant.now().toString();
      execute(List.of(osmium.toString(), "tags-filter", source.toString(), "-e", expression.toString(), "-o", staging.toString()), work, "filter", staging, maximum, Math.addExact(reserve, additional));
      execute(List.of(osmium.toString(), "check-refs", staging.toString()), work, "node-references", staging, maximum, Math.addExact(reserve, additional));
      String digest = sha(staging);
      var reports = DamReferenceCheck.check(staging, work.resolve("context"), areaPath, riverPath, database, digest);
      ObjectNode state = object().put("status", "complete").put("kind", "dam-targets-v1").put("parentSourceSha256", parentDigest)
        .put("parentSource", source.toString()).put("parentBytes", Files.size(source)).put("signatureSha256", signatureDigest)
        .put("sha256", digest).put("bytes", Files.size(staging)).put("nodeReferences", "complete").put("startedUtc", started).put("completedUtc", Instant.now().toString()).put("implementation", "java");
      state.set("signature", signature); state.set("filters", filters); state.set("areaMembers", reports.area()); state.set("waterwayMembers", reports.waterway()); state.set("capacity", capacity);
      state.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(staging)));
      ObjectNode selection = state.putObject("sourceSelection"); selection.putArray("completeLayers"); selection.putArray("auxiliaryOnlyLayers"); selection.put("auxiliaryOnlyMaxzoom", -1);
      validateReports(state); guard.recheck();
      require(sha(filterPath).equals(signature.path("filterSha256").asText()) && sha(areaPath).equals(signature.path("areaRulesSha256").asText())
        && sha(riverPath).equals(signature.path("riverRulesSha256").asText()) && sha(osmium).equals(signature.path("osmiumSha256").asText()), "Dam tools/rules changed");
      publish(pending, state); Files.move(staging, output); publish(receipt, state); Files.delete(pending);
      sidecars(output, state);
      return state;
    }
  }

  private static void sidecars(Path output, JsonNode state) throws Exception {
    for (String[] item : new String[][]{{".area-check.json", "areaMembers"}, {".river-check.json", "waterwayMembers"}}) {
      Path path = Path.of(output + item[0]); JsonNode value = state.path(item[1]);
      if (Files.exists(path)) require(same(read(path), value), "Target member sidecar differs");
      else publish(path, value);
    }
  }

  private static void validateReports(JsonNode state) throws Exception {
    for (String name : List.of("areaMembers", "waterwayMembers")) {
      JsonNode report = state.path(name);
      require(report.path("status").asText().equals("complete") && report.path("inputSha256").equals(state.path("sha256"))
        && report.path("missingRequiredWayMembers").asLong(-1) == 0, "Dam member references incomplete");
    }
    require(state.path("areaMembers").path("missingIgnoredWayMembers").asLong(-1) == 0, "Dam ignored area way members missing");
  }

  private static void execute(List<String> command, Path work, String stage, Path output, long maximum, long reserve) throws Exception {
    String attempt = stage + "-" + java.util.UUID.randomUUID();
    Path log = work.resolve(attempt + ".stdout.log"), errors = work.resolve(attempt + ".stderr.log");
    Process process = new ProcessBuilder(command).directory(work.toFile()).redirectOutput(log.toFile()).redirectError(errors.toFile()).start();
    ObjectNode state = object().put("stage", stage).put("pid", process.pid()).put("status", "running").put("startedUtc", Instant.now().toString()); state.set("arguments", JSON.valueToTree(command));
    state.put("processStartedUtc", process.info().startInstant().map(Instant::toString).orElse(""));
    state.put("stdout", log.toString()).put("stderr", errors.toString());
    Path record = work.resolve("native-run.json"); checkpoint(record, state);
    try {
      while (!process.waitFor(2, TimeUnit.SECONDS)) {
        require(!Files.exists(output) || Files.size(output) <= maximum, "Dam output exceeds byte budget");
        require(Files.getFileStore(work).getUsableSpace() >= reserve, "Dam free-space reserve exhausted");
      }
      require(process.exitValue() == 0, "Dam native stage failed " + stage + " exit " + process.exitValue());
      require(!Files.exists(output) || Files.size(output) <= maximum, "Dam output exceeds byte budget");
      state.put("status", "complete").put("exitCode", process.exitValue());
    } catch (Exception error) {
      state.put("status", "failed").put("error", error.toString());
      if (process.isAlive()) {
        process.destroy();
        if (!process.waitFor(10, TimeUnit.MINUTES)) { process.destroyForcibly(); process.waitFor(); }
      }
      throw error;
    } finally { state.put("completedUtc", Instant.now().toString()); checkpoint(record, state); }
  }
}
