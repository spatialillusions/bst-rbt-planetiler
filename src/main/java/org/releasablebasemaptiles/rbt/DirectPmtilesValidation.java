package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

/** Bounded archive/merge handoff check. Full tile/geometry decoding requires explicit deep mode. */
final class DirectPmtilesValidation {
  static final int MAX_DEEP_WORKERS=4;
  private static final int MAXIMUM_COMPRESSED_SAMPLE=8*1024*1024,MAXIMUM_DECODED_SAMPLE=16*1024*1024;
  private static final long DEEP_COMPRESSED_BUDGET=DirectPmtilesFormat.MAX_TILE;
  private static final long DEEP_SHARED_HEAP_ALLOWANCE=DEEP_COMPRESSED_BUDGET+64*MIB;
  // Inflation can simultaneously hold chunks and the result. Leave another tile's worth for parsing.
  private static final long DEEP_WORKER_HEAP_ALLOWANCE=3L*DirectPmtilesFormat.MAX_TILE;

  static int defaultWorkers(String scope, String mode) {
    return scope.equals("planet") && mode.equals("deep") && Runtime.getRuntime().availableProcessors()>1 ? 2 : 1;
  }

  private static boolean directProducer(JsonNode metadata) {
    return metadata.path("rbt:direct_pmtiles").asText().equals("producer-v1");
  }

  static Map<String,Object> scanStandalone(Path archive, Set<String> selected, LayerContract contract) throws Exception {
    return scanStandalone(archive,selected,contract,1);
  }

  static Map<String,Object> scanStandalone(Path archive, Set<String> selected, LayerContract contract, int workers) throws Exception {
    var before = SourceAcquisitionSupport.identity(archive);
    var audit = new ValidateArchive.Audit();
    try (var reader = new DirectPmtilesReader(archive)) {
      var metadata = reader.metadata;
      require(directProducer(metadata)||metadata.path("rbt:public_render_plan_sha256").asText().matches("[0-9a-f]{64}"),
        "Expected a direct renderer archive or legacy public archive. Verify an owned merge with --merge-report.");
      require("pbf".equals(metadata.path("format").asText()), "PMTiles vector PBF metadata required");
      var layers = metadata.path("rbt:implemented_layers").asText().split(",",-1);
      var allowed = new HashSet<>(Arrays.asList(layers));
      require(allowed.size()==layers.length && contract.layers().keySet().containsAll(allowed) &&
        (selected==null || selected.equals(allowed)), "PMTiles layer ownership metadata differs");
      var names = ValidateArchive.vectorLayerIds(metadata.path("vector_layers"), allowed);
      verifyGeography(reader,metadata,null);
      scanTiles(reader, contract, audit, names, workers);
      require(audit.tiles==reader.addressed, "Decoded PMTiles address count differs");
    }
    require(before.equals(SourceAcquisitionSupport.identity(archive)), "Archive changed during direct verification");
    var report = report(archive, "deep", audit);
    report.put("tiles", audit.tiles);
    report.put("addressedTiles", audit.tiles);
    report.put("features", audit.features);
    report.put("categories", audit.categories);
    report.put("errorsByLayer", audit.errorsByLayer);
    report.put("coverage", Map.of("metadata",true,"producerCompletion",false,"fullTileDecode",true,"fullArchiveHash",false));
    return report;
  }

  static Map<String,Object> verifyProducer(Path archive,Path completion,Set<String> allowed,String scope,String mode,
      LayerContract contract,boolean allowNgaPartial,String expectedPlan,JsonNode expectedBounds,String expectedTagCompatibility)
      throws Exception {
    return verifyProducer(archive,completion,allowed,scope,mode,contract,allowNgaPartial,expectedPlan,expectedBounds,
      expectedTagCompatibility,1);
  }

  static Map<String,Object> verifyProducer(Path archive,Path completion,Set<String> allowed,String scope,String mode,
      LayerContract contract,boolean allowNgaPartial,String expectedPlan,JsonNode expectedBounds,String expectedTagCompatibility,
      int workers) throws Exception {
    require(completion!=null&&allowed!=null&&!allowed.isEmpty()&&contract.layers().keySet().containsAll(allowed)&&
      Set.of("planet","regional").contains(scope)&&Set.of("routine","deep").contains(mode),"Invalid PMTiles producer QA request");
    var before=SourceAcquisitionSupport.identity(archive);
    var proof=JSON.readTree(readBytes(completion,16*MIB));
    ValidateArchive.verifyProducerCompletion(proof,archive,allowed,allowNgaPartial);
    var direct=proof.path("directPmtiles");
    require("bst.direct-pmtiles/v1".equals(direct.path("schema").asText())&&
      "complete".equals(direct.path("status").asText()),"Completed direct PMTiles writer receipt required");
    String digest=proof.path("outputSha256").asText();
    require(digest.matches("[0-9a-f]{64}")&&SourceAcquisitionSupport.matchesIdentity(archive,proof.path("outputFileIdentity")),
      "Producer PMTiles digest or file identity differs");
    var source=proof.path("inputProvenance");
    boolean coverage=false;
    if (expectedPlan!=null || source.has("schema")) {
      boolean planet=scope.equals("planet");
      String schema=source.path("schema").asText();
      boolean importReceipt=schema.equals("bst.rbt.osm-import/v1");
      require((importReceipt||!planet&&schema.equals("bst.rbt.osm-extract/v1"))&&
        source.path("status").asText().equals(planet?"verified-planet-source":"complete")&&
        source.path("validation").path("full_parse").asBoolean()&&
        source.path("sha256").asText().matches("[0-9a-f]{64}")&&
        (!importReceipt||source.path("import").path("scope").asText().equals(scope)),
        "Producer PMTiles OSM coverage receipt differs");
      coverage=true;
    }

    var audit=new ValidateArchive.Audit();
    var report=new LinkedHashMap<String,Object>();
    try (var reader=new DirectPmtilesReader(archive)) {
      var metadata=reader.metadata;
      require(directProducer(metadata)&&"pbf".equals(metadata.path("format").asText()),"Direct producer PMTiles PBF metadata required");
      if (expectedPlan!=null)
        require(expectedPlan.equals(metadata.path("rbt:public_render_plan_sha256").asText()),"PMTiles public render plan binding differs");
      if (expectedTagCompatibility!=null)
        require(expectedTagCompatibility.equals(metadata.path("rbt:tag_compatibility").textValue()),
            "PMTiles tag compatibility metadata differs from the reviewed render plan");
      require(metadata.path("rbt:status").asText().equals(proof.path("status").asText()),"PMTiles producer status differs");
      if ("partial-nga-outage".equals(proof.path("status").asText())) {
        var affected=JSON.readTree(metadata.path("rbt:nga_affected_layers").asText());
        require(affected!=null&&same(affected,proof.path("ngaAffectedLayers")),"PMTiles NGA affected layers differ");
      }
      require(reader.addressed==direct.path("addressedTiles").asLong(-1)&&reader.entries==direct.path("tileEntries").asLong(-1)&&
        reader.contents==direct.path("tileContents").asLong(-1)&&direct.path("omittedEmptyTiles").asLong(-1)>=0&&
        reader.addressed+direct.path("omittedEmptyTiles").asLong()==direct.path("sourceTiles").asLong(-1)&&
        reader.dataBytes==direct.path("tileDataBytes").asLong(-1)&&reader.leafBytes==direct.path("leafBytes").asLong(-1)&&
        Files.size(archive)==direct.path("outputBytes").asLong(-1),"Direct producer PMTiles count/length differs");
      require(reader.metadataGzipSha256.equals(direct.path("metadataGzipSha256").asText())&&
        direct.path("boundsE7").equals(JSON.valueToTree(reader.bounds))&&
        direct.path("center").equals(JSON.valueToTree(new int[]{reader.center[0],reader.center[1],reader.centerZoom}))&&
        direct.path("minZoom").asInt(-1)==reader.minZoom&&direct.path("maxZoom").asInt(-1)==reader.maxZoom,
        "Direct producer PMTiles header or metadata differs");
      verifyGeography(reader,metadata,expectedBounds);
      var layerIds=metadata.path("rbt:implemented_layers").asText().split(",",-1);
      require(layerIds.length==allowed.size()&&new HashSet<>(Arrays.asList(layerIds)).equals(allowed),"PMTiles layer ownership differs");
      var declared=ValidateArchive.vectorLayerIds(metadata.path("vector_layers"),allowed);
      if (mode.equals("deep")) {
        scanTiles(reader,contract,audit,declared,workers);
        require(audit.tiles==reader.addressed,"Decoded PMTiles address count differs");
      } else sampleTiles(reader,contract,audit,declared);
      require(allowed.containsAll(audit.layers.keySet()),"Decoded PMTiles layer ownership differs");
      report.put("addressedTiles",reader.addressed);report.put("tiles",reader.addressed);
      report.put("omittedEmptyTiles",direct.path("omittedEmptyTiles").asLong());
    }
    if (mode.equals("deep")) {
      require(digest.equals(sha(archive)),"Producer PMTiles SHA-256 differs");
      report.put("features",audit.features);
    }
    require(before.equals(SourceAcquisitionSupport.identity(archive)),"Archive changed during producer PMTiles verification");
    report.putAll(report(archive,mode,audit));
    if (mode.equals("routine")) {
      report.put("sampledTiles",audit.tiles);report.put("sampledFeatures",audit.features);
    }
    report.put("archiveSha256",digest);report.put("categories",audit.categories);report.put("errorsByLayer",audit.errorsByLayer);
    report.put("coverage",Map.of("metadata",true,"producerCompletion",true,"sourceScope",coverage?scope:"unverified",
      "maximumSamples",28,"maximumCompressedSampleBytes",MAXIMUM_COMPRESSED_SAMPLE,
      "maximumDecodedSampleBytes",MAXIMUM_DECODED_SAMPLE,"fullTileDecode",mode.equals("deep"),"fullArchiveHash",mode.equals("deep")));
    return report;
  }

  private static void verifyGeography(DirectPmtilesReader reader,JsonNode metadata,JsonNode expectedBounds) throws IOException {
    int min=zoom(metadata.path("minzoom").asText()),max=zoom(metadata.path("maxzoom").asText());
    require(min<=reader.minZoom&&reader.maxZoom<=max&&max<=13&&
      reader.bounds[0]>=-1800000000&&reader.bounds[2]<=1800000000&&reader.bounds[0]<reader.bounds[2]&&
      reader.bounds[1]>=-900000000&&reader.bounds[3]<=900000000&&reader.bounds[1]<reader.bounds[3]&&
      Math.abs((long)reader.center[0])<=1800000000&&Math.abs((long)reader.center[1])<=900000000&&reader.centerZoom<=30,
      "Invalid PMTiles geographic or zoom metadata");
    if (expectedBounds!=null) {
      require(expectedBounds.isArray()&&expectedBounds.size()==4,"Invalid public render bounds binding");
      for (int i=0;i<4;i++)
        require(expectedBounds.get(i).isNumber()&&Math.abs(reader.bounds[i]/1e7-expectedBounds.get(i).asDouble())<=0.00001,
          "PMTiles geographic bounds differ from selected render coverage");
    }
  }

  private static void sampleTiles(DirectPmtilesReader reader,LayerContract contract,ValidateArchive.Audit audit,
      Set<String> declared) throws Exception {
    for (int zoom=reader.minZoom;zoom<=reader.maxZoom;zoom++) {
      long first=reader.edgeTile(zoom,true),last=reader.edgeTile(zoom,false);
      require((first<0)==(last<0)&&(first<=last),"Invalid PMTiles sample addresses");
      if (first<0) {
        require(zoom!=reader.minZoom&&zoom!=reader.maxZoom,"PMTiles header zoom range differs from its stored tiles");
        continue;
      }
      sampleTile(reader,contract,audit,declared,first);
      if (last!=first) sampleTile(reader,contract,audit,declared,last);
    }
  }

  private static void sampleTile(DirectPmtilesReader reader,LayerContract contract,ValidateArchive.Audit audit,
      Set<String> declared,long id) throws Exception {
    var entry=reader.locate(id);
    require(entry!=null&&entry.length()<=MAXIMUM_COMPRESSED_SAMPLE,"Missing or oversized compressed PMTiles sample");
    inspectTile(id,DirectPmtilesReader.inflate(reader.tile(id),MAXIMUM_DECODED_SAMPLE),contract,audit,declared);
  }

  private static int zoom(String value) throws IOException {
    require(value.matches("[0-9]{1,2}"), "Invalid PMTiles zoom metadata");
    return Integer.parseInt(value);
  }

  static Map<String,Object> verify(Path archive,Path completion,Set<String> allowed,String scope,String mode,LayerContract contract) throws Exception {
    return verify(archive,completion,allowed,scope,mode,contract,1);
  }

  static Map<String,Object> verify(Path archive,Path completion,Set<String> allowed,String scope,String mode,LayerContract contract,
      int workers) throws Exception {
    require(completion!=null && allowed!=null && !allowed.isEmpty() && contract.layers().keySet().containsAll(allowed)
      && Set.of("planet","regional").contains(scope) && Set.of("deep","routine").contains(mode),"Invalid direct archive QA request");
    var before=SourceAcquisitionSupport.identity(archive);
    var proof=read(completion);var direct=proof.path("directPmtiles");
    require("pmtiles".equals(proof.path("archiveFormat").asText()) && "pass".equals(proof.path("status").asText())
      && mode.equals(proof.path("verificationMode").asText()) && proof.path("coverage").path("inlineSourcePayloadValidation").asBoolean()
      && proof.path("sourceCount").asInt()>=2 && proof.path("sourceCount").equals(proof.path("completedSources"))
      && "bst.direct-pmtiles/v1".equals(direct.path("schema").asText()) && "complete".equals(direct.path("status").asText()),
      "Completed owned direct PMTiles merge required");
    var audit=new ValidateArchive.Audit();
    var report=new LinkedHashMap<String,Object>();
    try(var reader=new DirectPmtilesReader(archive)){
      var metadata=reader.metadata;
      require(reader.addressed==direct.path("addressedTiles").asLong(-1) && reader.entries==direct.path("tileEntries").asLong(-1)
        && reader.contents==direct.path("tileContents").asLong(-1) && direct.path("omittedEmptyTiles").asLong(-1)>=0
        && reader.addressed+direct.path("omittedEmptyTiles").asLong()==proof.path("tiles").asLong(-1)
        && proof.path("tiles").equals(direct.path("sourceTiles")) && Files.size(archive)==direct.path("outputBytes").asLong(-1)
        && reader.dataBytes==direct.path("tileDataBytes").asLong(-1) && reader.leafBytes==direct.path("leafBytes").asLong(-1),
        "Direct PMTiles count/length differs from merge");
      require(reader.metadataGzipSha256.equals(direct.path("metadataGzipSha256").asText())
        && direct.path("boundsE7").equals(JSON.valueToTree(reader.bounds))
        && direct.path("center").equals(JSON.valueToTree(new int[]{reader.center[0],reader.center[1],reader.centerZoom}))
        && direct.path("minZoom").asInt(-1)==reader.minZoom && direct.path("maxZoom").asInt(-1)==reader.maxZoom,
        "PMTiles metadata or geographic header differs from frozen merge");
      require("pbf".equals(metadata.path("format").asText()) && metadata.path("vector_layers").isArray()
        && allowed.equals(new HashSet<>(Arrays.asList(metadata.path("rbt:implemented_layers").asText().split(",")))),"PMTiles layer metadata differs");
      require(metadata.path("rbt:source_scope").asText().equals(scope.equals("planet")?"Full verified planet and complete global ranks; no geographic crop":"Reference-complete buffered regional context; not global ranks"),"PMTiles source scope differs");
      var names=ValidateArchive.vectorLayerIds(metadata.path("vector_layers"),allowed);
      ValidateArchive.requireMergeVectorLayers(names,proof);
      require(reader.minZoom>=metadata.path("minzoom").asInt(99) && reader.maxZoom<=metadata.path("maxzoom").asInt(-1)
        && reader.bounds[0]<reader.bounds[2] && reader.bounds[1]<reader.bounds[3],"Direct PMTiles geographic or zoom metadata differs");
      if(mode.equals("deep")){
        require(proof.path("coverage").path("fullStoredPayloadConservation").asBoolean(),"Missing deep stored-tile conservation");
        scanTiles(reader, contract, audit, null, workers);
        require(audit.tiles==reader.addressed && allowed.containsAll(audit.layers.keySet()),"Decoded PMTiles data differs");
        ValidateArchive.requireVectorLayers(names,audit.layers.keySet());
        report.put("features",audit.features);
      }
      report.put("tiles",reader.addressed);report.put("addressedTiles",reader.addressed);report.put("omittedEmptyTiles",direct.path("omittedEmptyTiles").asLong());
    }
    require(before.equals(SourceAcquisitionSupport.identity(archive)),"Archive changed during direct verification");
    report.putAll(report(archive,mode,audit));
    report.put("coverage",Map.of("metadata",true,"producerCompletion",true,"sourceScope",scope,"fullTileDecode",mode.equals("deep"),"fullArchiveHash",false));
    return report;
  }

  private static void scanTiles(DirectPmtilesReader reader, LayerContract contract, ValidateArchive.Audit audit,
    Set<String> declaredLayers, int requestedWorkers) throws Exception {
    require(requestedWorkers>=1 && requestedWorkers<=MAX_DEEP_WORKERS, "Expected 1 to 4 deep PMTiles validation workers");
    int workers=effectiveDeepWorkers(requestedWorkers,Runtime.getRuntime().maxMemory());
    int[] observedZoom = {-1, -1};
    DirectPmtilesReader.RunVisitor observe = (first, count, stored) -> {
      if (observedZoom[0]<0) observedZoom[0]=tileZoom(first);
      observedZoom[1]=tileZoom(first+count-1);
    };
    if (workers==1) {
      reader.visitRuns((first, count, stored) -> {
        auditRun(reader,first,count,stored,contract,audit,declaredLayers,false);
        observe.run(first,count,stored);
      });
    } else {
      try (var queue=new DeepAuditQueue(workers,audit,reader,contract,declaredLayers)) {
        try {
          reader.visitRuns(queue::beforeRead, (first, count, stored) -> {
            observe.run(first,count,stored);
            queue.add(new StoredRun(first,count,stored));
          });
        } catch (Exception traversalFailure) {
          // A pending payload precedes a later directory/range-read failure.
          if (!queue.replayFailed) queue.drain();
          throw traversalFailure;
        }
        queue.drain();
      }
    }
    require(observedZoom[0]==reader.minZoom && observedZoom[1]==reader.maxZoom, "PMTiles header zoom range differs from its stored tiles");
  }

  static int effectiveDeepWorkers(int requestedWorkers, long maximumHeap) {
    long affordable=(maximumHeap-DEEP_SHARED_HEAP_ALLOWANCE)/DEEP_WORKER_HEAP_ALLOWANCE;
    return (int)Math.min(requestedWorkers,Math.max(1,affordable));
  }

  private static void auditRun(DirectPmtilesReader reader, long first, int count, byte[] stored, LayerContract contract,
      ValidateArchive.Audit audit, Set<String> declaredLayers, boolean interruptible) throws Exception {
    byte[] decoded=null;
    for (long id=first; id<first+count; id++) {
      if (interruptible && Thread.currentThread().isInterrupted()) throw new InterruptedException();
      int z=tileZoom(id);
      require(z>=reader.minZoom && z<=reader.maxZoom,"PMTiles tile lies outside the header zoom range");
      if (id==first) decoded=DirectPmtilesReader.inflate(stored,DirectPmtilesFormat.MAX_TILE);
      // The layer extent can change within a run at a zoom boundary.
      inspectTile(id,z,decoded,contract,audit,declaredLayers);
    }
  }

  private record StoredRun(long first, int count, byte[] data) {}

  private static final class DeepAuditQueue implements AutoCloseable {
    private static final long BATCH_BYTES=256L<<10;
    private static final int BATCH_RUNS=32;
    private static final int BATCH_ADDRESSES=64;
    private record Pending(long bytes, Future<ValidateArchive.Audit> audit) {}
    private final ExecutorService executor;
    private final int maximumPending;
    private final ValidateArchive.Audit target;
    private final DirectPmtilesReader reader;
    private final LayerContract contract;
    private final Set<String> layers;
    private final ArrayDeque<Pending> pending=new ArrayDeque<>();
    private List<StoredRun> batch=new ArrayList<>(BATCH_RUNS);
    private long outstanding, batchBytes;
    private int batchAddresses;
    private boolean replayFailed;

    DeepAuditQueue(int workers, ValidateArchive.Audit target, DirectPmtilesReader reader, LayerContract contract,
        Set<String> layers) {
      // Each worker holds at most one inflated payload, capped by MAX_TILE.
      executor=Executors.newFixedThreadPool(workers,Thread.ofPlatform().name("pmtiles-deep-audit-",0).factory());
      maximumPending=workers*2;
      this.target=target;
      this.reader=reader;
      this.contract=contract;
      this.layers=layers;
    }

    void beforeRead(int length) throws Exception {
      // Flush the partial batch before waiting if the next run will not fit alongside it.
      if (outstanding+batchBytes+length>DEEP_COMPRESSED_BUDGET) submit();
      while (pending.size()>=maximumPending || outstanding+length>DEEP_COMPRESSED_BUDGET) replay();
    }

    void add(StoredRun run) {
      batch.add(run);
      batchBytes+=run.data.length;
      batchAddresses+=run.count;
      if (batch.size()==BATCH_RUNS || batchAddresses>=BATCH_ADDRESSES || batchBytes>=BATCH_BYTES) submit();
    }

    private void submit() {
      if (batch.isEmpty()) return;
      List<StoredRun> runs=batch;
      pending.addLast(new Pending(batchBytes,executor.submit(() -> {
        var partial=new ValidateArchive.Audit();
        for (StoredRun run:runs) auditRun(reader,run.first,run.count,run.data,contract,partial,layers,true);
        return partial;
      })));
      outstanding+=batchBytes;
      batch=new ArrayList<>(BATCH_RUNS);
      batchBytes=0;
      batchAddresses=0;
    }

    private void replay() throws Exception {
      var first=pending.removeFirst();
      try {
        target.mergeTraversal(first.audit.get());
        outstanding-=first.bytes;
      } catch (InterruptedException interrupted) {
        replayFailed=true;
        Thread.currentThread().interrupt();
        throw interrupted;
      } catch (ExecutionException failed) {
        replayFailed=true;
        if (failed.getCause() instanceof Exception cause) throw cause;
        if (failed.getCause() instanceof Error cause) throw cause;
        throw failed;
      }
    }

    void drain() throws Exception {
      submit();
      while (!pending.isEmpty()) replay();
    }

    @Override public void close() {
      executor.shutdownNow();
      executor.close();
    }
  }

  private static int tileZoom(long id) {
    int z=0;
    while (id>=((1L<<(2*(z+1)))-1)/3) z++;
    return z;
  }

  private static void inspectTile(long id,byte[] decoded,LayerContract contract,ValidateArchive.Audit audit,
      Set<String> declaredLayers) throws Exception {
    inspectTile(id,tileZoom(id),decoded,contract,audit,declaredLayers);
  }

  private static void inspectTile(long id,int z,byte[] decoded,LayerContract contract,ValidateArchive.Audit audit,
      Set<String> declaredLayers) throws Exception {
    long distance=id-((1L<<(2*z))-1)/3;
    int x=0,y=0;
    for (int s=1;s<1<<z;s*=2) {
      int rx=(int)(distance/2)&1,ry=(int)(distance^rx)&1;
      if (ry==0) {if (rx==1) {x=s-1-x;y=s-1-y;}int swap=x;x=y;y=swap;}
      x+=s*rx;y+=s*ry;distance/=4;
    }
    ValidateArchive.inspectDecodedTile(decoded,z,x,y,contract,audit,declaredLayers);
  }

  private static Map<String,Object> report(Path archive, String mode, ValidateArchive.Audit audit) throws IOException {
    var report = new LinkedHashMap<String,Object>();
    report.put("status",audit.errors==0?"pass":"fail");report.put("archiveFormat","pmtiles");report.put("archive",archive.toAbsolutePath().toString());
    report.put("archiveBytes",Files.size(archive));report.put("verificationMode",mode);report.put("sampledTiles",0);report.put("sampledFeatures",0);
    report.put("layers",audit.layers);report.put("errors",audit.errors);report.put("examples",audit.examples);
    return report;
  }
}
