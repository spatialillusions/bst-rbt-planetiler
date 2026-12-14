package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.stats.Stats;
import java.io.DataInputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.locationtech.jts.io.WKBReader;
import org.releasablebasemaptiles.rbt.geometry.PolygonCoalescer;

/** Corrected lookup path against independent GEOS on the exact binary tree.
 * Existing PolygonCoalescerTest keeps its unchanged legacy/fallback assertions.
 */
@ResourceLock(Resources.SYSTEM_PROPERTIES)
class NormalizedGraphCoalescerTest {
  private static final Path FIXTURES = Path.of("src/test/resources/fixtures");
  private final Map<String,String> previous = new HashMap<>();

  @BeforeEach void enableCorrectedPathWithoutNativeFallback() {
    for (String key : List.of("rbt.experimental_normalized_graph_keys", "rbt.native_polygon_repair", "rbt.canonical_polygon_repair")) {
      previous.put(key, System.getProperty(key));
    }
    System.setProperty("rbt.experimental_normalized_graph_keys", "true");
    System.setProperty("rbt.native_polygon_repair", "false");
    System.setProperty("rbt.canonical_polygon_repair", "false");
  }

  @AfterEach void restoreProperties() {
    previous.forEach((key,value) -> {
      if (value == null) System.clearProperty(key); else System.setProperty(key,value);
    });
  }

  private static String sha(Path path) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));
  }

  private static void verify(String stem) throws Exception {
    var mapper = new ObjectMapper();
    var manifest = mapper.readTree(FIXTURES.resolve("coalescer-fixed-tree-native.json").toFile());
    var reference = java.util.stream.StreamSupport.stream(manifest.path("fixtures").spliterator(),false)
      .filter(row -> row.path("stem").asText().equals(stem)).findFirst().orElseThrow();
    Path source = FIXTURES.resolve(reference.path("originalFixture").asText());
    Path expectedFile = FIXTURES.resolve(reference.path("fixture").asText());
    assertEquals(reference.path("originalFixtureSha256").asText(), sha(source));
    assertEquals(reference.path("fixtureGzipSha256").asText(), sha(expectedFile));
    var features = new ArrayList<VectorTile.Feature>();
    int zoom;
    if (source.getFileName().toString().endsWith(".json.gz")) {
      try (var gzip = new GZIPInputStream(Files.newInputStream(source))) {
        var input = mapper.readTree(gzip); zoom = input.path("zoom").asInt();
        for (var row : input.path("features")) {
          @SuppressWarnings("unchecked") Map<String,Object> tags = mapper.convertValue(row.path("attributes"),Map.class);
          // Capture JSON alone cannot distinguish small Longs from Integers.
          // Restore the observed carriers explicitly for the ocean regressions.
          for (var entry : tags.entrySet()) {
            String carrier = row.path("attributeCarriers").path(entry.getKey()).asText("");
            if (carrier.equals("java.lang.Long")) {
              entry.setValue(new java.math.BigDecimal(entry.getValue().toString()).longValueExact());
            } else if (!carrier.isEmpty()) {
              assertNotNull(entry.getValue());
              assertEquals(carrier,entry.getValue().getClass().getName());
            }
          }
          features.add(new VectorTile.Feature(row.path("layer").asText(),row.path("id").asLong(),
            new VectorTile.VectorGeometry(mapper.convertValue(row.path("commands"),int[].class),
              GeometryType.valueOf(row.path("geometryType").asText()),row.path("scale").asInt()),tags));
        }
      }
    } else {
      zoom = 8;
      try (var input = new DataInputStream(new GZIPInputStream(Files.newInputStream(source)))) {
        int[] commands = new int[input.readInt()];
        for (int i = 0; i < commands.length; i++) commands[i] = input.readInt();
        features.add(new VectorTile.Feature("builtup_polygon",0,
          new VectorTile.VectorGeometry(commands,GeometryType.POLYGON,0),Map.of("class","osm")));
      }
    }
    var stats = Stats.inMemory();
    var output = PolygonCoalescer.coalesce(features,zoom,stats,2_000_000);
    assertEquals(1,output.size());
    assertEquals(features.getFirst().layer(),output.getFirst().layer());
    assertEquals(features.getFirst().id(),output.getFirst().id());
    assertEquals(features.getFirst().tags(),output.getFirst().tags());
    assertEquals(RbtPrecision.outputScale(zoom),output.getFirst().geometry().scale());
    var actual = output.getFirst().geometry().decode();
    try (var gzip = new GZIPInputStream(Files.newInputStream(expectedFile))) {
      var expected = new WKBReader().read(gzip.readAllBytes());
      assertTrue(actual.isValid());
      assertEquals(expected.getArea(),actual.getArea(),0);
      assertEquals(expected.getNumPoints(),actual.getNumPoints());
      assertTrue(expected.norm().equalsExact(actual.norm()), "Entire native fixed-tree reference must agree");
    }
    assertTrue(stats.dataErrors().containsKey("coalesce_union_repair"));
    assertFalse(stats.dataErrors().containsKey("coalesce_native_geos_repair"));
    assertFalse(stats.dataErrors().containsKey("coalesce_union_topology_repair"));
  }

  @Test void correctedTokyoCanonicalOrderMatchesNativeTree() throws Exception {
    System.setProperty("rbt.canonical_polygon_repair","true");
    verify("tokyo-coalescing");
  }

  @Test void correctedTokyoDefaultOrderMatchesNativeTree() throws Exception {
    verify("tokyo-mapping-order-z9");
  }

  @Test void correctedWashingtonMatchesNativeTreeWithoutErrorFallback() throws Exception {
    verify("washington-coalescing");
  }

  @Test void failedPlanetBuiltupTileRetainsUniformAreaWithoutChangingTheGlobalMode() throws Exception {
    var mapper = new ObjectMapper();
    var capture = FIXTURES.resolve("builtup-z7-uniform-topology-retry.json.gz");
    var features = new ArrayList<VectorTile.Feature>();
    try (var gzip = new GZIPInputStream(Files.newInputStream(capture))) {
      var source = mapper.readTree(gzip);
      assertEquals(7, source.path("zoom").asInt());
      for (var row : source.path("features")) {
        Map<String,Object> tags = mapper.convertValue(row.path("attributes"), new com.fasterxml.jackson.core.type.TypeReference<>() {});
        int[] commands = mapper.convertValue(row.path("commands"), int[].class);
        var polygon = new VectorTile.VectorGeometry(commands, GeometryType.POLYGON, row.path("scale").asInt());
        features.add(new VectorTile.Feature(row.path("layer").asText(), row.path("id").asLong(), polygon, tags));
      }
    }
    var expected = PolygonCoalescer.coalesce(features, 7).getFirst().geometry().decode().norm();
    System.setProperty("rbt.experimental_normalized_graph_keys", "false");
    var stats = Stats.inMemory();
    var recovered = PolygonCoalescer.coalesce(features, 7, stats, 2_000_000);
    assertEquals(1, recovered.size());
    assertEquals(features.getFirst().tags(), recovered.getFirst().tags());
    var actual = recovered.getFirst().geometry().decode();
    assertTrue(actual.isValid());
    assertTrue(expected.equalsExact(actual.norm()));
    assertTrue(stats.dataErrors().containsKey("coalesce_uniform_topology_retry"));
    assertFalse(org.locationtech.jts.operation.overlayng.OverlayGraphMode.usesUniformKeys());
  }

  @Test void correctedOceanZ8MatchesNativeTreeAndCapturedTile() throws Exception {
    verify("ocean-8-143-69");
  }

  @Test void correctedOceanZ9MatchesNativeTreeAndCapturedTile() throws Exception {
    verify("ocean-9-285-147");
  }

  @Test void correctedOceanZ11MatchesNativeTreeAndCapturedTile() throws Exception {
    verify("ocean-11-1092-520");
  }

  @Test void correctedCountryBuiltup140MatchesNativeTree() throws Exception {
    verify("builtup-8-140-81");
  }

  @Test void correctedCountryBuiltup142MatchesNativeTree() throws Exception {
    verify("builtup-8-142-81");
  }

  @Test void correctedCountryBuiltup145MatchesNativeTree() throws Exception {
    verify("builtup-8-145-74");
  }

  @Test void correctedCoalescingPreservesNativeGeometryAcrossWorkers() throws Exception {
    try (var pool = Executors.newFixedThreadPool(4)) {
      var tasks = new ArrayList<Callable<Void>>();
      for (int i = 0; i < 8; i++) tasks.add(() -> { verify("washington-coalescing"); return null; });
      for (var future : pool.invokeAll(tasks,60,TimeUnit.SECONDS)) assertDoesNotThrow(() -> future.get());
    }
  }
}
