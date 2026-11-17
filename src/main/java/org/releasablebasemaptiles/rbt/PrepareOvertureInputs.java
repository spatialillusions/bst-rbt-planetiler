package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;

/** Bind verified canonical building shards directly, without an additional data copy. */
public final class PrepareOvertureInputs {
  private PrepareOvertureInputs() {}
  public static void main(String[] args) throws Exception {
    require(args.length==2&&args[0].equals("--request"),"Usage: prepare-building-inputs --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(prepare(read(Path.of(args[1])))));
  }

  public static ObjectNode prepare(JsonNode request) throws Exception {
    Path context=Path.of(text(request,"context")).toRealPath();
    Path catalog=context.resolve("config/auxiliary-sources.json");
    Path store=Path.of(text(request,"store")).toRealPath();
    Path output=Path.of(text(request,"output")).toAbsolutePath().normalize();
    var source=read(catalog);var bounds=request.path("processingBounds");
    require(bounds.isArray()&&bounds.size()==4,"Explicit building processing bounds required");
    double west=bounds.get(0).asDouble(Double.NaN),south=bounds.get(1).asDouble(Double.NaN),east=bounds.get(2).asDouble(Double.NaN),north=bounds.get(3).asDouble(Double.NaN);
    require(Double.isFinite(west)&&Double.isFinite(south)&&Double.isFinite(east)&&Double.isFinite(north)&&west>=-180&&east<=180&&south>=-90&&north<=90&&west<east&&south<north,"Invalid building scope bounds");
    String scope=request.path("scope").asText("regional");require(Set.of("global","regional").contains(scope),"Unknown building scope");
    require(!scope.equals("global")||west==-180&&east==180&&south==-90&&north==90,"Global building inventory needs world bounds");
    Files.createDirectories(output.getParent());
    try(var lock=new Locked(Path.of(output+".lock"))) {
      ObjectNode state=object().put("status","complete").put("formatVersion",1).put("id","overture-raw-inputs")
        .put("scope",scope).put("store",store.toString()).put("overtureRelease",source.path("overtureRelease").asText());
      state.set("processingBounds",bounds);state.set("pins",object().put("catalogSha256",sha(catalog)).put("preparerIdentity",SourceAcquisitionSupport.codeIdentity(PrepareOvertureInputs.class)));
      var files=state.putArray("files");long total=0;var ids=new HashSet<String>();
      for(var entry:source.path("entries")) {
        if(!entry.path("format").asText().equals("geoparquet")||!entry.path("product").asText("buildings/building").equals("buildings/building"))continue;
        String relative=text(entry,"path");require(relative.startsWith("overture/"),"Building catalog path needs Overture namespace");
        Path path=child(store,relative.substring("overture/".length())).toRealPath();
        require(path.startsWith(store)&&ids.add(text(entry,"id")),"Building input escapes store or duplicates member");
        Path receipt=Path.of(path+".source.json");JsonNode acquired=read(receipt);
        try(var guard=new SourceAcquisitionSupport.SourceGuard(path)) {
          require(acquired.path("status").asText().equals("complete")&&acquired.path("url").asText().equals(entry.path("url").asText())&&Files.size(path)==entry.path("expectedBytes").asLong()&&Files.size(path)==acquired.path("bytes").asLong(),"Building download provenance differs");
          String digest=SourceAcquisitionSupport.verifiedDigest(path,acquired);long bytes=Files.size(path);
          files.addObject().put("id",text(entry,"id")).put("path",path.toString()).put("bytes",bytes).put("sha256",digest)
            .put("mtimeNs",Files.getLastModifiedTime(path).to(TimeUnit.NANOSECONDS)).put("mtimeMillis",Files.getLastModifiedTime(path).toMillis()).put("downloadManifestSha256",sha(receipt));
          total=Math.addExact(total,bytes);
        }
      }
      require(!files.isEmpty(),"No verified building shards selected");state.put("bytes",total);
      if(Files.exists(output)) {
        ObjectNode previous=(ObjectNode)read(output);
        ObjectNode comparable=previous.deepCopy();
        comparable.remove("verifiedUtc");
        require(same(state,comparable),"Building source selection changed; use fresh output");
        return previous;
      }
      state.put("verifiedUtc",Instant.now().toString());publish(output,state);return state;
    }
  }
}
