package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.Planetiler;
import com.onthegomap.planetiler.Profile;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;
import org.releasablebasemaptiles.rbt.layers.DamRules;

/** Builds a complete target context before the emitting profile reads dependencies.
 * The target input may be the full source, or a verified native dam-only superset.
 * No output bounds may restrict this pass, even when the later tiles are regional.
 */
public final class PrepareDamContext {
  private PrepareDamContext() {}
  public static void main(String[] argv) throws Exception {
    run(argv,OsmMappings.REFERENCE_TAGS);
  }

  static void run(String[] argv,String defaultTagCompatibility) throws Exception {
    var args=Arguments.fromArgsOrConfigFile(argv).withDefault("minzoom",0).withDefault("maxzoom",0);
    String compatibility=args.getString("tag_compatibility","Imposm tag retention: upstream or reference-2026-09",defaultTagCompatibility);
    if(!OsmMappings.supportsTagCompatibility(compatibility))throw new IllegalArgumentException("Unknown tag compatibility: "+compatibility);
    String sourceGeometryPolicy=args.getString("source_geometry_policy","Source polygon handling: strict or repair","repair");
    if(!java.util.Set.of("strict","repair").contains(sourceGeometryPolicy))throw new IllegalArgumentException("Unknown source geometry policy");
    int maximumPartial=args.getInteger("maximum_partial_source_polygons","Finite partial source polygon budget",10000);
    try(var sourceMode=SourcePolygonPolicy.bindMode(sourceGeometryPolicy,maximumPartial)) {
    String jtsGraphKeys=JtsGraphKeys.configure(args);
    Path source=Path.of(args.getString("osm_path","Complete parent OSM PBF",null)).toAbsolutePath().normalize();
    Path input=Path.of(args.getString("target_input","Optional verified dam-target PBF",source.toString())).toAbsolutePath().normalize();
    Path output=GeneratedPaths.canonical(Path.of(args.getString("output","Fresh dam dependency index",null)));
    Path work=GeneratedPaths.canonical(Path.of(args.getString("work_directory","Fresh context preparation working directory",null)));
    Path root=Path.of("").toAbsolutePath().normalize();
    long maximumInput=args.getLong("maximum_target_input_bytes","Maximum unpartitioned target PBF bytes; filter a planet first",1024L*1024*1024);
    if(maximumInput<1 || maximumInput>4L*1024*1024*1024 || Files.size(input)>maximumInput)throw new IllegalArgumentException("Dam target PBF exceeds this unpartitioned stage's input budget; prepare a verified dam-only source first");
    if(!work.startsWith(GeneratedPaths.canonical(root.resolve("test-output"))) || !(output.startsWith(GeneratedPaths.canonical(root.resolve("test-output"))) || output.startsWith(GeneratedPaths.canonical(root.resolve("test-data/prepared")))) || output.startsWith(work) || Files.exists(work) || Files.exists(output) || Files.exists(Path.of(output+".source.json")))throw new IllegalArgumentException("Choose fresh generated context output/work paths; index must be outside work");
    if(!"world".equals(args.getString("bounds","Target context must be complete","world")))throw new IllegalArgumentException("Dam target preparation requires world bounds");
    String coordinates=args.getString("node_coordinates","OSM node coordinates","imposm");
    if(!java.util.Set.of("imposm","planetiler").contains(coordinates))throw new IllegalArgumentException("Unknown node coordinate mode");
    System.setProperty("rbt.node_coordinates",coordinates);
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(Map.of());
    Path mappingPath=Path.of(args.getString("osm_mapping","OSM mappings","vendor/rbt-schema/import/osm"));
    if (compatibility.equals(OsmMappings.UPSTREAM_TAGS) && !Files.isRegularFile(mappingPath.resolveSibling("imposm_base.yml"))) {
      throw new IllegalArgumentException("Upstream tag compatibility requires imposm_base.yml beside the OSM mappings");
    }
    var mappings=new OsmMappings(mappingPath,compatibility);
    String osmReceipt=args.getString("osm_receipt","Explicit verified local parent OSM source receipt","");
    Path parentReceipt=osmReceipt.isEmpty()?null:Path.of(osmReceipt).toAbsolutePath().normalize();
    Path targetReceipt=input.equals(source)?null:Path.of(input+".source.json");
    try (var sourceGuard=new SourceAcquisitionSupport.SourceGuard(source);
         var parentReceiptGuard=parentReceipt==null?null:new SourceAcquisitionSupport.SourceGuard(parentReceipt);
         var targetGuard=targetReceipt==null?null:new SourceAcquisitionSupport.SourceGuard(input);
         var targetReceiptGuard=targetReceipt==null?null:new SourceAcquisitionSupport.SourceGuard(targetReceipt)) {
    var digests=inputDigests(source,input,parentReceipt,targetReceipt);
    String sourceSha=digests.parent(),targetSha=digests.target();
    var sourceReviews=Map.<Long,String>of();
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(sourceReviews);
    var identity=DamContextIdentity.create(sourceSha,mappingPath,compatibility,coordinates,jtsGraphKeys);
    Files.createDirectories(work);Files.createDirectories(output.getParent());
    Path database=work.resolve("targets.partial.sqlite");
    args=args.withDefault("tmpdir",work.resolve("sdk-temp").toString());
    // Do not allow arbitrary SDK cleanup targets through an explicit tmpdir argument.
    if(!Path.of(args.getString("tmpdir","SDK scratch",null)).toAbsolutePath().normalize().equals(work.resolve("sdk-temp")))throw new IllegalArgumentException("Context SDK scratch must be the owned work/sdk-temp directory");
    // SDK arguments take precedence over setOutput/addOsmSource defaults. Keep
    // this stage's SQLite path and the complete parent PBF out of those defaults.
    args=Arguments.of(Map.of("output",work.resolve("empty-context-stage.mbtiles").toString(),"osm_path",input.toString(),"free_osm_after_read","false","download","false","minzoom","0","maxzoom","0","bounds","world")).orElse(args);
    var started=Instant.now();Map<String,Object> counts;
    var targetFailures=new java.util.concurrent.ConcurrentLinkedQueue<Map<String,Object>>();
    var reviewedOmissions=new java.util.concurrent.ConcurrentLinkedQueue<Map<String,Object>>();
    var failureCount=new java.util.concurrent.atomic.AtomicLong();
    SourcePolygonPolicy sourcePolicy=sourceGeometryPolicy.equals("repair")?new SourcePolygonPolicy(output,args.getInteger("maximum_unusable_source_polygons","Finite complete-source omission budget",10000),maximumPartial,args.getLong("maximum_source_geometry_journal_bytes","Finite source-outcome journal budget",64L*1024*1024)):null;
    try(sourcePolicy;var builder=new DamDependencyIndex.Builder(database,identity,args.getLong("maximum_targets","Hard target count budget",5_000_000),args.getLong("maximum_index_bytes","Hard SQLite page budget",2L*1024*1024*1024))) {
      if(sourcePolicy!=null)sourcePolicy.bindProvenance(input,targetSha,System.getProperty("rbt.profile.sha256","in-process-test-classpath"));
      var profile=new Profile() {
        @Override public void processFeature(SourceFeature raw,FeatureCollector features) {
          if(!DamRules.TYPES.contains(String.valueOf(raw.getTag("waterway"))) && !DamRules.TYPES.contains(String.valueOf(raw.getTag("water"))))return;
          try { builder.add(mappings.prepare(raw),mappings); }
          catch(RuntimeException error) {
            if(sourcePolicy!=null&&sourcePolicy.accepts(raw,error))return;
            if(RbtProfile.matchesDiagnosedSourceFailure(raw.id(),error,sourceReviews)) {
              reviewedOmissions.add(Map.of("id",raw.id(),"source","osm","error",error.toString(),"diagnosis",sourceReviews.get(raw.id())));return;
            }
            long count=failureCount.incrementAndGet();
            if(count>1000)throw new DamContextFailure("Dam target failure audit exceeded 1,000 examples",error);
            var causes=new java.util.ArrayList<String>();
            for(Throwable cause=error;cause!=null;cause=cause.getCause())causes.add(cause.toString());
            targetFailures.add(Map.of("id",raw.id(),"sourceClass",raw.getClass().getName(),"tags",new LinkedHashMap<>(raw.tags()),"causes",causes));
          }
        }
      };
      var planetiler=Planetiler.create(args).setProfile(profile).addOsmSource("osm",input);
      planetiler.setOutput(work.resolve("empty-context-stage.mbtiles")).run();
      var losses=SdkGeometryLosses.from(planetiler.stats().dataErrors(),sourcePolicy==null?Map.of():sourcePolicy.classifiedSdkLosses());
      var partial=com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot();
      boolean unreviewedPartial=partial.stream().anyMatch(row->!Boolean.TRUE.equals(row.get("reviewed"))&&(sourcePolicy==null||!sourcePolicy.acceptsPartial(row)));
      var audit=new LinkedHashMap<String,Object>();audit.put("status",failureCount.get()==0 && losses.isEmpty() && !unreviewedPartial?"pass":"rejected");audit.put("identity",identity);audit.put("targetFailureCount",failureCount.get());audit.put("targetFailures",targetFailures.stream().sorted(java.util.Comparator.comparingLong(row->((Number)row.get("id")).longValue())).toList());audit.put("diagnosedSourceGeometryFailures",java.util.List.copyOf(reviewedOmissions));audit.put("sdkGeometryFailures",losses);audit.put("partialSourceGeometryAudit",partial);
      audit.put("geometryDiagnostics",new java.util.TreeMap<>(planetiler.stats().dataErrors()));
      try {
        if(sourcePolicy!=null){sourcePolicy.checkpoint(failureCount.get(),losses,partial.stream().filter(row->!sourcePolicy.acceptsPartial(row)).count());sourcePolicy.requireComplete();}
      } finally {
        if(sourcePolicy!=null)audit.put("sourceGeometryPolicy",sourcePolicy.report());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(work.resolve("target-geometry-audit.json").toFile(),audit);
      }
      if(failureCount.get()!=0 || !losses.isEmpty() || unreviewedPartial)throw new IllegalStateException("Dam context rejected: target/SDK geometry failures or partial source rings; inspect "+work.resolve("target-geometry-audit.json"));
      if(!identity.equals(DamContextIdentity.create(sourceSha,mappingPath,compatibility,coordinates,jtsGraphKeys)))throw new IllegalStateException("Dam context input/code changed during preparation");
      counts=builder.complete();
    }
    String sha=DamDependencyIndex.sha256(database);
    var receipt=new LinkedHashMap<String,Object>();receipt.put("status","complete");receipt.put("kind","dam-target-envelopes-v1");receipt.put("identity",identity);receipt.put("source",source.toString());receipt.put("targetInput",input.toString());receipt.put("targetInputSha256",targetSha);receipt.put("bytes",Files.size(database));receipt.put("sha256",sha);receipt.put("counts",counts);receipt.put("sdkGeometryFailures",Map.of());receipt.put("partialSourceGeometryAudit",java.util.List.of());receipt.put("startedUtc",started.toString());receipt.put("completedUtc",Instant.now().toString());
    if(sourcePolicy!=null)receipt.put("sourceGeometryPolicy",sourcePolicy.report());
    var json=new ObjectMapper();var geometryAudit=json.readTree(work.resolve("target-geometry-audit.json").toFile());receipt.put("sourceGeometryAudit",geometryAudit);
    if(sourcePolicy!=null){receipt.put("partialSourceGeometryAudit",geometryAudit.path("partialSourceGeometryAudit"));receipt.put("geometryDiagnostics",geometryAudit.path("geometryDiagnostics"));}
    Path pending=work.resolve("completed.source.json");json.writerWithDefaultPrettyPrinter().writeValue(pending.toFile(),receipt);
    // Windows guards exclude writers and replacement throughout the SDK read and publication.
    // Retain the final content check where SourceGuard can only recheck file attributes.
    digests.recheckTarget(input);
    sourceGuard.recheck();
    if(parentReceiptGuard!=null)parentReceiptGuard.recheck();
    if(targetGuard!=null)targetGuard.recheck();
    if(targetReceiptGuard!=null)targetReceiptGuard.recheck();
    Files.move(database,output);Files.move(pending,Path.of(output+".source.json"));
    System.out.println("READY dam context "+output+" "+counts);
    }
    }
  }

  record InputDigests(String parent,String target) {
    void recheckTarget(Path input) throws Exception {
      if(!System.getProperty("os.name").startsWith("Windows") && !target.equals(DamDependencyIndex.sha256(input)))
        throw new IllegalStateException("Dam context target input changed during preparation");
    }
  }

  /** Resolve provenance while the parent, selected target and their receipts are guarded. */
  static InputDigests inputDigests(Path source,Path input,Path parentReceipt,Path targetReceipt) throws Exception {
    String parentSha=parentReceipt==null?DamDependencyIndex.sha256(source):
      RbtMain.verifiedOsmReceipt(source,parentReceipt).path("sha256").asText();
    if(targetReceipt==null)return new InputDigests(parentSha,parentSha);
    JsonNode state=ReceiptFiles.read(targetReceipt);
    String targetSha=state.path("sha256").asText();
    validateTargetReceipt(input,state,parentSha,targetSha);
    return new InputDigests(parentSha,SourceAcquisitionSupport.verifiedDigestReadOnly(input,state));
  }

  static void validateTargetReceipt(Path input,String parentSha,String targetSha) throws Exception {
    validateTargetReceipt(input,ReceiptFiles.read(Path.of(input+".source.json")),parentSha,targetSha);
  }

  private static void validateTargetReceipt(Path input,JsonNode state,String parentSha,String targetSha) throws Exception {
    var filters=new java.util.HashSet<String>();state.path("filters").forEach(value->filters.add(value.asText()));
    var expected=java.util.Set.of("nwr/waterway=dam,weir,sluice_gate,flood_gate","nwr/water=dam,weir,sluice_gate,flood_gate");
    var area=state.path("areaMembers");var river=state.path("waterwayMembers");
    if(!state.path("status").asText().equals("complete") || !state.path("kind").asText().equals("dam-targets-v1") || !state.path("parentSourceSha256").asText().equals(parentSha) || !state.path("sha256").asText().equals(targetSha) || state.path("bytes").asLong()!=Files.size(input) || !state.path("nodeReferences").asText().equals("complete") || !area.path("status").asText().equals("complete") || !river.path("status").asText().equals("complete") || area.path("missingRequiredWayMembers").asLong(-1)!=0 || area.path("missingIgnoredWayMembers").asLong(-1)!=0 || river.path("missingRequiredWayMembers").asLong(-1)!=0 || !area.path("inputSha256").asText().equals(targetSha) || !river.path("inputSha256").asText().equals(targetSha) || !filters.equals(expected))throw new IllegalArgumentException("Dam-only target input has incomplete/different provenance");
  }
  private static final class DamContextFailure extends Error { DamContextFailure(String message,Throwable cause){super(message,cause);} }
}
