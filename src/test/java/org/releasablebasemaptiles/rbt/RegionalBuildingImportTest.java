package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RegionalBuildingImportTest {
  @TempDir Path temporary;

  @Test void importsPinnedGeoParquetUsingNativeDuckDb() throws Exception {
    var input=Path.of("src/test/resources/fixtures/building-dateline-synthetic.parquet").toRealPath();
    var output=temporary.toRealPath().resolve("buildings.json");
    var request=object().put("schema",ImportOvertureBuildings.SCHEMA).put("release","2026-11-18.0")
        .put("sourceDescription","Checked-in synthetic fixture").put("output",output.toString());
    request.set("processingBounds",JSON.valueToTree(List.of(179.0,19.0,180.0,23.0)));
    request.putArray("files").addObject().put("path",input.toString())
        .put("sha256","112e9bfcb6c43f6f65d3b85b8ad5541b6cb5086386c77622cb04a07e3ce4e7fb");

    var result=ImportOvertureBuildings.importSources(request);
    assertEquals("complete",result.path("status").asText());
    assertTrue(same(result,read(output)));
    var verification=result.path("files").get(0).path("schemaVerification");
    assertEquals(6,verification.path("rows").asLong());
    assertEquals(6,verification.path("sampleRows").asLong());
    assertEquals("OGC:CRS84",verification.path("crs").asText());
    assertTrue(verification.path("schema").has("geometry"));
  }
}
