package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import org.releasablebasemaptiles.rbt.acquisition.OvertureAcquisition;
import org.releasablebasemaptiles.rbt.acquisition.SourceTransfer;

/** Bind verified canonical building shards directly, without an additional data copy. */
public final class PrepareOvertureInputs {
  private static final String BUILDINGS = "buildings/building";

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
    var bounds=request.path("processingBounds");
    require(bounds.isArray()&&bounds.size()==4,"Explicit building processing bounds required");
    double west=bounds.get(0).asDouble(Double.NaN),south=bounds.get(1).asDouble(Double.NaN),east=bounds.get(2).asDouble(Double.NaN),north=bounds.get(3).asDouble(Double.NaN);
    require(Double.isFinite(west)&&Double.isFinite(south)&&Double.isFinite(east)&&Double.isFinite(north)&&west>=-180&&east<=180&&south>=-90&&north<=90&&west<east&&south<north,"Invalid building scope bounds");
    String scope=request.path("scope").asText("regional");require(Set.of("global","regional").contains(scope),"Unknown building scope");
    require(!scope.equals("global")||west==-180&&east==180&&south==-90&&north==90,"Global building inventory needs world bounds");
    boolean nativeSync = request.has("syncReceipt");
    require(nativeSync == request.has("plan"), "Supply both plan and syncReceipt for native Overture synchronization");
    require(!nativeSync || scope.equals("global"), "A native building sync receipt requires global scope");
    Path planPath = nativeSync ? Path.of(text(request, "plan")).toAbsolutePath().normalize() : null;
    Path syncPath = nativeSync ? Path.of(text(request, "syncReceipt")).toAbsolutePath().normalize() : null;
    Files.createDirectories(output.getParent());
    try(var lock=new Locked(Path.of(output+".lock"));
        var storeLock = nativeSync ? new Locked(child(store, ".update.lock")) : null;
        var catalogGuard = nativeSync ? new SourceAcquisitionSupport.SourceGuard(catalog) : null;
        var planGuard = nativeSync ? new SourceAcquisitionSupport.SourceGuard(planPath) : null;
        var syncGuard = nativeSync ? new SourceAcquisitionSupport.SourceGuard(syncPath) : null) {
      var source = read(catalog);
      var sync = nativeSync ? checkedSync(planPath, syncPath, store, text(source, "overtureRelease")) : null;
      ObjectNode state=object().put("status","complete").put("formatVersion",1).put("id","overture-raw-inputs")
        .put("scope",scope).put("store",store.toString()).put("overtureRelease",source.path("overtureRelease").asText());
      state.set("processingBounds",bounds);state.set("pins",object().put("catalogSha256",sha(catalog)).put("preparerIdentity",SourceAcquisitionSupport.codeIdentity(PrepareOvertureInputs.class)));
      if (sync != null) ((ObjectNode) state.path("pins")).put("overturePlanSha256", sync.planSha256())
        .put("overtureSyncReceiptSha256", sync.receiptSha256());
      var files=state.putArray("files");long total=0;var ids=new HashSet<String>();
      var paths = new HashSet<String>();
      for(var entry:source.path("entries")) {
        if(!entry.path("format").asText().equals("geoparquet")||!entry.path("product").asText(BUILDINGS).equals(BUILDINGS))continue;
        String relative=text(entry,"path");require(relative.startsWith("overture/"),"Building catalog path needs Overture namespace");
        String member = relative.substring("overture/".length());
        SyncMember synced = sync == null ? null : sync.members().get(member);
        if (sync != null) require(synced != null && same(synced.planEntry(), entry) && paths.add(member),
            "Native building plan and context catalog differ at " + relative);
        Path path=child(store,member).toRealPath();
        require(path.startsWith(store)&&ids.add(text(entry,"id")),"Building input escapes store or duplicates member");
        Path receipt=Path.of(path+".source.json");
        try(var guard=new SourceAcquisitionSupport.SourceGuard(path);
            var receiptGuard = nativeSync ? new SourceAcquisitionSupport.SourceGuard(receipt) : null) {
          JsonNode acquired=read(receipt);
          require(acquired.path("status").asText().equals("complete")&&acquired.path("url").asText().equals(entry.path("url").asText())&&Files.size(path)==entry.path("expectedBytes").asLong()&&Files.size(path)==acquired.path("bytes").asLong(),"Building download provenance differs");
          String digest = synced == null ? SourceAcquisitionSupport.verifiedDigest(path, acquired)
            : checkedSyncMember(path, entry, acquired, synced.receiptRow());
          long bytes=Files.size(path);
          files.addObject().put("id",text(entry,"id")).put("path",path.toString()).put("bytes",bytes).put("sha256",digest)
            .put("mtimeNs",Files.getLastModifiedTime(path).to(TimeUnit.NANOSECONDS)).put("mtimeMillis",Files.getLastModifiedTime(path).toMillis()).put("downloadManifestSha256",sha(receipt));
          total=Math.addExact(total,bytes);
        }
      }
      if (sync != null) {
        require(paths.equals(sync.members().keySet()), "Native building plan and context catalog inventory differ");
        catalogGuard.recheck();
        planGuard.recheck();
        syncGuard.recheck();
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

  private record SyncMember(JsonNode planEntry, JsonNode receiptRow) {}
  private record BuildingSync(String planSha256, String receiptSha256, Map<String, SyncMember> members) {}

  private static BuildingSync checkedSync(Path planPath, Path syncPath, Path store, String release) throws Exception {
    JsonNode plan = OvertureAcquisition.loadPlan(planPath);
    String planSha = text(plan, "planSha256");
    byte[] receiptBytes = readBytes(syncPath, 256 * MIB);
    JsonNode receipt = JSON.readTree(receiptBytes);
    require(receipt.path("kind").asText().equals("overture-sync-receipt-v2") &&
        receipt.path("status").asText().equals("complete") && receipt.path("errors").isArray() &&
        receipt.path("errors").isEmpty() && receipt.path("files").isArray() &&
        release.equals(text(plan, "release")) && release.equals(receipt.path("release").asText()) &&
        store.equals(Path.of(text(receipt, "store"))) && planSha.equals(receipt.path("planSha256").asText()) &&
        plan.path("products").equals(receipt.path("products")), "Complete native Overture sync receipt for the selected plan, release and store required");
    Map<String, JsonNode> planned = new HashMap<>();
    for (JsonNode item : plan.path("files")) planned.put(text(item, "relativePath"), item.path("entry"));
    Map<String, SyncMember> buildings = new HashMap<>();
    for (JsonNode row : receipt.path("files")) {
      String relative = text(row, "path");
      JsonNode entry = planned.remove(relative);
      require(entry != null && entry.path("product").equals(row.path("product")) &&
          row.path("action").asText().equals("verified-java"), "Unexpected or duplicate native Overture sync member " + relative);
      if (!BUILDINGS.equals(row.path("product").asText())) continue;
      JsonNode proof = row.path("parquet");
      require(proof.path("kind").asText().equals("parquet-footer-sample-v1") &&
          proof.path("product").asText().equals(BUILDINGS) && proof.path("crs").asText().equals("OGC:CRS84") &&
          proof.path("axisOrder").asText().equals("longitude-latitude") && proof.path("schema").has("id") &&
          proof.path("schema").has("geometry"), "Building sync member lacks native GeoParquet verification " + relative);
      buildings.put(relative, new SyncMember(entry, row));
    }
    require(planned.isEmpty() && !buildings.isEmpty(), "Native Overture sync receipt needs a complete, nonempty building product");
    return new BuildingSync(planSha, sha(receiptBytes), buildings);
  }

  private static String checkedSyncMember(Path path, JsonNode entry, JsonNode acquired, JsonNode row) throws Exception {
    long bytes = number(entry, "expectedBytes", -1);
    String digest = text(row, "sha256");
    JsonNode stamp = row.path("fileIdentity");
    require(bytes > 0 && bytes == number(row, "bytes", -1) && bytes == number(acquired, "bytes", -1) &&
        bytes == number(stamp, "size", -1) && digest.matches("[a-f0-9]{64}") && digest.equals(text(acquired, "sha256")) &&
        SourceTransfer.receiptEtag(acquired).equals(text(entry, "etag")) &&
        (!entry.hasNonNull("expectedSha256") || digest.equals(text(entry, "expectedSha256"))),
        "Native building sync differs from download provenance " + path);
    require(SourceAcquisitionSupport.matchesIdentity(path, stamp), "Native building sync file identity changed " + path);
    return digest;
  }
}
