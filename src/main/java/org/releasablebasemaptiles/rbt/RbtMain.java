package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.Planetiler;
import com.onthegomap.planetiler.config.Arguments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class RbtMain {
  private RbtMain() {}

  static int nativeVertexBudget(com.onthegomap.planetiler.config.Arguments args) {
    return args.getInteger("geometry_native_max_vertices", "Maximum vertices per native geometry request",
      args.getInteger("max_cluster_vertices", "Maximum union input vertices", 2_000_000));
  }
  static int landcoverVertexBudget(Arguments args, int maxClusterVertices) {
    int vertices = args.getInteger("max_landcover_cluster_vertices",
      "Maximum vertices in a landcover union before partitioning is required", maxClusterVertices);
    if (vertices < 1) throw new IllegalArgumentException("Positive landcover union vertex budget required");
    return vertices;
  }
  public static void main(String[] argv) throws Exception {
    Instant started = Instant.now();
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(Map.of());
    Arguments args = Arguments.fromArgsOrConfigFile(argv).withDefault("minzoom", 0).withDefault("maxzoom", 13)
      .withDefault("tile_format", "mvt");
    String sourceGeometryPolicy=args.getString("source_geometry_policy","Source polygon handling: strict or repair","repair");
    if(!Set.of("strict","repair").contains(sourceGeometryPolicy))throw new IllegalArgumentException("Unknown source geometry policy");
    int maximumUnusable=args.getInteger("maximum_unusable_source_polygons","Finite complete-source omission budget",10000);
    int maximumPartial=args.getInteger("maximum_partial_source_polygons","Finite partial source polygon budget",10000);
    long maximumSourceJournal=args.getLong("maximum_source_geometry_journal_bytes","Finite complete source-outcome journal budget",64L*1024*1024);
    try(var sourceMode=SourcePolygonPolicy.bindMode(sourceGeometryPolicy,maximumPartial)) {
    String jtsGraphKeys = JtsGraphKeys.configure(args);
    String legacyWorkers=args.getString("geometry_native_workers",
      "Process-wide native union/repair workers, each capped at 2 GiB; an explicit value keeps legacy scheduling",null);
    int nativeWorkers=legacyWorkers==null?LandcoverWorkerBudget.DEFAULT_SOURCE_WORKERS:Integer.parseInt(legacyWorkers);
    if(nativeWorkers<1||nativeWorkers>8)throw new IllegalArgumentException("Native geometry workers must be 1..8");
    System.setProperty("rbt.geometry_native_workers",Integer.toString(nativeWorkers));
    boolean javaWorkers = org.releasablebasemaptiles.rbt.geometry.JavaWorkerRuntime.enabled();
    if (!javaWorkers) System.setProperty("rbt.geometry_mixed_helper_sha256",sha256(Path.of("scripts/geometry-kernel-worker.py")));
    System.setProperty("rbt.geometry_native_vertices",Integer.toString(nativeVertexBudget(args)));
    String nodeCoordinates = args.getString("node_coordinates","OSM node coordinate storage: imposm or planetiler","imposm");
    if (!java.util.List.of("imposm","planetiler").contains(nodeCoordinates)) throw new IllegalArgumentException("Unknown OSM coordinate mode: " + nodeCoordinates);
    System.setProperty("rbt.node_coordinates",nodeCoordinates);
    try (var coordinateMode = com.onthegomap.planetiler.RbtNodeCoordinates.bind(nodeCoordinates)) {
    String multipolygonSegments = args.getString("multipolygon_segments","OSM segment joining pilot: planetiler, imposm-duplicates or imposm","planetiler");
    if (!java.util.Set.of("planetiler","imposm-duplicates","imposm","imposm-recovery").contains(multipolygonSegments)) throw new IllegalArgumentException("Unknown multipolygon segment mode");
    System.setProperty("rbt.multipolygon_segments",multipolygonSegments);
    String polygonRepairOrder=args.getString("polygon_repair_order","Polygon repair ordering: planetiler or experimental canonical","planetiler");
    if(!Set.of("planetiler","canonical").contains(polygonRepairOrder))throw new IllegalArgumentException("Unknown polygon repair order: "+polygonRepairOrder);
    System.setProperty("rbt.canonical_polygon_repair",Boolean.toString(polygonRepairOrder.equals("canonical")));
    String polygonGrid=args.getString("polygon_grid","Polygon renderer grid: planetiler or experimental tippecanoe","planetiler");
    if(!Set.of("planetiler","tippecanoe").contains(polygonGrid))throw new IllegalArgumentException("Unknown polygon renderer grid");
    System.setProperty("rbt.polygon_grid",polygonGrid);
    String pointGrid=args.getString("point_grid","Point renderer grid: planetiler or experimental tippecanoe","planetiler");
    if(!Set.of("planetiler","tippecanoe").contains(pointGrid))throw new IllegalArgumentException("Unknown point grid mode");
    System.setProperty("rbt.point_grid",pointGrid);
    String militaryGrid=args.getString("military_grid","Military-only polygon/point grid: planetiler or tippecanoe","planetiler");
    if(!Set.of("planetiler","tippecanoe").contains(militaryGrid))throw new IllegalArgumentException("Unknown military-only grid");
    System.setProperty("rbt.military_grid",militaryGrid);
    String militaryLabels=args.getString("military_labels","Military label fidelity: planetiler or opt-in tippecanoe","planetiler");
    if(!Set.of("planetiler","tippecanoe").contains(militaryLabels)||militaryLabels.equals("tippecanoe")&&!pointGrid.equals("tippecanoe")&&!militaryGrid.equals("tippecanoe"))throw new IllegalArgumentException("Original military labels require a global or military-only Tippecanoe point grid");
    System.setProperty("rbt.military_labels",militaryLabels);
    String pointPlacement=args.getString("point_placement","Polygon label placement: planetiler or experimental imposm node-lattice recovery","planetiler");
    if(!Set.of("planetiler","imposm").contains(pointPlacement))throw new IllegalArgumentException("Unknown point placement mode");
    if(pointPlacement.equals("imposm")&&!nodeCoordinates.equals("imposm"))throw new IllegalArgumentException("Imposm point placement requires --node-coordinates=imposm");
    System.setProperty("rbt.point_placement",pointPlacement);
    String tinyPolygons=args.getString("tiny_polygon_reduction","Tiny-polygon pilot: off, cemeteries, landcover or military","off");
    if(!Set.of("off","cemeteries","landcover","military").contains(tinyPolygons))throw new IllegalArgumentException("Unknown tiny-polygon pilot mode");
    if((tinyPolygons.equals("landcover")||tinyPolygons.equals("military")&&!militaryGrid.equals("tippecanoe"))&&!polygonGrid.equals("tippecanoe"))throw new IllegalArgumentException("Reduction pilot requires its global or military-only Tippecanoe polygon grid");
    System.setProperty("rbt.tiny_polygon_reduction",tinyPolygons);
    String militaryCleaner=args.getString("military_cleaner","Military cleanup: jts or opt-in pinned original wagyu","jts");
    if(!Set.of("jts","wagyu").contains(militaryCleaner)||militaryCleaner.equals("wagyu")&&!tinyPolygons.equals("military"))throw new IllegalArgumentException("Wagyu cleanup requires --tiny-polygon-reduction=military");
    System.setProperty("rbt.military_cleaner",militaryCleaner);
    if(!javaWorkers && militaryCleaner.equals("wagyu"))System.setProperty("rbt.geometry_wagyu_helper_sha256",sha256(Path.of("scripts/geometry-kernel-wagyu-worker.py")));
    else System.clearProperty("rbt.geometry_wagyu_helper_sha256");
    org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.reset();
    String landcoverSimplifier=args.getString("landcover_simplifier","Land-cover VW implementation: jts, heap or experimental postgis","jts");
    if(!Set.of("jts","heap","postgis").contains(landcoverSimplifier))throw new IllegalArgumentException("Unknown land-cover simplifier");
    System.setProperty("rbt.landcover_simplifier",landcoverSimplifier);
    org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.reset();
    boolean nativeRepair=args.getBoolean("native_polygon_repair","Enable experimental GEOS fallback after JTS grid-union failure",false);
    System.setProperty("rbt.native_polygon_repair",Boolean.toString(nativeRepair));
    System.setProperty("rbt.geometry_python",args.getString("geometry_python","Pinned GDAL Python interpreter for optional GEOS repair",org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.defaultPython()));
    System.setProperty("rbt.geometry_repair_directory",args.getString("geometry_repair_directory","Generated optional native-repair evidence directory","test-output/geometry-repairs"));
    org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.reset();
    if(nativeRepair && !javaWorkers){
      if(!Files.isRegularFile(Path.of(System.getProperty("rbt.geometry_python"))))throw new IllegalArgumentException("Initialize the pinned GIS environment before native polygon repair");
      System.setProperty("rbt.native_repair_helper_sha256",sha256(Path.of("scripts/repair-coalesced.py")));
    }else System.clearProperty("rbt.native_repair_helper_sha256");
    Path fixture = Path.of(args.getString("fixture", "Optional raw-tag GeoJSON fixture", ""));
    boolean fixtureMode = !fixture.toString().isEmpty();
    Set<String> enabled = Arrays.stream(args.getString("layers", "Explicit development layer subset", String.join(",", RbtProfile.IMPLEMENTED.stream().sorted().toList())).split(",")).map(String::trim).collect(Collectors.toSet());
    args=GebcoBathymetryInputs.resolveSelection(args,!fixtureMode&&enabled.contains("bathymetry_polygon"));
    boolean staticGebcoOnly=!fixtureMode&&enabled.equals(Set.of("bathymetry_polygon"))&&GebcoBathymetryInputs.requested(args);
    Path input = staticGebcoOnly?Path.of(args.getString("gebco_manifest","Qualified static GEBCO artifact",null)):
      fixtureMode ? fixture : Path.of(args.getString("osm_path", "Local OSM PBF input", "test-data/extracts/stockholm.osm.pbf"));
    Path requestedOutput=Path.of(args.getString("output","Candidate PMTiles or explicit MBTiles output","test-output/candidates/stockholm-pilot.pmtiles"));
    boolean directPmtiles=requestedOutput.toString().endsWith(".pmtiles");
    Path output=directPmtiles?canonicalDestination(requestedOutput):requestedOutput;
    String checkpointPath=args.getString("rbt_render_checkpoint","Owned sorted-feature checkpoint directory","");
    String checkpointMode=args.getString("rbt_render_checkpoint_mode","Checkpoint mode: create, resume or auto","create");
    String expectedCheckpointSeal=args.getString("rbt_render_checkpoint_seal_sha256","Expected checkpoint seal digest on resume","");
    if (!expectedCheckpointSeal.isEmpty() && (!expectedCheckpointSeal.matches("[0-9a-f]{64}") || !checkpointMode.equals("resume")))
      throw new IllegalArgumentException("Expected checkpoint seal digest requires explicit resume mode");
    if (args.getBoolean("reuse_featuredb","Use only a verified RBT checkpoint to reuse sorted features",false) ||
        checkpointPath.isBlank() && !checkpointMode.equals("create") ||
        !checkpointPath.isBlank() && (!directPmtiles || !args.getString("temp_features","Checkpoint owns SDK feature storage","").isBlank()))
      throw new IllegalArgumentException("Use an owned direct PMTiles checkpoint instead of raw feature DB reuse");
    if (!checkpointPath.isBlank() && (args.getBoolean("free_osm_after_read","Preserve OSM when checkpointing",false) ||
        args.getBoolean("free_overture_after_read","Preserve Overture when checkpointing",false)))
      throw new IllegalArgumentException("Checkpoint inputs must remain available for resumed verification");
    long maximumPmtiles=args.getLong("rbt_pmtiles_maximum_bytes","Maximum direct PMTiles archive bytes",1L<<40);
    long minimumPmtilesFree=args.getLong("rbt_pmtiles_minimum_free_bytes","Minimum free bytes on direct PMTiles volume",1L<<30);
    String publicPlanSha=args.getString("rbt_public_render_plan_sha256","Bound public direct PMTiles render plan SHA-256","");
    if (!directPmtiles && !publicPlanSha.isEmpty()) throw new IllegalArgumentException("Public render plan digest requires direct PMTiles");
    if(GebcoBathymetryInputs.requested(args))args=GebcoBathymetryMain.withLocalOutput(args,output);
    args = args.withDefault("tmpdir", Path.of("test-output/tmp", output.getFileName() + ".work-" + java.util.UUID.randomUUID()).toString());
    protectInputs(input, output);
    if (!Files.isRegularFile(input)) throw new IllegalArgumentException("Input is missing/not finalized: " + input);
    String osmReceiptArg = args.getString("osm_receipt", "Explicit verified local OSM source receipt", "");
    boolean explicitOsmReceipt = !osmReceiptArg.isEmpty();
    boolean staticGebcoCoverage = staticGebcoOnly && explicitOsmReceipt;
    Path inputManifest = explicitOsmReceipt ? Path.of(osmReceiptArg) : Path.of(input + ".source.json");
    Path osmReceiptInput = input;
    if (staticGebcoCoverage) {
      String coveragePbf = args.getString("osm_path", "Explicit OSM coverage file for the render request", "");
      if (coveragePbf.isBlank()) throw new IllegalArgumentException("An OSM coverage receipt requires an explicit --osm-path");
      osmReceiptInput = Path.of(coveragePbf);
      protectInputs(osmReceiptInput, output);
      protectInputs(inputManifest, output);
    }
    String damContext=args.getString("dam_context","Optional verified complete dam-target dependency index","");
    try (var checkpoint = RenderCheckpoint.open(checkpointPath,checkpointMode,
           Path.of(args.getString("tmpdir","SDK scratch directory","")),input,output,args.getString("bounds","Explicit checkpoint bounds",""));
         var direct = directPmtiles ? DirectTileArchive.bind(output,maximumPmtiles,minimumPmtilesFree,publicPlanSha) : null;
         var sourceGuard = explicitOsmReceipt || !damContext.isEmpty()
           ? new SourceAcquisitionSupport.SourceGuard(osmReceiptInput) : null;
         var receiptGuard = explicitOsmReceipt ? new SourceAcquisitionSupport.SourceGuard(inputManifest) : null) {
    com.fasterxml.jackson.databind.JsonNode sourceState = null;
    String verifiedOsmSha = null;
    if (explicitOsmReceipt) {
      if (fixtureMode) throw new IllegalArgumentException("An OSM receipt requires OSM input");
      Path buildManifest = Path.of(output + ".build.json");
      if (Files.exists(buildManifest) && Files.isSameFile(buildManifest, inputManifest))
        throw new IllegalArgumentException("Build manifest destination aliases the OSM receipt");
      if (staticGebcoCoverage && Files.exists(buildManifest) && Files.isSameFile(buildManifest, osmReceiptInput))
        throw new IllegalArgumentException("Build manifest destination aliases the OSM coverage file");
      sourceState = verifiedOsmReceipt(osmReceiptInput, inputManifest);
      verifiedOsmSha = sourceState.path("sha256").asText();
    }
    if (!fixtureMode && !staticGebcoOnly && input.toString().replace('\\', '/').contains("test-data/extracts/")) {
      if (sourceState == null && Files.isRegularFile(inputManifest)) sourceState = new ObjectMapper().readTree(inputManifest.toFile());
      if (sourceState == null || !"complete".equals(sourceState.path("status").asText())) throw new IllegalArgumentException("Extract has no completed provenance: " + input);
    }
    boolean readOsm=!fixtureMode && !staticGebcoOnly && !enabled.equals(Set.of("building_polygon"));
    if(readOsm && (sourceState != null || Files.isRegularFile(inputManifest))) {
      if (sourceState == null) sourceState = new ObjectMapper().readTree(inputManifest.toFile());
      validateSourceSelection(sourceState,enabled,args.getInteger("maxzoom","Maximum output zoom",13));
      if (!explicitOsmReceipt && sourceState.has("sourceSelection")) {
        verifiedOsmSha = sha256(input);
        if (!verifiedOsmSha.equals(sourceState.path("sha256").asText()))
          throw new IllegalArgumentException("Selected-source extract changed since preparation");
      }
    }
    var contract = new LayerContract(Path.of(args.getString("contract", "Layer contract", "config/layer-contract.json")));
    String expectedMappingBaseSha=args.getString("rbt_osm_mapping_base_sha256","Reviewed Imposm base mapping SHA-256","");
    var mappings = new OsmMappings(Path.of(args.getString("osm_mapping", "Pinned OSM mapping folder", "vendor/rbt-schema/import/osm")),
      args.getString("tag_compatibility", "Imposm tag retention: reference-2026-09 or upstream", OsmMappings.REFERENCE_TAGS),
      expectedMappingBaseSha);
    var profile = new RbtProfile(contract, mappings, enabled);
    String buildingArea=args.getString("building_area","Raw building area calculator: java or optional pinned proj","java");
    if(!Set.of("java","proj").contains(buildingArea))throw new IllegalArgumentException("Unknown building area calculator: "+buildingArea);
    if(buildingArea.equals("proj") && (!enabled.contains("building_polygon")||!args.getString("buildings_mode","Building source mode","prepared").equals("raw")))throw new IllegalArgumentException("PROJ area mode requires raw building inputs");
    if(args.getString("buildings_mode","Building source mode","prepared").equals("raw"))profile.setBuildingSelectionBounds(args.bounds("bounds","Exact raw building selection bounds"));
    String selectionFile=args.getString("building_selection_file","Frozen owned-building source rectangles","");
    BuildingSelection buildingSelection=null;
    if(!selectionFile.isEmpty()) {
      if(fixtureMode||!enabled.equals(Set.of("building_polygon")))throw new IllegalArgumentException("Owned building selections require a building-only source build");
      buildingSelection=BuildingSelection.load(Path.of(selectionFile));profile.setBuildingSelectionGeometry(buildingSelection.geometry());
    }
    profile.setOutputZoomRange(args.getInteger("minzoom","Minimum output zoom",0),args.getInteger("maxzoom","Maximum output zoom",13));
    profile.setPointOrder(args.getString("point_order","Point ordering: tippecanoe or planetiler","tippecanoe"));
    profile.setLineOrder(args.getString("line_order","Line ordering: tippecanoe or planetiler","tippecanoe"));
    // Production outcomes are classified by geometry, never by PBF hash or feature ID.
    profile.setSourceExceptions(Map.of());
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(Map.of());
    var nga = fixtureMode ? null : NgaRenderSources.resolve(args, enabled);
    boolean ngaDegraded = nga != null && !nga.affectedLayers().isEmpty();
    if (ngaDegraded) {
      profile.setNgaAffectedLayers(nga.affectedLayers());
      nga.affectedLayers().forEach((layer, effect) -> System.err.println("WARNING: NGA " + layer + ": " + effect));
    }
    Path joinRoot = Path.of(args.getString("tmpdir", "Temporary working directory", "test-output/tmp"));
    protectTemporaryDirectory(joinRoot, input, output);
    if (staticGebcoCoverage) {
      protectTemporaryDirectory(joinRoot, osmReceiptInput, output);
      protectTemporaryDirectory(joinRoot, inputManifest, output);
    }
    // Planetiler clears its own temp directory at run startup. Keep the already-open
    // source-join database outside that managed directory on Windows and Unix alike.
    String joinScratchArg=args.getString("rbt_join_scratch_dir","Optional managed owned join scratch directory","");
    Path joinDatabase;
    if (joinScratchArg.isBlank()) joinDatabase=joinRoot.resolveSibling(joinRoot.getFileName()+".rbt-joins-"+java.util.UUID.randomUUID()+".sqlite");
    else {
      Path joinScratch=ManagedScratchVolumes.physical(Path.of(joinScratchArg));
      protectTemporaryDirectory(joinScratch,input,output);
      if(staticGebcoCoverage){protectTemporaryDirectory(joinScratch,osmReceiptInput,output);protectTemporaryDirectory(joinScratch,inputManifest,output);}
      if(joinScratch.startsWith(joinRoot)||joinRoot.startsWith(joinScratch))throw new IllegalArgumentException("Join scratch must be outside SDK-cleared scratch");
      Files.createDirectories(joinScratch);
      joinDatabase=joinScratch.resolve("j.sqlite");
    }
    boolean landcoverCellPartition=args.getBoolean("landcover_cell_partition","Enable experimental envelope partition of oversized land-cover cells; geometry acceptance pending",false);
    String landcoverUnion=args.getString("landcover_union","Land-cover whole-group union kernel: jts or experimental geos","jts");
    if (!Set.of("jts","geos").contains(landcoverUnion) || landcoverCellPartition && landcoverUnion.equals("geos")) throw new IllegalArgumentException("Select JTS with optional partition, or whole-group GEOS");
    if (!javaWorkers && (landcoverUnion.equals("geos") || landcoverSimplifier.equals("postgis") || militaryCleaner.equals("wagyu"))) {
      System.setProperty("rbt.landcover_union_helper_sha256",sha256(Path.of("scripts/landcover-union-worker.py")));
      System.setProperty("rbt.landcover_memory_helper_sha256",sha256(Path.of("scripts/lib/native_memory.py")));
    } else { System.clearProperty("rbt.landcover_union_helper_sha256"); System.clearProperty("rbt.landcover_memory_helper_sha256"); }
    String waterUnion=args.getString("water_union","Water union kernel: jts or whole GEOS for components above 2M raw vertices","jts");
    if(!Set.of("jts","geos-oversized").contains(waterUnion))throw new IllegalArgumentException("Unknown water kernel");
    System.setProperty("rbt.water_union",waterUnion);
    int waterUnionThreads=args.getInteger("water_union_threads","Bounded water union workers; 1 selects the serial SDK union",Math.min(8,Runtime.getRuntime().availableProcessors()));
    int waterConnectivityThreads=args.getInteger("water_connectivity_threads","Bounded water connectivity workers (1..64); defaults to water union workers",waterUnionThreads);
    int joinThreads=args.getInteger("join_threads","Bounded deferred geometry compute workers",Math.min(8,Runtime.getRuntime().availableProcessors()));
    if(joinThreads<1||joinThreads>64)throw new IllegalArgumentException("Join workers must be 1..64");
    boolean geosLandcover = enabled.contains("landcover_polygon") && landcoverUnion.equals("geos");
    String workerOverride = args.getString("landcover_native_workers",
      "Native workers for the GEOS landcover phase (auto by default, 1..8 when set)",null);
    Integer explicitLandcoverWorkers = workerOverride == null ? null : Integer.valueOf(workerOverride);
    if (explicitLandcoverWorkers != null && !geosLandcover)
      throw new IllegalArgumentException("--landcover-native-workers requires enabled GEOS landcover");
    boolean adaptiveLandcover = geosLandcover && (legacyWorkers == null || explicitLandcoverWorkers != null);
    int finishRenderThreads=args.getInteger("finish_render_threads","Parallel clipping/simplification after source joins",joinThreads);
    profile.setFinishRenderThreads(finishRenderThreads);
    System.clearProperty(org.releasablebasemaptiles.rbt.geometry.NativeWaterUnion.MEMORY_PROPERTY);
    boolean plannedNativeGeometry = enabled.contains("landcover_polygon")&&(landcoverUnion.equals("geos")||landcoverSimplifier.equals("postgis"))
      || militaryCleaner.equals("wagyu") || waterUnion.equals("geos-oversized");
    Long sharedWorkerMemoryMiB = javaWorkers && (plannedNativeGeometry || nativeRepair)
      ? org.releasablebasemaptiles.rbt.geometry.JavaWorkerRuntime.linuxWorkerGroupMemoryMiB() : null;
    boolean checkSharedWorkerGroup = sharedWorkerMemoryMiB != null;
    long allowance = plannedNativeGeometry || checkSharedWorkerGroup ?
      Math.multiplyExact(args.getLong("geometry_job_memory_mib","Aggregate job planning limit; heap plus native workers and 2-GiB overhead must fit",32768),1024L*1024) : 0;
    if (checkSharedWorkerGroup) org.releasablebasemaptiles.rbt.geometry.JavaWorkerRuntime.requireLinuxWorkerGroupAtMost(allowance);
    if(plannedNativeGeometry) {
      if (javaWorkers && Boolean.getBoolean("rbt.distribution.bound") && System.getProperty("os.name").startsWith("Windows")
          && System.getProperty("rbt.geodesic_config") == null)
        throw WindowsExternalGis.missingRuntime();
      var operatingSystem = (com.sun.management.OperatingSystemMXBean)
        java.lang.management.ManagementFactory.getOperatingSystemMXBean();
      long heap = Runtime.getRuntime().maxMemory();
      boolean nativeWater = waterUnion.equals("geos-oversized");
      boolean wagyu = militaryCleaner.equals("wagyu");
      boolean postgis = landcoverSimplifier.equals("postgis");
      long reserved;
      if (adaptiveLandcover) {
        int sourceWorkers = wagyu ? nativeWorkers + (postgis && nativeWorkers == 1 ? 1 : 0) : postgis ? nativeWorkers : 0;
        long effectiveMemory = Math.min(allowance, operatingSystem.getTotalMemorySize());
        if (heap + LandcoverWorkerBudget.sourcePhaseBytes(sourceWorkers, nativeWater) > effectiveMemory)
          throw new IllegalArgumentException("Heap plus ingestion and water reservations exceed geometry job planning budget");
        int processors = Runtime.getRuntime().availableProcessors();
        int renderThreads = args.getInteger("threads","Planetiler render threads",processors);
        int landcoverWorkers = LandcoverWorkerBudget.select(effectiveMemory, heap, processors, renderThreads, joinThreads, explicitLandcoverWorkers);
        profile.setLandcoverNativeWorkers(landcoverWorkers);
        reserved = heap + LandcoverWorkerBudget.sourcePhaseBytes(sourceWorkers, false);
      } else {
        long nativeAllowance=wagyu?nativeWorkers*LandcoverWorkerBudget.WORKER_BYTES:0;
        // The legacy serial reference retains separate union and MakeValid workers.
        nativeAllowance+=wagyu&&nativeWorkers>1?0:nativeGeometryReservation(nativeWorkers,landcoverUnion.equals("geos"),postgis);
        reserved=heap+nativeAllowance+LandcoverWorkerBudget.OVERHEAD_BYTES;
      }
      if(reserved>allowance)
        throw new IllegalArgumentException("Heap plus shared native-worker reservations exceed geometry job planning budget");
      if (nativeWater) {
        long available = Math.min(allowance, operatingSystem.getTotalMemorySize()) - reserved;
        long waterMemory = org.releasablebasemaptiles.rbt.geometry.NativeWaterUnion.memoryBudget(available, javaWorkers);
        // Linux workers validate the shared cgroup ceiling, which covers the
        // producer and all workers. The available headroom is a separate check.
        if (sharedWorkerMemoryMiB != null) waterMemory = Math.multiplyExact(sharedWorkerMemoryMiB, 1024L*1024);
        System.setProperty(org.releasablebasemaptiles.rbt.geometry.NativeWaterUnion.MEMORY_PROPERTY, Long.toString(waterMemory));
      }
    }
    int maxClusterVertices = args.getInteger("max_cluster_vertices", "Maximum vertices in water and river unions and default maximum for landcover", 2_000_000);
    int maxLandcoverClusterVertices = landcoverVertexBudget(args,maxClusterVertices);
    profile.enableGeometryJoins(joinDatabase, args.getInteger("max_join_records", "Geometry join record budget (connectivity uses 4 bytes per ID)", 100_000_000), maxClusterVertices,maxLandcoverClusterVertices,landcoverCellPartition,landcoverUnion,waterUnionThreads,joinThreads,waterConnectivityThreads);
    profile.setDamDependencyBudget(args.getLong("max_dam_dependency_records","Regional dam dependency record budget; planet requires selective dependency preparation",5_000_000));
    if(!damContext.isEmpty()) {
      if(!readOsm || enabled.stream().noneMatch(Set.of("dam_polygon","dam_line","dam_label")::contains))throw new IllegalArgumentException("Dam context requires OSM input and enabled dam layers");
      if (verifiedOsmSha == null) verifiedOsmSha = sha256(input);
      var identity=DamContextIdentity.create(verifiedOsmSha,Path.of(args.getString("osm_mapping","Pinned OSM mapping folder","vendor/rbt-schema/import/osm")),mappings.compatibility(),nodeCoordinates,jtsGraphKeys);
      profile.setDamDependencyIndex(org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.open(Path.of(damContext),identity));
    }
    if (!fixtureMode && (enabled.contains("airport_label") || enabled.contains("heliport_point"))) {
      var airports = org.releasablebasemaptiles.rbt.sources.AirportData.load(RbtSources.preparedSource("ourairports_airports"), enabled.contains("airport_label") ? RbtSources.preparedSource("ourairports_runways") : null);
      profile.setAirportData(airports,new org.releasablebasemaptiles.rbt.layers.AirportRules(Path.of("config/runway-surfaces.json")),args.getInteger("max_airport_matches","Airport join tuple budget",1_000_000));
    }
    Arguments checkpointArguments=args;
    if (checkpoint!=null) args=checkpoint.sdkArguments(args);
    Path sdkOutput=direct==null?output:direct.candidate();
    if (direct!=null) args=GebcoBathymetryMain.withLocalOutput(args,sdkOutput).withDefault("layer_stats",
      com.onthegomap.planetiler.util.TileSizeStats.getDefaultLayerstatsPath(output.toAbsolutePath()).toString());
    var planetiler = Planetiler.create(args).setProfile(profile);
    profile.setStats(planetiler.stats());
    java.util.List<Map<String,Object>> auxiliaryInputs;
    try {
      if (nga != null && nga.places() != null) {
        profile.setPlaces(nga.places().load(RbtSources.selectedSource("natural_earth_10m")));
      }
      auxiliaryInputs = fixtureMode ? java.util.List.<Map<String,Object>>of() :
        RbtSources.registerResolved(planetiler, enabled, args, contract, profile, nga);
    }
    catch(Exception failure) {try{profile.closeLookups();}catch(Exception close){failure.addSuppressed(close);}throw failure;}
    com.fasterxml.jackson.databind.JsonNode resumedEvidence=null;
    if (checkpoint!=null) {
      var dependencies=checkpointDependencies(checkpointArguments,auxiliaryInputs,profile,damContext);
      String knownCheckpointSourceSha=verifiedOsmSha;
      var identity=checkpoint.fingerprint(checkpointArguments,input,inputManifest,dependencies,publicPlanSha,knownCheckpointSourceSha);
      if (checkpoint.resuming()) {
        checkpoint.verifyResume(identity,expectedCheckpointSeal);
        resumedEvidence=checkpoint.evidence();
      }
      var guardedSelection=buildingSelection;
      direct.beforeArchive(() -> {
        if (sourceGuard!=null) sourceGuard.recheck();
        if (receiptGuard!=null) receiptGuard.recheck();
        if (!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(identity.path("source"),
            new ObjectMapper().valueToTree(RenderCheckpoint.pinInput(input,knownCheckpointSourceSha==null))))
          throw new java.io.IOException("Render checkpoint source changed");
        checkpoint.beforeArchive(identity,() -> {
          RawBuildingInputs.verifyUnchanged(auxiliaryInputs);
          profile.verifyNativeBuildingArea();profile.verifyDamDependencyIndex();profile.verifyGebco();
          if (guardedSelection!=null) guardedSelection.verifyUnchanged();
          if (!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(identity.path("dependencies"),
              new ObjectMapper().valueToTree(checkpointDependencies(checkpointArguments,auxiliaryInputs,profile,damContext))))
            throw new java.io.IOException("Render checkpoint dependencies changed during source rendering");
          return checkpointEvidence(profile,planetiler,sourceGeometryPolicy,enabled,buildingArea,
            checkpointArguments.getString("buildings_mode","Building source mode","prepared"),militaryCleaner);
        });
        return Map.of();
      });
    }
    if (fixtureMode) planetiler.addGeoJsonSource("osm", input);
    else if(readOsm)planetiler.addOsmSource("osm", input);
    try {
      if(resumedEvidence==null&&readOsm&&sourceGeometryPolicy.equals("repair")) {
        profile.setSourcePolygonPolicy(new SourcePolygonPolicy(output,maximumUnusable,maximumPartial,maximumSourceJournal));
        if(sourceState==null&&Files.size(input)>256L*1024*1024)throw new IllegalArgumentException("Large repair-policy sources require the bound acquisition/preparation receipt");
        String inputIdentity=verifiedOsmSha!=null?verifiedOsmSha:
          sourceState==null?sha256(input):sourceState.path("sha256").asText();
        profile.sourcePolygonPolicy().bindProvenance(input,inputIdentity,System.getProperty("rbt.profile.sha256","in-process-test-classpath"));
      }
      if(resumedEvidence==null&&buildingArea.equals("proj"))profile.enableNativeBuildingArea();
      planetiler.setOutput(sdkOutput).run();
      if(profile.sourcePolygonPolicy()!=null)profile.sourcePolygonPolicy().requireComplete();
      RawBuildingInputs.verifyUnchanged(auxiliaryInputs);profile.verifyNativeBuildingArea();profile.verifyDamDependencyIndex();profile.verifyGebco();
      if(buildingSelection!=null)buildingSelection.verifyUnchanged();
    }
    finally { try{profile.closeLookups();}finally{org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.close();} }
    Map<String, Object> manifest = new LinkedHashMap<>();
    var partialSourceGeometry=com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot();
    boolean unreviewedPartial=hasUnreviewedPartial(profile,partialSourceGeometry);
    var geometryErrors=new java.util.TreeMap<String,Long>();
    var classified=new java.util.TreeMap<String,Long>();
    if (resumedEvidence!=null) {
      mergeCounts(geometryErrors,resumedEvidence.path("geometryDiagnostics"));
      mergeCounts(classified,resumedEvidence.path("classifiedSdkLosses"));
    } else if (profile.sourcePolygonPolicy()!=null) classified.putAll(profile.sourcePolygonPolicy().classifiedSdkLosses());
    planetiler.stats().dataErrors().forEach((key,value)->geometryErrors.merge(key,value.longValue(),Math::addExact));
    var sdkGeometryLosses=SdkGeometryLosses.from(geometryErrors,classified);
    long sdkGeometryFailureCount=sdkGeometryLosses.values().stream().mapToLong(Long::longValue).sum();
    String status=profile.processingFailures()!=0?"rejected-processing-failures":sdkGeometryFailureCount!=0?"rejected-sdk-geometry-failures":unreviewedPartial?"rejected-partial-source-review":ngaDegraded?"partial-nga-outage":"partial-development";
    manifest.put("status",status);manifest.put("sdkGeometryFailures",sdkGeometryLosses);manifest.put("sdkGeometryFailureCount",sdkGeometryFailureCount);manifest.put("startedUtc", started.toString()); manifest.put("completedUtc", Instant.now().toString());
    manifest.put("input", input.toAbsolutePath().toString()); manifest.put("inputBytes", Files.size(input));
    manifest.put("auxiliaryInputs", auxiliaryInputs);
    if (ngaDegraded) manifest.put("ngaAffectedLayers", nga.affectedLayers());
    if(profile.gebcoProvenance()!=null) {manifest.put("bathymetry",profile.gebcoProvenance());manifest.put("bathymetryIntegerDiagnostics",profile.gebcoDiagnostics());}
    manifest.put("osmPbfSourceRead",readOsm);
    if(staticGebcoOnly)manifest.put("inputKind","qualified-static-GEBCO-artifact");
    if(readOsm && sourceState != null) {
      manifest.put("osmSourceManifestSha256",sha256(inputManifest));
      manifest.put("osmSourceSha256",sourceState.path("sha256").asText());
      manifest.put("osmSourceSelection",sourceState.path("sourceSelection"));
      if(sourceState.has("parentSourceSha256"))manifest.put("osmParentSourceSha256",sourceState.path("parentSourceSha256").asText());
    }
    if(buildingSelection!=null)manifest.put("buildingSelection",buildingSelection.provenance());
    manifest.put("rawBuildingArea",args.getString("buildings_mode","Building source mode","prepared").equals("raw")?profile.nativeBuildingAreaProvenance():Map.of("mode",enabled.contains("building_polygon")?"prepared-source-attribute":"not-enabled"));
    manifest.put("output", output.toAbsolutePath().toString());
    manifest.put("outputBytes", Files.size(sdkOutput));
    Map<String,Object> directIdentity = null;
    if (direct != null) {
      directIdentity=direct.verifiedIdentity();
      manifest.put("outputSha256",sha256(sdkOutput));
      if (!directIdentity.equals(direct.verifiedIdentity())) throw new java.io.IOException("Direct PMTiles changed while hashing");
      manifest.put("outputFileIdentity",directIdentity);
      manifest.put("directPmtiles",direct.receipt());
    }
    manifest.put("enabledLayers", enabled.stream().sorted().toList()); manifest.put("knownGaps", profile.extraArchiveMetadata().get("rbt:known_gaps"));
    manifest.put("tagCompatibility", mappings.compatibility());
    if(!expectedMappingBaseSha.isEmpty())manifest.put("osmMappingBaseSha256",expectedMappingBaseSha);
    manifest.put("nodeCoordinates",nodeCoordinates);
    manifest.put("multipolygonSegments",multipolygonSegments);
    manifest.put("polygonRepairOrder",polygonRepairOrder);
    manifest.put("jtsGraphKeys",jtsGraphKeys);
    manifest.put("polygonGrid",polygonGrid);
    manifest.put("pointGrid",pointGrid);
    manifest.put("pointPlacement",pointPlacement);
    manifest.put("tinyPolygonReduction",tinyPolygons);
    manifest.put("militaryCleaner",militaryCleaner);
    manifest.put("militaryLabels",militaryLabels);
    manifest.put("militaryGrid",militaryGrid);
    if(militaryCleaner.equals("wagyu")) {
      Path wagyuLock=Path.of(System.getProperty("rbt.wagyu_config","config/wagyu-kernel.json"));
      manifest.put("wagyuKernelLock",new ObjectMapper().readTree(wagyuLock.toFile()));
      manifest.put("wagyuKernelLockSha256",sha256(wagyuLock));
    }
    manifest.put("landcoverSimplifier",landcoverSimplifier);
    manifest.put("landcoverSourceRepair",org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.diagnostics());
    manifest.put("tinyPolygonDiagnostics",org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.diagnostics());
    manifest.put("nativePolygonRepair",nativeRepair);
    manifest.put("landcoverCellPartition",landcoverCellPartition);
    manifest.put("landcoverUnion",landcoverUnion);
    manifest.put("waterUnionKernel",waterUnion);
    manifest.put("maxClusterVertices",maxClusterVertices);
    manifest.put("maxLandcoverClusterVertices",maxLandcoverClusterVertices);
    manifest.put("joinThreads",joinThreads);manifest.put("finishRenderThreads",finishRenderThreads);manifest.put("geometryNativeWorkers",nativeWorkers);
    if (geosLandcover) manifest.put("landcoverNativeWorkers",org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.landcoverWorkerCount());
    manifest.put("nativeGeometryPool",org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.diagnostics());
    manifest.put("nativePolygonRepairEvidence",org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.records());
    manifest.put("pointOrder",profile.pointOrder());
    manifest.put("lineOrder",profile.lineOrder());
    manifest.put("tileSimplificationPixels",RbtProfile.SIMPLIFICATION_PIXELS);
    if (nga != null && nga.places() != null && nga.places().indexReceipt() != null) manifest.put("ngaPlaceIndex", nga.places().indexReceipt());
    manifest.put("processingFailures", profile.processingFailures()); manifest.put("failureExamples", profile.failureExamples());
    manifest.put("diagnosedSourceGeometryFailures", profile.diagnosedSourceFailures());
    manifest.put("partialSourceGeometryAudit",partialSourceGeometry);
    manifest.put("sourceGeometryPolicy",profile.sourcePolygonPolicy()==null?Map.of("policy",sourceGeometryPolicy,"osmAuditRequired",false):profile.sourcePolygonPolicy().report());
    manifest.put("sourceGeometryPolicyMode",sourceGeometryPolicy);
    manifest.put("partialSourceGeometryPolicy",sourceGeometryPolicy.equals("repair")?
      "Preserve reference-qualified Imposm geometry with complete source-reference checks and a conserved typed outcome journal; no per-input relation-ID reviews. Reference and full archive qualification remain required.":
      "Strict mode rejects unclassified partial geometry without input-hash or feature-ID waivers.");
    var deferred=new ObjectMapper().valueToTree(profile.deferredDiagnostics());
    var nativeUnion=deferred.path("landcover").path("nativeUnion");
    if(nativeUnion.path("mode").asText().equals("shared-native-pool")) {
      ((com.fasterxml.jackson.databind.node.ObjectNode)nativeUnion).set("pool",
        new ObjectMapper().valueToTree(org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.diagnostics()));
    }
    manifest.put("deferredGeometry", deferred);
    manifest.put("sourceExceptionPolicy", "generic-geometry-no-id-review/v2");
    manifest.put("geometryDiagnostics",geometryErrors);
    if (checkpoint!=null) {
      manifest.put("renderCheckpoint",checkpoint.report());
      var saved=checkpoint.evidence();
      if (resumedEvidence!=null) {
        for (String key : Set.of("bathymetryIntegerDiagnostics","rawBuildingArea","processingFailures",
            "failureExamples","diagnosedSourceGeometryFailures","partialSourceGeometryAudit","deferredGeometry"))
          if (saved.has(key)) manifest.put(key,saved.path(key));
        manifest.put("sourceGeometryPolicy",restoreCheckpointPolicy(output,saved));
      }
      manifest.put("landcoverSourceRepair",saved.path("landcoverSourceRepair"));
      manifest.put("nativeGeometryPool",militaryCleaner.equals("wagyu")
        ?Map.of("sourcePhase",saved.path("nativeGeometryPool"),"archivePhase",org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.diagnostics())
        :saved.path("nativeGeometryPool"));
      if (geosLandcover) manifest.put("landcoverNativeWorkers",saved.path("landcoverNativeWorkers"));
    }
    manifest.put("javaVersion", System.getProperty("java.version")); manifest.put("maximumHeapBytes", Runtime.getRuntime().maxMemory());
    manifest.put("profileArtifactSha256",System.getProperty("rbt.profile.sha256","in-process-test-classpath"));
    manifest.put("profileArtifactPath",System.getProperty("rbt.profile.path","in-process-test-classpath"));
    manifest.put("profileSourceRevision",System.getProperty("rbt.profile.revision","in-process-test-classpath"));
    manifest.put("commandArguments", Arrays.asList(argv));
    manifest.put("toolchainLockSha256", sha256(Path.of("config/toolchain-lock.json")));
    manifest.put("contractSha256", sha256(Path.of("config/layer-contract.json")));
    manifest.put("sourceCreditsSha256", sha256(Path.of("config/source-credits.json")));
    manifest.put("rbtRuleProvenanceSha256", sha256(Path.of("vendor/rbt-schema-provenance.json")));
    if (sourceState != null) manifest.put("inputProvenance", sourceState);
    else if (Files.isRegularFile(inputManifest)) manifest.put("inputProvenance", new ObjectMapper().readValue(inputManifest.toFile(), Map.class));
    Path riverCheck = Path.of(input + ".river-check.json");
    if (readOsm && Files.isRegularFile(riverCheck)) {
      var context = new ObjectMapper().readValue(riverCheck.toFile(),Map.class);
      String digest = sourceGuard != null && verifiedOsmSha != null ? verifiedOsmSha : sha256(input);
      if (!digest.equals(context.get("inputSha256"))) throw new IllegalArgumentException("River context check belongs to a different input: " + riverCheck);
      manifest.put("riverRelationContext",context);
    }
    if (sourceGuard != null) sourceGuard.recheck();
    if (receiptGuard != null) receiptGuard.recheck();
    Path manifestPath=Path.of(output+".build.json");
    var manifestWriter=new ObjectMapper().writerWithDefaultPrettyPrinter();
    if (direct == null) manifestWriter.writeValue(manifestPath.toFile(),manifest);
    else try (var manifestStream=Files.newOutputStream(manifestPath,java.nio.file.StandardOpenOption.CREATE_NEW)) {
      manifestWriter.writeValue(manifestStream,manifest);
    }
    if (profile.processingFailures() != 0) throw new IllegalStateException("Candidate rejected: " + profile.processingFailures() + " feature processing failures; inspect build manifest");
    if(sdkGeometryFailureCount!=0)throw new IllegalStateException("Candidate rejected: "+sdkGeometryFailureCount+" SDK geometry catch-and-omit failures; inspect sdkGeometryFailures");
    if(unreviewedPartial)throw new IllegalStateException("Candidate rejected: unreviewed partial source rings; inspect partialSourceGeometryAudit in build manifest");
    if (direct != null) direct.publish(directIdentity);
    if (checkpoint!=null && publicPlanSha.isEmpty()) checkpoint.retire();
    }
    }
    }
  }
  private static Map<String,Object> checkpointDependencies(Arguments args,java.util.List<Map<String,Object>> auxiliary,
      RbtProfile profile,String damContext) throws Exception {
    var pins=new LinkedHashMap<String,Object>();
    pins.put("auxiliary",auxiliary);
    var auxiliaryFiles=new java.util.ArrayList<Map<String,Object>>();
    for (var item:auxiliary) for (String key:Set.of("path","provenanceFile")) {
      if (item.get(key) instanceof String name && Files.isRegularFile(Path.of(name)))
        auxiliaryFiles.add(RenderCheckpoint.pinInput(Path.of(name),true));
    }
    auxiliaryFiles.sort(java.util.Comparator.comparing(value->value.get("path").toString()));
    pins.put("auxiliaryFiles",auxiliaryFiles);
    if(profile.gebcoProvenance()!=null) pins.put("bathymetry",profile.gebcoProvenance());
    var files=new java.util.TreeSet<Path>();
    files.add(Path.of(args.getString("contract","Layer contract","config/layer-contract.json")));
    files.add(Path.of("config/toolchain-lock.json"));
    files.add(Path.of("config/source-credits.json"));
    files.add(Path.of("vendor/rbt-schema-provenance.json"));
    for (String arg : Set.of("building_selection_file","gebco_manifest"))
      if (!args.getString(arg,"Checkpoint dependency","").isBlank()) files.add(Path.of(args.getString(arg,"Checkpoint dependency","")));
    if(!damContext.isBlank()) files.add(Path.of(damContext));
    var mappingDirectory=Path.of(args.getString("osm_mapping","Pinned OSM mapping folder","vendor/rbt-schema/import/osm"));
    try(var paths=Files.list(mappingDirectory)) { paths.filter(Files::isRegularFile).filter(path->path.toString().endsWith(".yml")).forEach(files::add); }
    Path baseMapping=mappingDirectory.resolveSibling("imposm_base.yml");
    if (Files.isRegularFile(baseMapping)) files.add(baseMapping);
    var digestList=new java.util.ArrayList<Map<String,Object>>();
    for(Path file:files) digestList.add(RenderCheckpoint.pinInput(file,true));
    pins.put("files",digestList);
    return pins;
  }

  private static boolean hasUnreviewedPartial(RbtProfile profile,java.util.List<Map<String,Object>> partial) {
    return partial.stream().anyMatch(row->!Boolean.TRUE.equals(row.get("reviewed")) &&
      (profile.sourcePolygonPolicy()==null||!profile.sourcePolygonPolicy().acceptsPartial(row)));
  }

  private static void mergeCounts(Map<String,Long> output,com.fasterxml.jackson.databind.JsonNode counters) {
    counters.properties().forEach(entry->output.merge(entry.getKey(),entry.getValue().longValue(),Math::addExact));
  }

  private static Map<String,Object> checkpointEvidence(RbtProfile profile,Planetiler planetiler,String sourcePolicy,
      Set<String> enabled,String buildingArea,String buildingsMode,String militaryCleaner) throws Exception {
    var partial=com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot();
    var policy=profile.sourcePolygonPolicy();
    var classified=policy==null?Map.<String,Long>of():policy.classifiedSdkLosses();
    var counters=new java.util.TreeMap<>(planetiler.stats().dataErrors());
    if (profile.processingFailures()!=0 || hasUnreviewedPartial(profile,partial) ||
        !SdkGeometryLosses.from(counters,classified).isEmpty())
      throw new java.io.IOException("Cannot seal a checkpoint with unresolved source or rendering failures");
    var result=new LinkedHashMap<String,Object>();
    if (policy!=null) {
      policy.requireComplete();
      var report=policy.report();
      result.put("sourceGeometryPolicy",report);
      result.put("sourceEvidenceFiles",java.util.List.of(RenderCheckpoint.pinEvidence(Path.of(report.get("journal").toString())),
        RenderCheckpoint.pinEvidence(Path.of(report.get("summary").toString()))));
    } else result.put("sourceGeometryPolicy",Map.of("policy",sourcePolicy,"osmAuditRequired",false));
    result.put("partialSourceGeometryAudit",partial);
    result.put("classifiedSdkLosses",classified);
    result.put("geometryDiagnostics",counters);
    result.put("processingFailures",profile.processingFailures());
    result.put("failureExamples",profile.failureExamples());
    result.put("diagnosedSourceGeometryFailures",profile.diagnosedSourceFailures());
    if (profile.gebcoProvenance()!=null) result.put("bathymetryIntegerDiagnostics",profile.gebcoDiagnostics());
    result.put("rawBuildingArea",buildingsMode.equals("raw")?profile.nativeBuildingAreaProvenance():
      Map.of("mode",enabled.contains("building_polygon")?"prepared-source-attribute":"not-enabled"));
    int landcoverWorkers=org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.landcoverWorkerCount();
    org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.close();
    var nativePool=org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.diagnostics();
    var deferred=new ObjectMapper().valueToTree(profile.deferredDiagnostics());
    var nativeUnion=deferred.path("landcover").path("nativeUnion");
    if (nativeUnion.path("mode").asText().equals("shared-native-pool"))
      ((com.fasterxml.jackson.databind.node.ObjectNode)nativeUnion).set("pool",new ObjectMapper().valueToTree(nativePool));
    result.put("deferredGeometry",deferred);
    result.put("landcoverSourceRepair",org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.diagnostics());
    result.put("nativeGeometryPool",nativePool);
    result.put("landcoverNativeWorkers",landcoverWorkers);
    if (militaryCleaner.equals("wagyu")) org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.reset();
    return result;
  }

  private static Object restoreCheckpointPolicy(Path output,com.fasterxml.jackson.databind.JsonNode evidence) throws Exception {
    var policy=evidence.path("sourceGeometryPolicy");
    if (!policy.path("osmAuditRequired").asBoolean(policy.path("sourceStageSealed").asBoolean())) return policy;
    var files=evidence.path("sourceEvidenceFiles");
    return SourcePolygonPolicy.restoreCheckpointEvidence(output,policy,
      Path.of(files.path(0).path("path").asText()),Path.of(files.path(1).path("path").asText()));
  }

  static long nativeGeometryReservation(int workers,boolean union,boolean sourceRepair) {
    if(workers<1||workers>8)throw new IllegalArgumentException("Native geometry workers must be 1..8");
    // The serial reference retains the original separate union and MakeValid
    // services. They execute serially but both processes remain resident.
    int processes=!union&&!sourceRepair?0:workers==1?(union?1:0)+(sourceRepair?1:0):workers;
    return processes*2L*1024*1024*1024;
  }

  private static String sha256(Path file) throws Exception {
    var digest = java.security.MessageDigest.getInstance("SHA-256");
    try (var stream = Files.newInputStream(file)) { byte[] buffer = new byte[1024 * 1024]; int n; while ((n = stream.read(buffer)) >= 0) digest.update(buffer, 0, n); }
    return java.util.HexFormat.of().formatHex(digest.digest());
  }
  static com.fasterxml.jackson.databind.JsonNode verifiedOsmReceipt(Path input, Path receipt) throws Exception {
    var state = org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(receipt);
    if (!Set.of("complete", "verified-planet-source").contains(state.path("status").asText()) ||
        !state.path("path").isTextual() || !Files.isSameFile(input, Path.of(state.path("path").asText())) ||
        Files.size(input) != state.path("bytes").asLong(-1) ||
        !SourceAcquisitionSupport.verifiedDigest(input, state).equals(state.path("sha256").asText())) {
      throw new IllegalArgumentException("Explicit OSM receipt differs from the selected input");
    }
    return state;
  }
  static void validateSourceSelection(com.fasterxml.jackson.databind.JsonNode state,Set<String> enabled,int maximumZoom) {
    if(!state.has("sourceSelection"))return;
    var selection=state.path("sourceSelection");var allowed=new java.util.HashSet<String>();
    selection.path("completeLayers").forEach(layer->allowed.add(layer.asText()));
    if(maximumZoom<=selection.path("auxiliaryOnlyMaxzoom").asInt(-1))selection.path("auxiliaryOnlyLayers").forEach(layer->allowed.add(layer.asText()));
    if(!allowed.containsAll(enabled))throw new IllegalArgumentException("OSM extract does not support these layers/zooms; inspect sourceSelection and use a complete OSM source");
  }

  static void protectInputs(Path input, Path output) throws Exception {
    Path target = canonicalDestination(output);
    Path data = canonicalDestination(Path.of("test-data"));
    if (target.startsWith(data)) throw new IllegalArgumentException("Candidate output must not overwrite test-data/reference assets");
    if (Files.exists(target) && Files.exists(input) && Files.isSameFile(target, input)) throw new IllegalArgumentException("Output is an input file");
    for (String protectedFile : new String[]{"test-data/tileserver-gl/data/RBT.mbtiles", "test-data/tileserver-gl/data/TERRAIN.mbtiles"}) {
      Path reference = Path.of(protectedFile);
      if (Files.exists(target) && Files.exists(reference) && Files.isSameFile(target, reference)) throw new IllegalArgumentException("Output aliases a reference file");
    }
    if (!target.toString().endsWith(".mbtiles") && !target.toString().endsWith(".pmtiles"))
      throw new IllegalArgumentException("Use a .pmtiles or .mbtiles output path");
  }

  private static Path canonicalDestination(Path path) throws Exception {
    Path absolute = path.toAbsolutePath().normalize(), existing = absolute;
    var suffix = new java.util.ArrayDeque<Path>();
    while (!Files.exists(existing)) { suffix.addFirst(existing.getFileName()); existing = existing.getParent(); }
    Path result = existing.toRealPath();
    for (Path component : suffix) result = result.resolve(component);
    return result;
  }

  static void protectTemporaryDirectory(Path temporary, Path input, Path output) throws Exception {
    Path root = canonicalDestination(temporary);
    if (root.startsWith(canonicalDestination(Path.of("test-data"))) || canonicalDestination(input).startsWith(root) || canonicalDestination(output).startsWith(root)) throw new IllegalArgumentException("Temporary directory overlaps input/reference/output paths");
    if (Files.exists(root)) {
      if (!Files.isDirectory(root)) throw new IllegalArgumentException("Temporary path is not a directory");
      try (var entries = Files.list(root)) {
        if (entries.findAny().isPresent()) throw new IllegalArgumentException("Temporary directory must be fresh or empty; no existing files were removed: " + root);
      }
    }
  }
}
