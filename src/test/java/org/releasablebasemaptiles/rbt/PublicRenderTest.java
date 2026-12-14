package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

class PublicRenderTest {
  @TempDir Path temporary;

  @Test void inspectionHasNoWorkspaceSideEffectsAndKeepsCallerBounds() throws Exception {
    var request=request();
    Path work=Path.of(request.path("workDirectory").asText());
    var plan=PublicRender.run(request);
    assertFalse(Files.exists(work));
    assertEquals("bst.java-producer-run/v1",plan.path("schema").asText());
    assertEquals("pmtiles",plan.path("render").path("format").asText());
    assertEquals(JSON.valueToTree(List.of(-127.5,26.0,-56.0,52.0)),plan.path("render").path("coverage").path("bounds"));
    var options=plan.path("steps").get(0).path("arguments");
    assertTrue(options.toString().contains("--bounds=-127.5,26.0,-56.0,52.0"));
    assertTrue(options.toString().contains("--layers=barrier_line"));
    assertTrue(options.toString().contains(request.path("osmReceipt").asText().replace("\\","\\\\")));
    var step=plan.path("steps").get(0);
    assertTrue(step.path("inputs").toString().contains("aerialway_linestring.yml"));
    assertEquals("render-pmtiles",step.path("id").asText());
    Path archive=work.resolve("output.pmtiles");
    assertEquals(JSON.valueToTree(List.of(archive.toString(),archive+".build.json")),step.path("outputs"));
    assertTrue(List.of(JSON.convertValue(options,String[].class)).contains("--output="+archive));
    assertTrue(options.toString().contains("--rbt-public-render-plan-sha256={planSha256}"));
    assertEquals(MIB,step.path("outputByteCaps").path(archive.toString()).asLong());
    assertEquals(16*MIB,step.path("outputByteCaps").path(archive+".build.json").asLong());
    assertFalse(step.toString().contains("source.mbtiles"));
    assertEquals(plan,PublicRender.run(request));
  }

  @Test void explicitMbtilesUsesItsOwnOutputAndNoPmtilesOptions() throws Exception {
    var plan=PublicRender.run(request().put("format","mbtiles"));
    var step=plan.path("steps").get(0);
    assertEquals("render-mbtiles",step.path("id").asText());
    assertTrue(step.path("outputs").get(0).asText().endsWith("output.mbtiles"));
    assertFalse(step.toString().contains("--rbt-pmtiles-"));
  }

  @Test void plansBindThePolicyAndUpstreamMappingBytes() throws Exception {
    var request=request().put("renderCheckpoint",true);
    Path mapping=Path.of(text(request,"context")).resolve("vendor/rbt-schema/import/imposm_base.yml");
    String digest=sha(mapping);
    var upstream=PublicRender.plan(request);
    assertEquals("upstream",upstream.document().path("render").path("tagCompatibility").asText());
    assertEquals(digest,upstream.document().path("render").path("osmMappingBaseSha256").asText());
    var stage=upstream.document().path("steps").get(0);
    assertTrue(ManagedRenderCheckpoint.enabled(upstream.document(),stage,true));
    var arguments=List.of(JSON.convertValue(stage.path("arguments"),String[].class));
    assertTrue(arguments.containsAll(List.of("--tag-compatibility=upstream","--rbt-osm-mapping-base-sha256="+digest)));
    assertTrue(List.of(JSON.convertValue(stage.path("inputs"),String[].class)).contains(mapping.toString()));
    assertEquals(upstream.planSha(),PublicRender.plan(request.deepCopy().put("tagCompatibility","upstream")).planSha());
    var legacyRequest=request.deepCopy().put("tagCompatibility","reference-2026-09");
    var legacy=PublicRender.plan(legacyRequest);
    assertNotEquals(upstream.planSha(),legacy.planSha());
    assertFalse(legacy.document().path("render").has("osmMappingBaseSha256"));
    assertTrue(legacy.document().path("steps").get(0).path("arguments").toString().contains("--tag-compatibility=reference-2026-09"));
    assertThrows(IOException.class,()->PublicRender.plan(request.deepCopy().putNull("tagCompatibility")));
    assertThrows(IOException.class,()->PublicRender.plan(request.deepCopy().put("tagCompatibility","unknown")));

    Files.writeString(mapping,"\n# changed after plan review\n",java.nio.file.StandardOpenOption.APPEND);
    assertNotEquals(upstream.planSha(),PublicRender.plan(request).planSha());
    assertThrows(IOException.class,()->new OsmMappings(mapping.resolveSibling("osm"),"upstream",digest));
    Files.delete(mapping);
    assertTrue(assertThrows(IOException.class,()->PublicRender.plan(request)).getMessage().contains("imposm_base.yml"));
    assertTrue(assertThrows(IOException.class,()->new OsmMappings(mapping.resolveSibling("osm"),"upstream",digest))
        .getMessage().contains("imposm_base.yml"));
    assertEquals("reference-2026-09",PublicRender.plan(legacyRequest).document().path("render").path("tagCompatibility").asText());
    assertFalse(Files.exists(upstream.work()));
  }

  @Test void prePolicyPublicPlanCannotBeSilentlyResumed() throws Exception {
    var request=request().put("planOnly",false);
    var plan=PublicRender.plan(request);
    var archived=plan.document().deepCopy();
    archived.withObject("/render").remove(List.of("tagCompatibility","osmMappingBaseSha256"));
    var step=(ObjectNode)archived.path("steps").get(0);
    step.set("arguments",JSON.valueToTree(List.of(JSON.convertValue(step.path("arguments"),String[].class)).stream()
        .filter(arg->!arg.startsWith("--tag-compatibility=") && !arg.startsWith("--rbt-osm-mapping-base-sha256=")).toList()));
    Path oldPlan=plan.work().resolve("render-plan.json");
    publish(oldPlan,archived);
    for (var option : List.of(request,request.deepCopy().put("tagCompatibility","reference-2026-09"))) {
      assertTrue(assertThrows(IOException.class,()->PublicRender.run(option)).getMessage().contains("Existing render plan differs"));
    }
    assertTrue(same(archived,read(oldPlan)));
    assertFalse(Files.exists(plan.work().resolve("supervision")));
  }

  @Test @ResourceLock(Resources.SYSTEM_PROPERTIES)
  void acceptedDirectRenderReusesBothOutputsAndRejectsManifestDrift() throws Exception {
    var request=request().put("planOnly",false);
    var plan=PublicRender.plan(request);
    Path work=Files.createDirectories(plan.work()),planFile=work.resolve("render-plan.json");
    publish(planFile,plan.document());
    Path archive=work.resolve("output.pmtiles"),build=Path.of(archive+".build.json"),qa=work.resolve("archive-validation.json");
    Files.writeString(archive,"closed acceptance identity fixture");
    Path attempt=work.resolve("supervision/steps/render-pmtiles/attempt-"+UUID.randomUUID());
    Files.createDirectories(attempt.resolve(SourcePolygonPolicy.EVIDENCE_DIRECTORY));
    var sourceReceipt=read(Path.of(text(request,"osmReceipt")));
    Path input=Path.of(text(sourceReceipt,"path"));
    String sourceSha=text(sourceReceipt,"sha256"), property=SourcePolygonPolicy.MANAGED_ATTEMPT_PROPERTY;
    var manifest=object().put("status","partial-development").put("sourceGeometryPolicyMode","repair")
        .put("osmPbfSourceRead",true).put("input",input.toString()).put("inputBytes",Files.size(input))
        .put("osmSourceSha256",sourceSha).put("tagCompatibility","upstream")
        .put("osmMappingBaseSha256",plan.document().path("render").path("osmMappingBaseSha256").asText());
    String previous=System.getProperty(property);
    try {
      System.setProperty(property,attempt.toString());
      try(var audit=new SourcePolygonPolicy(archive,1,1,MIB)) {
        audit.bindProvenance(input,sourceSha,"test-profile");
        audit.checkpoint(0,Map.of());
        manifest.set("sourceGeometryPolicy",JSON.valueToTree(audit.report()));
      }
    } finally {
      if(previous==null)System.clearProperty(property);else System.setProperty(property,previous);
    }
    publish(build,manifest);
    var verification=object().put("archiveSha256",sha(archive)).put("verificationMode","routine")
      .put("status","pass").put("errors",0).put("sampledTiles",2);
    verification.putObject("coverage").put("metadata",true).put("producerCompletion",true)
      .put("sourceScope","regional").put("fullTileDecode",false).put("fullArchiveHash",false);
    verification.putObject("producerProof").put("renderPlanSha256",plan.planSha()).put("osmSourceSha256",sourceSha)
      .put("osmReceiptSha256",plan.document().path("render").path("osmReceiptSha256").asText()).put("buildSha256",sha(build))
      .put("tagCompatibility","upstream");
    publish(qa,verification);
    var result=object().put("scope","country").put("format","pmtiles").put("verificationMode","routine").put("planSha256",plan.planSha());
    result.putObject("archive").put("path",archive.toString()).put("sha256",sha(archive))
        .set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(archive)));
    result.putObject("build").put("sha256",sha(build));
    result.putObject("validation").put("sha256",sha(qa));
    publish(work.resolve("render-result.json"),result);

    var step=plan.document().path("steps").get(0);
    var producer=object().put("status","complete").put("planSha256",sha(planFile)).put("sourceGeometryAttempt",attempt.toString());
    producer.set("sourceGeometryEvidence",JSON.valueToTree(ProducerRun.managedSourceEvidence(attempt,step.path("outputs"))));
    bindProducerIdentities(producer,step);
    publish(work.resolve("supervision/steps/render-pmtiles/accepted.json"),producer);
    assertTrue(same(result,PublicRender.run(request)));
    assertThrows(IOException.class,()->PublicRender.run(request.deepCopy().put("verificationMode","deep")));
    assertThrows(IOException.class,()->PublicRender.run(request.deepCopy().put("tagCompatibility","reference-2026-09")));
    assertFalse(Files.exists(work.resolve("source.mbtiles")));
    Files.writeString(build,"changed manifest");
    assertTrue(assertThrows(IOException.class,()->PublicRender.run(request)).getMessage().contains("validation changed"));
    checkpoint(build,manifest.put("tagCompatibility","reference-2026-09"));
    result.withObject("/build").put("sha256",sha(build));
    checkpoint(work.resolve("render-result.json"),result);
    assertTrue(assertThrows(IOException.class,()->PublicRender.run(request)).getMessage().contains("Producer tagCompatibility"));
    checkpoint(build,manifest.put("tagCompatibility","upstream").put("osmMappingBaseSha256","f".repeat(64)));
    result.withObject("/build").put("sha256",sha(build));
    checkpoint(work.resolve("render-result.json"),result);
    assertTrue(assertThrows(IOException.class,()->PublicRender.run(request)).getMessage().contains("Imposm base mapping digest"));
  }

  @Test void invalidSourceDestinationAndCapacityFailBeforeCreatingWorkspace() throws Exception {
    var request=request();
    Path work=Path.of(request.path("workDirectory").asText());
    assertThrows(java.io.IOException.class,()->PublicRender.plan(request.deepCopy().put("scope","planet")));
    assertThrows(java.io.IOException.class,()->PublicRender.plan(request.deepCopy().put("format","zip")));
    assertThrows(java.io.IOException.class,()->PublicRender.plan(request.deepCopy().put("memoryMiB",Long.MAX_VALUE)));
    assertThrows(java.io.IOException.class,()->PublicRender.plan(request.deepCopy().put("scratchBytes",1L<<58)));
    assertThrows(java.io.IOException.class,()->PublicRender.plan(request.deepCopy().put("planOutput",request.path("osmReceipt").asText())));
    assertFalse(Files.exists(work));
  }

  @Test void planetWaterAndLandcoverUseQualifiedBudgetsAndReserveNativeMemory() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(ProducerRun.physicalMemoryMiB() >= 13 * 1024);
    var request=request();
    request.putArray("layers").add("water_polygon").add("water_line").add("landcover_polygon");
    Path naturalEarth=Path.of(text(request,"context")).resolve("test-data/prepared/adapters/natural_earth_10m");
    Files.createDirectories(naturalEarth);
    Files.writeString(naturalEarth.resolve("source.dat"),"Natural Earth identity fixture");
    publish(naturalEarth.resolve("selected.source.json"),object().put("status","complete")
        .put("path",naturalEarth.resolve("source.dat").toString()));
    var country=PublicRender.plan(request).document().path("steps").get(0);
    var countryOptions=List.of(JSON.convertValue(country.path("arguments"),String[].class));
    assertFalse(countryOptions.stream().anyMatch(arg -> arg.startsWith("--water-union")
        || arg.startsWith("--landcover-union") || arg.startsWith("--max-cluster-vertices")
        || arg.startsWith("--max-landcover-cluster-vertices") || arg.startsWith("--landcover-native-workers")));
    assertEquals(512,country.path("heapMiB").asInt());
    assertThrows(IOException.class, ()->PublicRender.plan(request.deepCopy().put("landcoverNativeWorkers",1)));

    Path osmReceipt=Path.of(text(request,"osmReceipt"));
    var osm=(ObjectNode)read(osmReceipt);
    osm.put("status","verified-planet-source").putObject("import").put("scope","planet");
    checkpoint(osmReceipt,osm);
    request.put("scope","planet").put("memoryMiB",13*1024);
    request.remove(List.of("bounds","heapMiB"));
    var step=PublicRender.plan(request).document().path("steps").get(0);
    var options=List.of(JSON.convertValue(step.path("arguments"),String[].class));
    assertTrue(options.containsAll(List.of("--tag-compatibility=upstream","--water-union=geos-oversized","--max-cluster-vertices=10000000",
        "--landcover-union=geos","--landcover-simplifier=postgis","--max-landcover-cluster-vertices=3000000",
        "--geometry-native-max-vertices=3000000","--geometry-job-memory-mib=13312")));
    assertEquals(1024,step.path("heapMiB").asInt());
    int expectedWorkers=Math.max(1,Math.min(Runtime.getRuntime().availableProcessors(),step.path("threads").asInt())/2);
    assertTrue(options.contains("--landcover-native-workers="+expectedWorkers));
    var explicitPlan=PublicRender.plan(request.deepCopy().put("landcoverNativeWorkers",1)).document();
    assertEquals(1,explicitPlan.path("render").path("landcoverWorkers").path("workers").asInt());
    assertEquals(12288,explicitPlan.path("render").path("landcoverWorkers").path("sourceAndWaterReserveMiB").asInt());
    assertTrue(explicitPlan.path("steps").get(0).path("arguments").toString().contains("--landcover-native-workers=1"));
    var tooMany=request.deepCopy().put("landcoverNativeWorkers",6).put("threads",8);
    assertTrue(assertThrows(IOException.class, ()->PublicRender.plan(tooMany)).getMessage().contains("geometry workers"));
    var tooWide=request.deepCopy().put("landcoverNativeWorkers",2).put("threads",1);
    assertTrue(assertThrows(IOException.class, ()->PublicRender.plan(tooWide)).getMessage().contains("render threads"));
    if (ProducerRun.physicalMemoryMiB()>=36*1024 && Runtime.getRuntime().availableProcessors()>=8) {
      var hostPlan=PublicRender.plan(request.deepCopy().put("memoryMiB",36*1024).put("heapMiB",24*1024)).document();
      assertEquals(8,hostPlan.path("steps").get(0).path("threads").asInt());
      assertEquals(4,hostPlan.path("render").path("landcoverWorkers").path("workers").asInt());
    }
    assertTrue(assertThrows(IOException.class,()->PublicRender.plan(request.put("heapMiB",1025)))
        .getMessage().contains("heapMiB"));
  }

  @Test void eachBoundJoinTraceGetsItsOwnGeneratedPath() throws Exception {
    var request=request().put("joinProgress",true);
    var plan=PublicRender.plan(request).document();
    var step=plan.path("steps").get(0);
    Path context=Path.of(request.path("context").asText()).toRealPath();
    var first=ProducerRun.joinProgressTrace(plan,step,context,true);
    var second=ProducerRun.joinProgressTrace(plan,step,context,true);
    assertNotEquals(first,second);
    assertEquals("stages.jsonl",first.getFileName().toString());
    assertTrue(first.startsWith(context.resolve("test-output").toRealPath()));
    assertFalse(Files.exists(first));
    assertThrows(IOException.class,()->ProducerRun.joinProgressTrace(plan,step,context,false));
  }

  @Test void deepModeBindsFullReadbackAndProducerProofToAcceptance() throws Exception {
    var request=request();
    var routine=PublicRender.plan(request);
    var deep=PublicRender.plan(request.deepCopy().put("verificationMode","deep"));
    assertEquals("routine",routine.document().path("render").path("verificationMode").asText());
    assertEquals("deep",deep.document().path("render").path("verificationMode").asText());
    assertNotEquals(routine.planSha(),deep.planSha());
    assertThrows(IOException.class,()->PublicRender.plan(request.deepCopy().put("verificationMode","quick")));

    String digest="a".repeat(64), source="b".repeat(64), receipt="c".repeat(64), build="d".repeat(64);
    var qa=object().put("status","pass").put("verificationMode","deep").put("errors",0)
      .put("archiveSha256",digest).put("tiles",100);
    qa.putObject("coverage").put("metadata",true).put("producerCompletion",true)
      .put("sourceScope","regional").put("fullTileDecode",true).put("fullArchiveHash",true);
    qa.putObject("producerProof").put("renderPlanSha256",deep.planSha()).put("osmSourceSha256",source)
      .put("osmReceiptSha256",receipt).put("buildSha256",build);
    PublicRender.requireVerificationEvidence(qa,"deep","regional",deep.planSha(),source,receipt,build);
    assertThrows(IOException.class,()->PublicRender.requireVerificationEvidence(qa,"routine","regional",deep.planSha(),source,receipt,build));
    assertThrows(IOException.class,()->PublicRender.requireVerificationEvidence(qa,"deep","planet",deep.planSha(),source,receipt,build));
    assertThrows(IOException.class,()->PublicRender.requireVerificationEvidence(qa,"deep","regional",deep.planSha(),source,receipt,digest));
    qa.withObject("/coverage").put("fullArchiveHash",false);
    assertThrows(IOException.class,()->PublicRender.requireVerificationEvidence(qa,"deep","regional",deep.planSha(),source,receipt,build));
  }

  @Test @EnabledOnOs(OS.WINDOWS)
  void rejectedDeepAuditSurvivesClosedProducerRetriesWithoutPublishingAcceptance() throws Exception {
    runArchivedQaInChild("reject-deep");
  }

  private void checkRejectedDeepAudit() throws Exception {
    var request=archivedProducer(true,false,null);
    Path work=Path.of(text(request,"workDirectory"));
    Path build=work.resolve("output.pmtiles.build.json");
    String archiveSha=sha(work.resolve("output.pmtiles")),buildSha=sha(build);
    String expected="Public render archive validation or its producer evidence differs from the selected verification mode";
    ObjectNode first=null;
    for (int attempt=1;attempt<=2;attempt++) {
      var failure=assertThrows(IOException.class,()->PublicRender.run(request));
      assertEquals(expected,failure.getMessage());
      var saved=deepRejections(work);
      assertEquals(attempt,saved.size());
      for (Path path:saved) {
        var diagnostic=(ObjectNode)read(path);
        assertEquals("bst.rbt.render-qa-rejection/v1",diagnostic.path("schema").asText());
        assertEquals("rejected",diagnostic.path("status").asText());
        assertEquals(expected,diagnostic.path("reason").asText());
        assertEquals("archive-validation-rejected-"+diagnostic.path("attemptId").asText(),
          path.getParent().getFileName().toString());
        var audit=(ObjectNode)diagnostic.path("audit");
        assertEquals("fail",audit.path("status").asText());
        assertEquals("deep",audit.path("verificationMode").asText());
        assertEquals(2,audit.path("errors").asInt());
        assertEquals(2,audit.path("categories").path("extent").asInt());
        assertEquals(2,audit.path("errorsByLayer").path("barrier_line:extent").asInt());
        assertEquals(JSON.valueToTree(List.of(13,0,0)),audit.path("examples").get(0).path("xyz"));
        assertEquals(JSON.valueToTree(List.of(13,0,1)),audit.path("examples").get(1).path("xyz"));
        assertEquals(archiveSha,audit.path("archiveSha256").asText());
        assertEquals(buildSha,audit.path("producerProof").path("buildSha256").asText());
        if (first==null) first=audit;
        else assertEquals(first,audit);
        try (var files=Files.list(path.getParent())) { assertEquals(List.of(path),files.toList()); }
      }
      assertFalse(Files.exists(work.resolve("render-result.json")));
      assertFalse(Files.exists(work.resolve("archive-validation.json")));
      assertEquals(archiveSha,sha(work.resolve("output.pmtiles")));
    }
    Files.writeString(build," ",java.nio.file.StandardOpenOption.APPEND);
    var failure=assertThrows(IOException.class,()->PublicRender.run(request));
    assertEquals("Completed step inputs/outputs changed: render-pmtiles",failure.getMessage());
    assertEquals(2,deepRejections(work).size());
  }

  @Test @EnabledOnOs(OS.WINDOWS)
  void acceptedArchivedPartialRenderKeepsItsOutcomeAndOnlyWritesAcceptanceEvidence() throws Exception {
    runArchivedQaInChild("accept-partial");
  }

  @Test @EnabledOnOs(OS.WINDOWS)
  void existingPlanetProducerRunsDefaultDeepQaAndReusesAcceptedEvidence() throws Exception {
    runArchivedQaInChild("accept-planet");
  }

  @Test @EnabledOnOs(OS.WINDOWS)
  void freshPlanetScopedFixtureRunsDeepQaThroughPublicCli() throws Exception {
    runArchivedQaInChild("render-planet");
  }

  @Test @EnabledOnOs(OS.WINDOWS)
  void oneProcessorJvmUsesSerialPlanetDefaultAndPreservesExplicitOverride() throws Exception {
    runArchivedQaInChild("single-cpu-planet");
  }

  @Test void verificationWorkersAreOnlyBoundWhenExplicitlyRequestedForDeepPmtiles() throws Exception {
    var request=request();
    var deep=request.deepCopy().put("verificationMode","deep");
    var implicit=PublicRender.plan(deep);
    assertEquals(1,implicit.verificationWorkers());
    assertFalse(implicit.document().path("render").has("verificationWorkers"));
    var explicit=PublicRender.plan(deep.deepCopy().put("verificationWorkers",2));
    assertEquals(2,explicit.document().path("render").path("verificationWorkers").asInt());
    assertNotEquals(implicit.planSha(),explicit.planSha());
    assertEquals(explicit.planSha(),PublicRender.plan(deep.deepCopy().put("verificationWorkers",2)).planSha());
    for (var invalid:List.of(request.deepCopy().put("verificationWorkers",2),
      deep.deepCopy().put("format","mbtiles").put("verificationWorkers",2),
      deep.deepCopy().put("verificationWorkers",0),deep.deepCopy().put("verificationWorkers",5),
      deep.deepCopy().put("verificationWorkers","2"),deep.deepCopy().putNull("verificationWorkers"))) {
      assertTrue(assertThrows(IOException.class,()->PublicRender.plan(invalid)).getMessage().contains("verificationWorkers"));
    }
  }

  @Test void planetWorkerDefaultPreservesModeAndPlanShape() throws Exception {
    var request=planetRequest(request());
    var routine=PublicRender.plan(request);
    assertEquals("routine",routine.verificationMode());
    assertEquals(1,routine.verificationWorkers());

    var deep=request.put("verificationMode","deep");
    var implicit=PublicRender.plan(deep);
    int expected=Runtime.getRuntime().availableProcessors()>1?2:1;
    assertEquals(expected,implicit.verificationWorkers());
    assertFalse(implicit.document().path("render").has("verificationWorkers"));
    var explicit=PublicRender.plan(deep.deepCopy().put("verificationWorkers",2));
    assertEquals(2,explicit.verificationWorkers());
    assertEquals(2,explicit.document().path("render").path("verificationWorkers").asInt());
    assertNotEquals(implicit.planSha(),explicit.planSha());
    assertEquals(1,PublicRender.plan(deep.deepCopy().put("format","mbtiles")).verificationWorkers());
  }

  private void checkAcceptedArchivedPlanetRender() throws Exception {
    var request=archivedProducer(false,false,null,true);
    Path work=Path.of(text(request,"workDirectory")),archive=work.resolve("output.pmtiles");
    var plan=(ObjectNode)read(work.resolve("render-plan.json"));
    assertFalse(plan.path("render").has("verificationWorkers"));
    assertFalse(Files.exists(work.resolve("archive-validation.json")));
    var result=PublicRender.run(request);
    var qa=read(work.resolve("archive-validation.json"));
    assertEquals("pass",qa.path("status").asText());
    assertEquals("planet",qa.path("coverage").path("sourceScope").asText());
    assertEquals(2,qa.path("tiles").asInt());
    assertTrue(qa.path("coverage").path("fullTileDecode").asBoolean());
    assertTrue(qa.path("coverage").path("fullArchiveHash").asBoolean());
    assertEquals(sha(archive),qa.path("archiveSha256").asText());
    assertTrue(same(plan,read(work.resolve("render-plan.json"))));
    assertTrue(same(result,PublicRender.run(request)));
    assertTrue(same(qa,read(work.resolve("archive-validation.json"))));
    assertThrows(IOException.class,()->PublicRender.run(request.deepCopy().put("verificationWorkers",2)));
  }

  private void checkFreshPlanetRender() throws Exception {
    Path input=Files.copy(Path.of("src/test/resources/fixtures/complete-reserve.osm.pbf"),
      temporary.resolve("complete-reserve.osm.pbf"));
    var request=planetRequest(request(input)).put("planOnly",false).put("verificationMode","deep")
      .put("memoryMiB",2048).put("scratchBytes",64*MIB).put("maximumArchiveBytes",16*MIB);
    request.putArray("layers").add("park_polygon");
    try (var mappings=Files.newDirectoryStream(Path.of("vendor/rbt-schema/import/osm"),"*.yml")) {
      for (Path mapping : mappings) {
        Path destination=Path.of(text(request,"context")).resolve(mapping);
        if (!Files.exists(destination)) Files.copy(mapping,destination);
      }
    }
    Path requestPath=temporary.resolve("planet-render.json"),work=Path.of(text(request,"workDirectory"));
    publish(requestPath,request);
    RbtCli.main(new String[]{"render","--request",requestPath.toString()});
    var qa=read(work.resolve("archive-validation.json"));
    assertEquals("pass",qa.path("status").asText());
    assertEquals("planet",qa.path("coverage").path("sourceScope").asText());
    assertTrue(qa.path("tiles").asInt()>0);
    assertTrue(qa.path("coverage").path("fullTileDecode").asBoolean());
    assertTrue(qa.path("coverage").path("fullArchiveHash").asBoolean());
    assertEquals(sha(work.resolve("output.pmtiles")),qa.path("archiveSha256").asText());
    assertFalse(read(work.resolve("render-plan.json")).path("render").has("verificationWorkers"));
  }

  private void checkAcceptedArchivedPartialRender() throws Exception {
    var request=archivedProducer(false,true,2);
    Path work=Path.of(text(request,"workDirectory"));
    var result=PublicRender.run(request);
    assertEquals("partial-nga-outage",result.path("status").asText());
    var qa=read(work.resolve("archive-validation.json"));
    assertEquals("pass",qa.path("status").asText());
    assertTrue(qa.path("coverage").path("fullTileDecode").asBoolean());
    assertTrue(qa.path("coverage").path("fullArchiveHash").asBoolean());
    assertEquals(2,read(work.resolve("render-plan.json")).path("render").path("verificationWorkers").asInt());
    assertTrue(deepRejections(work).isEmpty());
    assertTrue(same(result,PublicRender.run(request)));
    assertThrows(IOException.class,()->PublicRender.run(request.deepCopy().put("verificationWorkers",4)));
    var omitted=request.deepCopy();
    omitted.remove("verificationWorkers");
    assertThrows(IOException.class,()->PublicRender.run(omitted));
    assertTrue(same(qa,read(work.resolve("archive-validation.json"))));
    assertTrue(deepRejections(work).isEmpty());
  }

  private void runArchivedQaInChild(String fixture) throws Exception {
    Path log=temporary.resolve("archived-qa.log");
    var command=List.of(Path.of(System.getProperty("java.home"),"bin/java.exe").toString(),
        fixture.equals("reject-deep")?"-Xmx512m":"-Xmx1200m",
        "-XX:ErrorFile="+temporary.resolve("hs_err_pid%p.log"),
        fixture.equals("single-cpu-planet")?"-XX:ActiveProcessorCount=1":"-XX:ActiveProcessorCount=2",
        "--enable-native-access=ALL-UNNAMED",
        "-cp",System.getProperty("java.class.path"),PublicRenderTest.class.getName(),fixture,temporary.toString());
    // Producer supervision assigns the current Windows process to a job for its lifetime.
    Process child=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    try {
      assertTrue(child.waitFor(60,TimeUnit.SECONDS),"Archived QA fixture exceeded its deadline");
      assertEquals(0,child.exitValue(),()->{
        try { return Files.readString(log); }
        catch (IOException error) { return error.toString(); }
      });
    } finally {
      if (child.isAlive()) {
        child.destroyForcibly();
        child.waitFor();
      }
    }
  }

  public static void main(String[] args) throws Exception {
    if (args.length!=2) throw new IllegalArgumentException("Expected archived QA case and temporary directory");
    var test=new PublicRenderTest();
    test.temporary=Path.of(args[1]).toRealPath();
    switch (args[0]) {
      case "reject-deep" -> test.checkRejectedDeepAudit();
      case "accept-partial" -> test.checkAcceptedArchivedPartialRender();
      case "accept-planet" -> test.checkAcceptedArchivedPlanetRender();
      case "render-planet" -> test.checkFreshPlanetRender();
      case "single-cpu-planet" -> {
        assertEquals(1,Runtime.getRuntime().availableProcessors());
        test.planetWorkerDefaultPreservesModeAndPlanShape();
        assertEquals(1,ValidateArchive.verificationThreads(true,"planet","deep",null));
        assertEquals(2,ValidateArchive.verificationThreads(true,"planet","deep",2));
      }
      default -> throw new IllegalArgumentException("Unknown archived QA test case " + args[0]);
    }
  }

  private static List<Path> deepRejections(Path work) throws IOException {
    try (var files=Files.list(work)) {
      return files.filter(path->path.getFileName().toString().startsWith("archive-validation-rejected-"))
        .map(path->path.resolve("diagnostic.json")).toList();
    }
  }

  private ObjectNode archivedProducer(boolean invalidExtent,boolean partial,Integer workers) throws Exception {
    return archivedProducer(invalidExtent,partial,workers,false);
  }

  private ObjectNode archivedProducer(boolean invalidExtent,boolean partial,Integer workers,boolean planet) throws Exception {
    var request=request().put("planOnly",false).put("verificationMode","deep");
    if (planet) planetRequest(request).put("renderCheckpoint",false).put("memoryMiB",2048);
    if (workers!=null) request.put("verificationWorkers",workers).put("memoryMiB",2048);
    String layer="barrier_line";
    if (partial) {
      request.put("ngaOutagePolicy","allow-partial");
      ((com.fasterxml.jackson.databind.node.ArrayNode)request.path("layers")).add("adm0_label");
    }
    var plan=PublicRender.plan(request);
    Path work=Files.createDirectory(plan.work()),planFile=work.resolve("render-plan.json");
    publish(planFile,plan.document());
    var render=plan.document().path("render");
    String bounds=String.join(",",JSON.convertValue(render.path("coverage").path("bounds"),String[].class));
    var changes=object().put("bounds",bounds).put("rbt:public_render_plan_sha256",plan.planSha())
      .put("rbt:implemented_layers",String.join(",",new java.util.TreeSet<>(plan.layers())));
    changes.put("rbt:tag_compatibility",render.path("tagCompatibility").asText());
    changes.put("json",object().set("vector_layers",JSON.createArrayNode().add(object().put("id",layer))).toString());
    var affected=object().put("adm0_label","fixture outage");
    if (partial) changes.put("rbt:status","partial-nga-outage").put("rbt:nga_affected_layers",affected.toString());
    var line=vector_tile.VectorTileProto.Tile.Feature.newBuilder()
      .setType(vector_tile.VectorTileProto.Tile.GeomType.LINESTRING).addAllGeometry(List.of(9,2,2,10,128,0));
    byte[] tile=vector_tile.VectorTileProto.Tile.newBuilder()
      .addLayers(vector_tile.VectorTileProto.Tile.Layer.newBuilder().setVersion(2).setName(layer)
        .setExtent(invalidExtent?4096:16384).addFeatures(line)).build().toByteArray();
    var run=new DeepPmtilesValidationTest.Run(DeepPmtilesValidationTest.zoomStart(13),2,DirectPmtilesFormat.gzip(tile));
    var archived=DeepPmtilesValidationTest.writeFixture(work,"output",13,13,List.of(run),changes);
    var build=(ObjectNode)read(archived.completion());
    build.set("inputProvenance",read(Path.of(text(request,"osmReceipt"))));
    build.set("enabledLayers",JSON.valueToTree(new java.util.TreeSet<>(plan.layers())));
    build.put("sourceGeometryPolicyMode","strict").put("osmPbfSourceRead",true)
      .put("tagCompatibility",render.path("tagCompatibility").asText())
      .put("osmMappingBaseSha256",render.path("osmMappingBaseSha256").asText());
    build.putObject("sourceGeometryPolicy").put("policy","strict").put("osmAuditRequired",false);
    if (partial) {
      build.put("status","partial-nga-outage");
      build.set("ngaAffectedLayers",affected);
    }
    publish(Path.of(archived.archive()+".build.json"),build);
    Files.delete(archived.completion());
    var step=plan.document().path("steps").get(0);
    Path attempt=work.resolve("supervision/steps/render-pmtiles/attempt-"+UUID.randomUUID());
    Files.createDirectories(attempt.resolve(SourcePolygonPolicy.EVIDENCE_DIRECTORY));
    var producer=object().put("status","complete").put("planSha256",sha(planFile)).put("sourceGeometryAttempt",attempt.toString());
    producer.set("sourceGeometryEvidence",JSON.valueToTree(ProducerRun.managedSourceEvidence(attempt,step.path("outputs"))));
    bindProducerIdentities(producer,step);
    publish(attempt.resolveSibling("accepted.json"),producer);
    return request;
  }

  private static void bindProducerIdentities(ObjectNode producer,com.fasterxml.jackson.databind.JsonNode step)
      throws IOException {
    for (String field : List.of("inputs","outputs")) {
      var files=producer.putArray(field);
      for (var entry : step.path(field)) {
        Path path=Path.of(entry.asText()).toRealPath();
        var attributes=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class);
        files.addObject().put("path",path.toString()).put("bytes",attributes.size())
            .put("modified",attributes.lastModifiedTime().toString()).put("fileKey",String.valueOf(attributes.fileKey()));
      }
    }
  }

  @Test void countryOptInBindsAnExplicitManagedCheckpointProtocol() throws Exception {
    var request=request();
    assertFalse(PublicRender.plan(request).document().path("render").has("checkpoint"));
    var selected=PublicRender.plan(request.deepCopy().put("renderCheckpoint",true)).document();
    var stage=selected.path("steps").get(0);
    assertEquals(ManagedRenderCheckpoint.SCHEMA,selected.path("render").path("checkpoint").path("schema").asText());
    assertTrue(ManagedRenderCheckpoint.enabled(selected,stage,true));
    assertTrue(stage.path("arguments").toString().contains(ManagedRenderCheckpoint.PATH_ARG));
    assertThrows(IOException.class,()->PublicRender.plan(request.deepCopy().put("format","mbtiles").put("renderCheckpoint",true)));
  }

  @Test void acceptsVerifiedSiblingBuildingFileWithLegacyCoverageReceipt() throws Exception {
    var request=request();
    request.putArray("layers").add("building_polygon");
    Path buildings=temporary.toRealPath().resolve("overture-buildings.parquet");
    Files.writeString(buildings,"prepared building identity fixture");
    var receipt=object().put("status","complete").put("bytes",Files.size(buildings)).put("sha256",sha(buildings));
    receipt.set("processingBounds",request.path("bounds"));
    Path receiptPath=buildings.resolveSibling("overture-buildings.source.json");
    publish(receiptPath,receipt);
    request.putObject("auxiliary").put("buildingsPath",buildings.toString());
    var accepted=PublicRender.plan(request).document().path("steps").get(0);
    assertEquals(List.of(buildings.toString(),receiptPath.toString()).stream().sorted().toList(),
        java.util.stream.StreamSupport.stream(accepted.path("inputs").spliterator(),false)
            .map(node->node.asText()).filter(p->p.contains("overture-buildings")).sorted().toList());
    Files.writeString(buildings,"changed building identity fixture!");
    assertThrows(java.io.IOException.class,()->PublicRender.plan(request));
  }

  @Test void rejectsDamContextPreparedForAnotherOsmSnapshot() throws Exception {
    var request=request();
    request.putArray("layers").add("dam_line");
    Path database=temporary.toRealPath().resolve("dams.sqlite");
    Files.writeString(database,"dam index identity fixture");
    var receipt=object().put("status","complete").put("kind","dam-target-envelopes-v1")
        .put("bytes",Files.size(database)).put("sha256",sha(database));
    receipt.putObject("identity").put("sourceSha256","a".repeat(64));
    publish(Path.of(database+".source.json"),receipt);
    request.putObject("auxiliary").put("damContext",database.toString());
    var error=assertThrows(java.io.IOException.class,()->PublicRender.plan(request));
    assertTrue(error.getMessage().contains("Dam context was prepared for OSM"));
    assertFalse(Files.exists(Path.of(request.path("workDirectory").asText())));
  }

  @Test void preparedAuxiliaryLayoutBindsTheSameRegionalInputsAndArgumentsAsExplicitSelections() throws Exception {
    var request = request();
    Path context = Path.of(text(request, "context"));
    request.putObject("auxiliary").put("layout", "prepared-v1");
    assertFalse(PublicRender.plan(request).document().path("steps").get(0).toString().contains("test-data"));
    request.putArray("layers").add("place_labels").add("hydrographic_label")
      .add("us_military_installations_polygon").add("landcover_small_polygon").add("dam_line");
    ObjectNode overrides = preparedAuxiliaryFixtures(context);
    var explicit = request.deepCopy();
    explicit.set("auxiliary", overrides);
    var implicitStep = PublicRender.plan(request).document().path("steps").get(0);
    var explicitStep = PublicRender.plan(explicit).document().path("steps").get(0);
    assertEquals(explicitStep.path("inputs"), implicitStep.path("inputs"));
    assertEquals(explicitStep.path("arguments"), implicitStep.path("arguments"));
    assertFalse(implicitStep.toString().contains("--dam-context="));

    var retainedDam = preparedData(context, "test-data/prepared/indexes/dam-context.sqlite");
    assertFalse(PublicRender.plan(request).document().path("steps").get(0).toString().contains(retainedDam.getFileName().toString()));
  }

  @Test void preparedAuxiliaryLayoutRequiresCompleteSelectionsAndPrefersPairedOverrides() throws Exception {
    var request = request().put("ngaOutagePolicy", "allow-partial");
    Path context = Path.of(text(request, "context"));
    request.putArray("layers").add("place_labels").add("us_military_installations_polygon");
    request.putObject("auxiliary").put("layout", "prepared-v1");
    ObjectNode defaults = preparedAuxiliaryFixtures(context);
    var partial = request.deepCopy();
    ((ObjectNode) partial.path("auxiliary")).set("disdiPath", defaults.path("disdiPath"));
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(partial)).getMessage().contains("Supply both auxiliary.disdiManifest"));
    ((ObjectNode) partial.path("auxiliary")).remove("disdiPath");
    ((ObjectNode) partial.path("auxiliary")).set("ngaPlacesManifest", defaults.path("ngaPlacesManifest"));
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(partial)).getMessage().contains("Supply both auxiliary.ngaPlacesManifest"));

    Path manifest = Path.of(text(defaults, "disdiManifest"));
    var alternateManifest = context.resolve("alternate-disdi.json");
    Files.copy(manifest, alternateManifest);
    var damaged = (ObjectNode) read(manifest);
    checkpoint(manifest, damaged.put("signatureSha256", "a".repeat(64)));
    assertTrue(assertThrows(IllegalArgumentException.class, () -> PublicRender.plan(request)).getMessage().contains("preparation signature differs"));
    var options = (ObjectNode) request.path("auxiliary");
    options.put("disdiManifest", alternateManifest.toString()).set("disdiPath", defaults.path("disdiPath"));
    assertTrue(PublicRender.plan(request).document().path("steps").get(0).path("arguments").toString().contains("alternate-disdi.json"));

    Path index = Path.of(text(defaults, "ngaPlacesIndex"));
    var indexReceipt = Path.of(index + ".source.json");
    var stale = (ObjectNode) read(indexReceipt);
    checkpoint(indexReceipt, stale.put("sourceSha256", "a".repeat(64)));
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(request)).getMessage().contains("NGA place index/source provenance"));
    Files.delete(indexReceipt);
    assertThrows(IOException.class, () -> PublicRender.plan(request));
  }

  @Test void preparedAuxiliaryLayoutKeepsTheNGAOutageFallbackForEntirelyAbsentCohorts() throws Exception {
    var request = request();
    request.withArray("layers").add("place_labels").add("hydrographic_label");
    request.putObject("auxiliary").put("layout", "prepared-v1");
    var paths = preparedAuxiliaryFixtures(Path.of(text(request, "context")));
    List<Path> cohortFiles = preparedNgaFiles(paths);
    var labels = Path.of(text(paths, "hydrographicPath"));
    Files.delete(labels);
    Files.delete(labels.resolveSibling("labels.source.json"));
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(request)).getMessage().contains("labels.parquet"));
    var partial = request.deepCopy().put("ngaOutagePolicy", "allow-partial");
    String placesOnly = PublicRender.plan(partial).document().path("steps").get(0).path("arguments").toString();
    assertTrue(placesOnly.contains("--nga-places-index="));
    assertFalse(placesOnly.contains("--hydrographic-path="));

    for (Path file : cohortFiles) Files.deleteIfExists(file);
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(request)).getMessage().contains("records.tsv"));
    var step = PublicRender.plan(partial).document().path("steps").get(0);
    String arguments = step.path("arguments").toString();
    assertTrue(arguments.contains("--nga-outage-policy=allow-partial"));
    assertFalse(arguments.contains("--nga-places-"));
    assertFalse(arguments.contains("--hydrographic-path="));
    for (Path absent : cohortFiles) {
      assertFalse(List.of(JSON.convertValue(step.path("inputs"), String[].class)).contains(absent.toString()));
    }

    var explicitHydrographic = partial.deepCopy();
    ((ObjectNode) explicitHydrographic.path("auxiliary")).set("hydrographicPath", paths.path("hydrographicPath"));
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(explicitHydrographic)).getMessage().contains("labels.source.json"));
    var explicitPlaces = partial.deepCopy();
    ((ObjectNode) explicitPlaces.path("auxiliary")).set("ngaPlacesManifest", paths.path("ngaPlacesManifest"));
    ((ObjectNode) explicitPlaces.path("auxiliary")).set("ngaPlacesIndex", paths.path("ngaPlacesIndex"));
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(explicitPlaces)).getMessage().contains("records.source.json"));
  }

  @Test void preparedAuxiliaryLayoutRejectsEachOrphanedNGAArtifactDuringAnOutage() throws Exception {
    var request = request().put("ngaOutagePolicy", "allow-partial");
    request.withArray("layers").add("place_labels").add("hydrographic_label");
    request.putObject("auxiliary").put("layout", "prepared-v1");
    List<Path> files = preparedNgaFiles(preparedAuxiliaryFixtures(Path.of(text(request, "context"))));
    for (Path file : files) Files.delete(file);

    for (Path orphan : files) {
      Files.writeString(orphan, "orphaned NGA input");
      assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(request)).getMessage().contains("prepared NGA input"));
      Files.delete(orphan);
    }

    Path records = files.getFirst();
    try { Files.createSymbolicLink(records, records.resolveSibling("missing-target.tsv")); }
    catch (IOException | UnsupportedOperationException unavailable) { Files.createDirectory(records); }
    assertTrue(assertThrows(IOException.class, () -> PublicRender.plan(request)).getMessage().contains("records.tsv"));
  }

  private static List<Path> preparedNgaFiles(ObjectNode options) throws IOException {
    Path manifest = Path.of(text(options, "ngaPlacesManifest"));
    Path index = Path.of(text(options, "ngaPlacesIndex"));
    Path hydrographic = Path.of(text(options, "hydrographicPath"));
    return List.of(manifest.resolveSibling("records.tsv"), manifest, index, Path.of(index + ".source.json"),
        hydrographic, hydrographic.resolveSibling("labels.source.json"));
  }

  @Test void preparedAuxiliaryLayoutInfersAnIdenticalPlanetDamContext() throws Exception {
    var request = request().put("scope", "planet");
    request.remove("bounds");
    request.putArray("layers").add("dam_line");
    Path osmReceipt = Path.of(text(request, "osmReceipt"));
    var osm = (ObjectNode) read(osmReceipt);
    osm.put("status", "verified-planet-source").putObject("import").put("scope", "planet");
    checkpoint(osmReceipt, osm);
    Path context = Path.of(text(request, "context"));
    var dam = preparedData(context, "test-data/prepared/indexes/dam-context.sqlite");
    var receipt = payloadReceipt(dam).put("kind", "dam-target-envelopes-v1");
    receipt.putObject("identity").put("sourceSha256", text(osm, "sha256")).put("tagCompatibility", "upstream");
    publish(Path.of(dam + ".source.json"), receipt);

    assertThrows(IOException.class, () -> PublicRender.plan(request));
    var explicit = request.deepCopy();
    explicit.putObject("auxiliary").put("damContext", dam.toString());
    request.putObject("auxiliary").put("layout", "prepared-v1");
    var implicitStep = PublicRender.plan(request).document().path("steps").get(0);
    var explicitStep = PublicRender.plan(explicit).document().path("steps").get(0);
    assertEquals(explicitStep.path("inputs"), implicitStep.path("inputs"));
    assertEquals(explicitStep.path("arguments"), implicitStep.path("arguments"));
  }

  private static ObjectNode preparedAuxiliaryFixtures(Path context) throws Exception {
    String adapters = "test-data/prepared/adapters/";
    Path naturalEarth = preparedData(context, adapters + "natural_earth_10m/ne.gpkg");
    publish(naturalEarth.resolveSibling("selected.source.json"), payloadReceipt(naturalEarth));
    Path labels = preparedData(context, adapters + "hydrographic-label/labels.parquet");
    var hydrographic = payloadReceipt(labels);
    hydrographic.putObject("signature").putArray("sources").addObject()
      .put("id", "nga_geonames_hydrographic").put("scope", "global").putNull("requestBounds")
      .put("sha256", "a".repeat(64)).put("manifestSha256", "b".repeat(64));
    publish(labels.resolveSibling("labels.source.json"), hydrographic);

    String ngaConfigName = "config/nga-rest-sources.json";
    Path ngaConfig = Files.copy(Path.of(ngaConfigName), context.resolve(ngaConfigName));
    Path records = preparedData(context, "test-data/auxiliary/nga-rest/global/populated_places/records.tsv");
    Path recordsManifest = records.resolveSibling("records.source.json");
    var places = payloadReceipt(records).put("id", "nga_geonames_populated_places").put("rows", 1)
      .put("configSha256", sha(ngaConfig)).put("service", text(read(ngaConfig), "service") + "/3")
      .put("scope", "global").putNull("requestBounds");
    publish(recordsManifest, places);
    Path index = preparedData(context, "test-data/prepared/indexes/nga-places-global.sqlite");
    publish(Path.of(index + ".source.json"), payloadReceipt(index).put("sourceSha256", text(places, "sha256")));

    String disdiConfigName = "config/disdi-source-preparation.json";
    Path disdiConfig = Files.copy(Path.of(disdiConfigName), context.resolve(disdiConfigName));
    var config = read(disdiConfig);
    Path disdi = preparedData(context, adapters + "disdi-raw-linear-v1/selected.gpkg");
    Path disdiManifest = disdi.resolveSibling("selected.source.json");
    var military = payloadReceipt(disdi).put("kind", text(config, "kind"))
      .put("sourceSha256", text(config, "rawArchiveSha256")).put("configurationSha256", sha(disdiConfig))
      .put("gdalVersion", text(config, "gdalVersion")).put("arcStepDegrees", 4).put("rawMembers", config.path("expectedMembers").asInt());
    var militaryLayers = military.putArray("layers");
    for (var layer : config.path("layers")) {
      militaryLayers.addObject().put("layer", text(layer, "layer")).put("features", layer.path("features").asLong())
        .put("fingerprintSha256", text(layer, "fingerprintSha256"));
    }
    var signature = military.putObject("signature").put("configurationSha256", text(military, "configurationSha256"))
      .put("kind", text(military, "kind")).put("sourceSha256", text(military, "sourceSha256"));
    military.put("signatureSha256", SourceAcquisitionSupport.fingerprint(signature));
    publish(disdiManifest, military);

    Path landcover = preparedData(context, adapters + "abt220/landcover-small.fgb");
    Path abtManifest = landcover.resolveSibling("prepared.json");
    var abt = object().put("status", "complete").put("schema", "bst.abt220.prepared/v1")
      .put("upstream_commit", PrepareAbtAuxiliary.UPSTREAM);
    abt.putArray("outputs").add(payloadReceipt(landcover).put("layer", "landcover_small_polygon"))
      .addObject().put("layer", "builtup_polygon");
    publish(abtManifest, abt);
    return object().put("disdiPath", disdi.toString()).put("disdiManifest", disdiManifest.toString())
      .put("ngaPlacesManifest", recordsManifest.toString()).put("ngaPlacesIndex", index.toString())
      .put("hydrographicPath", labels.toString()).put("abt220AuxiliaryManifest", abtManifest.toString());
  }

  private static Path preparedData(Path context, String relative) throws IOException {
    var data = context.resolve(relative);
    Files.createDirectories(data.getParent());
    return Files.writeString(data, "Prepared identity fixture for " + relative);
  }

  private static ObjectNode payloadReceipt(Path path) throws Exception {
    return object().put("status", "complete").put("path", path.toString())
      .put("bytes", Files.size(path)).put("sha256", sha(path))
      .set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
  }

  @Test @ResourceLock(Resources.SYSTEM_PROPERTIES)
  void checksTheDamContextProfileForPackagedPlans() throws Exception {
    var request=request();
    request.putArray("layers").add("dam_line");
    Path database=temporary.toRealPath().resolve("dams.sqlite");
    Files.writeString(database,"dam index identity fixture");
    var receipt=object().put("status","complete").put("kind","dam-target-envelopes-v1")
        .put("bytes",Files.size(database)).put("sha256",sha(database));
    var identity=receipt.putObject("identity").put("sourceSha256",
        text(read(Path.of(text(request,"osmReceipt"))),"sha256")).put("profileSha256","a".repeat(64))
        .put("tagCompatibility","reference-2026-09");
    Path receiptPath=Path.of(database+".source.json");
    publish(receiptPath,receipt);
    request.putObject("auxiliary").put("damContext",database.toString());
    String previous=System.getProperty("rbt.profile.sha256");
    try {
      System.setProperty("rbt.profile.sha256","b".repeat(64));
      var error=assertThrows(IOException.class,()->PublicRender.plan(request));
      assertTrue(error.getMessage().contains("different profile JAR"));
      identity.put("profileSha256","b".repeat(64));
      checkpoint(receiptPath,receipt);
      var wrongMode=assertThrows(IOException.class,()->PublicRender.plan(request));
      assertTrue(wrongMode.getMessage().contains("Dam context tagCompatibility"));
      assertDoesNotThrow(()->PublicRender.plan(request.deepCopy().put("tagCompatibility","reference-2026-09")));
      identity.put("tagCompatibility","upstream");
      checkpoint(receiptPath,receipt);
      assertEquals("b".repeat(64),PublicRender.plan(request).document().path("render").path("software").asText());
    } finally {
      if(previous==null) System.clearProperty("rbt.profile.sha256");
      else System.setProperty("rbt.profile.sha256",previous);
    }
  }

  @Test void planetAbtRequiresPinnedGlobalLineageAndAllowsRetiredIntermediate() throws Exception {
    var request=request().put("scope","planet");
    request.remove("bounds");
    request.putArray("layers").add("landcover_small_polygon");
    Path osmReceipt=Path.of(text(request,"osmReceipt"));
    var osm=(ObjectNode)read(osmReceipt);
    osm.put("status","verified-planet-source").putObject("import").put("scope","planet");
    checkpoint(osmReceipt,osm);
    Path root=temporary.toRealPath();
    Path preparedReceipt=root.resolve("prepared-abt.json");
    Path preparedOutput=root.resolve("landcover-small.fgb");
    Files.writeString(preparedOutput,"prepared output fixture");
    var prepared=object().put("schema","bst.abt220.prepared/v1").put("status","complete")
        .put("upstream_commit",PrepareAbtAuxiliary.UPSTREAM);
    prepared.putArray("outputs").add(pin("landcover_small_polygon",preparedOutput))
        .addObject().put("layer","builtup_polygon").put("path",root.resolve("absent-builtup.fgb").toString());
    ((ObjectNode)prepared.path("outputs").get(0)).put("layer","landcover_small_polygon");
    request.putObject("auxiliary").put("abt220AuxiliaryManifest",preparedReceipt.toString());
    publish(preparedReceipt,prepared);
    assertTrue(assertThrows(IOException.class,()->PublicRender.plan(request)).getMessage().contains("Missing planet ABT input pin"));
    var country=request.deepCopy().put("scope","country");
    country.putArray("bounds").add(-127.5).add(26.0).add(-56.0).add(52.0);
    osm.put("status","complete").putObject("import").put("scope","regional");
    checkpoint(osmReceipt,osm);
    PublicRender.plan(country);
    osm.put("status","verified-planet-source").putObject("import").put("scope","planet");
    checkpoint(osmReceipt,osm);

    Path retiredExtract=root.resolve("global-overture-landcover.fgb");
    Path extractionReceipt=Path.of(retiredExtract+".source.json");
    String hash="d".repeat(64);
    var extraction=object().put("schema","abt.overture-landcover-extract/v1").put("status","complete")
        .put("source","fresh-raw-parquet").put("product","base/land_cover").put("path",retiredExtract.toString())
        .put("upstreamCommit",PrepareOvertureLandcover.UPSTREAM).put("predicate",PrepareOvertureLandcover.PREDICATE)
        .put("bytes",4198679920L).put("sha256",hash);
    extraction.putObject("sourcePins").put("plan","a".repeat(64)).put("receipt","b".repeat(64));
    extraction.putArray("sources").addObject().put("path","world-parquet-fixture.parquet");
    publish(extractionReceipt,extraction);
    var pins=prepared.putArray("inputs");
    var extractPin=pins.addObject().put("role","overture_extract").put("path",retiredExtract.toString())
        .put("bytes",4198679920L).put("sha256",hash);
    pins.add(pin("overture_extract_receipt",extractionReceipt));
    checkpoint(preparedReceipt,prepared);
    var inputs=PublicRender.plan(request).document().path("steps").get(0).path("inputs");
    var paths=JSON.convertValue(inputs,String[].class);
    assertTrue(List.of(paths).contains(extractionReceipt.toString()));
    assertFalse(List.of(paths).contains(retiredExtract.toString()));
    assertFalse(Files.exists(retiredExtract));

    extractPin.put("bytes",42);
    checkpoint(preparedReceipt,prepared);
    assertTrue(assertThrows(IOException.class,()->PublicRender.plan(request)).getMessage().contains("data identity differs"));
    extractPin.put("bytes",4198679920L);
    extraction.putArray("region_bounds").addArray().add(-127.5).add(26.0).add(-56.0).add(52.0);
    checkpoint(extractionReceipt,extraction);
    checkpoint(preparedReceipt,prepared);
    assertTrue(assertThrows(IOException.class,()->PublicRender.plan(request)).getMessage().contains("receipt differs from its pin"));
    pins.set(1,pin("overture_extract_receipt",extractionReceipt));
    checkpoint(preparedReceipt,prepared);
    assertTrue(assertThrows(IOException.class,()->PublicRender.plan(request)).getMessage().contains("global Overture"));
  }

  private static ObjectNode pin(String role, Path path) throws Exception {
    return object().put("role",role).put("path",path.toString()).put("bytes",Files.size(path)).put("sha256",sha(path));
  }

  @Test @EnabledOnOs(OS.MAC)
  void macOsCanPlanButRejectsProductionBeforeLaunchingTheWorker() throws Exception {
    var request=request(Path.of("src/test/resources/fixtures/complete-reserve.osm.pbf").toRealPath());
    request.set("bounds",JSON.valueToTree(List.of(17.4,58.7,18.9,59.8)));
    request.putArray("layers").add("park_polygon");
    Path work=Path.of(request.path("workDirectory").asText());
    var plan=PublicRender.run(request);
    assertFalse(Files.exists(work));

    Path launchRequest=temporary.toRealPath().resolve("mac-render.json");
    publish(launchRequest,request.put("planOnly",false));
    var error=assertThrows(IOException.class,()->RbtCli.main(new String[]{"render","--request",launchRequest.toString()}));
    assertEquals("Qualified native workers require Windows x64",error.getMessage());
    assertTrue(same(plan,read(work.resolve("render-plan.json"))));
    for (String file : List.of("supervision", "source.mbtiles", "output.pmtiles", "render-result.json")) {
      assertFalse(Files.exists(work.resolve(file)),file);
    }
  }

  @Test void managedScratchPolicyIsBoundToPlanWithoutCreatingRoots() throws Exception {
    var request=request();Path root=temporary.toRealPath();
    var policy=request.putObject("scratchVolumes").put("schema",ManagedScratchVolumes.SCHEMA);
    policy.putObject("node").put("root",root.resolve("absent/node").toString()).put("capacityBytes",MIB).put("minimumFreeBytes",0);
    policy.putObject("join").put("root",root.resolve("absent/join").toString()).put("capacityBytes",MIB).put("minimumFreeBytes",0);
    var plan=PublicRender.run(request);
    assertTrue(same(policy,plan.path("scratchVolumes")));
    assertFalse(Files.exists(root.resolve("absent")));
    ((ObjectNode)policy.path("node")).put("root",request.path("context").asText());
    assertThrows(IOException.class,()->PublicRender.run(request));
  }

  private ObjectNode request() throws Exception {
    Path input=temporary.toRealPath().resolve("candidate.osm.pbf");
    Files.writeString(input,"planning identity fixture");
    return request(input);
  }

  private static ObjectNode planetRequest(ObjectNode request) throws Exception {
    Path receipt=Path.of(text(request,"osmReceipt"));
    var osm=(ObjectNode)read(receipt);
    osm.put("status","verified-planet-source").putObject("import").put("scope","planet");
    checkpoint(receipt,osm);
    request.remove("bounds");
    return request.put("scope","planet");
  }

  private ObjectNode request(Path input) throws Exception {
    Path root=temporary.toRealPath(),context=Files.createDirectory(root.resolve("context"));
    for(String name:List.of("config/layer-contract.json","config/toolchain-lock.json","config/source-credits.json",
        "vendor/rbt-schema-provenance.json","vendor/rbt-schema/import/osm/aerialway_linestring.yml",
        "vendor/rbt-schema/import/imposm_base.yml")){
      Path file=context.resolve(name);
      Files.createDirectories(file.getParent());
      Files.copy(Path.of(name),file);
    }
    Path receipt=root.resolve("selected-osm.json");
    ObjectNode record=object().put("schema","bst.rbt.osm-import/v1").put("status","complete")
       .put("path",input.toString()).put("bytes",Files.size(input)).put("sha256",sha(input));
    record.putObject("validation").put("full_parse",true);
    record.putObject("import").put("scope","regional");
    record.set("source_stamp",JSON.valueToTree(SourceAcquisitionSupport.identity(input)));
    publish(receipt,record);
    ObjectNode request=object().put("schema","bst.rbt.render/v1").put("scope","country").put("planOnly",true)
      .put("context",context.toString()).put("workDirectory",root.resolve("work").toString()).put("osmReceipt",receipt.toString())
      .put("memoryMiB",1024).put("heapMiB",512).put("maximumArchiveBytes",MIB)
      .put("scratchBytes",MIB).put("minimumFreeBytes",0);
    request.putArray("bounds").add(-127.5).add(26.0).add(-56.0).add(52.0);
    request.putArray("layers").add("barrier_line");
    return request;
  }
}
