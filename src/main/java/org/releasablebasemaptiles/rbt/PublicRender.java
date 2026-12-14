package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.locationtech.jts.geom.Envelope;

/** Public local-input render, with an inspectable plan and an explicit archive acceptance receipt. */
public final class PublicRender {
  private static final String SCHEMA = "bst.rbt.render/v1";
  private static final double MAX_LATITUDE = 85.0511287798066;

  private PublicRender() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage: render --request REQUEST.json");
    Path request = Path.of(args[1]).toRealPath();
    System.out.println(JSON.writeValueAsString(run(JSON.readTree(readBytes(request, 4 * MIB)))));
  }

  static ObjectNode run(JsonNode request) throws Exception {
    return withPlan(request, (selection, guards) -> run(request, selection, guards));
  }

  private static ObjectNode run(JsonNode request, Plan selection, SourceGuards guards) throws Exception {
    boolean planOnly = selection.planOnly();
    Path work = selection.work();
    if (planOnly) {
      if (request.has("planOutput")) publishOnce(destination(request, "planOutput"), selection.document());
      return selection.document();
    }

    Files.createDirectories(work);
    require(work.equals(work.toRealPath()), "Render work directory must be a physical path");
    Path requestPath = child(work, "render-plan.json");
    Path acceptedPath = child(work, "render-result.json");
    try (var lock = new Locked(child(work, "render.lock"))) {
      if (!Files.exists(requestPath, LinkOption.NOFOLLOW_LINKS)) {
        try (var entries = Files.list(work)) {
          require(entries.allMatch(path -> path.getFileName().toString().equals("render.lock")),
              "Use an empty render work directory");
        }
      }
      publishOnce(requestPath, selection.document());
      boolean pmtiles=selection.format().equals("pmtiles");
      if (pmtiles) require(selection.planSha().equals(sha(JSON.writeValueAsBytes(read(requestPath)))),
          "Existing public render plan encoding differs. Use a fresh work directory");
      Path archive = child(work, "output."+selection.format());
      Path buildPath=child(work,"output."+selection.format()+".build.json");
      var step=selection.document().path("steps").get(0);
      boolean checkpoint=step.has("renderCheckpoint");
      Path producerReceipt=child(work,"supervision/steps/"+step.path("id").asText()+"/accepted.json");
      Path qaPath = child(work, "archive-validation.json");
      String scope=selection.scope().equals("planet") ? "planet" : "regional";
      JsonNode render=selection.document().path("render");
      String tagCompatibility=render.path("tagCompatibility").asText();
      if (Files.exists(acceptedPath, LinkOption.NOFOLLOW_LINKS)) {
        ObjectNode result = (ObjectNode) read(acceptedPath);
        require(selection.planSha().equals(result.path("planSha256").asText())
            && selection.verificationMode().equals(result.path("verificationMode").asText())
            && selection.format().equals(result.path("format").asText())
            && selection.scope().equals(result.path("scope").asText())
            && archive.toString().equals(result.path("archive").path("path").asText())
            && SourceAcquisitionSupport.matchesIdentity(archive, result.path("archive").path("fileIdentity"))
            && sha(qaPath).equals(result.path("validation").path("sha256").asText())
            && sha(buildPath).equals(result.path("build").path("sha256").asText()),
            "Accepted render archive or its validation changed");
        var build=read(buildPath);
        requireTagCompatibility(build,render);
        var qa=read(qaPath);
        require(tagCompatibility.equals(qa.path("producerProof").path("tagCompatibility").textValue()),
            "Accepted archive validation does not bind the reviewed tagCompatibility");
        requireVerificationEvidence(qa,selection.verificationMode(),scope,selection.planSha(),selection.osmSha(),
          selection.document().path("render").path("osmReceiptSha256").asText(),sha(buildPath));
        if (pmtiles || selection.verificationMode().equals("deep"))
          require(result.path("archive").path("sha256").asText().matches("[0-9a-f]{64}")
            && result.path("archive").path("sha256").equals(qa.path("archiveSha256")),
            "Accepted archive digest binding changed");
        ProducerRun.verifyAcceptedInputs(producerReceipt,step.path("inputs"));
        ProducerRun.verifyAcceptedOutputs(producerReceipt,step.path("outputs"),sha(requestPath));
        if (checkpoint) ManagedRenderCheckpoint.retireAccepted(producerReceipt,build);
        System.out.println("REUSE render-result");
        return result;
      }
      ProducerRun.run(requestPath);
      guards.recheck();

      JsonNode build = JSON.readTree(readBytes(buildPath,16*MIB));
      requireTagCompatibility(build,render);
      String mode=selection.verificationMode();
      require(selection.osmSha().equals(build.path("inputProvenance").path("sha256").asText()),
          "Producer did not record the selected OSM import or extract receipt");
      var qa = JSON.<ObjectNode>valueToTree(pmtiles
          ? DirectPmtilesValidation.verifyProducer(archive,buildPath,selection.layers(),scope,mode,selection.contract(),
              selection.allowNgaPartial(),selection.planSha(),render.path("coverage").path("bounds"),tagCompatibility,
              selection.verificationWorkers())
          : verifyMbtiles(archive,buildPath,selection,scope,step.path("threads").asInt(1)));
      String receiptSha=selection.document().path("render").path("osmReceiptSha256").asText();
      String buildSha=sha(buildPath);
      qa.putObject("producerProof").put("renderPlanSha256",selection.planSha())
        .put("osmSourceSha256",selection.osmSha()).put("osmReceiptSha256",receiptSha).put("buildSha256",buildSha)
        .put("tagCompatibility",tagCompatibility);
      try {
        requireVerificationEvidence(qa,mode,scope,selection.planSha(),selection.osmSha(),receiptSha,buildSha);
      } catch (IOException rejection) {
        if (mode.equals("deep")) recordRejectedDeepVerification(work,qa,rejection);
        throw rejection;
      }
      require(Files.size(archive) <= selection.maximumArchiveBytes(), "Archive exceeds maximumArchiveBytes");
      ProducerRun.verifyAcceptedOutputs(producerReceipt,step.path("outputs"),sha(requestPath));

      checkpoint(qaPath, qa);
      String status = build.path("status").asText().equals("partial-nga-outage") ? "partial-nga-outage" : "complete";
      ObjectNode result = object().put("schema", "bst.rbt.render-result/v1").put("status", status)
          .put("scope", selection.scope()).put("format", selection.format()).put("planSha256", selection.planSha())
          .put("verificationMode",mode)
          .put("completedUtc", Instant.now().toString());
      result.set("coverage", selection.document().path("render").path("coverage"));
      var archiveResult=result.putObject("archive").put("path",archive.toString()).put("bytes",Files.size(archive));
      if (qa.has("archiveSha256")) archiveResult.put("sha256",qa.path("archiveSha256").asText());
      archiveResult.set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(archive)));
      result.set("build", PrepareSourceReaders.pin(buildPath));
      result.set("validation", PrepareSourceReaders.pin(qaPath));
      if (checkpoint) result.set("renderCheckpoint",build.path("renderCheckpoint"));
      if (status.equals("partial-nga-outage")) result.set("ngaAffectedLayers", build.path("ngaAffectedLayers"));
      guards.recheck();
      publish(acceptedPath, result);
      if (checkpoint) ManagedRenderCheckpoint.retireAccepted(producerReceipt,build);
      return result;
    }
  }

  private static void recordRejectedDeepVerification(Path work,JsonNode qa,IOException rejection) {
    try {
      String attemptId=java.util.UUID.randomUUID().toString();
      Path attempt=Files.createDirectory(child(work,"archive-validation-rejected-"+attemptId));
      Path diagnostic=child(attempt,"diagnostic.json");
      var evidence=object().put("schema","bst.rbt.render-qa-rejection/v1").put("status","rejected")
        .put("attemptId",attemptId).put("completedUtc",Instant.now().toString())
        .put("reason",rejection.getMessage());
      evidence.set("audit",qa);
      checkpoint(diagnostic,evidence);
      System.err.println("Rejected deep archive audit: "+diagnostic);
    } catch (Exception evidenceFailure) {
      rejection.addSuppressed(evidenceFailure);
    }
  }

  private static void requireTagCompatibility(JsonNode build, JsonNode render) throws IOException {
    String mode=render.path("tagCompatibility").asText();
    require(mode.equals(build.path("tagCompatibility").textValue()),
        "Producer tagCompatibility differs from the reviewed render plan (" + mode + ")");
    require(render.path("osmMappingBaseSha256").equals(build.path("osmMappingBaseSha256")),
        "Producer Imposm base mapping digest differs from the reviewed render plan");
  }

  private static java.util.Map<String,Object> verifyMbtiles(Path archive,Path build,Plan selection,String scope,int threads) throws Exception {
    var before=SourceAcquisitionSupport.identity(archive);
    var routine=ValidateArchive.routine(archive,selection.contract(),selection.layers(),build,scope,false,selection.allowNgaPartial());
    if (selection.verificationMode().equals("routine")) return routine;
    require("pass".equals(routine.get("status")),"Producer MBTiles metadata or sampled validation failed");
    var deep=ValidateArchive.scan(archive,selection.contract(),false,Math.min(8,threads),"physical",selection.layers());
    deep.put("verificationMode","deep");
    deep.put("archiveSha256",sha(archive));
    deep.put("coverage",java.util.Map.of("metadata",true,"producerCompletion",true,"sourceScope",scope,
      "fullTileDecode",true,"fullArchiveHash",true));
    require(before.equals(SourceAcquisitionSupport.identity(archive)),"Archive changed during producer MBTiles verification");
    return deep;
  }

  static void requireVerificationEvidence(JsonNode qa,String mode,String scope,String planSha,String osmSha,
      String receiptSha,String buildSha) throws IOException {
    boolean deep=mode.equals("deep");
    var coverage=qa.path("coverage");
    var proof=qa.path("producerProof");
    require(qa.path("status").asText().equals("pass") && mode.equals(qa.path("verificationMode").asText()) &&
      qa.path("errors").isIntegralNumber() && qa.path("errors").asLong()==0 &&
      qa.path(deep?"tiles":"sampledTiles").asLong()>0 && coverage.path("metadata").asBoolean() &&
      coverage.path("producerCompletion").asBoolean() && scope.equals(coverage.path("sourceScope").asText()) &&
      coverage.path("fullTileDecode").isBoolean() && coverage.path("fullTileDecode").booleanValue()==deep &&
      coverage.path("fullArchiveHash").isBoolean() && coverage.path("fullArchiveHash").booleanValue()==deep &&
      (!deep || qa.path("archiveSha256").asText().matches("[0-9a-f]{64}")) &&
      planSha.equals(proof.path("renderPlanSha256").asText()) && osmSha.equals(proof.path("osmSourceSha256").asText()) &&
      receiptSha.equals(proof.path("osmReceiptSha256").asText()) && buildSha.equals(proof.path("buildSha256").asText()),
      "Public render archive validation or its producer evidence differs from the selected verification mode");
  }

  record Plan(ObjectNode document, Path work, String osmSha, String planSha,
              String scope, String format, String verificationMode, int verificationWorkers,
              LayerContract contract, Set<String> layers, boolean planOnly,
              boolean allowNgaPartial, long maximumArchiveBytes) {}

  private record SourceGuards(SourceAcquisitionSupport.SourceGuard osm, SourceAcquisitionSupport.SourceGuard receipt) {
    void recheck() throws Exception {
      osm.recheck();
      receipt.recheck();
    }
  }

  static Plan plan(JsonNode request) throws Exception {
    return withPlan(request, (selection, guards) -> selection);
  }

  @FunctionalInterface
  private interface PlanConsumer<T> {
    T accept(Plan selection, SourceGuards guards) throws Exception;
  }

  private static <T> T withPlan(JsonNode request, PlanConsumer<T> consumer) throws Exception {
    Path receiptPath = physicalFile(request, "osmReceipt", true);
    try (var receiptGuard = new SourceAcquisitionSupport.SourceGuard(receiptPath)) {
      byte[] receiptBytes = readBytes(receiptPath, 16 * MIB);
      JsonNode receipt = JSON.readTree(receiptBytes);
      Path osm = physicalFile(receipt, "path", true);
      try (var sourceGuard = new SourceAcquisitionSupport.SourceGuard(osm)) {
        Plan selection = plan(request, receiptPath, receipt, sha(receiptBytes), osm);
        var guards = new SourceGuards(sourceGuard, receiptGuard);
        guards.recheck();
        return consumer.accept(selection, guards);
      }
    }
  }

  private static Plan plan(JsonNode request, Path receiptPath, JsonNode receipt, String receiptSha, Path osm)
      throws Exception {
    require(SCHEMA.equals(text(request, "schema")), "Versioned render request required");
    String scope = text(request, "scope");
    require(Set.of("country", "planet").contains(scope), "Render scope must be country or planet");
    String format = request.path("format").asText("pmtiles");
    require(Set.of("mbtiles", "pmtiles").contains(format), "Render format must be mbtiles or pmtiles");
    require(!request.has("verificationMode") || request.path("verificationMode").isTextual(),
      "Render verificationMode must be routine or deep");
    String verificationMode=request.path("verificationMode").asText("routine");
    require(Set.of("routine","deep").contains(verificationMode),"Render verificationMode must be routine or deep");
    boolean explicitVerificationWorkers=request.has("verificationWorkers");
    require(!explicitVerificationWorkers || format.equals("pmtiles") && verificationMode.equals("deep"),
      "Render verificationWorkers requires deep PMTiles verification");
    int verificationWorkers=(int)integer(request,"verificationWorkers",
      format.equals("pmtiles") ? DirectPmtilesValidation.defaultWorkers(scope,verificationMode) : 1,
      1,DirectPmtilesValidation.MAX_DEEP_WORKERS);
    String tagCompatibility=request.has("tagCompatibility") ? request.path("tagCompatibility").textValue() : OsmMappings.UPSTREAM_TAGS;
    require(OsmMappings.supportsTagCompatibility(tagCompatibility),
        "Render tagCompatibility must be upstream or reference-2026-09");
    boolean planet = scope.equals("planet");
    boolean checkpoint=booleanOption(request,"renderCheckpoint",planet && format.equals("pmtiles"));
    require(!checkpoint || format.equals("pmtiles"),"Render checkpoints require PMTiles output");
    boolean joinProgress=booleanOption(request,"joinProgress",false);
    boolean planOnly = booleanOption(request, "planOnly", false);
    require(planOnly || !request.has("planOutput"), "planOutput requires planOnly");
    List<Double> bounds = bounds(request.path("bounds"), planet);
    Path context = physicalFile(request, "context", false);
    Path work = destination(request, "workDirectory");
    require(!context.startsWith(work) && !work.startsWith(context.resolve("test-data")) &&
        !work.startsWith(context.resolve("config")) && !work.startsWith(context.resolve("vendor")) &&
        !work.startsWith(context.resolve(".rbt-runtime")), "Render work directory overlaps context inputs");
    String sourceSchema = receipt.path("schema").asText();
    require((planet ? sourceSchema.equals("bst.rbt.osm-import/v1")
        : Set.of("bst.rbt.osm-import/v1", "bst.rbt.osm-extract/v1").contains(sourceSchema))
        && receipt.path("status").asText().equals(planet ? "verified-planet-source" : "complete")
        && receipt.path("validation").path("full_parse").asBoolean(),
        "Use an import-osm receipt for this scope, or an extract-osm receipt for country");
    require(!sourceSchema.equals("bst.rbt.osm-import/v1") ||
        receipt.path("import").path("scope").asText().equals(planet ? "planet" : "regional"),
        "OSM import scope differs from the render scope");
    String osmSha = text(receipt, "sha256");
    JsonNode osmStamp = receipt.path("source_stamp");
    require(osmSha.matches("[a-f0-9]{64}") && Files.size(osm) == receipt.path("bytes").asLong(-1)
        && SourceAcquisitionSupport.matchesIdentity(osm, osmStamp), "OSM content identity differs from its receipt");
    require(!osm.startsWith(work) && !receiptPath.startsWith(work), "OSM inputs overlap the render work directory");

    long memory = integer(request, "memoryMiB", planet ? 32768 : 4096, 1024, ProducerRun.physicalMemoryMiB());
    int threads = (int) integer(request, "threads", Math.min(8, Runtime.getRuntime().availableProcessors()), 1, 64);
    int minzoom = (int) integer(request, "minzoom", 0, 0, 13);
    int maxzoom = (int) integer(request, "maxzoom", 13, minzoom, 13);
    boolean pmtiles=format.equals("pmtiles");
    long maximumArchive = integer(request, "maximumArchiveBytes", -1, pmtiles?DirectPmtilesFormat.PREFIX+1:4096, Long.MAX_VALUE / 8);
    long scratch = integer(request, "scratchBytes", -1, 1, Long.MAX_VALUE / 8);
    long minimumFree = integer(request, "minimumFreeBytes", -1, 0, Long.MAX_VALUE / 8);
    long required = Math.addExact(scratch, maximumArchive);
    require(ProducerRun.usableSpace(work) >= Math.addExact(required, minimumFree) || isExistingRun(work),
        "Insufficient space for declared render scratch, archive and volume reserve");
    String nga = request.path("ngaOutagePolicy").asText("strict");
    require(Set.of("strict", "allow-partial").contains(nga), "ngaOutagePolicy must be strict or allow-partial");
    var contract = new LayerContract(context.resolve("config/layer-contract.json"));
    var layers = new TreeSet<String>();
    if (!request.has("layers")) layers.addAll(contract.layers().keySet());
    else {
      require(request.path("layers").isArray(), "Render layers must be a list of IDs");
      for (JsonNode layer : request.path("layers"))
        require(layer.isTextual() && contract.layers().containsKey(layer.textValue()) && layers.add(layer.textValue()),
            "Unknown or duplicate render layer " + layer.asText());
      require(!layers.isEmpty(), "Select at least one render layer");
    }
    boolean planetWater = planet && layers.contains("water_polygon");
    boolean planetLandcover = planet && layers.contains("landcover_polygon");
    require(!request.has("landcoverNativeWorkers") || planetLandcover,
        "landcoverNativeWorkers requires planet landcover_polygon");
    Integer requestedLandcoverWorkers = request.has("landcoverNativeWorkers")
        ? (int) integer(request, "landcoverNativeWorkers", -1, 1, LandcoverWorkerBudget.MAXIMUM_WORKERS) : null;
    int landcoverJoinThreads = Math.min(threads, LandcoverWorkerBudget.MAXIMUM_WORKERS);
    require(requestedLandcoverWorkers == null || requestedLandcoverWorkers <= landcoverJoinThreads,
        "landcoverNativeWorkers cannot exceed render threads");
    int sourceWorkers = planetLandcover ? LandcoverWorkerBudget.DEFAULT_SOURCE_WORKERS : 0;
    long sourcePhase = LandcoverWorkerBudget.sourcePhaseBytes(sourceWorkers, planetWater);
    long requestedLandcoverPhase = planetLandcover
        ? LandcoverWorkerBudget.landcoverPhaseBytes(requestedLandcoverWorkers == null ? 1 : requestedLandcoverWorkers) : 0;
    long geometryReserve = planetWater || planetLandcover
        ? Math.max(sourcePhase, requestedLandcoverPhase) / LandcoverWorkerBudget.MIB : 512;
    long maximumHeap = memory - geometryReserve;
    require(maximumHeap >= 512, "Render memory cannot accommodate heap and geometry workers");
    long heap = integer(request, "heapMiB", Math.min(memory * 3 / 4, maximumHeap), 512, maximumHeap);
    int landcoverWorkers = planetLandcover ? LandcoverWorkerBudget.select(
        memory * LandcoverWorkerBudget.MIB, heap * LandcoverWorkerBudget.MIB,
        Runtime.getRuntime().availableProcessors(), threads, landcoverJoinThreads, requestedLandcoverWorkers) : 0;
    Envelope envelope = new Envelope(bounds.get(0), bounds.get(2), bounds.get(1), bounds.get(3));
    var inputs = new LinkedHashSet<Path>();
    inputs.add(osm); inputs.add(receiptPath);
    for (String file : List.of("config/layer-contract.json", "config/toolchain-lock.json", "config/source-credits.json",
        "vendor/rbt-schema-provenance.json")) inputs.add(context.resolve(file).toRealPath());
    String profileSha = packagedProfileSha256();
    var auxiliary = PublicRenderInputs.select(request, context, osm, osmSha, profileSha, layers, envelope,
        minzoom, maxzoom, planet, nga, tagCompatibility, inputs);
    Path mappings = context.resolve("vendor/rbt-schema/import/osm");
    try (var files = Files.list(mappings)) {
      for (Path mapping : files.filter(path -> path.toString().endsWith(".yml")).sorted().toList())
        inputs.add(mapping.toRealPath());
    }
    Path mappingBase = mappings.resolveSibling("imposm_base.yml");
    boolean upstreamTags=tagCompatibility.equals(OsmMappings.UPSTREAM_TAGS);
    require(!upstreamTags || Files.isRegularFile(mappingBase),
        "Upstream tag compatibility requires vendor/rbt-schema/import/imposm_base.yml");
    if (Files.isRegularFile(mappingBase)) inputs.add(mappingBase.toRealPath());
    String mappingBaseSha = upstreamTags ? sha(mappingBase) : null;
    Path riverCheck = Path.of(osm + ".river-check.json");
    if (Files.isRegularFile(riverCheck)) inputs.add(riverCheck.toRealPath());
    for (Path input : inputs) require(!input.startsWith(work), "Render work directory contains source input " + input);

    var scratchProtected = new ArrayList<Path>(inputs);
    scratchProtected.add(context);
    if (request.path("checkpoint").has("directory")) scratchProtected.add(Path.of(request.path("checkpoint").path("directory").asText()));
    ManagedScratchVolumes.validate(request.path("scratchVolumes"),work,scratchProtected,scratch,maximumArchive,minimumFree);

    Path archive = child(work, "output."+format);
    Path build = child(work, "output."+format+".build.json");
    var options = new ArrayList<>(List.of("--osm-path=" + osm, "--osm-receipt=" + receiptPath,
        "--bounds=" + String.join(",", bounds.stream().map(String::valueOf).toList()),
        "--layers=" + String.join(",", layers), "--minzoom=" + minzoom, "--maxzoom=" + maxzoom,
        "--threads=" + threads, "--output=" + archive, "--tmpdir={attemptScratch}/sdk",
        "--free-osm-after-read=false", "--free-overture-after-read=false",
        "--nga-outage-policy=" + nga, "--tag-compatibility=" + tagCompatibility));
    if (mappingBaseSha!=null) options.add("--rbt-osm-mapping-base-sha256="+mappingBaseSha);
    // ProducerRun skips accepted steps. A failed, unaccepted attempt may replace
    // only the archive reserved by the same locked public render plan.
    if (pmtiles) options.addAll(List.of("--force=true","--rbt-pmtiles-maximum-bytes="+maximumArchive,
        "--rbt-pmtiles-minimum-free-bytes="+minimumFree,"--rbt-public-render-plan-sha256={planSha256}"));
    if (checkpoint) options.addAll(List.of(ManagedRenderCheckpoint.PATH_ARG,ManagedRenderCheckpoint.MODE_ARG));
    if (planet) {
      options.add("--nodemap-type=sparsearray");
      options.add("--nodemap-storage=mmap");
      if (planetWater || layers.contains("water_line")) options.add("--max-cluster-vertices=10000000");
      if (planetWater) options.add("--water-union=geos-oversized");
      if (planetLandcover) {
        options.addAll(List.of("--landcover-union=geos", "--landcover-simplifier=postgis",
            "--max-landcover-cluster-vertices=3000000", "--geometry-native-max-vertices=3000000",
            "--landcover-native-workers=" + landcoverWorkers));
      }
      if (planetWater || planetLandcover) options.add("--geometry-job-memory-mib=" + memory);
    }
    if (request.has("maximumJoinRecords"))
      options.add("--max-join-records=" + integer(request, "maximumJoinRecords", -1, 1, Integer.MAX_VALUE));
    options.addAll(auxiliary);
    ObjectNode output = object().put("schema", "bst.java-producer-run/v1").put("context", context.toString())
        .put("work", work.resolve("supervision").toString()).put("memoryMiB", memory)
        .put("minimumFreeBytes", minimumFree);
    if (request.has("scratchVolumes")) output.set("scratchVolumes",request.path("scratchVolumes"));
    ObjectNode descriptor = output.putObject("render").put("schema", SCHEMA).put("scope", scope)
        .put("format", format).put("verificationMode",verificationMode).put("tagCompatibility",tagCompatibility)
        .put("workDirectory", work.toString()).put("osmSha256", osmSha)
        .put("osmReceiptSha256", receiptSha).put("maximumArchiveBytes", maximumArchive).put("scratchBytes", scratch)
        .put("software",profileSha == null
            ? SourceAcquisitionSupport.codeIdentity(PublicRender.class,PublicRenderInputs.class,ProducerRun.class,
                LandcoverWorkerBudget.class,DirectPmtilesValidation.class)
            : profileSha);
    if (explicitVerificationWorkers) descriptor.put("verificationWorkers",verificationWorkers);
    if (mappingBaseSha!=null) descriptor.put("osmMappingBaseSha256",mappingBaseSha);
    var coverage = descriptor.putObject("coverage").put("scope", scope)
        .put("source", planet ? "Verified whole-planet PBF" : "Caller-selected geographic extract")
        .put("geometry", "Nonwrapping Web Mercator bounds; a country boundary mask requires a prepared extract");
    coverage.set("bounds", JSON.valueToTree(bounds));
    if (planetLandcover) descriptor.putObject("landcoverWorkers")
        .put("workers", landcoverWorkers).put("sourceWorkers", sourceWorkers)
        .put("sourceAndWaterReserveMiB", sourcePhase / LandcoverWorkerBudget.MIB)
        .put("landcoverReserveMiB", LandcoverWorkerBudget.landcoverPhaseBytes(landcoverWorkers) / LandcoverWorkerBudget.MIB);
    var step = output.putArray("steps").addObject().put("id", "render-"+format).put("command", "build")
        .put("threads", threads).put("heapMiB", heap).put("ownedScratch", true);
    if (joinProgress) {
      descriptor.put("joinProgress",true);
      step.put("joinProgress",true);
    }
    if (checkpoint) {
      var policy=descriptor.putObject("checkpoint").put("schema",ManagedRenderCheckpoint.SCHEMA)
        .put("retention","after-public-acceptance");
      step.set("renderCheckpoint",policy.deepCopy());
    }
    step.set("arguments", JSON.valueToTree(options));
    step.set("inputs", JSON.valueToTree(inputs.stream().map(Path::toString).toList()));
    step.putArray("outputs").add(archive.toString()).add(build.toString());
    step.putObject("outputByteCaps").put(archive.toString(),maximumArchive).put(build.toString(),16*MIB);
    Path planOutput = request.has("planOutput") ? destination(request, "planOutput") : null;
    require(planOutput == null || !inputs.contains(planOutput) && !planOutput.startsWith(context.resolve("test-data")),
        "Plan output overlaps a source input");
    return new Plan(output, work, osmSha, sha(JSON.writeValueAsBytes(output)), scope, format, verificationMode, verificationWorkers,
        contract, Set.copyOf(layers), planOnly, nga.equals("allow-partial"), maximumArchive);
  }

  private static String packagedProfileSha256() throws Exception {
    String bound = System.getProperty("rbt.profile.sha256");
    if (bound != null) return bound;
    Path running = Path.of(PublicRender.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    return Files.isRegularFile(running) ? sha(running) : null;
  }

  private static boolean isExistingRun(Path work) throws IOException {
    return Files.isRegularFile(child(work, "render-plan.json"), LinkOption.NOFOLLOW_LINKS);
  }

  private static List<Double> bounds(JsonNode raw, boolean planet) throws IOException {
    List<Double> world = List.of(-180d, -MAX_LATITUDE, 180d, MAX_LATITUDE);
    if (planet && raw.isMissingNode()) return world;
    require(raw.isArray() && raw.size() == 4, "Expected bounds [west,south,east,north]");
    var bounds = new ArrayList<Double>(4);
    for (JsonNode coordinate : raw) {
      require(coordinate.isNumber() && Double.isFinite(coordinate.doubleValue()), "Finite numeric bounds required");
      bounds.add(coordinate.doubleValue());
    }
    require(bounds.get(0) >= -180 && bounds.get(1) >= -MAX_LATITUDE && bounds.get(2) <= 180 &&
        bounds.get(3) <= MAX_LATITUDE && bounds.get(0) < bounds.get(2) && bounds.get(1) < bounds.get(3),
        "Nonwrapping bounds within Web Mercator required");
    require(!planet || bounds.equals(world), "Planet render must use the exact world bounds");
    return bounds;
  }

  static long integer(JsonNode request, String name, long fallback, long min, long max) throws IOException {
    JsonNode value = request.path(name);
    require(value.isMissingNode() || value.isIntegralNumber() && value.canConvertToLong(), "Integer required for " + name);
    long selected = value.asLong(fallback);
    require(selected >= min && selected <= max, name + " is outside the allowed range " + min + " to " + max);
    return selected;
  }

  private static boolean booleanOption(JsonNode request, String name, boolean fallback) throws IOException {
    JsonNode value = request.path(name);
    require(value.isMissingNode() || value.isBoolean(), "Boolean required for " + name);
    return value.asBoolean(fallback);
  }

  private static Path physicalFile(JsonNode request, String name, boolean file) throws Exception {
    Path path = destination(request, name);
    require(file ? Files.isRegularFile(path) : Files.isDirectory(path), "Missing render " + name + " " + path);
    return path;
  }

  private static Path destination(JsonNode request, String name) throws Exception {
    Path path = Path.of(text(request, name));
    require(path.isAbsolute() && !path.normalize().equals(path.getRoot()) &&
        path.normalize().equals(GeneratedPaths.canonical(path)), "Absolute physical path required for " + name);
    return path.normalize();
  }

  private static void publishOnce(Path path, JsonNode document) throws Exception {
    if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
      require(same(read(path), document), "Existing render plan differs. Use a fresh destination " + path);
    } else publish(path, document);
  }
}
