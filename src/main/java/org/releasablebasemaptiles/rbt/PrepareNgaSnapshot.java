package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/** Offline, bounded NGA snapshot assembly. All conversion and receipts run on the JVM. */
public final class PrepareNgaSnapshot {
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final long MIB = 1024L * 1024;
  private final Map<Path, Input> inputs = new LinkedHashMap<>();

  private record Identity(String fileKey, long size, long modifiedNanos) {}
  private record Input(Map<String, Object> pin, Identity identity) {}

  private PrepareNgaSnapshot() {}

  public static void main(String[] arguments) throws Exception {
    if (arguments.length != 2 || !List.of("--request-json", "--request").contains(arguments[0])) {
      throw new IllegalArgumentException("Usage: PrepareNgaSnapshot --request REQUEST.json or --request-json JSON");
    }
    byte[] request = arguments[0].equals("--request")
      ? boundedRead(Path.of(arguments[1]), 2 * MIB)
      : arguments[1].getBytes(StandardCharsets.UTF_8);
    require(request.length <= 2 * MIB, "Snapshot request exceeds the metadata limit");
    System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(generate(JSON.readTree(request))));
  }

  public static ObjectNode generate(JsonNode request) throws Exception {
    return new PrepareNgaSnapshot().assemble(request);
  }

  private ObjectNode assemble(JsonNode request) throws Exception {
    require(request.path("schema").asText().equals("bst.nga-fresh-snapshot/v1"),
      "Explicit frozen NGA snapshot request required");
    Path raw = physical(Path.of(text(request, "source_directory")), true);
    Path output = physical(Path.of(text(request, "output")), false);
    Path configuration = physical(Path.of(text(request, "configuration")), true);
    require(!Files.exists(output, LinkOption.NOFOLLOW_LINKS) && !output.startsWith(raw) && !raw.startsWith(output),
      "Fresh disjoint NGA output root required");
    long maximum = integer(request, "maximum_output_bytes");
    require(maximum > 0 && maximum <= 4L * 1024 * MIB, "Finite NGA output byte budget required");
    Files.createDirectories(output.getParent());
    Files.createDirectory(output);
    String started = Instant.now().toString();
    boolean published = false;
    try (var lockChannel = FileChannel.open(raw.resolve("download.lock"), StandardOpenOption.CREATE,
        StandardOpenOption.READ, StandardOpenOption.WRITE)) {
      if (lockChannel.size() == 0) lockChannel.write(ByteBuffer.wrap(new byte[]{'0'}), 0);
      try (var lock = lockChannel.tryLock(0, 1, false)) {
        require(lock != null, "NGA download lock is held by another process");
        JsonNode original = checked(raw.resolve("records.source.json"), 2 * MIB);
        JsonNode config = checked(configuration, 2 * MIB);
        JsonNode snapshot = checked(raw.resolve("snapshot.json"), 256 * MIB);
        JsonNode metadata = checked(raw.resolve("service-metadata.json"), 16 * MIB);
        require(original.path("status").asText().equals("complete") && original.path("scope").asText().equals("global")
          && original.path("requestBounds").isNull() && snapshot.path("requestBounds").isNull()
          && original.path("configSha256").asText().equals(hash(configuration))
          && original.path("snapshotSha256").asText().equals(hash(raw.resolve("snapshot.json")))
          && snapshot.path("configSha256").equals(original.path("configSha256"))
          && snapshot.path("service").equals(original.path("service"))
          && snapshot.path("metadataSha256").asText().equals(hash(raw.resolve("service-metadata.json"))),
          "NGA original download/config/snapshot metadata differs");
        long expectedBytes = integer(original, "bytes");
        require(expectedBytes > 0 && expectedBytes <= maximum && original.path("sha256").asText().matches("[a-f0-9]{64}"),
          "NGA original assembly exceeds the output budget or lacks SHA");
        List<String> fields = fields(config, metadata);
        long pageSize = integer(config, "pageSize");
        require(pageSize >= 1 && pageSize <= 5000, "NGA frozen page size differs");
        JsonNode ids = snapshot.path("objectIds");
        require(ids.isArray() && !ids.isEmpty() && ids.size() <= 20_000_000,
          "NGA fixed snapshot ID allocation exceeded");
        long previous = 0;
        for (JsonNode id : ids) {
          require(id.isIntegralNumber() && id.canConvertToLong() && id.longValue() > previous,
            "NGA fixed snapshot IDs must be positive, unique and sorted");
          previous = id.longValue();
        }
        require(integer(snapshot, "count") == ids.size() && integer(original, "rows") == ids.size()
          && (ids.size() + pageSize - 1) / pageSize <= 10000, "NGA fixed snapshot count differs");
        var counts = new LinkedHashMap<String, Long>();
        long rows = 0;
        int pages = 0;
        Path temporary = output.resolve("records.tsv.part");
        var digest = MessageDigest.getInstance("SHA-256");
        try (var file = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
             var stream = new DigestOutputStream(new java.io.BufferedOutputStream(
               java.nio.channels.Channels.newOutputStream(file), 128 * 1024), digest)) {
          long bytes = writeRow(stream, fields, maximum, 0);
          for (int offset = 0; offset < ids.size(); offset += (int) pageSize) {
            int end = Math.min(ids.size(), offset + (int) pageSize);
            long first = ids.get(offset).longValue(), last = ids.get(end - 1).longValue();
            Path page = physical(raw.resolve("pages").resolve(String.format(java.util.Locale.ROOT,
              "%012d-%012d.json.gz", first, last)), true);
            Identity before = identity(page);
            require(before.size() <= 32 * MIB, "NGA compressed page size ceiling exceeded");
            var pagePin = pin(page);
            JsonNode receipt = checked(Path.of(page + ".source.json"), 2 * MIB);
            require(receipt.path("status").asText().equals("complete")
              && receipt.path("sha256").asText().equals(pagePin.get("sha256"))
              && integer(receipt, "rows") == end - offset && integer(receipt, "firstId") == first
              && integer(receipt, "lastId") == last, "NGA raw page checksum/ID receipt differs");
            byte[] decoded;
            try (var streamIn = new GZIPInputStream(Files.newInputStream(page))) {
              decoded = streamIn.readNBytes((int) (64 * MIB + 1));
            }
            require(decoded.length <= 64 * MIB, "NGA decoded page size ceiling exceeded");
            JsonNode data = JSON.readTree(decoded), features = data.path("features");
            require(!data.path("exceededTransferLimit").asBoolean(false) && features.isArray()
              && features.size() == end - offset, "NGA page membership changed or truncated");
            for (int index = 0; index < features.size(); index++) {
              JsonNode attributes = features.get(index).path("attributes");
              require(attributes.path("objectid").isIntegralNumber()
                && attributes.path("objectid").equals(ids.get(offset + index)), "NGA page membership changed or truncated");
              double longitude = coordinate(attributes, "long_dd"), latitude = coordinate(attributes, "lat_dd");
              require(longitude >= -180 && longitude <= 180 && latitude >= -90 && latitude <= 90,
                "NGA source coordinate is invalid");
              var values = new ArrayList<String>(fields.size());
              for (String field : fields) values.add(tsvValue(attributes.path(field)));
              bytes = writeRow(stream, values, maximum, bytes);
              String country = tsvValue(attributes.path("cc_ft"));
              counts.merge(country, 1L, Long::sum);
              rows++;
            }
            require(identity(page).equals(before), "NGA source page changed during generation");
            inputs.put(page, new Input(pagePin, before));
            pages++;
            System.err.printf(java.util.Locale.ROOT, "NGA pages %d/%d, rows %d/%d, bytes %d%n",
              pages, (ids.size() + pageSize - 1) / pageSize, rows, ids.size(), bytes);
          }
          stream.flush();
          file.force(true);
        }
        String actualHash = HexFormat.of().formatHex(digest.digest());
        long actualBytes = Files.size(temporary);
        require(rows == ids.size() && sameCounts(counts, original.path("countryCounts"))
          && actualBytes == expectedBytes && actualHash.equals(original.path("sha256").asText()),
          "Fresh NGA result differs from the verified raw snapshot assembly");
        for (var input : inputs.entrySet()) {
          require(identity(input.getKey()).equals(input.getValue().identity()), "Frozen NGA input identity changed");
        }
        Path resultPath = output.resolve("records.tsv");
        Files.move(temporary, resultPath);
        published = true;
        ObjectNode source = original.deepCopy();
        source.put("path", resultPath.toString()).put("bytes", actualBytes).put("sha256", actualHash)
          .put("completedUtc", Instant.now().toString()).put("generation", "Fresh offline JVM assembly from retained fixed raw pages")
          .put("raw_input_count", inputs.size()).put("live_membership_rechecked", false);
        var limitations = source.withArray("knownLimitations");
        limitations.add("Offline frozen snapshot; no claim of current live NGA membership");
        publish(output.resolve("records.source.json"), source);
        ObjectNode result = JSON.createObjectNode();
        result.put("schema", "bst.nga-fresh-snapshot-result/v2").put("status", "fresh-offline-nga-assembly-verified")
          .put("startedUtc", started).put("completedUtc", Instant.now().toString()).put("rows", rows).put("pages", pages)
          .put("download_bytes", 0).put("original_tsv_read", false).put("implementation", "java")
          .put("input_identity_schema", "bst.java-file-identity/v1");
        result.set("output", JSON.valueToTree(pinValue(resultPath, actualBytes, actualHash)));
        result.set("source_metadata", JSON.valueToTree(pin(output.resolve("records.source.json"))));
        var records = result.putArray("inputs");
        for (Input input : inputs.values()) {
          ObjectNode record = records.addObject();
          record.set("pin", JSON.valueToTree(input.pin()));
          record.set("source_identity", JSON.valueToTree(input.identity()));
        }
        publish(output.resolve("result.json"), result);
        return result;
      }
    } catch (Exception | Error error) {
      ObjectNode failure = JSON.createObjectNode();
      failure.put("status", "failed-no-accepted-nga-handoff").put("error", error.toString())
        .put("startedUtc", started).put("completedUtc", Instant.now().toString())
        .put("payload_published_before_failure", published);
      try { publish(output.resolve("result.failed.json"), failure); }
      catch (Exception reportError) { error.addSuppressed(reportError); }
      throw error;
    }
  }

  private JsonNode checked(Path path, long maximum) throws Exception {
    path = physical(path, true);
    Identity before = identity(path);
    require(before.size() <= maximum, "NGA source metadata/page size ceiling exceeded");
    var evidence = pin(path);
    JsonNode value = JSON.readTree(boundedRead(path, maximum));
    require(identity(path).equals(before), "NGA source changed while reading");
    inputs.put(path, new Input(evidence, before));
    return value;
  }

  private String hash(Path path) { return (String) inputs.get(path).pin().get("sha256"); }

  private static boolean sameCounts(Map<String, Long> counts, JsonNode expected) {
    if (!expected.isObject() || expected.size() != counts.size()) return false;
    for (var entry : counts.entrySet()) {
      JsonNode value = expected.path(entry.getKey());
      if (!value.isIntegralNumber() || !value.canConvertToLong() || value.longValue() != entry.getValue()) return false;
    }
    return true;
  }

  private static List<String> fields(JsonNode config, JsonNode metadata) {
    var allowed = new HashSet<String>();
    for (JsonNode field : metadata.path("fields")) allowed.add(field.path("name").asText());
    JsonNode selected = config.path("fields");
    require(selected.isArray() && selected.size() >= 1 && selected.size() <= 128, "NGA frozen field schema differs");
    var fields = new ArrayList<String>();
    for (JsonNode field : selected) {
      require(field.isTextual() && !field.textValue().isEmpty() && !field.textValue().contains("\t")
        && !field.textValue().contains("\n") && allowed.contains(field.textValue()), "NGA frozen field schema differs");
      fields.add(field.textValue());
    }
    require(new HashSet<>(fields).size() == fields.size()
      && fields.containsAll(List.of("objectid", "long_dd", "lat_dd", "cc_ft")), "NGA frozen field schema differs");
    return fields;
  }

  private static double coordinate(JsonNode object, String name) {
    JsonNode value = object.path(name);
    require(value.isNumber() || value.isTextual(), "NGA source coordinate is invalid");
    double number = Double.parseDouble(value.asText());
    require(Double.isFinite(number), "NGA source coordinate is invalid");
    return number;
  }

  static String tsvValue(JsonNode value) {
    if (value.isMissingNode() || value.isNull()) return "";
    if (value.isBoolean()) return value.booleanValue() ? "True" : "False";
    if (value.isFloatingPointNumber()) return pythonFloat(value.doubleValue());
    require(value.isTextual() || value.isIntegralNumber(), "NGA fields must be scalar source attributes");
    return value.asText();
  }

  /** Python-compatible shortest round-trip spelling, including exponent thresholds and signed zero. */
  static String pythonFloat(double value) {
    require(Double.isFinite(value), "NGA nonfinite numeric attribute");
    if (value == 0) return Double.doubleToRawLongBits(value) < 0 ? "-0.0" : "0.0";
    boolean negative = value < 0;
    double absolute = Math.abs(value);
    BigDecimal exact = new BigDecimal(absolute);
    BigDecimal shortest = BigDecimal.valueOf(absolute).stripTrailingZeros();
    for (int precision = shortest.precision() - 1; precision >= 1; precision--) {
      BigDecimal rounded = exact.round(new MathContext(precision, RoundingMode.HALF_EVEN));
      BigDecimal unit = BigDecimal.ONE.scaleByPowerOfTen(rounded.precision() - rounded.scale() - precision);
      BigDecimal best = null;
      for (BigDecimal candidate : List.of(rounded, rounded.subtract(unit), rounded.add(unit))) {
        if (candidate.signum() > 0 && Double.parseDouble(candidate.toString()) == absolute
          && (best == null || candidate.subtract(exact).abs().compareTo(best.subtract(exact).abs()) < 0)) best = candidate;
      }
      if (best == null) break;
      shortest = best.stripTrailingZeros();
    }
    int exponent = shortest.precision() - shortest.scale() - 1;
    String digits = shortest.unscaledValue().toString();
    String formatted;
    if (exponent < -4 || exponent >= 16) {
      String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
      formatted = mantissa + "e" + (exponent < 0 ? "-" : "+")
        + String.format(java.util.Locale.ROOT, "%02d", Math.abs(exponent));
    } else {
      formatted = shortest.toPlainString();
      if (!formatted.contains(".")) formatted += ".0";
    }
    return negative ? "-" + formatted : formatted;
  }

  private static long writeRow(java.io.OutputStream output, List<String> values, long maximum, long bytes) throws IOException {
    var row = new StringBuilder();
    for (int index = 0; index < values.size(); index++) {
      if (index > 0) row.append('\t');
      String value = values.get(index);
      if (value.contains("\t") || value.contains("\n") || value.contains("\"")) {
        row.append('"').append(value.replace("\"", "\"\"")).append('"');
      } else row.append(value);
    }
    row.append('\n');
    ByteBuffer encoded = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT)
      .onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(row));
    require(encoded.remaining() <= maximum - bytes, "NGA output byte ceiling exceeded");
    int count = encoded.remaining();
    output.write(encoded.array(), encoded.arrayOffset() + encoded.position(), count);
    return bytes + count;
  }

  static Path physical(Path path, boolean existing) throws IOException {
    Path absolute = path.toAbsolutePath().normalize();
    require(GeneratedPaths.canonical(absolute).equals(absolute), "Physical preparation paths required");
    if (existing) require(Files.exists(absolute), "Preparation input is missing");
    for (Path parent = absolute; parent != null; parent = parent.getParent()) {
      if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
        var attributes = Files.readAttributes(parent, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        require(!attributes.isSymbolicLink() && !attributes.isOther(), "Physical preparation paths required");
      }
    }
    return absolute;
  }

  private static Identity identity(Path path) throws IOException {
    var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    require(attributes.isRegularFile() && !attributes.isSymbolicLink() && !attributes.isOther(), "Regular NGA file required");
    return new Identity(String.valueOf(attributes.fileKey()), attributes.size(), attributes.lastModifiedTime().to(TimeUnit.NANOSECONDS));
  }

  private static Map<String, Object> pin(Path path) throws Exception {
    Identity before = identity(path);
    String hash = PreparePlaceIndex.sha256(path);
    require(identity(path).equals(before), "NGA input changed while hashing");
    return pinValue(path, before.size(), hash);
  }

  private static Map<String, Object> pinValue(Path path, long bytes, String sha256) {
    return Map.of("path", path.toString(), "bytes", bytes, "sha256", sha256);
  }

  private static byte[] boundedRead(Path path, long maximum) throws IOException {
    require(Files.size(path) <= maximum, "NGA metadata byte ceiling exceeded");
    try (var stream = Files.newInputStream(path)) {
      byte[] data = stream.readNBytes(Math.toIntExact(maximum + 1));
      require(data.length <= maximum, "NGA metadata byte ceiling exceeded");
      return data;
    }
  }

  private static void publish(Path path, JsonNode value) throws Exception {
    Path temporary = Path.of(path + ".partial");
    try (var channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
      ByteBuffer bytes = ByteBuffer.wrap((JSON.writerWithDefaultPrettyPrinter().writeValueAsString(value) + "\n").getBytes(StandardCharsets.UTF_8));
      while (bytes.hasRemaining()) channel.write(bytes);
      channel.force(true);
    }
    Files.move(temporary, path);
  }

  private static long integer(JsonNode object, String name) {
    JsonNode value = object.path(name);
    require(value.isIntegralNumber() && value.canConvertToLong(), "NGA integer field required: " + name);
    return value.longValue();
  }

  private static String text(JsonNode object, String name) {
    JsonNode value = object.path(name);
    require(value.isTextual() && !value.textValue().isEmpty(), "NGA text field required: " + name);
    return value.textValue();
  }

  private static void require(boolean condition, String message) {
    if (!condition) throw new IllegalArgumentException(message);
  }
}
