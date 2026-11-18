package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PrepareNgaSnapshotTest {
  private static final ObjectMapper JSON = new ObjectMapper();
  @TempDir Path temporary;

  @Test void preservesPythonFloatSpelling() {
    double[] numbers = {0.0, -0.0, 1.0, 1e-4, 1e-5, 1e15, 1e16, 1e23,
      Double.MIN_VALUE, Double.MAX_VALUE, -123.456, Math.nextUp(1.0)};
    String[] expected = {"0.0", "-0.0", "1.0", "0.0001", "1e-05", "1000000000000000.0",
      "1e+16", "1e+23", "5e-324", "1.7976931348623157e+308", "-123.456", "1.0000000000000002"};
    for (int index = 0; index < numbers.length; index++) {
      assertEquals(expected[index], PrepareNgaSnapshot.pythonFloat(numbers[index]));
    }
    assertThrows(IllegalArgumentException.class, () -> PrepareNgaSnapshot.pythonFloat(Double.NaN));
  }

  @Test void assemblesExactTsvWithoutOriginalPayload() throws Exception {
    ObjectNode request = fixture();
    Path raw = Path.of(request.path("source_directory").asText());
    var result = PrepareNgaSnapshot.generate(request);
    Path output = Path.of(request.path("output").asText());
    assertEquals(expected(), Files.readString(output.resolve("records.tsv")));
    assertEquals(2, result.path("rows").asInt());
    assertEquals("java", result.path("implementation").asText());
    assertFalse(result.path("original_tsv_read").asBoolean());
    assertFalse(Files.exists(raw.resolve("records.tsv")));
    assertTrue(Files.exists(output.resolve("records.source.json")));
    assertFalse(Files.exists(output.resolve("records.tsv.part")));
  }

  @Test void rejectsChangedPageAndPublishesFailureReceipt() throws Exception {
    ObjectNode request = fixture();
    Path raw = Path.of(request.path("source_directory").asText());
    Files.write(raw.resolve("pages/000000000001-000000000002.json.gz"), new byte[]{0});
    assertThrows(IllegalArgumentException.class, () -> PrepareNgaSnapshot.generate(request));
    Path output = Path.of(request.path("output").asText());
    assertFalse(Files.exists(output.resolve("records.tsv")));
    assertFalse(Files.exists(output.resolve("result.json")));
    assertTrue(Files.exists(output.resolve("result.failed.json")));
  }

  @Test void rejectsMembershipAndCoordinateChanges() throws Exception {
    ObjectNode request = fixture();
    Path raw = Path.of(request.path("source_directory").asText());
    Path page = raw.resolve("pages/000000000001-000000000002.json.gz");
    writePage(page, "{\"features\":[{\"attributes\":{\"objectid\":2,\"long_dd\":999,\"lat_dd\":1}}]}");
    ObjectNode receipt = (ObjectNode) JSON.readTree(Path.of(page + ".source.json").toFile());
    receipt.put("sha256", PreparePlaceIndex.sha256(page));
    JSON.writeValue(Path.of(page + ".source.json").toFile(), receipt);
    assertThrows(IllegalArgumentException.class, () -> PrepareNgaSnapshot.generate(request));
    assertFalse(Files.exists(Path.of(request.path("output").asText()).resolve("records.tsv")));
  }

  @Test void lockInteroperatesWithOtherJavaAssemblies() throws Exception {
    ObjectNode request = fixture();
    Path raw = Path.of(request.path("source_directory").asText());
    Files.write(raw.resolve("download.lock"), new byte[]{'0'});
    try (var channel = java.nio.channels.FileChannel.open(raw.resolve("download.lock"),
        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE);
         var lock = channel.lock(0, 1, false)) {
      assertThrows(java.nio.channels.OverlappingFileLockException.class, () -> PrepareNgaSnapshot.generate(request));
    }
  }

  @Test void rejectsExistingOutputAndSmallBudget() throws Exception {
    ObjectNode request = fixture();
    Path output = Path.of(request.path("output").asText());
    request.put("maximum_output_bytes", 1);
    assertThrows(IllegalArgumentException.class, () -> PrepareNgaSnapshot.generate(request));
    assertFalse(Files.exists(output.resolve("records.tsv")));
    request.put("maximum_output_bytes", 10000);
    assertThrows(IllegalArgumentException.class, () -> PrepareNgaSnapshot.generate(request));
  }

  private static String expected() {
    return "objectid\tlong_dd\tlat_dd\tcc_ft\tname\tflag\tmissing\n"
      + "1\t1e-05\t-0.0\tSE\t\"å\t\"\"quoted\"\"\nname\"\tTrue\t\n"
      + "2\t10\t20.0\t\tplain\tFalse\t\n";
  }

  private ObjectNode fixture() throws Exception {
    Path root = temporary.toRealPath();
    Path raw = root.resolve("raw");
    Files.createDirectories(raw.resolve("pages"));
    Path configuration = root.resolve("config.json");
    Files.writeString(configuration, "{\"fields\":[\"objectid\",\"long_dd\",\"lat_dd\",\"cc_ft\",\"name\",\"flag\",\"missing\"],\"pageSize\":2}");
    Path metadata = raw.resolve("service-metadata.json");
    ObjectNode meta = JSON.createObjectNode();
    var fields = meta.putArray("fields");
    for (String name : new String[]{"objectid", "long_dd", "lat_dd", "cc_ft", "name", "flag", "missing"}) fields.addObject().put("name", name);
    JSON.writeValue(metadata.toFile(), meta);
    ObjectNode snapshot = JSON.createObjectNode();
    snapshot.put("service", "fixture").put("count", 2).putNull("requestBounds")
      .put("configSha256", PreparePlaceIndex.sha256(configuration)).put("metadataSha256", PreparePlaceIndex.sha256(metadata));
    snapshot.putArray("objectIds").add(1).add(2);
    JSON.writeValue(raw.resolve("snapshot.json").toFile(), snapshot);
    Path page = raw.resolve("pages/000000000001-000000000002.json.gz");
    writePage(page, "{\"features\":[{\"attributes\":{\"objectid\":1,\"long_dd\":0.00001,\"lat_dd\":-0.0,\"cc_ft\":\"SE\",\"name\":\"å\\t\\\"quoted\\\"\\nname\",\"flag\":true}},"
      + "{\"attributes\":{\"objectid\":2,\"long_dd\":10,\"lat_dd\":20.0,\"cc_ft\":null,\"name\":\"plain\",\"flag\":false}}]}");
    ObjectNode pageReceipt = JSON.createObjectNode();
    pageReceipt.put("status", "complete").put("sha256", PreparePlaceIndex.sha256(page))
      .put("rows", 2).put("firstId", 1).put("lastId", 2);
    JSON.writeValue(Path.of(page + ".source.json").toFile(), pageReceipt);
    Path expected = root.resolve("expected.tsv");
    Files.writeString(expected, expected());
    ObjectNode original = JSON.createObjectNode();
    original.put("status", "complete").put("scope", "global").putNull("requestBounds")
      .put("service", "fixture").put("rows", 2).put("bytes", Files.size(expected))
      .put("sha256", PreparePlaceIndex.sha256(expected)).put("configSha256", PreparePlaceIndex.sha256(configuration))
      .put("snapshotSha256", PreparePlaceIndex.sha256(raw.resolve("snapshot.json")));
    original.putObject("countryCounts").put("SE", 1).put("", 1);
    JSON.writeValue(raw.resolve("records.source.json").toFile(), original);
    ObjectNode request = JSON.createObjectNode();
    request.put("schema", "bst.nga-fresh-snapshot/v1").put("source_directory", raw.toString())
      .put("configuration", configuration.toString()).put("output", root.resolve("output").toString())
      .put("maximum_output_bytes", 10000);
    return request;
  }

  private static void writePage(Path path, String text) throws Exception {
    try (var stream = new GZIPOutputStream(Files.newOutputStream(path))) {
      stream.write(text.getBytes(StandardCharsets.UTF_8));
    }
  }
}
