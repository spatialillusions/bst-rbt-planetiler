package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.JSON;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;

class DamTargetReceiptTest {
  @TempDir Path temporary;

  @Test void explicitParentReceiptMustMatchSelectedPathAndContent() throws Exception {
    Path source=Files.writeString(temporary.resolve("source.osm.pbf"),"pbf contents");
    Path other=Files.writeString(temporary.resolve("other.osm.pbf"),"pbf contents");
    Path receipt=temporary.resolve("verified.json");
    String sha=DamDependencyIndex.sha256(source);
    ObjectNode state=parentReceipt(source,sha);
    JSON.writeValue(receipt.toFile(),state);
    assertEquals(new PrepareDamContext.InputDigests(sha,sha),guardedFullSource(source,receipt));
    assertEquals(new PrepareDamContext.InputDigests(sha,sha),guardedFullSource(source,null));
    assertThrows(IllegalArgumentException.class,()->guardedFullSource(other,receipt));

    Files.writeString(source,"new contents");
    state.putObject("fileIdentity").put("inode",0);
    JSON.writeValue(receipt.toFile(),state);
    assertThrows(IOException.class,()->guardedFullSource(source,receipt));
  }

  @Test @EnabledOnOs(OS.WINDOWS)
  void windowsFullSourceUsesBoundDigestWithoutReadingForEitherIdentity() throws Exception {
    Path source=Files.writeString(temporary.resolve("source.osm.pbf"),"pbf contents");
    Path receipt=temporary.resolve("verified.json");
    // A synthetic bound digest makes a redundant content hash observable.
    String digest="a".repeat(64);
    assertNotEquals(digest,DamDependencyIndex.sha256(source));
    JSON.writeValue(receipt.toFile(),parentReceipt(source,digest));
    assertEquals(new PrepareDamContext.InputDigests(digest,digest),guardedFullSource(source,receipt));
  }

  private static ObjectNode parentReceipt(Path source,String digest) throws Exception {
    var state=JSON.createObjectNode().put("status","verified-planet-source")
      .put("path",source.toString()).put("bytes",Files.size(source)).put("sha256",digest);
    state.set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(source)));
    return state;
  }

  private static PrepareDamContext.InputDigests guardedFullSource(Path source,Path receipt) throws Exception {
    try (var sourceGuard=new SourceAcquisitionSupport.SourceGuard(source);
         var receiptGuard=receipt==null?null:new SourceAcquisitionSupport.SourceGuard(receipt)) {
      var digests=PrepareDamContext.inputDigests(source,source,receipt,null);
      digests.recheckTarget(source);
      return digests;
    }
  }

  @Test void completeTargetSupersetRequiresBothTagKeysAndEveryInnerMember() throws Exception {
    Path input=temporary.resolve("targets.osm.pbf");Files.write(input,new byte[]{1});
    Path source=Files.write(temporary.resolve("parent.osm.pbf"),new byte[]{2});
    var json=new ObjectMapper();String parent=DamDependencyIndex.sha256(source),target=DamDependencyIndex.sha256(input);
    var state=json.createObjectNode();state.put("status","complete");state.put("kind","dam-targets-v1");state.put("parentSourceSha256",parent);state.put("sha256",target);state.put("bytes",1);state.put("nodeReferences","complete");
    state.set("filters",json.valueToTree(List.of("nwr/waterway=dam,weir,sluice_gate,flood_gate","nwr/water=dam,weir,sluice_gate,flood_gate")));
    state.set("areaMembers",json.valueToTree(Map.of("status","complete","inputSha256",target,"missingRequiredWayMembers",0,"missingIgnoredWayMembers",0)));
    state.set("waterwayMembers",json.valueToTree(Map.of("status","complete","inputSha256",target,"missingRequiredWayMembers",0)));
    Path receipt=Path.of(input+".source.json");json.writeValue(receipt.toFile(),state);
    assertDoesNotThrow(()->PrepareDamContext.validateTargetReceipt(input,parent,target));
    try (var sourceGuard=new SourceAcquisitionSupport.SourceGuard(source);
         var targetGuard=new SourceAcquisitionSupport.SourceGuard(input);
         var receiptGuard=new SourceAcquisitionSupport.SourceGuard(receipt)) {
      assertEquals(new PrepareDamContext.InputDigests(parent,target),PrepareDamContext.inputDigests(source,input,null,receipt));
    }
    Files.write(input,new byte[]{9});
    try (var sourceGuard=new SourceAcquisitionSupport.SourceGuard(source);
         var targetGuard=new SourceAcquisitionSupport.SourceGuard(input);
         var receiptGuard=new SourceAcquisitionSupport.SourceGuard(receipt)) {
      assertThrows(IOException.class,()->PrepareDamContext.inputDigests(source,input,null,receipt));
    }
    assertThrows(IllegalArgumentException.class,()->PrepareDamContext.validateTargetReceipt(input,"c".repeat(64),target));
    ((com.fasterxml.jackson.databind.node.ObjectNode)state.get("areaMembers")).put("missingIgnoredWayMembers",1);json.writeValue(receipt.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->PrepareDamContext.validateTargetReceipt(input,parent,target));
    ((com.fasterxml.jackson.databind.node.ObjectNode)state.get("areaMembers")).put("missingIgnoredWayMembers",0);
    state.set("filters",json.valueToTree(List.of("nwr/waterway=dam,weir,sluice_gate,flood_gate")));json.writeValue(receipt.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->PrepareDamContext.validateTargetReceipt(input,parent,target));
  }
}
