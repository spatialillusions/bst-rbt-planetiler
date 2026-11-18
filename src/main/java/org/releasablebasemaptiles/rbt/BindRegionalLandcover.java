package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;

/** Adopt a closed regional extraction by reference, without another payload copy. */
public final class BindRegionalLandcover {
  private BindRegionalLandcover() {}
  public static void main(String[] args) throws Exception {
    require(args.length==2&&args[0].equals("--request"),"Usage: bind-regional-landcover --request REQUEST.json");
    bind(read(Path.of(args[1])));
  }

  public static ObjectNode bind(JsonNode request) throws Exception {
    JsonNode matched=read(Path.of(text(request,"matched_inputs")));
    require(matched.path("schema").asText().equals("bst.abt220.matched-regional-inputs/v1"),"Completed matched regional inputs required");
    JsonNode source=matched.path("landcover");Path path=Path.of(text(source,"path")).toRealPath();
    Path receipt=Path.of(path+".source.json");JsonNode prepared=read(receipt);
    try(var guard=new SourceAcquisitionSupport.SourceGuard(path)) {
      require(prepared.path("status").asText().equals("complete")&&prepared.path("schema").asText().equals("abt.overture-landcover-extract/v1")
        &&prepared.path("source").asText().equals("fresh-raw-parquet")&&prepared.path("product").asText().equals("base/land_cover")
        &&prepared.path("upstreamCommit").asText().equals("9f1f2a3e90176be19f5b8acc398a1123bb140654")
        &&prepared.path("bytes").asLong()==Files.size(path)&&prepared.path("sha256").asText().equals(source.path("sha256").asText()),"Regional land-cover receipt differs");
      String digest=SourceAcquisitionSupport.verifiedDigest(path,prepared);
      ObjectNode result=object().put("operation","canonical-source-reference").put("scope","shared neutral regional selection");
      result.set("input",source);result.set("receipt",PrepareSourceReaders.pin(receipt));
      result.set("output",object().put("path",path.toString()).put("bytes",Files.size(path)).put("sha256",digest)
        .set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(path))));
      Path output=Path.of(text(request,"output"));
      if(Files.exists(output))require(same(read(output),result),"Regional binding changed");else publish(output,result);
      System.out.println(JSON.writeValueAsString(result));return result;
    }
  }
}
