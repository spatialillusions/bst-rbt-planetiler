package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ArchiveValidationTest {
  @Test void fullTileAuditDetectsWrongExtentAndInvalidPolygonInsteadOfAcceptingReadableMvt() throws Exception {
    var contract=new LayerContract(Path.of("config/layer-contract.json"));var reader=new org.locationtech.jts.io.WKTReader();
    var invalid=reader.read("POLYGON((10 10,12 12,10 12,12 10,10 10))");
    var tile=new com.onthegomap.planetiler.VectorTile();tile.addLayerFeatures("park_polygon",List.of(new com.onthegomap.planetiler.VectorTile.Feature("park_polygon",0,com.onthegomap.planetiler.VectorTile.encodeGeometry(invalid),Map.of("name","bad","area",1.0))));
    var audit=new ValidateArchive.Audit();ValidateArchive.inspectTile(tile.encode(),13,0,0,contract,audit);
    assertEquals(1,audit.tiles);assertEquals(1,audit.features);assertTrue(audit.categories.containsKey("extent"));assertTrue(audit.categories.containsKey("invalid-polygon"));
    var good=new com.onthegomap.planetiler.VectorTile(2);good.addLayerFeatures("park_polygon",List.of(new com.onthegomap.planetiler.VectorTile.Feature("park_polygon",0,com.onthegomap.planetiler.VectorTile.encodeGeometry(reader.read("POLYGON((10 10,12 10,12 12,10 10))"),2),Map.of("name","good","area",1.0))));
    var valid=new ValidateArchive.Audit();ValidateArchive.inspectTile(good.encode(),13,0,0,contract,valid);assertEquals(0,valid.errors);
  }
}
