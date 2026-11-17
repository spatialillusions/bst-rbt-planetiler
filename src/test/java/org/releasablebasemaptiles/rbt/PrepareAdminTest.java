package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PrepareAdminTest {
  @Test void rejectsIncompleteOrRedirectedCachedLayers() {
    var outputs = new com.fasterxml.jackson.databind.ObjectMapper().createArrayNode();
    Path root = Path.of("prepared");
    assertThrows(IllegalArgumentException.class, () -> PrepareAdmin.validateCachedLayers(outputs, root));
    for (String layer : java.util.List.of("adm0_line", "adm0_label", "adm1_line", "adm1_label", "adm2_line", "adm2_label")) {
      outputs.addObject().put("layer", layer).put("path", root.resolve(layer + ".parquet").toString()).put("rows", 1);
    }
    assertDoesNotThrow(() -> PrepareAdmin.validateCachedLayers(outputs, root));
    ((com.fasterxml.jackson.databind.node.ObjectNode) outputs.get(0)).put("path", "other.parquet");
    assertThrows(IllegalArgumentException.class, () -> PrepareAdmin.validateCachedLayers(outputs, root));
  }

  @Test void preservesEveryPreviousAdaptedSelect() throws Exception {
    String sql = Files.readString(Path.of("vendor/rbt-schema/carto_sql/027_admin.sql")).replace("\r\n", "\n");
    var expected = Map.of(
      "adm0_line", "1ad8200bed5b11ad02274c4bdfe0ecf3360d8970f46da3ca0da79c348dcb51d1",
      "adm0_label", "c23a0479165deb9bd2aee231d580f59782247257def9f6df097b2e3dc53bea62",
      "adm1_line", "b0f8aa260ef020ffb74feca5c96a10ab23d738f17f7de534bc951796cff313d7",
      "adm1_label", "c310bc4e00e3a78853c072870e892208ef1254592f871e0b67407a27193577c5",
      "adm2_line", "46da17044025a440d64d60ed9893eeac5d0117a5b184e5ec313650a1a4e582ce",
      "adm2_label", "a2692ff5a409527bcacb852c3926c38db5ab3559403b34ad099e2a1b6961afb4");
    for (var entry : expected.entrySet()) {
      String actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(
        PrepareAdmin.selection(sql, entry.getKey()).getBytes(StandardCharsets.UTF_8)));
      assertEquals(entry.getValue(), actual, entry.getKey());
    }
    assertEquals(6, PrepareAdmin.policy(sql).size());
    assertThrows(IllegalArgumentException.class, () -> PrepareAdmin.selection(sql, "unrecognized"));
  }
}
