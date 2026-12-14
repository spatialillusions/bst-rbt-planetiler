package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import vector_tile.VectorTileProto.Tile;

class ValidateArchiveParsedTileTest {
  private static final String LAYER = "adm0_label";

  @Test void parsesGeometryAndTypedAttributesAtTheOriginalExtent() throws Exception {
    Tile tile = Tile.newBuilder().addLayers(layer(16384)).build();
    var features = VectorTile.decodeParsed(tile);
    assertEquals(1, features.size());
    var feature = features.getFirst();
    assertEquals(37L, feature.id());
    assertEquals(Map.of("iso_3", "ABC", "area", 1.5, "status_cd", "invalid", "unknown", true), feature.tags());
    assertEquals(features, VectorTile.decode(tile.toByteArray()));
    assertEquals(2, feature.geometry().scale());
    assertEquals(1.0, feature.geometry().decode().getCoordinate().x);

    var audit = new ValidateArchive.Audit();
    ValidateArchive.inspectDecodedTile(tile.toByteArray(), 13, 3, 5, contract(), audit, Set.of());
    assertEquals(1, audit.tiles);
    assertEquals(Map.of(LAYER, 1L), audit.layers);
    assertEquals(Map.of("undeclared-layer", 1L, "unknown-attribute", 1L, "attribute-type", 1L), audit.categories);
    assertTrue(audit.examples.stream().allMatch(example -> example.get("xyz").equals(List.of(13, 3, 5))));
  }

  @Test void checksLayerExtentBeforeTheFeatureDecoderRejectsUnsupportedScaling() throws Exception {
    byte[] bytes = Tile.newBuilder().addLayers(layer(5000)).build().toByteArray();
    var audit = new ValidateArchive.Audit();
    var failure = assertThrows(IllegalArgumentException.class,
      () -> ValidateArchive.inspectDecodedTile(bytes, 13, 3, 5, contract(), audit, Set.of(LAYER)));
    assertEquals("Unsupported tile extent 5000", failure.getMessage());
    assertEquals(Map.of("extent", 1L), audit.categories);
    assertEquals(0, audit.features);
  }

  @Test void preservesTheByteApiErrorWrapperAndTheAuditParseException() throws Exception {
    byte[] bytes = {26, 2, 1};
    var wrapped = assertThrows(IllegalStateException.class, () -> VectorTile.decode(bytes));
    var cause = assertInstanceOf(InvalidProtocolBufferException.class, wrapped.getCause());
    var direct = assertThrows(InvalidProtocolBufferException.class,
      () -> ValidateArchive.inspectDecodedTile(bytes, 0, 0, 0, contract(), new ValidateArchive.Audit(), Set.of(LAYER)));
    assertEquals(cause.getMessage(), direct.getMessage());
  }

  private static LayerContract contract() throws Exception {
    return new LayerContract(Path.of("config/layer-contract.json"));
  }

  private static Tile.Layer.Builder layer(int extent) {
    return Tile.Layer.newBuilder().setVersion(2).setName(LAYER).setExtent(extent)
      .addAllKeys(List.of("iso_3", "area", "status_cd", "unknown"))
      .addValues(Tile.Value.newBuilder().setStringValue("ABC"))
      .addValues(Tile.Value.newBuilder().setDoubleValue(1.5))
      .addValues(Tile.Value.newBuilder().setStringValue("invalid"))
      .addValues(Tile.Value.newBuilder().setBoolValue(true))
      .addFeatures(Tile.Feature.newBuilder().setId(37).setType(Tile.GeomType.POINT)
        .addAllGeometry(List.of(9, 128, 0)).addAllTags(List.of(0, 0, 1, 1, 2, 2, 3, 3)));
  }
}
