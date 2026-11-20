package org.releasablebasemaptiles.rbt;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

/** Bounded archive/merge handoff check. Full tile/geometry decoding requires explicit deep mode. */
final class DirectPmtilesValidation {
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
      var names=new HashSet<String>();
      for(var layer:metadata.path("vector_layers"))require(allowed.contains(layer.path("id").asText())&&names.add(layer.path("id").asText()),"Unknown/duplicate PMTiles layer");
      require(reader.minZoom>=metadata.path("minzoom").asInt(99) && reader.maxZoom<=metadata.path("maxzoom").asInt(-1)
        && reader.bounds[0]<reader.bounds[2] && reader.bounds[1]<reader.bounds[3],"Direct PMTiles geographic or zoom metadata differs");
      if(mode.equals("deep")){
        require(proof.path("coverage").path("fullStoredPayloadConservation").asBoolean(),"Missing deep stored-tile conservation");
        reader.visit((id,stored)->{
          int z=0;while(id>=((1L<<(2*(z+1)))-1)/3)z++;
          long distance=id-((1L<<(2*z))-1)/3;
          int x=0,y=0;
          for(int s=1;s<1<<z;s*=2){
            int rx=(int)(distance/2)&1,ry=(int)(distance^rx)&1;
            if(ry==0){if(rx==1){x=s-1-x;y=s-1-y;}int t=x;x=y;y=t;}
            x+=s*rx;y+=s*ry;distance/=4;
          }
          ValidateArchive.inspectTile(DirectPmtilesReader.inflate(stored,DirectPmtilesFormat.MAX_TILE),z,x,y,contract,audit);
        });
        require(audit.tiles==reader.addressed && allowed.containsAll(audit.layers.keySet()),"Decoded PMTiles data differs");
        report.put("features",audit.features);
      }
      report.put("tiles",reader.addressed);report.put("addressedTiles",reader.addressed);report.put("omittedEmptyTiles",direct.path("omittedEmptyTiles").asLong());
    }
    require(before.equals(SourceAcquisitionSupport.identity(archive)),"Archive changed during direct verification");
    report.put("status",audit.errors==0?"pass":"fail");report.put("archiveFormat","pmtiles");report.put("archive",archive.toAbsolutePath().toString());
    report.put("archiveBytes",Files.size(archive));report.put("verificationMode",mode);report.put("sampledTiles",0);report.put("sampledFeatures",0);
    report.put("layers",audit.layers);report.put("errors",audit.errors);report.put("examples",audit.examples);
    report.put("coverage",Map.of("metadata",true,"producerCompletion",true,"sourceScope",scope,"fullTileDecode",mode.equals("deep"),"fullArchiveHash",false));
    return report;
  }
}
