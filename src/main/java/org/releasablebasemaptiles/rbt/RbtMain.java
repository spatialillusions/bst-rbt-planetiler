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
  /** Verify immutable source bytes once, retaining exact parent/type/id/message scopes. */
  static Map<Long,String> sourceReviewsForInput(com.fasterxml.jackson.databind.JsonNode config,
    Object provenanceSha, java.util.concurrent.Callable<String> actualSha) throws Exception {
    var allowed = new LinkedHashMap<Long,String>();
    String verifiedSha = null;
    for (var exception : config.path("exceptions")) {
      if (exception.path("inputSha256").asText().equals(provenanceSha) &&
          "osm".equals(exception.path("source").asText()) && "relation".equals(exception.path("type").asText())) {
        if (verifiedSha == null) verifiedSha = actualSha.call();
        if (!exception.path("inputSha256").asText().equals(verifiedSha))
          throw new IllegalArgumentException("Input changed since diagnosed source exception");
        allowed.put(exception.path("id").asLong(), exception.path("errorContains").asText());
      }
    }
    return allowed;
  }
  public static void main(String[] argv) throws Exception {
    Instant started = Instant.now();
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(Map.of());
    Arguments args = Arguments.fromArgsOrConfigFile(argv).withDefault("minzoom", 0).withDefault("maxzoom", 13)
      .withDefault("tile_format", "mvt");
    String sourceGeometryPolicy=args.getString("source_geometry_policy","Source polygon handling: strict or repair","strict");
    if(!Set.of("strict","repair").contains(sourceGeometryPolicy))throw new IllegalArgumentException("Unknown source geometry policy");
    int maximumUnusable=args.getInteger("maximum_unusable_source_polygons","Finite complete-source omission budget",10000);
    int maximumPartial=args.getInteger("maximum_partial_source_polygons","Finite partial source polygon budget",10000);
    long maximumSourceJournal=args.getLong("maximum_source_geometry_journal_bytes","Finite complete source-outcome journal budget",64L*1024*1024);
    try(var sourceMode=SourcePolygonPolicy.bindMode(sourceGeometryPolicy,maximumPartial)) {
    String jtsGraphKeys = JtsGraphKeys.configure(args);
    int nativeWorkers=args.getInteger("geometry_native_workers","Process-wide native union/repair workers, each capped at 2 GiB",2);
    if(nativeWorkers<1||nativeWorkers>8)throw new IllegalArgumentException("Native geometry workers must be 1..8");
    System.setProperty("rbt.geometry_native_workers",Integer.toString(nativeWorkers));
    System.setProperty("rbt.geometry_mixed_helper_sha256",sha256(Path.of("scripts/geometry-kernel-worker.py")));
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
    if(militaryCleaner.equals("wagyu"))System.setProperty("rbt.geometry_wagyu_helper_sha256",sha256(Path.of("scripts/geometry-kernel-wagyu-worker.py")));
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
    if(nativeRepair){
      if(!Files.isRegularFile(Path.of(System.getProperty("rbt.geometry_python"))))throw new IllegalArgumentException("Initialize the pinned GIS environment before native polygon repair");
      System.setProperty("rbt.native_repair_helper_sha256",sha256(Path.of("scripts/repair-coalesced.py")));
    }else System.clearProperty("rbt.native_repair_helper_sha256");
    Path fixture = Path.of(args.getString("fixture", "Optional raw-tag GeoJSON fixture", ""));
    boolean fixtureMode = !fixture.toString().isEmpty();
    Path input = fixtureMode ? fixture : Path.of(args.getString("osm_path", "Local OSM PBF input", "test-data/extracts/stockholm.osm.pbf"));
    Path output = Path.of(args.getString("output", "Candidate MBTiles output", "test-output/candidates/stockholm-pilot.mbtiles"));
    args = args.withDefault("tmpdir", Path.of("test-output/tmp", output.getFileName() + ".work-" + java.util.UUID.randomUUID()).toString());
    protectInputs(input, output);
    if (!Files.isRegularFile(input)) throw new IllegalArgumentException("Input is missing/not finalized: " + input);
    if (!fixtureMode && input.toString().replace('\\', '/').contains("test-data/extracts/")) {
      var stateFile = Path.of(input + ".source.json");
      if (!Files.exists(stateFile) || !"complete".equals(new ObjectMapper().readValue(stateFile.toFile(), Map.class).get("status"))) throw new IllegalArgumentException("Extract has no completed provenance: " + input);
    }
    Set<String> enabled = Arrays.stream(args.getString("layers", "Explicit development layer subset", String.join(",", RbtProfile.IMPLEMENTED.stream().sorted().toList())).split(",")).map(String::trim).collect(Collectors.toSet());
    boolean readOsm=!fixtureMode && !enabled.equals(Set.of("building_polygon"));
    if(readOsm && Files.isRegularFile(Path.of(input+".source.json"))) {
      var sourceState=new ObjectMapper().readTree(Path.of(input+".source.json").toFile());
      validateSourceSelection(sourceState,enabled,args.getInteger("maxzoom","Maximum output zoom",13));
      if(sourceState.has("sourceSelection") && !sha256(input).equals(sourceState.path("sha256").asText()))throw new IllegalArgumentException("Selected-source extract changed since preparation");
    }
    var contract = new LayerContract(Path.of(args.getString("contract", "Layer contract", "config/layer-contract.json")));
    var mappings = new OsmMappings(Path.of(args.getString("osm_mapping", "Pinned OSM mapping folder", "vendor/rbt-schema/import/osm")), args.getString("tag_compatibility", "Imposm tag retention: reference-2026-09 or upstream", "reference-2026-09"));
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
    Path sourceExceptionFile = Path.of("config/source-geometry-exceptions.json");
    if (sourceGeometryPolicy.equals("strict") && readOsm && Files.isRegularFile(Path.of(input + ".source.json")) && Files.isRegularFile(sourceExceptionFile)) {
      var provenance = new ObjectMapper().readValue(Path.of(input + ".source.json").toFile(), Map.class);
      var exceptionConfig = new ObjectMapper().readTree(sourceExceptionFile.toFile());
      var allowed = sourceReviewsForInput(exceptionConfig, provenance.get("sha256"), () -> sha256(input));
      profile.setSourceExceptions(allowed);
      com.onthegomap.planetiler.RbtMultipolygonAudit.configure(allowed);
    }
    if (!fixtureMode && enabled.contains("place_labels")) {
      var source = RbtSources.ngaSource("populated_places",args.getString("region","Prepared regional source name","stockholm"));
      args = args.withDefault("nga_places_path",source.data().toString()).withDefault("nga_places_manifest",source.manifest().toString());
      String indexArgument=args.getString("nga_places_index","Optional prepared disk-backed NGA place index","");
      if (indexArgument.isEmpty()) profile.setPlaces(org.releasablebasemaptiles.rbt.layers.PlaceLayers.load(Path.of(args.getString("nga_places_path","Frozen NGA populated-place records",null)),RbtSources.selectedSource("natural_earth_10m")));
      else {
        Path index=Path.of(indexArgument),indexManifest=Path.of(indexArgument+".source.json");
        var indexState=new ObjectMapper().readTree(indexManifest.toFile());
        var sourceState=new ObjectMapper().readTree(Path.of(args.getString("nga_places_manifest","Frozen NGA populated-place provenance",null)).toFile());
        if (!"complete".equals(indexState.path("status").asText()) || !sourceState.path("sha256").asText().equals(indexState.path("sourceSha256").asText()) || Files.size(index)!=indexState.path("bytes").asLong() || !sha256(index).equals(indexState.path("sha256").asText())) throw new IllegalArgumentException("NGA place index/source provenance does not match");
        profile.setPlaces(org.releasablebasemaptiles.rbt.layers.PlaceLayers.loadIndexed(index,sourceState.path("sha256").asText(),RbtSources.selectedSource("natural_earth_10m")));
      }
    }
    Path joinRoot = Path.of(args.getString("tmpdir", "Temporary working directory", "test-output/tmp"));
    protectTemporaryDirectory(joinRoot, input, output);
    // Planetiler clears its own temp directory at run startup. Keep the already-open
    // source-join database outside that managed directory on Windows and Unix alike.
    Path joinDatabase = joinRoot.resolveSibling(joinRoot.getFileName() + ".rbt-joins-" + java.util.UUID.randomUUID() + ".sqlite");
    boolean landcoverCellPartition=args.getBoolean("landcover_cell_partition","Enable experimental envelope partition of oversized land-cover cells; geometry acceptance pending",false);
    String landcoverUnion=args.getString("landcover_union","Land-cover whole-group union kernel: jts or experimental geos","jts");
    if (!Set.of("jts","geos").contains(landcoverUnion) || landcoverCellPartition && landcoverUnion.equals("geos")) throw new IllegalArgumentException("Select JTS with optional partition, or whole-group GEOS");
    if (landcoverUnion.equals("geos") || landcoverSimplifier.equals("postgis") || militaryCleaner.equals("wagyu")) {
      System.setProperty("rbt.landcover_union_helper_sha256",sha256(Path.of("scripts/landcover-union-worker.py")));
      System.setProperty("rbt.landcover_memory_helper_sha256",sha256(Path.of("scripts/lib/native_memory.py")));
    } else { System.clearProperty("rbt.landcover_union_helper_sha256"); System.clearProperty("rbt.landcover_memory_helper_sha256"); }
    String waterUnion=args.getString("water_union","Water union kernel: jts or whole GEOS for components above 2M raw vertices","jts");
    if(!Set.of("jts","geos-oversized").contains(waterUnion))throw new IllegalArgumentException("Unknown water kernel");
    System.setProperty("rbt.water_union",waterUnion);
    int waterUnionThreads=args.getInteger("water_union_threads","Bounded water connectivity and union workers; 1 selects the serial SDK union",Math.min(8,Runtime.getRuntime().availableProcessors()));
    int joinThreads=args.getInteger("join_threads","Bounded deferred geometry compute workers",Math.min(8,Runtime.getRuntime().availableProcessors()));
    if(joinThreads<1||joinThreads>64)throw new IllegalArgumentException("Join workers must be 1..64");
    int finishRenderThreads=args.getInteger("finish_render_threads","Parallel clipping/simplification after source joins",joinThreads);
    profile.setFinishRenderThreads(finishRenderThreads);
    if(enabled.contains("landcover_polygon")&&(landcoverUnion.equals("geos")||landcoverSimplifier.equals("postgis"))||militaryCleaner.equals("wagyu")||waterUnion.equals("geos-oversized")) {
      long allowance=args.getLong("geometry_job_memory_mib","Aggregate job planning limit; heap plus native workers and 2-GiB overhead must fit",32768)*1024*1024;
      long nativeAllowance=militaryCleaner.equals("wagyu")?nativeWorkers*2L*1024*1024*1024:0;
      // GEOS's serial reference may retain separate processes; reserve those
      // in addition when it is combined with a Wagyu pool in one build.
      nativeAllowance+=militaryCleaner.equals("wagyu")&&nativeWorkers>1?0:nativeGeometryReservation(nativeWorkers,landcoverUnion.equals("geos"),landcoverSimplifier.equals("postgis"));
      nativeAllowance += waterUnion.equals("geos-oversized") ? 4L*1024*1024*1024 : 0;
      if(Runtime.getRuntime().maxMemory()+nativeAllowance+2L*1024*1024*1024>allowance)
        throw new IllegalArgumentException("Heap plus shared native-worker reservations exceed geometry job planning budget");
    }
    profile.enableGeometryJoins(joinDatabase, args.getInteger("max_join_records", "Geometry join record budget (connectivity uses 4 bytes per ID)", 100_000_000), args.getInteger("max_cluster_vertices", "Maximum vertices in a water, river or land-cover union before partitioning is required", 2_000_000),landcoverCellPartition,landcoverUnion,waterUnionThreads,joinThreads);
    profile.setDamDependencyBudget(args.getLong("max_dam_dependency_records","Regional dam dependency record budget; planet requires selective dependency preparation",5_000_000));
    String damContext=args.getString("dam_context","Optional verified complete dam-target dependency index","");
    if(!damContext.isEmpty()) {
      if(!readOsm || enabled.stream().noneMatch(Set.of("dam_polygon","dam_line","dam_label")::contains))throw new IllegalArgumentException("Dam context requires OSM input and enabled dam layers");
      var identity=DamContextIdentity.create(sha256(input),Path.of(args.getString("osm_mapping","Pinned OSM mapping folder","vendor/rbt-schema/import/osm")),mappings.compatibility(),nodeCoordinates,jtsGraphKeys);
      profile.setDamDependencyIndex(org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.open(Path.of(damContext),identity));
    }
    if (!fixtureMode && (enabled.contains("airport_label") || enabled.contains("heliport_point"))) {
      var airports = org.releasablebasemaptiles.rbt.sources.AirportData.load(RbtSources.preparedSource("ourairports_airports"), enabled.contains("airport_label") ? RbtSources.preparedSource("ourairports_runways") : null);
      profile.setAirportData(airports,new org.releasablebasemaptiles.rbt.layers.AirportRules(Path.of("config/runway-surfaces.json")),args.getInteger("max_airport_matches","Airport join tuple budget",1_000_000));
    }
    var planetiler = Planetiler.create(args).setProfile(profile);
    profile.setStats(planetiler.stats());
    var auxiliaryInputs = fixtureMode ? java.util.List.<Map<String,Object>>of() : RbtSources.register(planetiler, enabled, args,contract);
    if (fixtureMode) planetiler.addGeoJsonSource("osm", input);
    else if(readOsm)planetiler.addOsmSource("osm", input);
    try {
      if(readOsm&&sourceGeometryPolicy.equals("repair")) {
        profile.setSourcePolygonPolicy(new SourcePolygonPolicy(output,maximumUnusable,maximumPartial,maximumSourceJournal));
        Path sourceIdentity=Path.of(input+".source.json");
        if(!Files.isRegularFile(sourceIdentity)&&Files.size(input)>256L*1024*1024)throw new IllegalArgumentException("Large repair-policy sources require the bound acquisition/preparation receipt");
        String inputIdentity=Files.isRegularFile(sourceIdentity)?new ObjectMapper().readTree(sourceIdentity.toFile()).path("sha256").asText():sha256(input);
        profile.sourcePolygonPolicy().bindProvenance(input,inputIdentity,System.getProperty("rbt.profile.sha256","in-process-test-classpath"));
      }
      if(buildingArea.equals("proj"))profile.enableNativeBuildingArea();
      planetiler.setOutput(output).run();
      if(profile.sourcePolygonPolicy()!=null)profile.sourcePolygonPolicy().requireComplete();
      RawBuildingInputs.verifyUnchanged(auxiliaryInputs);profile.verifyNativeBuildingArea();profile.verifyDamDependencyIndex();
      if(buildingSelection!=null)buildingSelection.verifyUnchanged();
    }
    finally { try{profile.closeLookups();}finally{org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.close();} }
    Map<String, Object> manifest = new LinkedHashMap<>();
    var partialSourceGeometry=com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot();
    boolean unreviewedPartial=partialSourceGeometry.stream().anyMatch(row->!Boolean.TRUE.equals(row.get("reviewed")) && (profile.sourcePolygonPolicy()==null||!profile.sourcePolygonPolicy().acceptsPartial(row)));
    var sdkGeometryLosses=SdkGeometryLosses.from(planetiler.stats().dataErrors(),profile.sourcePolygonPolicy()==null?Map.of():profile.sourcePolygonPolicy().classifiedSdkLosses());long sdkGeometryFailureCount=sdkGeometryLosses.values().stream().mapToLong(Long::longValue).sum();
    String status=profile.processingFailures()!=0?"rejected-processing-failures":sdkGeometryFailureCount!=0?"rejected-sdk-geometry-failures":unreviewedPartial?"rejected-partial-source-review":"partial-development";
    manifest.put("status",status);manifest.put("sdkGeometryFailures",sdkGeometryLosses);manifest.put("sdkGeometryFailureCount",sdkGeometryFailureCount);manifest.put("startedUtc", started.toString()); manifest.put("completedUtc", Instant.now().toString());
    manifest.put("input", input.toAbsolutePath().toString()); manifest.put("inputBytes", Files.size(input));
    manifest.put("auxiliaryInputs", auxiliaryInputs);
    manifest.put("osmPbfSourceRead",readOsm);
    if(readOsm && Files.isRegularFile(Path.of(input+".source.json"))) {
      var sourceState=new ObjectMapper().readTree(Path.of(input+".source.json").toFile());
      manifest.put("osmSourceManifestSha256",sha256(Path.of(input+".source.json")));
      manifest.put("osmSourceSha256",sourceState.path("sha256").asText());
      manifest.put("osmSourceSelection",sourceState.path("sourceSelection"));
      if(sourceState.has("parentSourceSha256"))manifest.put("osmParentSourceSha256",sourceState.path("parentSourceSha256").asText());
    }
    if(buildingSelection!=null)manifest.put("buildingSelection",buildingSelection.provenance());
    manifest.put("rawBuildingArea",args.getString("buildings_mode","Building source mode","prepared").equals("raw")?profile.nativeBuildingAreaProvenance():Map.of("mode",enabled.contains("building_polygon")?"prepared-source-attribute":"not-enabled"));
    manifest.put("output", output.toAbsolutePath().toString()); manifest.put("outputBytes", Files.size(output));
    manifest.put("enabledLayers", enabled.stream().sorted().toList()); manifest.put("knownGaps", profile.extraArchiveMetadata().get("rbt:known_gaps"));
    manifest.put("tagCompatibility", mappings.compatibility());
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
      manifest.put("wagyuKernelLock",new ObjectMapper().readTree(Path.of("config/wagyu-kernel.json").toFile()));
      manifest.put("wagyuKernelLockSha256",sha256(Path.of("config/wagyu-kernel.json")));
    }
    manifest.put("landcoverSimplifier",landcoverSimplifier);
    manifest.put("landcoverSourceRepair",org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.diagnostics());
    manifest.put("tinyPolygonDiagnostics",org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.diagnostics());
    manifest.put("nativePolygonRepair",nativeRepair);
    manifest.put("landcoverCellPartition",landcoverCellPartition);
    manifest.put("landcoverUnion",landcoverUnion);
    manifest.put("waterUnionKernel",waterUnion);
    manifest.put("joinThreads",joinThreads);manifest.put("finishRenderThreads",finishRenderThreads);manifest.put("geometryNativeWorkers",nativeWorkers);
    manifest.put("nativeGeometryPool",org.releasablebasemaptiles.rbt.geometry.NativeGeometryWorkers.diagnostics());
    manifest.put("nativePolygonRepairEvidence",org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.records());
    manifest.put("pointOrder",profile.pointOrder());
    manifest.put("lineOrder",profile.lineOrder());
    manifest.put("tileSimplificationPixels",RbtProfile.SIMPLIFICATION_PIXELS);
    String placeIndex=args.getString("nga_places_index","Optional prepared disk-backed NGA place index","");
    if (!placeIndex.isEmpty()) manifest.put("ngaPlaceIndex",new ObjectMapper().readValue(Path.of(placeIndex+".source.json").toFile(),Map.class));
    manifest.put("processingFailures", profile.processingFailures()); manifest.put("failureExamples", profile.failureExamples());
    manifest.put("diagnosedSourceGeometryFailures", profile.diagnosedSourceFailures());
    manifest.put("partialSourceGeometryAudit",partialSourceGeometry);
    manifest.put("sourceGeometryPolicy",profile.sourcePolygonPolicy()==null?Map.of("policy",sourceGeometryPolicy,"osmAuditRequired",false):profile.sourcePolygonPolicy().report());
    manifest.put("sourceGeometryPolicyMode",sourceGeometryPolicy);
    manifest.put("partialSourceGeometryPolicy",sourceGeometryPolicy.equals("repair")?
      "Preserve reference-qualified Imposm geometry with complete source-reference checks and a conserved typed outcome journal; no per-input relation-ID reviews. Reference and full archive qualification remain required.":
      "Preserve upstream partial geometry; reject development publication until every partial ring has input-hash-scoped review. This is not parity acceptance.");
    manifest.put("deferredGeometry", profile.deferredDiagnostics());
    manifest.put("sourceExceptionConfigSha256", sha256(sourceExceptionFile));
    manifest.put("geometryDiagnostics", new java.util.TreeMap<>(planetiler.stats().dataErrors()));
    manifest.put("javaVersion", System.getProperty("java.version")); manifest.put("maximumHeapBytes", Runtime.getRuntime().maxMemory());
    manifest.put("profileArtifactSha256",System.getProperty("rbt.profile.sha256","in-process-test-classpath"));
    manifest.put("profileArtifactPath",System.getProperty("rbt.profile.path","in-process-test-classpath"));
    manifest.put("profileSourceRevision",System.getProperty("rbt.profile.revision","in-process-test-classpath"));
    manifest.put("commandArguments", Arrays.asList(argv));
    manifest.put("toolchainLockSha256", sha256(Path.of("config/toolchain-lock.json")));
    manifest.put("contractSha256", sha256(Path.of("config/layer-contract.json")));
    manifest.put("sourceCreditsSha256", sha256(Path.of("config/source-credits.json")));
    manifest.put("rbtRuleProvenanceSha256", sha256(Path.of("vendor/rbt-schema-provenance.json")));
    Path inputManifest = Path.of(input + ".source.json");
    if (Files.isRegularFile(inputManifest)) manifest.put("inputProvenance", new ObjectMapper().readValue(inputManifest.toFile(), Map.class));
    Path riverCheck = Path.of(input + ".river-check.json");
    if (readOsm && Files.isRegularFile(riverCheck)) {
      var context = new ObjectMapper().readValue(riverCheck.toFile(),Map.class);
      if (!sha256(input).equals(context.get("inputSha256"))) throw new IllegalArgumentException("River context check belongs to a different input: " + riverCheck);
      manifest.put("riverRelationContext",context);
    }
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(Path.of(output + ".build.json").toFile(), manifest);
    if (profile.processingFailures() != 0) throw new IllegalStateException("Candidate rejected: " + profile.processingFailures() + " feature processing failures; inspect build manifest");
    if(sdkGeometryFailureCount!=0)throw new IllegalStateException("Candidate rejected: "+sdkGeometryFailureCount+" SDK geometry catch-and-omit failures; inspect sdkGeometryFailures");
    if(unreviewedPartial)throw new IllegalStateException("Candidate rejected: unreviewed partial source rings; inspect partialSourceGeometryAudit in build manifest");
    }
    }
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
    if (!target.toString().endsWith(".mbtiles")) throw new IllegalArgumentException("Only MBTiles output is supported by the current precision overlay");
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
