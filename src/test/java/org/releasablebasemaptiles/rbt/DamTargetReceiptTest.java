package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DamTargetReceiptTest {
  @TempDir Path temporary;
  @Test void completeTargetSupersetRequiresBothTagKeysAndEveryInnerMember() throws Exception {
    Path input=temporary.resolve("targets.osm.pbf");Files.write(input,new byte[]{1});
    var json=new ObjectMapper();String parent="a".repeat(64),target="b".repeat(64);
    var state=json.createObjectNode();state.put("status","complete");state.put("kind","dam-targets-v1");state.put("parentSourceSha256",parent);state.put("sha256",target);state.put("bytes",1);state.put("nodeReferences","complete");
    state.set("filters",json.valueToTree(List.of("nwr/waterway=dam,weir,sluice_gate,flood_gate","nwr/water=dam,weir,sluice_gate,flood_gate")));
    state.set("areaMembers",json.valueToTree(Map.of("status","complete","inputSha256",target,"missingRequiredWayMembers",0,"missingIgnoredWayMembers",0)));
    state.set("waterwayMembers",json.valueToTree(Map.of("status","complete","inputSha256",target,"missingRequiredWayMembers",0)));
    Path receipt=Path.of(input+".source.json");json.writeValue(receipt.toFile(),state);
    assertDoesNotThrow(()->PrepareDamContext.validateTargetReceipt(input,parent,target));
    assertThrows(IllegalArgumentException.class,()->PrepareDamContext.validateTargetReceipt(input,"c".repeat(64),target));
    ((com.fasterxml.jackson.databind.node.ObjectNode)state.get("areaMembers")).put("missingIgnoredWayMembers",1);json.writeValue(receipt.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->PrepareDamContext.validateTargetReceipt(input,parent,target));
    ((com.fasterxml.jackson.databind.node.ObjectNode)state.get("areaMembers")).put("missingIgnoredWayMembers",0);
    state.set("filters",json.valueToTree(List.of("nwr/waterway=dam,weir,sluice_gate,flood_gate")));json.writeValue(receipt.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->PrepareDamContext.validateTargetReceipt(input,parent,target));
  }
}
