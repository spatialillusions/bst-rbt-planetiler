package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.Profile;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.collection.FeatureGroup;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.geo.TileCoord;
import com.onthegomap.planetiler.geo.TileOrder;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.render.RenderedFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.io.WKTReader;
import org.locationtech.jts.operation.valid.IsValidOp;

class PowerStationTileRecoveryTest {
  private static final String LAYER = "power_station_polygon";
  private static final TileCoord TILE = TileCoord.ofXYZ(141, 215, 9);
  // Only the exact geometry commands, IDs and typed attributes for R3 features 87-89
  // and the matching December 9 feature 88, with the original payload hashes.
  private static final Path FIXTURE = Path.of("src/test/resources/fixtures/power-station-polygon-z9-141-215.json");

  @Test void finalTileEncodingRecoversTheR3PinchedShellWithExactDecember9Coverage() throws Exception {
    var fixture = new ObjectMapper().readTree(FIXTURE.toFile());
    List<VectorTile.Feature> input = new ArrayList<>();
    for (var entry : fixture.path("r3Features")) input.add(fixtureFeature(entry));
    var reference = fixtureFeature(fixture.path("december9Feature"));
    var witness = input.get(1);
    var contract = new LayerContract(Path.of("config/layer-contract.json"));
    var stats = Stats.inMemory();

    // The full tile encoder with post-processing disabled produces the original failure.
    var unprocessed = encode(new Profile() {
      @Override public void processFeature(SourceFeature source, FeatureCollector collector) {}
    }, input, stats);
    var before = audit(unprocessed, contract);
    assertEquals(Map.of("invalid-polygon", 1L), before.categories);
    var error = new IsValidOp(witness.geometry().decode()).getValidationError();
    assertEquals(new Coordinate(105.875, 59.125), error.getCoordinate());
    assertEquals(249, witness.geometry().decode().getNumGeometries());

    var processed = encode(profile(contract, stats), input, stats);
    var audit = audit(processed, contract);
    assertEquals(0, audit.errors);
    assertEquals(3, audit.features);

    var layer = processed.toProto().getLayers(0);
    var originalLayer = unprocessed.toProto().getLayers(0);
    assertEquals(4096, layer.getExtent());
    assertEquals(originalLayer.getKeysList(), layer.getKeysList());
    assertEquals(originalLayer.getValuesList(), layer.getValuesList());
    assertEquals(originalLayer.getFeatures(0), layer.getFeatures(0));
    assertEquals(originalLayer.getFeatures(2), layer.getFeatures(2));
    assertEquals(originalLayer.getFeatures(1).toBuilder().clearGeometry().build(),
      layer.getFeatures(1).toBuilder().clearGeometry().build());
    var recovered = VectorTile.decodeParsed(processed.toProto()).get(1);
    assertEquals(reference.id(), recovered.id());
    assertEquals(reference.tags(), recovered.tags());
    var repaired = recovered.geometry().decode();
    var december9 = reference.geometry().decode();
    assertEquals(250, repaired.getNumGeometries());
    assertEquals(1080, repaired.getNumPoints());
    assertEquals(1167.5, repaired.getArea() * 256);
    assertEquals(december9.getEnvelopeInternal(), repaired.getEnvelopeInternal());
    assertTrue(december9.equalsTopo(repaired));
    assertEquals(december9.norm(), repaired.norm());
    assertEquals(1L, stats.dataErrors().get("power_station_polygon_tile_recovered").longValue());
  }

  @Test void recoveryChecksTheOutputGridWhenIntermediatePrecisionWasHigher() throws Exception {
    // At 1/64 px the bridge is open. At the z9 1/16 px grid its edges meet
    // and only the two rectangular faces have area.
    var polygon = new WKTReader().read("""
      POLYGON ((20 20, 22 20, 22 20.98, 24 20.98, 24 20, 26 20,
        26 22, 24 22, 24 21.02, 22 21.02, 22 22, 20 22, 20 20))
      """);
    var intermediate = VectorTile.encodeGeometry(polygon, 2);
    assertTrue(intermediate.decode().isValid());
    assertFalse(intermediate.rescale(0).decode().isValid());
    var feature = new VectorTile.Feature(LAYER, 37, intermediate, Map.of("area", 100.0));
    var stats = Stats.inMemory();
    var contract = new LayerContract(Path.of("config/layer-contract.json"));
    var processed = encode(profile(contract, stats), List.of(feature), stats);
    assertEquals(0, audit(processed, contract).errors);
    var actual = VectorTile.decodeParsed(processed.toProto()).getFirst();
    assertEquals(feature.id(), actual.id());
    assertEquals(feature.tags(), actual.tags());
    var rendered = actual.geometry().decode();
    assertEquals(2, rendered.getNumGeometries());
    assertEquals(8, rendered.getArea());
    assertEquals(polygon.getEnvelopeInternal(), rendered.getEnvelopeInternal());
  }

  private static RbtProfile profile(LayerContract contract, Stats stats) throws Exception {
    var profile = new RbtProfile(contract, new OsmMappings(Path.of("vendor/rbt-schema/import/osm")), Set.of(LAYER));
    profile.setStats(stats);
    return profile;
  }

  private static VectorTile.Feature fixtureFeature(JsonNode entry) {
    var commands = new int[entry.path("commands").size()];
    for (int i = 0; i < commands.length; i++) commands[i] = entry.path("commands").get(i).asInt();
    var attributes = entry.path("attributes");
    return new VectorTile.Feature(LAYER, entry.path("id").asLong(),
      new VectorTile.VectorGeometry(commands, GeometryType.POLYGON, 0),
      Map.of("area", attributes.path("area").asDouble(), "subclass", attributes.path("subclass").asText()));
  }

  private static VectorTile encode(Profile profile, List<VectorTile.Feature> input, Stats stats) throws Exception {
    var config = PlanetilerConfig.from(Arguments.of("minzoom", TILE.z(), "maxzoom", TILE.z()));
    var group = FeatureGroup.newInMemoryFeatureGroup(TileOrder.TMS, profile, config, stats);
    try (var encoder = group.newRenderedFeatureEncoder(); var writer = group.writerForThread()) {
      for (int i = 0; i < input.size(); i++) {
        writer.accept(encoder.apply(new RenderedFeature(TILE, input.get(i), i, Optional.empty())));
      }
    }
    return group.iterator().next().getVectorTile();
  }

  private static ValidateArchive.Audit audit(VectorTile tile, LayerContract contract) throws Exception {
    var audit = new ValidateArchive.Audit();
    ValidateArchive.inspectDecodedTile(tile.toProto().toByteArray(), TILE.z(), TILE.x(), TILE.y(), contract, audit,
      Set.of(LAYER));
    return audit;
  }
}
