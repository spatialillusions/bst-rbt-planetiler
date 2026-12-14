package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import mil.nga.geopackage.geom.GeoPackageGeometryData;
import mil.nga.sf.Point;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;

class NgaRenderSourcesTest {
  @TempDir Path directory;
  private static final Path CONFIG = Path.of("config/nga-rest-sources.json").toAbsolutePath();
  private static final Set<String> PLACES = Set.of("place_labels");

  @Test void explicitPlacesWinWithoutDefaultCacheAndCannotDowngradeToMissing() throws Exception {
    Path data = Files.writeString(directory.resolve("places.tsv"), "test data");
    Path receipt = directory.resolve("places.json");
    ObjectNode state = placeReceipt(data).put("scope", "global").putNull("requestBounds");
    publish(receipt, state);
    var explicit = Arguments.of("nga_places_path", data, "nga_places_manifest", receipt,
      "nga_configuration", CONFIG, "osm_path", directory.resolve("some-country.osm.pbf"),
      "bounds", "10,40,12,41");
    var strict = NgaRenderSources.resolve(explicit, PLACES, directory);
    var fallbackAllowed = Arguments.of("nga_outage_policy", "allow-partial").orElse(explicit);
    assertEquals(strict, NgaRenderSources.resolve(fallbackAllowed, PLACES, directory));
    assertEquals(data, strict.places().source().data());
    assertTrue(strict.affectedLayers().isEmpty());
    assertThrows(IOException.class, () -> NgaRenderSources.resolve(
      Arguments.of("nga_places_path", data, "nga_outage_policy", "allow-partial"), PLACES, directory));

    Files.writeString(data, "bad! data");
    assertThrows(IOException.class, () -> NgaRenderSources.resolve(fallbackAllowed, PLACES, directory));
  }

  @Test void regionalPlaceReceiptRequiresBothMatchingScopeAndLookupHalo() throws Exception {
    Path data = Files.writeString(directory.resolve("places.tsv"), "regional test data");
    Path receipt = directory.resolve("places.json");
    ObjectNode state = placeReceipt(data).put("scope", "test-country");
    state.putArray("requestBounds").add(9.5).add(39.5).add(12.5).add(41.5);
    publish(receipt, state);
    var args = Arguments.of("nga_places_path", data, "nga_places_manifest", receipt,
      "nga_configuration", CONFIG, "nga_outage_policy", "allow-partial",
      "osm_path", directory.resolve("test-country.osm.pbf"),
      "region", "test-country", "bounds", "10,40,12,41");
    assertNotNull(NgaRenderSources.resolve(args, PLACES, directory).places().source());
    for (var override : new Arguments[]{
      Arguments.of("region", "some-other-country"),
      Arguments.of("bounds", "10,40,12.1,41"),
      Arguments.of("bounds", "world")
    }) {
      assertThrows(IOException.class, () -> NgaRenderSources.resolve(override.orElse(args), PLACES, directory));
    }
  }

  @Test void cachedOutageVerifiesReboundAndLegacyReceiptPins() throws Exception {
    Path data = Files.writeString(directory.resolve("records.tsv"), "cached test data");
    Path receipt = directory.resolve("records.source.json");
    Path cohort = directory.resolve("acquisition-cohort.json");
    ObjectNode state = placeReceipt(data).put("scope", "global").putNull("requestBounds");
    publish(receipt, state);
    String localPin = sha(receipt), originalPin = "a".repeat(64);
    ObjectNode binding = object().put("sourceReceiptSha256", originalPin).put("materializedReceiptSha256", localPin);
    var identity = binding.putObject("identity").put("configurationSha256", sha(CONFIG))
      .put("family", "populated_places").put("scope", "global").putNull("requestBounds");
    var fallback = binding.putObject("ngaFallback").put("mode", "verified-cache").put("selectedReceiptSha256", originalPin);
    fallback.set("identity", identity.deepCopy());
    publish(cohort, binding);
    var args = Arguments.of("nga_places_path", data, "nga_places_manifest", receipt,
      "nga_configuration", CONFIG, "bounds", "10,40,12,41");
    assertEquals(fallback, NgaRenderSources.resolve(args, PLACES, directory).places().cachedOutage());

    binding.put("materializedReceiptSha256", "b".repeat(64));
    checkpoint(cohort, binding);
    assertThrows(IOException.class, () -> NgaRenderSources.resolve(args, PLACES, directory));
    binding.remove("materializedReceiptSha256");
    binding.put("sourceReceiptSha256", localPin);
    fallback.put("selectedReceiptSha256", localPin);
    checkpoint(cohort, binding);
    assertEquals(fallback, NgaRenderSources.resolve(args, PLACES, directory).places().cachedOutage());
  }

  @Test void partialBuildKeepsVerifiedPreparedDataAndOsmNamesAndRanks() throws Exception {
    Path labels = Files.writeString(directory.resolve("labels.parquet"), "synthetic prepared source");
    ObjectNode receipt = payloadReceipt(labels);
    var nga = receipt.putObject("signature").putArray("sources").addObject()
      .put("id", "nga_geonames_hydrographic").put("scope", "global").putNull("requestBounds")
      .put("sha256", "a".repeat(64)).put("manifestSha256", "b".repeat(64));
    Path labelsReceipt = labels.resolveSibling("labels.source.json");
    publish(labelsReceipt, receipt);
    var args = Arguments.of("nga_outage_policy", "allow-partial", "hydrographic_path", labels,
      "osm_path", directory.resolve("test-country.osm.pbf"), "bounds", "10,40,12,41");
    var layers = Set.of("place_labels", "hydrographic_label", "adm0_line");
    assertThrows(IOException.class, () -> NgaRenderSources.resolve(
      Arguments.of("nga_outage_policy", "strict").orElse(args), layers, directory));
    var selected = NgaRenderSources.resolve(args, layers, directory);
    assertEquals(Set.of("place_labels", "adm0_line"), selected.affectedLayers().keySet());
    assertEquals(labels, selected.layers().getFirst().data());
    assertNull(selected.places().source());
    var contract = new LayerContract(Path.of("config/layer-contract.json"));
    var mappings = new OsmMappings(Path.of("vendor/rbt-schema/import/osm"), "reference-2026-09");
    var profile = new RbtProfile(contract, mappings, layers);
    assertFalse(profile.extraArchiveMetadata().containsKey("rbt:nga_affected_layers"));
    profile.setNgaAffectedLayers(selected.affectedLayers());
    var metadata = profile.extraArchiveMetadata();
    assertEquals("partial-nga-outage", metadata.get("rbt:status"));
    assertEquals(JSON.valueToTree(selected.affectedLayers()), JSON.readTree(metadata.get("rbt:nga_affected_layers")));
    try (var places = selected.places().load(naturalEarth())) {
      var osm = SimpleFeature.create(new GeometryFactory().createPoint(new Coordinate(11, 40.5)),
        Map.of("name", "Local name", "place", "city", "capital", "yes"), "osm", null, 1_234_567);
      var features = new ArrayList<Map<String, Object>>();
      places.process(osm, null, mappings, (layer, source, collector, attrs) -> features.add(attrs));
      var attrs = features.getFirst();
      assertEquals("Local name", attrs.get("name"));
      assertEquals(1, attrs.get("rank"));
      assertEquals(2, attrs.get("capital"));
      assertNull(places.matchNga("Local name", null, 11, 40.5));
    }

    nga.put("scope", "elsewhere").putArray("requestBounds").add(1).add(2).add(3).add(4);
    checkpoint(labelsReceipt, receipt);
    assertThrows(IOException.class, () -> NgaRenderSources.resolve(args, layers, directory));
    assertThrows(IOException.class, () -> NgaRenderSources.resolve(args, Set.of("adm0_line"), directory));
  }

  @Test void explicitOsmReceiptChecksDigestWithoutTheDefaultSidecar() throws Exception {
    Path data = Files.writeString(directory.resolve("imported.osm.pbf"), "fake pbf");
    Path receipt = directory.resolve("import-result.json");
    ObjectNode state = payloadReceipt(data).put("status", "verified-planet-source");
    publish(receipt, state);
    assertTrue(same(state, RbtMain.verifiedOsmReceipt(data, receipt)));
    Files.writeString(data, "bad! pbf");
    assertThrows(IOException.class, () -> RbtMain.verifiedOsmReceipt(data, receipt));
  }

  private ObjectNode placeReceipt(Path data) throws Exception {
    return payloadReceipt(data).put("id", "nga_geonames_populated_places").put("rows", 1)
      .put("configSha256", sha(CONFIG)).put("service", read(CONFIG).path("service").asText() + "/3");
  }

  private static ObjectNode payloadReceipt(Path data) throws Exception {
    return object().put("status", "complete").put("path", data.toString()).put("bytes", Files.size(data))
      .put("sha256", sha(data));
  }

  private Path naturalEarth() throws Exception {
    Path path = directory.resolve("natural-earth.gpkg");
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + path);
         var sql = connection.createStatement()) {
      sql.execute("CREATE TABLE ne_10m_populated_places(name TEXT,nameascii TEXT,rank_max INTEGER,pop_max INTEGER,geom BLOB)");
      try (var insert = connection.prepareStatement("INSERT INTO ne_10m_populated_places VALUES ('Local name','Local name',14,1000,?)")) {
        insert.setBytes(1, GeoPackageGeometryData.bytes(4326, new Point(11, 40.5)));
        insert.executeUpdate();
      }
    }
    return path;
  }
}
