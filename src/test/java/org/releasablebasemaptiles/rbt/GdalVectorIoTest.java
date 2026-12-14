package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

class GdalVectorIoTest {
  @TempDir Path root;

  @Test void packagedConfigurationIsUsedWhenTheRequestHasNoOverride() throws Exception {
    String key = "rbt.geodesic_config";
    Path installed = root.resolve("bound.json"), explicit = root.resolve("explicit.json");
    String previous = System.setProperty(key, installed.toString());
    try {
      assertEquals(installed, GdalVectorIo.requestConfiguration(object()));
      assertEquals(explicit, GdalVectorIo.requestConfiguration(object().put("gdalConfiguration", explicit.toString())));
      System.clearProperty(key);
      assertThrows(java.io.IOException.class, () -> GdalVectorIo.requestConfiguration(object()));
    } finally {
      if (previous == null) System.clearProperty(key);
      else System.setProperty(key, previous);
    }
  }

  Path configuration() {
    String value = System.getProperty("rbt.test.gdalConfiguration");
    Assumptions.assumeTrue(value != null, "Set rbt.test.gdalConfiguration for installed native integration qualification");
    return Path.of(value);
  }

  @Test void curvedSamplesAreReadableWithoutChangingRawGeometryOrFingerprints() throws Exception {
    // ISO MultiSurface containing a CurvePolygon with a circular ring (the raw FileGDB case).
    var encoded = java.nio.ByteBuffer.allocate(9 + 9 + 9 + 5 * 16).order(java.nio.ByteOrder.LITTLE_ENDIAN);
    encoded.put((byte) 1).putInt(12).putInt(1);
    encoded.put((byte) 1).putInt(10).putInt(1);
    encoded.put((byte) 1).putInt(8).putInt(5);
    for (double[] point : new double[][]{{19, 59}, {18, 60}, {17, 59}, {18, 58}, {19, 59}})
      encoded.putDouble(point[0]).putDouble(point[1]);
    try (var gdal = new GdalVectorIo(configuration())) {
      Path source = root.resolve("curves.gpkg");
      try (var writer = gdal.create(source, "curves", List.of(new GdalVectorIo.Field("name", 4)), 12)) {
        writer.write(new GdalVectorIo.Feature(java.util.Map.of("name", "curved area"), encoded.array(), 27));
      }
      List<GdalVectorIo.Feature> raw = new ArrayList<>(); gdal.read(source, "curves", raw::add);
      assertThrows(org.locationtech.jts.io.ParseException.class, () -> new WKBReader().read(raw.getFirst().wkb()));
      JsonNode fingerprint = gdal.fingerprint(source, "curves", false);
      List<GdalVectorIo.Feature> sampled = new ArrayList<>(); gdal.sample(source, "curves", 1, sampled::add);
      assertEquals(1, sampled.size()); assertEquals(27, sampled.getFirst().fid());
      assertEquals(raw.getFirst().properties(), sampled.getFirst().properties());
      var geometry = new WKBReader().read(sampled.getFirst().wkb());
      assertEquals("MultiPolygon", geometry.getGeometryType()); assertFalse(geometry.isEmpty());
      assertTrue(geometry.getNumPoints() > 5);
      assertTrue(same(fingerprint, gdal.fingerprint(source, "curves", false)));
      raw.clear(); gdal.read(source, "curves", raw::add);
      assertArrayEquals(encoded.array(), raw.getFirst().wkb());
    }
  }

  @Test void streamingPreservesFidTypedNullFieldsWkbAndTranslation() throws Exception {
    try (var gdal = new GdalVectorIo(configuration())) {
      Path source = root.resolve("source.gpkg");
      var expected = fixture(gdal, source);
      List<GdalVectorIo.Feature> rows = new ArrayList<>(); gdal.read(source, "ne_10m_land", rows::add);
      assertEquals(1, rows.size()); assertEquals(8, rows.getFirst().fid());
      assertEquals("Å quoted\"", rows.getFirst().properties().get("name")); assertEquals(1234567890123L, rows.getFirst().properties().get("population"));
      assertNull(rows.getFirst().properties().get("optional"));
      assertTrue(new WKBReader().read(expected.wkb()).equalsExact(new WKBReader().read(rows.getFirst().wkb())));
      Path translated = root.resolve("translated.gpkg");
      gdal.translate(source, "ne_10m_land", translated, "land", "GEOMETRY", false, true);
      rows.clear(); gdal.read(translated, "land", rows::add);
      assertEquals(8, rows.getFirst().fid()); assertEquals(expected.properties(), rows.getFirst().properties());
      assertEquals("4326", gdal.inspect(translated, "land").path("authorityCode").asText());
      PrepareVectorAdapters.quickCheck(translated);
    }
  }

  @Test void rawArchivePreparationAndNaturalEarthAdapterUseNormalEntryPoints() throws Exception {
    Path config = configuration();
    Path context = root.resolve("context"); Files.createDirectories(context.resolve("config"));
    Files.createDirectories(context.resolve("vendor/rbt-schema/carto_sql"));
    Files.writeString(context.resolve("vendor/rbt-schema/carto_sql/land.sql"), "SELECT * FROM aux_data.ne_10m_land");
    Path source = root.resolve("natural-earth.gpkg");
    try (var gdal = new GdalVectorIo(config)) { fixture(gdal, source); }
    Path raw = context.resolve("test-data/auxiliary/natural_earth_10m/natural_earth_vector.gpkg.zip"); Files.createDirectories(raw.getParent());
    try (var archive = new ZipOutputStream(Files.newOutputStream(raw))) {
      archive.putNextEntry(new ZipEntry("natural_earth_vector.gpkg")); Files.copy(source, archive); archive.closeEntry();
    }
    publish(Path.of(raw + ".source.json"), object().put("status", "complete").put("sha256", sha(raw)).put("bytes", Files.size(raw)).put("upstreamCommit", "fixture"));
    var catalog = object();
    var entry = catalog.putArray("entries").addObject().put("id", "natural_earth_10m").put("format", "gpkg").put("zipped", true)
      .put("path", "auxiliary/natural_earth_10m/natural_earth_vector.gpkg.zip");
    entry.putArray("importLayers").addObject().put("aux_file_name", "natural_earth_vector.gpkg").put("aux_layer_name", "ne_10m_land");
    publish(context.resolve("config/auxiliary-sources.json"), catalog);
    var request = object().put("context", context.toString()).put("gdalConfiguration", config.toString()).put("reserveBytes", 0);
    JsonNode rawResult = PrepareRawSources.prepare(request);
    assertEquals(1, rawResult.path("results").size());
    assertTrue(same(rawResult, PrepareRawSources.prepare(request)));
    request.putArray("sources").add("natural_earth_10m");
    JsonNode result = PrepareVectorAdapters.prepare(request);
    assertEquals("complete", result.path("status").asText());
    JsonNode adapter = result.path("results").get(0);
    assertEquals(1, adapter.path("layers").get(0).path("features").asInt());
    assertTrue(same(result, PrepareVectorAdapters.prepare(request)));
  }

  @Test void textInspectionRetainsQuotedRowsAndLongitudePolicy() throws Exception {
    Path text = root.resolve("names.tsv");
    Files.writeString(text, "\ufeffname\tlon\tlat\n\"line\nquoted\"\t190\t59\nempty\t\t\n");
    var result = PrepareRawSources.inspectText(object().put("id", "nga_fixture"),
      object().put("aux_load_options", "X_POSSIBLE_NAMES=lon Y_POSSIBLE_NAMES=lat"), text);
    assertEquals(2, result.path("rows").asInt()); assertEquals(1, result.path("missingCoordinates").asInt());
    assertEquals(-170, result.path("unwrappedLongitudes").get(0).path("normalizedLongitude").asInt());
    Files.writeString(text, "lon\tlat\n2\t99\n");
    assertThrows(Exception.class, () -> PrepareRawSources.inspectText(object().put("id", "nga_fixture"),
      object().put("aux_load_options", "X_POSSIBLE_NAMES=lon Y_POSSIBLE_NAMES=lat"), text));
  }

  @Test void pinnedDisdiLinearizationMatchesRetainedQualificationFingerprints() throws Exception {
    String archiveName = System.getProperty("rbt.test.disdiArchive");
    Assumptions.assumeTrue(archiveName != null, "Set rbt.test.disdiArchive for complete bounded FileGDB qualification");
    Path archive = Path.of(archiveName);
    JsonNode policy = read(Path.of("config/disdi-source-preparation.json"));
    assertEquals(policy.path("rawArchiveSha256").asText(), sha(archive));
    Path extracted = root.resolve("disdi-raw");
    var members = org.releasablebasemaptiles.rbt.acquisition.SourceArchives.extract(archive, extracted,
      policy.path("maximumExtractedBytes").asLong(), policy.path("expectedMembers").asInt() + 10, 0);
    assertEquals(policy.path("expectedMembers").asInt(), members.size());
    Path source;
    try (var paths = Files.list(extracted)) { source = paths.filter(path -> path.getFileName().toString().endsWith(".gdb")).findFirst().orElseThrow(); }
    try (var gdal = new GdalVectorIo(configuration())) {
      Path output = root.resolve("disdi.gpkg");
      for (JsonNode layer : policy.path("layers")) {
        String name = layer.path("layer").asText();
        Path part = root.resolve(name + "-linear.gpkg");
        gdal.translate(source, layer.path("sourceLayer").asText(), part, name, "CONVERT_TO_LINEAR", false, true);
        gdal.translate(part, name, output, name, "GEOMETRY", Files.exists(output), false);
        JsonNode actual = gdal.fingerprint(output, name, false);
        if (!same(actual, layer.path("fingerprint"))) {
          JsonNode normalized = gdal.fingerprint(output, name, true);
          var expected = ((com.fasterxml.jackson.databind.node.ObjectNode) layer.path("fingerprint")).deepCopy();
          expected.put("orderedFeatureSha256", layer.path("normalizedOrderedFeatureSha256").asText());
          assertTrue(same(normalized, expected), "DISDI typed ordered FID/schema/CRS/canonical WKB differs for " + name + " actual " + JSON.writeValueAsString(actual));
        }
      }
      PrepareVectorAdapters.quickCheck(output);
    }
  }

  @Test void updatedDisdiUsesActualInventoryAndCountsWithoutHistoricalBaselineConstraint() throws Exception {
    Path config = configuration(); Path context = root.resolve("updated-context"); Files.createDirectories(context.resolve("config"));
    Files.copy(Path.of("config/disdi-source-preparation.json"), context.resolve("config/disdi-source-preparation.json"));
    Path point = root.resolve("point.gpkg"), polygon = root.resolve("polygon.gpkg"), database = root.resolve("FY25Updated.gdb");
    try (var gdal = new GdalVectorIo(config)) {
      var fields = List.of(new GdalVectorIo.Field("featureName", 4), new GdalVectorIo.Field("featureDescription", 4));
      try (var writer = gdal.create(point, "point", fields, 1)) {
        writer.write(new GdalVectorIo.Feature(java.util.Map.of("featureName", "new point", "featureDescription", "installation"),
          new WKBWriter().write(new GeometryFactory().createPoint(new Coordinate(18, 59))), 41));
      }
      try (var writer = gdal.create(polygon, "polygon", fields, 3)) {
        var shape = new GeometryFactory().createPolygon(new Coordinate[]{new Coordinate(18, 59), new Coordinate(19, 59), new Coordinate(19, 60), new Coordinate(18, 59)});
        writer.write(new GdalVectorIo.Feature(java.util.Map.of("featureName", "new area", "featureDescription", "range"), new WKBWriter().write(shape), 84));
      }
      gdal.translate(point, "point", database, "FY25MirtaLocations", "POINT", false, true, "OpenFileGDB");
      gdal.translate(polygon, "polygon", database, "FY25MirtaLocations_A", "MULTIPOLYGON", true, true, "OpenFileGDB");
    }
    Path archive = context.resolve("test-data/auxiliary/disdi/installations_ranges.zip"); Files.createDirectories(archive.getParent());
    try (var zip = new ZipOutputStream(Files.newOutputStream(archive)); var paths = Files.walk(database)) {
      for (Path member : paths.filter(Files::isRegularFile).sorted().toList()) {
        zip.putNextEntry(new ZipEntry(database.getFileName() + "/" + database.relativize(member).toString().replace('\\', '/'))); Files.copy(member, zip); zip.closeEntry();
      }
    }
    publish(Path.of(archive + ".source.json"), object().put("status", "complete").put("sha256", sha(archive)).put("bytes", Files.size(archive)).put("upstreamCommit", "current-catalog"));
    var catalog = object();
    var entry = catalog.putArray("entries").addObject().put("id", "disdi").put("format", "gdb").put("zipped", true).put("path", "auxiliary/disdi/installations_ranges.zip");
    var layers = entry.putArray("importLayers");
    layers.addObject().put("aux_source_name", "*MirtaLocations").put("aux_layer_name", "MirtaLocations");
    layers.addObject().put("aux_source_name", "*MirtaLocations_A").put("aux_layer_name", "MirtaLocations_A");
    publish(context.resolve("config/auxiliary-sources.json"), catalog);
    var request = object().put("context", context.toString()).put("gdalConfiguration", config.toString()).put("reserveBytes", 0);
    PrepareRawSources.prepare(request); request.putArray("sources").add("disdi"); request.put("deep", true);
    JsonNode adapter = PrepareVectorAdapters.prepare(request).path("results").get(0);
    assertEquals("gdal-raw-linearized-disdi-v3", adapter.path("kind").asText()); assertEquals(sha(archive), adapter.path("sourceSha256").asText());
    for (JsonNode layer : adapter.path("layers")) { assertEquals(1, layer.path("sourceFeatures").asInt()); assertEquals(1, layer.path("features").asInt()); assertTrue(layer.has("comparison")); assertEquals(layer.path("inputFields"), layer.path("outputFields")); }
    assertEquals(SourceAcquisitionSupport.fingerprint(adapter.path("signature")), adapter.path("signatureSha256").asText());
    assertNotEquals(read(Path.of("config/disdi-source-preparation.json")).path("rawArchiveSha256").asText(), adapter.path("sourceSha256").asText());
  }

  private GdalVectorIo.Feature fixture(GdalVectorIo gdal, Path source) throws Exception {
    var shape = new GeometryFactory().createPolygon(new Coordinate[]{new Coordinate(18, 59), new Coordinate(19, 59), new Coordinate(19, 60), new Coordinate(18, 59)});
    var properties = new LinkedHashMap<String, Object>(); properties.put("name", "Å quoted\""); properties.put("population", 1234567890123L); properties.put("optional", null);
    var feature = new GdalVectorIo.Feature(properties, new WKBWriter().write(shape), 8);
    try (var writer = gdal.create(source, "ne_10m_land", List.of(new GdalVectorIo.Field("name", 4), new GdalVectorIo.Field("population", 12), new GdalVectorIo.Field("optional", 4)), 3)) { writer.write(feature); }
    return feature;
  }
}
