package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

/** Bounded archive/merge handoff check. Full tile/geometry decoding requires explicit deep mode. */
final class DirectPmtilesValidation {
  private static final int MAXIMUM_COMPRESSED_SAMPLE=8*1024*1024,MAXIMUM_DECODED_SAMPLE=16*1024*1024;
  private static boolean directProducer(JsonNode metadata) {
    return metadata.path("rbt:direct_pmtiles").asText().equals("producer-v1");
  }

  static Map<String,Object> scanStandalone(Path archive, Set<String> selected, LayerContract contract) throws Exception {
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
      scanTiles(reader, contract, audit, names);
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
        scanTiles(reader,contract,audit,declared);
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
        scanTiles(reader, contract, audit, null);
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
    Set<String> declaredLayers) throws Exception {
    int[] observedZoom = {-1,-1};
    reader.visitRuns((first, count, stored) -> {
      byte[] decoded = null;
      for (long id = first; id < first + count; id++) {
        int z=0;while(id>=((1L<<(2*(z+1)))-1)/3)z++;
        require(z>=reader.minZoom && z<=reader.maxZoom, "PMTiles tile lies outside the header zoom range");
        if(observedZoom[0]<0)observedZoom[0]=z;
        observedZoom[1]=z;
        // A run can cross a zoom boundary, so each address still needs a full audit.
        if (id == first) decoded = DirectPmtilesReader.inflate(stored, DirectPmtilesFormat.MAX_TILE);
        inspectTile(id, decoded, contract, audit, declaredLayers);
      }
    });
    require(observedZoom[0]==reader.minZoom && observedZoom[1]==reader.maxZoom, "PMTiles header zoom range differs from its stored tiles");
  }
  private static void inspectTile(long id,byte[] decoded,LayerContract contract,ValidateArchive.Audit audit,
      Set<String> declaredLayers) throws Exception {
    int z=0;
    while (id>=((1L<<(2*(z+1)))-1)/3) z++;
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
