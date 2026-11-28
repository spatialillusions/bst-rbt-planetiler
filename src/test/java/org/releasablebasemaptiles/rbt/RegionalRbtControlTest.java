package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionalRbtControlTest {
  @Test void sourcePolicyMustBeAnExplicitUniqueDependency() throws Exception {
    Path policy = temporary.resolve("source_geometry_policy_v1.py");
    Files.writeString(policy, "verifier");
    var dependencies = JSON.createArrayNode();
    assertThrows(java.io.IOException.class, () -> RegionalRbtControl.sourcePolicyDependency(policy, dependencies));
    var pin = RegionalRbtControl.hashed(policy);
    dependencies.add(pin);
    assertEquals(pin, RegionalRbtControl.sourcePolicyDependency(policy, dependencies));
    dependencies.add(pin);
    assertThrows(java.io.IOException.class, () -> RegionalRbtControl.sourcePolicyDependency(policy, dependencies));
  }

  @TempDir Path temporary;
  @org.junit.jupiter.api.BeforeEach void canonicalTemporaryRoot() throws Exception { temporary = temporary.toRealPath(); }

  @Test void bindsAuditsMergesAndPublishesRoutineCandidateWithOriginalContracts() throws Exception {
    Fixture fixture = fixture(object().put("transactionRows",500).put("compressionWorkers",1));
    assertEquals("regional-inputs-bound-no-producer-launched", RegionalRbtControl.run("bind", fixture.request).path("status").asText());
    assertThrows(Exception.class, () -> RegionalRbtControl.run("bind", fixture.request));
    JsonNode state = read(fixture.root.resolve("source-bindings.json"));
    assertEquals(14, read(fixture.root.resolve("prepared-input-inventory.json")).path("groups").size());
    for (String family : List.of("core", "cemeteries", "landcover", "buildings")) {
      Path work = fixture.root.resolve(family), archive = work.resolve("output.mbtiles");
      try (var db = DriverManager.getConnection("jdbc:sqlite:" + archive); var sql = db.createStatement()) { sql.execute("CREATE TABLE metadata(name TEXT,value TEXT)"); sql.execute("INSERT INTO metadata VALUES('format','pbf')"); }
      ObjectNode build = object().put("status", "partial-development").put("processingFailures", 0).put("sdkGeometryFailureCount", 0).put("profileArtifactSha256", fixture.profileSha).put("contractSha256", state.path("contract").path("sha256").asText()).put("osmPbfSourceRead", !family.equals("buildings"));
      build.set("enabledLayers", state.path("family_layers").path(family)); build.putArray("failureExamples"); build.putArray("partialSourceGeometryAudit"); build.putArray("diagnosedSourceGeometryFailures"); build.putObject("geometryDiagnostics"); build.putObject("sdkGeometryFailures");
      if (family.equals("buildings")) build.set("sourceGeometryPolicy", object().put("policy", "repair").put("osmAuditRequired", false));
      else build.set("sourceGeometryPolicy", policy(archive, state.path("source").path("sha256").asText(), fixture.profileSha));
      publish(Path.of(archive + ".build.json"), build); publish(work.resolve("archive.validation.json"), qa(archive));
      String origin = fixture.profile.toUri().toString();
      Files.writeString(work.resolve("class-load.log"), "[0.1s][info][class,load] org.releasablebasemaptiles.rbt.RbtMain source: " + origin + "\n[0.1s][info][class,load] org.releasablebasemaptiles.rbt.RbtProfile source: " + origin + "\n");
      Files.writeString(work.resolve("qa-class-load.log"), "[0.1s][info][class,load] org.releasablebasemaptiles.rbt.ValidateArchive source: " + origin + "\n");
      ObjectNode request = fixture.request.deepCopy().put("family", family).put("profile", fixture.profile.toString()).put("profile_sha256", fixture.profileSha);
      assertEquals("family-source-and-routine-archive-checks-pass", RegionalRbtControl.run("audit", request).path("status").asText());
    }
    assertEquals(4, RegionalRbtControl.run("merge-plan", fixture.request).path("sources").asInt());
    JsonNode plan = read(fixture.root.resolve("merge-plan.json")); assertEquals(500,plan.path("mergeOptions").path("transactionRows").intValue()); assertEquals(1,plan.path("mergeOptions").path("compressionWorkers").intValue()); assertEquals(64L<<20,plan.path("mergeOptions").path("transactionBytes").longValue()); assertEquals("routine", plan.path("verificationMode").asText()); assertEquals(4, plan.path("sources").size()); assertFalse(plan.path("sources").get(0).has("expectedTiles"));
    Path merged = fixture.root.resolve("output.mbtiles"); Files.copy(fixture.root.resolve("core/output.mbtiles"), merged);
    publish(fixture.root.resolve("archive.validation.json"), qa(merged));
    publish(fixture.root.resolve("merge-report.json"), object().put("status", "pass").put("verificationMode", "routine").put("tiles", 0).put("sourceCount", 4).put("completedSources", 4));
    assertEquals("fresh-regional-rbt-candidate-complete", RegionalRbtControl.run("finish", fixture.request).path("status").asText());
    // A killed publication copy may restart only through its exact candidate binding.
    Path destination = Path.of(fixture.request.path("publication_root").asText());
    ObjectNode binding = object(); binding.set("original_result", RegionalRbtControl.hashed(fixture.root.resolve("result.json"))); binding.set("source", read(fixture.root.resolve("result.json")).path("archive"));
    ObjectNode intent = object(); intent.set("binding", binding); publish(destination.resolve("publication.pending.json"), intent); Files.writeString(destination.resolve("output.mbtiles.publishing"), "partial-copy");
    JsonNode published = RegionalRbtControl.run("publish", fixture.request); assertEquals("published-fresh-regional-rbt-candidate", published.path("status").asText());
    assertFalse(published.path("verification_coverage").path("publicationReadback").asBoolean());
    assertEquals(sha(merged), published.path("archive").path("sha256").asText()); assertTrue(same(published, RegionalRbtControl.run("publish", fixture.request)));
    Files.writeString(fixture.source, "changed-source"); assertThrows(Exception.class, () -> RegionalRbtControl.run("finish", fixture.request));
  }

  @Test void bindsResolvedDefaultMergePolicyBeforeAnyFamilyRuns() throws Exception {
    Fixture fixture=fixture();RegionalRbtControl.run("bind",fixture.request);
    JsonNode selected=read(fixture.root.resolve("source-bindings.json")).path("merge_options");
    assertEquals(8000,selected.path("transactionRows").intValue());assertEquals(64L<<20,selected.path("transactionBytes").longValue());
    assertEquals(MergeOwnedArchives.defaultCompressionWorkers(Runtime.getRuntime().availableProcessors()),selected.path("compressionWorkers").intValue());
    assertEquals(selected,read(fixture.root.getParent().resolve("namespace-binding.json")).path("merge_options"));
  }
  @Test void invalidMergeConfigurationRejectsBeforeContextOrRecipeMaterialization() throws Exception {
    Path context=Files.createDirectory(temporary.resolve("early-context")),configuration=temporary.resolve("invalid-config.json");
    ObjectNode config=object();config.putObject("merge_options").put("compressionWorkers",3);publish(configuration,config);
    ObjectNode request=object().put("context",context.toString()).put("configuration",configuration.toString()).put("publication_root",temporary.resolve("rbt").toString());
    var failure=assertThrows(java.io.IOException.class,()->RegionalRbtControl.run("context",request));
    assertTrue(failure.getMessage().contains("compressionWorkers"));assertFalse(Files.exists(context.resolve("test-output")));assertFalse(Files.exists(temporary.resolve("rbt")));
  }

  @Test void rejectsNonemptyAliasAndReplacedNamespace() throws Exception {
    Fixture fixture = fixture();
    Files.writeString(fixture.context.resolve("test-output/foreign.txt"), "x");
    assertThrows(Exception.class, () -> RegionalRbtControl.run("context", fixture.request));
    ObjectNode namespace = (ObjectNode) read(fixture.root.getParent().resolve("namespace-binding.json")); namespace.put("alias_file_id", 1); checkpoint(fixture.root.getParent().resolve("namespace-binding.json"), namespace);
    assertThrows(Exception.class, () -> RegionalRbtControl.run("bind", fixture.request));
  }

  @Test void rejectsMissingBuildingStoreBeforeCreatingFamilyOrNodeDirectories() throws Exception {
    Fixture fixture = fixture();
    Path manifest = Path.of(fixture.request.path("overture_manifest").asText());
    ObjectNode raw = (ObjectNode) read(manifest);
    raw.put("store", temporary.resolve("missing-overture-store").toString());
    checkpoint(manifest, raw);
    assertThrows(java.nio.file.NoSuchFileException.class, () -> RegionalRbtControl.run("bind", fixture.request));
    assertFalse(Files.exists(fixture.root.resolve("core")));
    assertFalse(Files.exists(Path.of(fixture.request.path("node_root").asText())));
  }

  @Test void frozenCanonicalRawCohortsAvoidCopiesAndRejectIdentityOrClassificationDrift() throws Exception {
    Path fresh = Files.createDirectory(temporary.resolve("fresh")), raw = temporary.resolve("canonical.csv"), stage = temporary.resolve("stage.json"), cohortPath = temporary.resolve("cohort.json"), envelopePath = temporary.resolve("fresh.json"); Files.writeString(raw, "id,name\n1,source\n");
    ObjectNode cohort = object().put("schema", "bst.java-static-cohort/v1").put("status", "complete"); ObjectNode member = cohort.putArray("files").addObject().put("id", "raw").put("path", raw.toString());
    ObjectNode source = object().put("status", "complete").put("bytes", Files.size(raw)).put("sha256", sha(raw)); source.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(raw))); member.set("source", source); publish(cohortPath, cohort);
    ObjectNode terminal = object().put("schema", "bst.managed-stage/v1").put("status", "complete").put("exit_code", 0).put("assigned_before_resume", true).put("owned_stop_requested", false); terminal.putObject("job").put("active_processes", 0); publish(stage, terminal);
    ObjectNode baseline = object().put("path", "baseline.json").put("size", 1).put("sha256", "b".repeat(64));
    ObjectNode envelope = object().put("schema", "bst.planet-fresh-source-preparation/v1").put("status", "complete-fresh-source-preparation").put("run_id", "same-run").put("parent_planet_sha256", "a".repeat(64)).put("numerical_work_executed", true).put("context", fresh.toString());
    envelope.set("prepared_auxiliary_baseline", baseline); envelope.putArray("outputs"); envelope.putArray("stage_receipts").add(bytesPin(stage)); envelope.putArray("source_cohorts").add(pin(cohortPath)); publish(envelopePath, envelope);
    ObjectNode config = object().put("run_id", "same-run"); config.set("fresh_preparation", pin(envelopePath)); config.set("prepared_auxiliary_baseline", baseline);
    var prepared = JSON.createArrayNode(); ObjectNode row = RegionalRbtControl.hashed(raw).put("role", "reader-or-source-member"); prepared.add(row);
    assertEquals(3, RegionalRbtControl.freshPreparation(config, prepared, "a".repeat(64), "routine").size()); assertEquals("canonical-raw", row.path("role").asText()); assertFalse(Files.exists(fresh.resolve(raw.getFileName())));
    row.put("role", "provenance-manifest"); assertThrows(Exception.class, () -> RegionalRbtControl.freshPreparation(config, prepared, "a".repeat(64), "routine"));
    row.put("role", "reader-or-source-member"); Files.writeString(raw, "id,name\n2,source\n"); assertThrows(Exception.class, () -> RegionalRbtControl.freshPreparation(config, prepared, "a".repeat(64), "routine"));
  }

  @Test void rejectsUnclassifiedLossAndNonterminalNativeEvidence() throws Exception {
    Path archive = temporary.resolve("output.mbtiles"); Files.writeString(archive, "archive"); String digest = "a".repeat(64);
    ObjectNode build = object(); build.putArray("failureExamples"); build.putArray("partialSourceGeometryAudit"); build.putArray("diagnosedSourceGeometryFailures"); build.putObject("geometryDiagnostics"); build.putObject("sdkGeometryFailures"); build.put("sdkGeometryFailureCount", 0); build.set("sourceGeometryPolicy", policy(archive, digest, digest));
    assertNotNull(RegionalSourceGeometry.verify(build, archive, digest, digest));
    ((ObjectNode) build.path("geometryDiagnostics")).put("feature_polygon_unexpected", 1);
    assertThrows(Exception.class, () -> RegionalSourceGeometry.verify(build, archive, digest, digest));
    Path workerDirectory = Files.createDirectory(temporary.resolve("worker"));
    ObjectNode worker = object().put("status", "running").put("workerBackend", "java-ffm/v1").put("workerCodeSha256", digest).put("pid", 123).put("calls", 1);
    worker.put("processMemoryLimitBytes", 1024); worker.putObject("kernel").put("processCommitLimitBytes", 1024).put("limitFlags", 0x100).put("peakProcessMemoryUsedBytes", 512);
    publish(workerDirectory.resolve("worker.json"), worker); ObjectNode session = object().put("directory", workerDirectory.toString()).put("completedCalls", 1).put("processAlive", false);
    assertThrows(Exception.class, () -> RegionalRbtControl.verifyNativeWorkers(session, temporary, new HashSet<>()));
    worker.put("status", "complete"); checkpoint(workerDirectory.resolve("worker.json"), worker); RegionalRbtControl.verifyNativeWorkers(session, temporary, new HashSet<>());
    worker.put("operation","water");
    worker.putObject("kernel").put("aggregateCommitLimitBytes",1024).put("limitFlags",0x2200).put("peakJobMemoryUsedBytes",512);
    checkpoint(workerDirectory.resolve("worker.json"),worker);
    RegionalRbtControl.verifyNativeWorkers(session,temporary,new HashSet<>());
    session.put("processAlive", true); assertThrows(Exception.class, () -> RegionalRbtControl.verifyNativeWorkers(session, temporary, new HashSet<>()));
    ((ObjectNode) build.path("geometryDiagnostics")).removeAll();
    Path journal = Path.of(archive + ".source-geometry.jsonl"); Files.writeString(journal, "{}\n");
    assertThrows(Exception.class, () -> RegionalSourceGeometry.verify(build, archive, digest, digest));
  }

  private ObjectNode policy(Path archive, String inputSha, String profileSha) throws Exception {
    Path journal = Path.of(archive + ".source-geometry.jsonl"), summary = Path.of(archive + ".source-geometry.json"); Files.writeString(journal, "");
    ObjectNode result = object().put("policy", "repair").put("formatVersion", 1).put("algorithm", "complete-source-imposm-recovery-v1").put("sourceStageStatus", "complete-source-stage").put("sourceStageSealed", true).putNull("failure").put("maximumUnusablePolygons", 10).put("maximumPartialPolygons", 10).put("unusablePolygonCount", 0).put("partialPolygonCount", 0).put("maximumJournalBytes", MIB).put("journalBytes", 0).put("journal", journal.toString()).put("summary", summary.toString()).put("journalSha256", sha(journal));
    result.putObject("provenance").put("inputSha256", inputSha).put("profileIdentity", profileSha).put("inputBytes", 3); result.putObject("classifiedSdkLosses");
    ObjectNode audit = result.deepCopy().put("status", "complete-source-stage").put("processingFailures", 0).put("unclassifiedPartialCount", 0); audit.putObject("unexpectedSdkLosses"); publish(summary, audit); return result;
  }

  private ObjectNode qa(Path archive) throws Exception {
    ObjectNode qa = object().put("status", "pass").put("errors", 0).put("archiveBytes", Files.size(archive)).put("verificationMode", "routine").put("sampledTiles", 0).put("tiles", 0); qa.putObject("layers"); qa.putObject("coverage").put("fullTileDecode", false).put("producerCompletion", true); return qa;
  }

  private record Fixture(Path context, Path root, Path source, Path profile, String profileSha, ObjectNode request) {}

  private Fixture fixture() throws Exception {return fixture(null);}
  private Fixture fixture(ObjectNode mergeOptions) throws Exception {
    Path run = Files.createDirectory(temporary.resolve("run")), context = Files.createDirectory(run.resolve("context")), configDir = Files.createDirectory(context.resolve("config")), generated = temporary.resolve("generated"), source = temporary.resolve("source.pbf"), profile = temporary.resolve("profile.jar");
    Files.createDirectory(context.resolve("test-output")); Files.copy(Path.of("config/layer-contract.json"), configDir.resolve("layer-contract.json")); Files.writeString(configDir.resolve("auxiliary-sources.json"), "{}"); Files.writeString(configDir.resolve("source-credits.json"), "{}"); Files.writeString(source, "pbf");
    try (var zip = new ZipOutputStream(Files.newOutputStream(profile))) { zip.putNextEntry(new ZipEntry("org/releasablebasemaptiles/rbt/RbtMain.class")); zip.write(new byte[]{1, 2, 3}); zip.closeEntry(); }
    String profileSha = sha(profile); ObjectNode config = object().put("schema", "bst.rbt.regional-recipe-config/v1").put("run_id", "fixture").put("processing_backend", "java");
    config.putObject("limits").put("maximum_output_bytes", MIB); var profiles = config.putObject("profiles"); for (String name : List.of("core", "cemeteries", "landcover", "buildings")) profiles.set(name, pin(profile));
    var defaults = new java.util.LinkedHashMap<>(PrepareSourceReaders.manifests()); defaults.put("abt220_auxiliary", "test-data/prepared/adapters/abt220/prepared.json");
    ObjectNode baseline = object().put("schema", "bst.rbt.prepared-auxiliary-baseline/v2"); var groups = baseline.putArray("groups");
    for (var entry : defaults.entrySet()) {
      Path manifest = context.resolve(entry.getValue()); Files.createDirectories(manifest.getParent()); publish(manifest, object().put("status", "complete")); Path data = manifest.resolveSibling("data.bin"); Files.writeString(data, entry.getKey());
      ObjectNode group = groups.addObject().put("id", entry.getKey()); group.set("manifest", bytesPin(manifest)); group.putArray("files").add(bytesPin(data));
    }
    Path baselineFile = temporary.resolve("baseline.json"); publish(baselineFile, baseline); config.set("prepared_auxiliary_baseline", pin(baselineFile)); config.putObject("auxiliary").put("disdi-manifest", context.resolve(defaults.get("disdi")).toString());
    ObjectNode recipe = object().put("physical_generated_root", generated.toString()).put("node_root", temporary.resolve("nodes").toString()); recipe.set("limits", config.path("limits")); recipe.putArray("pins"); recipe.putArray("integration_requirements"); recipe.putObject("native_support").putArray("sources");
    ObjectNode families = recipe.putObject("family_layers"); Set<String> special = Set.of("cemetery_polygon", "cemetery_label", "landcover_polygon", "landcover_label", "landcover_small_polygon", "building_polygon"); var core = families.putArray("core"); for (JsonNode row : read(configDir.resolve("layer-contract.json")).path("layers")) if (!special.contains(row.path("id").asText())) core.add(row.path("id"));
    families.set("cemeteries", JSON.valueToTree(List.of("cemetery_polygon", "cemetery_label"))); families.set("landcover", JSON.valueToTree(List.of("landcover_polygon", "landcover_label", "landcover_small_polygon"))); families.set("buildings", JSON.valueToTree(List.of("building_polygon")));
    Path recipeFile = temporary.resolve("recipe.json"), configFile = temporary.resolve("configuration.json"); publish(recipeFile, recipe); config.put("recipe_file", recipeFile.toString()); if(mergeOptions!=null)config.set("merge_options",mergeOptions); publish(configFile, config);
    Path store = temporary.resolve("canonical-overture"), building = store.resolve("2030-03-01.0/buildings/fixture.parquet");
    Files.createDirectories(building.getParent()); Files.writeString(building, "synthetic-building-source");
    Path download = Path.of(building + ".source.json");
    publish(download, object().put("status", "complete").put("url", "https://example.invalid/buildings")
        .put("bytes", Files.size(building)).put("sha256", sha(building)));
    ObjectNode catalog = object().put("overtureRelease", "2030-03-01.0");
    catalog.putArray("entries").addObject().put("id", "fixture").put("format", "geoparquet")
        .put("path", "overture/2030-03-01.0/buildings/fixture.parquet").put("expectedBytes", Files.size(building))
        .put("url", "https://example.invalid/buildings"); checkpoint(configDir.resolve("auxiliary-sources.json"), catalog);
    Path raw = temporary.resolve("raw.json");
    ObjectNode overture = object().put("status", "complete").put("id", "overture-raw-inputs").put("formatVersion", 1)
        .put("store", store.toString()).put("overtureRelease", "2030-03-01.0").put("scope", "regional").put("bytes", Files.size(building));
    overture.set("processingBounds", JSON.valueToTree(List.of(18, 59, 19, 60)));
    overture.putArray("files").addObject().put("id", "fixture").put("path", building.toString()).put("bytes", Files.size(building))
        .put("mtimeNs", Files.getLastModifiedTime(building).to(java.util.concurrent.TimeUnit.NANOSECONDS))
        .put("sha256", sha(building)).put("downloadManifestSha256", sha(download));
    overture.putObject("pins").put("catalogSha256", sha(configDir.resolve("auxiliary-sources.json"))); publish(raw, overture);
    ObjectNode request = object().put("configuration", configFile.toString()).put("recipe", recipeFile.toString()).put("context", context.toString()).put("publication_root", run.resolve("rbt").toString()).put("root", generated.resolve("rbt").toString()).put("regional_pbf", source.toString()).put("regional_sha256", sha(source)).put("parent_sha256", "a".repeat(64)).put("bounds", "18,59,19,60").put("overture_manifest", raw.toString()).put("node_root", temporary.resolve("nodes").toString()).put("verification_mode", "routine");
    RegionalRbtControl.run("context", request); return new Fixture(context, generated.resolve("rbt"), source, profile, profileSha, request);
  }
  private static ObjectNode pin(Path path) throws Exception { return object().put("path", path.toString()).put("size", Files.size(path)).put("sha256", sha(path)); }
  private static ObjectNode bytesPin(Path path) throws Exception { return object().put("path", path.toString()).put("bytes", Files.size(path)).put("sha256", sha(path)); }
}
