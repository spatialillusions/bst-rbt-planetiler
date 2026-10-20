package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EmptyBuildingShardValidationTest {
  @TempDir Path directory;
  @Test void defaultEmptyArchiveFailsAndExplicitShardProofCannotHideMissingDiagnosticsOrDrift() throws Exception {
    Path archive=directory.resolve("empty.mbtiles"),selectionFile=directory.resolve("selection.json");var json=new ObjectMapper();
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive);var sql=connection.createStatement()) {
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB)");
      sql.execute("CREATE TABLE metadata(name TEXT,value TEXT)");
      sql.execute("INSERT INTO metadata VALUES('rbt:building_owned_shard','true'),('rbt:implemented_layers','building_polygon')");
    }
    json.writeValue(selectionFile.toFile(),Map.of("formatVersion",1,"purpose","owned-building-shard","rectangles",List.of(List.of(-180,80,-179,85))));
    var selection=BuildingSelection.load(selectionFile);String artifact="a".repeat(64),previous=System.getProperty("rbt.profile.sha256");
    var proof=new java.util.LinkedHashMap<String,Object>(Map.of("status","partial-development","processingFailures",0,"osmPbfSourceRead",false,"profileArtifactSha256",artifact,"failureExamples",List.of(),"diagnosedSourceGeometryFailures",List.of(),"partialSourceGeometryAudit",List.of(),"buildingSelection",selection.provenance()));
    Path manifest=Path.of(archive+".build.json");json.writeValue(manifest.toFile(),proof);var contract=new LayerContract(Path.of("config/layer-contract.json"));
    proof.put("sdkGeometryFailureCount",0);json.writeValue(manifest.toFile(),proof);
    try {
      System.setProperty("rbt.profile.sha256",artifact);
      assertEquals("fail",ValidateArchive.scan(archive,contract).get("status"));
      var accepted=ValidateArchive.scan(archive,contract,true);assertEquals("pass-empty-owned-building-shard",accepted.get("status"));assertEquals(true,accepted.get("emptyOwnedBuildingShard"));assertEquals(0L,accepted.get("tiles"));
      proof.put("sdkGeometryFailureCount",1);json.writeValue(manifest.toFile(),proof);assertEquals("fail",ValidateArchive.scan(archive,contract,true).get("status"));proof.put("sdkGeometryFailureCount",0);
      proof.remove("partialSourceGeometryAudit");json.writeValue(manifest.toFile(),proof);assertEquals("fail",ValidateArchive.scan(archive,contract,true).get("status"));
      proof.put("partialSourceGeometryAudit",List.of());proof.put("profileArtifactSha256","b".repeat(64));json.writeValue(manifest.toFile(),proof);assertEquals("fail",ValidateArchive.scan(archive,contract,true).get("status"));
      proof.put("profileArtifactSha256",artifact);json.writeValue(manifest.toFile(),proof);Files.writeString(selectionFile,"{}");assertEquals("fail",ValidateArchive.scan(archive,contract,true).get("status"));
    } finally {if(previous==null)System.clearProperty("rbt.profile.sha256");else System.setProperty("rbt.profile.sha256",previous);}
  }
}
