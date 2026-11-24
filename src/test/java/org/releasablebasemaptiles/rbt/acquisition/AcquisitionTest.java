package org.releasablebasemaptiles.rbt.acquisition;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.PrepareNgaSnapshot;

class AcquisitionTest {
  @TempDir Path root;
  @org.junit.jupiter.api.BeforeEach void canonicalRoot() throws Exception { root=root.toRealPath(); }

  ObjectNode policy(long budget) {
    return object().put("allowDownloads", true).put("maximumDownloadBytes", budget).put("maximumObjectBytes", 1024 * 1024)
      .put("maximumMetadataBytes", 1024 * 1024).put("reserveBytes", 0);
  }

  @Test void ageDefaultsOverridesAndOfflineAreExplicit() throws Exception {
    var request = policy(100);
    request.putObject("sourceMaxAgeSeconds").put("daily", 10);
    var policy = new AcquisitionPolicy(request);
    JsonNode state = object().put("checkedUtc", "2026-11-17T00:00:00Z");
    assertFalse(policy.checkDue("other", state, Instant.parse("2026-11-17T23:59:59Z")));
    assertTrue(policy.checkDue("other", state, Instant.parse("2026-11-18T00:00:00Z")));
    assertTrue(policy.checkDue("daily", state, Instant.parse("2026-11-17T00:00:10Z")));
    assertFalse(new AcquisitionPolicy(object().put("maxAgeSeconds", Long.MAX_VALUE)).checkDue("other", state, Instant.parse("2026-11-18T00:00:00Z")));
    assertThrows(Exception.class, () -> new AcquisitionPolicy(object().put("maxAgeSeconds", -1)));
    assertThrows(Exception.class, () -> new AcquisitionPolicy(object()).admit(1));
    assertThrows(Exception.class, () -> new AcquisitionPolicy(policy(100).put("offline", true)).admit(1));
  }

  @Test void transferPreservesOldVersionsAndResumesVerifiedPrefix() throws Exception {
    byte[] bytes = "PAR1abcdefghPAR1".getBytes(StandardCharsets.US_ASCII);
    List<String> ranges = new ArrayList<>();
    try (var server = new Fixture(exchange -> {
      String range = exchange.getRequestHeaders().getFirst("Range"); ranges.add(range);
      int start = range == null ? 0 : Integer.parseInt(range.substring(6, range.length() - 1));
      assertEquals("\"v1\"", exchange.getRequestHeaders().getFirst("If-Match"));
      exchange.getResponseHeaders().set("ETag", "\"v1\"");
      if (start > 0) exchange.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + (bytes.length - 1) + "/" + bytes.length);
      exchange.sendResponseHeaders(start == 0 ? 200 : 206, bytes.length - start);
      exchange.getResponseBody().write(bytes, start, bytes.length - start); exchange.close();
    })) {
      Path target = root.resolve("source.parquet"), part = Path.of(target + ".part");
      Files.write(part, java.util.Arrays.copyOf(bytes, 5));
      ObjectNode remote = object().put("url", server.url()).put("etag", "v1").put("bytes", bytes.length);
      var saved = object().put("committedBytes", 5).put("prefixSha256", sha(part)); saved.set("identity", remote);
      checkpoint(Path.of(part + ".json"), saved);
      var policy = new AcquisitionPolicy(policy(bytes.length));
      JsonNode state = new SourceTransfer(policy).acquire(entry(server.url(), "geoparquet"), remote, target, object());
      assertArrayEquals(bytes, Files.readAllBytes(target)); assertEquals(List.of("bytes=5-"), ranges);
      assertEquals(bytes.length - 5, policy.downloadedBytes()); assertEquals(sha(target), state.path("sha256").asText());
      assertFalse(Files.exists(part)); assertFalse(Files.exists(Path.of(part + ".json")));
      new SourceTransfer(new AcquisitionPolicy(policy(0).put("offline", true))).acquire(entry(server.url(), "geoparquet"), remote, target, object());
      assertEquals(1, ranges.size());
    }
  }

  @Test void prefixTamperingAndIgnoredRangeLeaveAcceptedDataUntouched() throws Exception {
    byte[] bytes = "PAR1abcdefghPAR1".getBytes(StandardCharsets.US_ASCII);
    try (var server = new Fixture(exchange -> {
      exchange.getResponseHeaders().set("ETag", "\"v1\""); exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes); exchange.close();
    })) {
      Path target = root.resolve("source.parquet"), part = Path.of(target + ".part");
      Files.write(part, java.util.Arrays.copyOf(bytes, 5));
      ObjectNode remote = object().put("url", server.url()).put("etag", "v1").put("bytes", bytes.length);
      var saved = object().put("committedBytes", 5).put("prefixSha256", sha(part)); saved.set("identity", remote);
      checkpoint(Path.of(part + ".json"), saved);
      var transfer = new SourceTransfer(new AcquisitionPolicy(policy(1000)));
      assertThrows(Exception.class, () -> transfer.acquire(entry(server.url(), "geoparquet"), remote, target, object()));
      assertFalse(Files.exists(target)); assertTrue(Files.exists(part));
      Files.writeString(part, "wrong");
      assertThrows(Exception.class, () -> transfer.acquire(entry(server.url(), "geoparquet"), remote, target, object()));
      assertEquals("wrong", Files.readString(part));
    }
  }

  @Test void payloadHttpFailuresKeepStatusForInitialAndRangeRequests() throws Exception {
    for (int status : List.of(404, 503)) {
      try (var server = new Fixture(exchange -> {
        if ("HEAD".equals(exchange.getRequestMethod())) {
          exchange.getResponseHeaders().set("Content-Length", "12");
          exchange.getResponseHeaders().set("ETag", "\"v1\"");
          exchange.sendResponseHeaders(200, -1);
        } else {
          exchange.sendResponseHeaders(status, -1);
        }
        exchange.close();
      })) {
        var transfer = new SourceTransfer(new AcquisitionPolicy(policy(1000)));
        var remote = transfer.inspect(server.url());
        for (boolean resume : List.of(false, true)) {
          Path target = root.resolve(status + "-" + resume + ".txt");
          Path part = Path.of(target + ".part");
          if (resume) {
            Files.writeString(part, "test");
            var saved = object().put("committedBytes", 4).put("prefixSha256", sha(part));
            saved.set("identity", object().put("url", server.url()).put("etag", "v1").put("bytes", 12));
            checkpoint(Path.of(part + ".json"), saved);
          }
          var failure = assertThrows(java.io.IOException.class,
            () -> transfer.acquire(entry(server.url(), "txt"), remote, target, object()));
          assertEquals("BST_SOURCE_HTTP_UNAVAILABLE method=GET status=" + status, failure.getMessage());
          assertFalse(Files.exists(target));
        }
      }
    }
  }

  @Test void zeroByteTransferIntentRecoversMissingOrUncommittedPartial() throws Exception {
    byte[] payload = "fresh source".getBytes(StandardCharsets.UTF_8);
    try (var server = new Fixture(exchange -> {
      assertNull(exchange.getRequestHeaders().getFirst("Range")); exchange.getResponseHeaders().set("ETag", "\"v1\"");
      exchange.sendResponseHeaders(200, payload.length); exchange.getResponseBody().write(payload); exchange.close();
    })) {
      ObjectNode remote = object().put("url", server.url()).put("etag", "v1").put("bytes", payload.length);
      for (boolean withPartial : List.of(false, true)) {
        Path target = root.resolve(withPartial ? "partial.txt" : "absent.txt"), part = Path.of(target + ".part");
        ObjectNode saved = object().put("committedBytes", 0).put("prefixSha256", sha(new byte[0])); saved.set("identity", remote); checkpoint(Path.of(part + ".json"), saved);
        if (withPartial) Files.writeString(part, "uncommitted-prefix");
        new SourceTransfer(new AcquisitionPolicy(policy(payload.length))).acquire(entry(server.url(), "txt"), remote, target, object()); assertArrayEquals(payload, Files.readAllBytes(target));
      }
    }
  }

  @Test void failedChecksumRetainsPartialAndPublishesNoReceipt() throws Exception {
    byte[] bytes = "source payload".getBytes(StandardCharsets.UTF_8);
    try (var server = new Fixture(exchange -> {
      exchange.getResponseHeaders().set("ETag", "\"v1\""); exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes); exchange.close();
    })) {
      Path target = root.resolve("data.txt");
      ObjectNode remote = object().put("url", server.url()).put("etag", "v1").put("bytes", bytes.length);
      ObjectNode entry = entry(server.url(), "txt").put("expectedSha256", "0".repeat(64));
      assertThrows(Exception.class, () -> new SourceTransfer(new AcquisitionPolicy(policy(100))).acquire(entry, remote, target, object()));
      assertFalse(Files.exists(target)); assertFalse(Files.exists(Path.of(target + ".source.json"))); assertTrue(Files.exists(Path.of(target + ".part")));
    }
  }

  @Test void pendingPublicationCompletesOfflineWithoutReplacingReceipts() throws Exception {
    Path target = root.resolve("data.txt"), part = Path.of(target + ".part"); Files.writeString(part, "payload");
    ObjectNode remote = object().put("url", "https://example.test/data").put("etag", "v1").put("bytes", 7);
    ObjectNode state = object().put("status", "complete").put("url", remote.path("url").asText()).put("etag", "v1").put("bytes", 7).put("sha256", sha(part));
    ObjectNode marker = object(); marker.set("state", state); marker.set("remote", remote); publish(Path.of(target + ".pending.json"), marker);
    ObjectNode result = new SourceTransfer(new AcquisitionPolicy(policy(0).put("offline", true))).acquire(entry(remote.path("url").asText(), "txt"), remote, target, object());
    assertEquals(state, result); assertEquals(state, read(Path.of(target + ".source.json"))); assertFalse(Files.exists(Path.of(target + ".pending.json")));
  }

  @Test void staticCohortsFreezeVersionAndAgeOnlyChecksMetadata() throws Exception {
    AtomicReference<String> value = new AtomicReference<>("first"); AtomicInteger heads = new AtomicInteger(), gets = new AtomicInteger();
    try (var server = new Fixture(exchange -> {
      byte[] bytes = value.get().getBytes(StandardCharsets.UTF_8);
      exchange.getResponseHeaders().set("ETag", '"' + value.get() + '"');
      if (exchange.getRequestMethod().equals("HEAD")) {
        heads.incrementAndGet(); exchange.getResponseHeaders().set("Content-Length", Integer.toString(bytes.length)); exchange.sendResponseHeaders(200, -1);
      } else { gets.incrementAndGet(); exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); }
      exchange.close();
    })) {
      Path catalog = root.resolve("catalog.json"); ObjectNode catalogValue = object(); catalogValue.putArray("entries").add(entry(server.url(), "txt")); publish(catalog, catalogValue);
      ObjectNode request = policy(100).put("catalog", catalog.toString()).put("store", root.resolve("store").toString()).put("cohort", root.resolve("one").toString());
      ObjectNode first = AcquireSources.acquireStatic(request);
      request.put("cohort", root.resolve("two").toString()); AcquireSources.acquireStatic(request);
      assertEquals(1, heads.get()); assertEquals(1, gets.get());
      value.set("second"); request.put("maxAgeSeconds", 0).put("cohort", root.resolve("three").toString());
      ObjectNode third = AcquireSources.acquireStatic(request);
      assertEquals(2, heads.get()); assertEquals(2, gets.get());
      assertEquals("first", Files.readString(Path.of(first.path("files").get(0).path("path").asText())));
      assertEquals("second", Files.readString(Path.of(third.path("files").get(0).path("path").asText())));
      request.put("cohort", root.resolve("one").toString()); assertTrue(same(first, AcquireSources.acquireStatic(request))); assertEquals(2, heads.get());
    }
  }

  @Test void exclusiveReceiptsAndLocksRejectConcurrentOwners() throws Exception {
    Path path = root.resolve("receipt.json"); publish(path, object().put("value", 1));
    assertThrows(Exception.class, () -> publish(path, object().put("value", 2))); assertEquals(1, read(path).path("value").asInt());
    try (var lock = new Locked(root.resolve("source.lock"))) { assertThrows(Exception.class, () -> new Locked(root.resolve("source.lock"))); }
    try (var lock = new Locked(root.resolve("source.lock"))) { assertNotNull(lock); }
  }

  @Test void archivesResumeAndRejectTraversalCaseCollisionsAndUnixLinks() throws Exception {
    Path archive = zip("normal.zip", List.of("folder/data.txt"));
    JsonNode result = SourceArchives.extract(archive, root.resolve("out"), 1000, 10, 0);
    assertEquals(1, result.size()); assertTrue(same(result, SourceArchives.extract(archive, root.resolve("out"), 1000, 10, 0)));
    assertThrows(Exception.class, () -> SourceArchives.extract(zip("escape.zip", List.of("../escape.txt")), root.resolve("escape"), 1000, 10, 0));
    assertFalse(Files.exists(root.resolve("escape.txt")));
    assertThrows(Exception.class, () -> SourceArchives.extract(zip("case.zip", List.of("a.txt", "A.txt")), root.resolve("case"), 1000, 10, 0));
    Path link = zip("link.zip", List.of("symlink")); byte[] bytes = Files.readAllBytes(link);
    for (int i = 0; i < bytes.length - 46; i++) if (bytes[i] == 'P' && bytes[i + 1] == 'K' && bytes[i + 2] == 1 && bytes[i + 3] == 2) {
      bytes[i + 40] = (byte) 0xff; bytes[i + 41] = (byte) 0xa1; break;
    }
    Files.write(link, bytes);
    assertThrows(Exception.class, () -> SourceArchives.extract(link, root.resolve("link-out"), 1000, 10, 0));
  }

  @Test void ngaLiveAcquisitionFeedsExistingFrozenConverterAndRecoversOffline() throws Exception {
    List<String> fields = List.of("objectid", "long_dd", "lat_dd", "cc_ft", "name");
    try (var server = new Fixture(exchange -> {
      String query = exchange.getRequestURI().getRawQuery();
      ObjectNode response = object();
      if (exchange.getRequestURI().getPath().equals("/0")) {
        var schema = response.putArray("fields"); fields.forEach(name -> schema.addObject().put("name", name));
        response.putObject("advancedQueryCapabilities").put("supportsOrderBy", true);
      } else if (query.contains("returnIdsOnly")) response.putArray("objectIds").add(2).add(1);
      else if (query.contains("returnCountOnly")) response.put("count", 2);
      else {
        assertEquals(1, query.split("where=", -1).length - 1);
        var rows = response.putArray("features");
        for (int id = 1; id <= 2; id++) rows.addObject().putObject("attributes").put("objectid", id).put("long_dd", 18.5).put("lat_dd", 59.2).put("cc_ft", "SE").put("name", "quoted\t\"å\"");
      }
      byte[] bytes = JSON.writeValueAsBytes(response); exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
    })) {
      Path config = root.resolve("nga-config.json"); ObjectNode configuration = object().put("service", server.url().replaceAll("/$", "")).put("pageSize", 10);
      configuration.set("fields", JSON.valueToTree(fields)); configuration.putArray("families").addObject().put("id", "hydrographic").put("layer", 0); publish(config, configuration);
      Path raw = root.resolve("nga"); ObjectNode request = policy(1024 * 1024).put("configuration", config.toString()).put("family", "hydrographic")
        .put("output", raw.toString()).put("store", root.resolve("nga-cache").toString());
      ObjectNode state = NgaAcquisition.acquire(request); assertEquals(2, state.path("rows").asInt());
      assertTrue(same(state, NgaAcquisition.acquire(request.put("offline", true))));
      assertTrue(same(state, NgaAcquisition.acquire(request.put("output", root.resolve("nga-second-cohort").toString()))));
      JsonNode converted = PrepareNgaSnapshot.generate(object().put("schema", "bst.nga-fresh-snapshot/v1").put("source_directory", raw.toString())
        .put("output", root.resolve("fresh").toString()).put("configuration", config.toString()).put("maximum_output_bytes", 1024 * 1024));
      assertEquals("fresh-offline-nga-assembly-verified", converted.path("status").asText());
    }
  }

  @Test void acceptedStaticSourcesAreAdoptedOfflineAndCrossKeyReuseNeedsPinnedContent() throws Exception {
    Path store = root.resolve("store"), original = store.resolve("auxiliary/test.txt"); Files.createDirectories(original.getParent());
    Files.writeString(original, "retained payload");
    ObjectNode state = object().put("status", "complete").put("url", "https://example.test/data").put("bytes", Files.size(original))
      .put("sha256", sha(original)).put("responseHeaders", "ETag: \"opaque\"\r\n").put("completedUtc", "2026-11-01T00:00:00Z");
    publish(Path.of(original + ".source.json"), state);
    Path catalog = root.resolve("catalog.json"); ObjectNode value = object(); value.putArray("entries").add(entry("https://example.test/data", "txt")); publish(catalog, value);
    ObjectNode result = AcquireSources.acquireStatic(policy(0).put("offline", true).put("catalog", catalog.toString())
      .put("store", store.toString()).put("cohort", root.resolve("cohort").toString()));
    Path adopted = Path.of(result.path("files").get(0).path("path").asText());
    assertTrue(Files.isSameFile(original, adopted)); assertEquals("retained payload", Files.readString(adopted));
    ObjectNode entry = entry("https://example.test/other-key", "txt").put("expectedSha256", sha(original));
    Path target = root.resolve("reused.txt");
    new SourceTransfer(new AcquisitionPolicy(policy(0).put("offline", true))).reuse(entry,
      object().put("url", entry.path("url").asText()).put("bytes", Files.size(original)).put("etag", "other"), target, original, object());
    assertTrue(Files.isSameFile(original, target));
  }

  @Test void parquetReceiptChecksRealFooterSchemaCrsAndBoundedRows() throws Exception {
    Path path = root.resolve("landcover.parquet");
    String geo = "{\"version\":\"1.0.0\",\"primary_column\":\"geometry\",\"columns\":{\"geometry\":{\"encoding\":\"WKB\",\"geometry_types\":[\"Point\"]}}}";
    var properties = new java.util.Properties(); properties.setProperty("autoload_known_extensions", "false"); properties.setProperty("autoinstall_known_extensions", "false");
    Class.forName("org.duckdb.DuckDBDriver");
    try (var database = java.sql.DriverManager.getConnection("jdbc:duckdb:", properties); var sql = database.createStatement()) {
      sql.execute("COPY (SELECT 'test' AS id, from_hex('010100000000000000000032400000000000804d40') AS geometry, 'urban' AS subtype, struct_pack(min_zoom := 8, max_zoom := 10) AS cartography) TO '"
        + path.toString().replace("'", "''") + "' (FORMAT PARQUET, KV_METADATA {geo: '" + geo + "'})");
    }
    JsonNode proof = ParquetVerification.verify(path, "base/land_cover");
    assertEquals("parquet-footer-sample-v1", proof.path("kind").asText()); assertEquals(1, proof.path("rows").asInt());
    assertEquals(1, proof.path("sampleRows").asInt()); assertTrue(proof.path("schema").path("geometry").asText().startsWith("GEOMETRY"));
  }

  @Test void overtureReuseIndexesReceiptsOnceAndPrefersStableSameKeyCandidates() throws Exception {
    Path store = root.resolve("store"); Files.createDirectories(store);
    String digest = sha("payload".getBytes(StandardCharsets.UTF_8));
    List<Path> candidates = new ArrayList<>();
    for (String release : List.of("2026-10-01.0", "2026-11-01.0", "2026-11-02.0")) {
      Path path = store.resolve(release + "/products/buildings/building/part.parquet"); Files.createDirectories(path.getParent()); Files.writeString(path, "payload");
      String url = release.equals("2026-10-01.0") ? "https://example.test/old" : "https://example.test/current";
      publish(Path.of(path + ".source.json"), object().put("status", "complete").put("product", "buildings/building")
        .put("url", url).put("responseHeaders", "ETag: \"opaque\"\r\n").put("bytes", 7).put("sha256", digest));
      candidates.add(path);
    }
    var index = OvertureAcquisition.inventory(store);
    assertEquals(3, index.receiptsRead);
    ObjectNode entry = object().put("product", "buildings/building").put("url", "https://example.test/current").put("etag", "opaque")
      .put("expectedBytes", 7).put("expectedSha256", digest);
    assertEquals(candidates.get(1), OvertureAcquisition.reusable(entry, index));
    entry.put("url", "https://example.test/new-key"); assertEquals(candidates.getFirst(), OvertureAcquisition.reusable(entry, index));
    for (Path candidate : candidates) Files.delete(Path.of(candidate + ".source.json"));
    assertEquals(candidates.getFirst(), OvertureAcquisition.reusable(entry, index)); assertEquals(3, index.receiptsRead);
    entry.remove("expectedSha256"); assertNull(OvertureAcquisition.reusable(entry, index));
  }

  @Test void overtureDiscoversEveryListingPageAndPinsRelease() throws Exception {
    AtomicInteger calls = new AtomicInteger();
    try (var server = new Fixture(exchange -> {
      calls.incrementAndGet(); String query = exchange.getRequestURI().getRawQuery();
      boolean second = query.contains("continuation-token");
      String name = second ? "second.parquet" : "first.parquet";
      String prefix = "release/2026-11-17.0/theme=base/type=land_cover/";
      String xml = "<ListBucketResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\"><Prefix>" + prefix + "</Prefix><Contents><Key>" + prefix + name
        + "</Key><Size>16</Size><ETag>\"opaque\"</ETag><LastModified>2026-11-17T00:00:00Z</LastModified></Contents><IsTruncated>" + !second
        + "</IsTruncated>" + (second ? "" : "<NextContinuationToken>next</NextContinuationToken>") + "</ListBucketResult>";
      byte[] bytes = xml.getBytes(StandardCharsets.UTF_8); exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
    })) {
      Path catalog = root.resolve("catalog.json"); ObjectNode base = object(); base.putArray("entries"); publish(catalog, base);
      ObjectNode request = policy(0).put("release", "2026-11-17.0").put("checksumPolicy", "listing").put("catalog", catalog.toString()).put("store", root.resolve("store").toString()).put("output", root.resolve("plan").toString());
      request.putArray("products").add("base/land_cover");
      var policy = new AcquisitionPolicy(request);
      var transfer = new SourceTransfer(policy, uri -> URI.create(server.url() + "?" + uri.getRawQuery()));
      ObjectNode plan = OvertureAcquisition.discover(request, policy, transfer);
      assertEquals(2, plan.path("files").size()); assertEquals(2, calls.get());
      assertTrue(same(plan, OvertureAcquisition.loadPlan(root.resolve("plan/plan.json"))));
      assertTrue(same(plan, OvertureAcquisition.discover(request.put("offline", true)))); assertEquals(2, calls.get());
      Files.writeString(root.resolve("plan/objects-base-land_cover-0001.xml"), "changed");
      assertThrows(Exception.class, () -> OvertureAcquisition.loadPlan(root.resolve("plan/plan.json")));
    }
  }

  @Test void completedDiscoveryRequiresMatchingRequestAndFreezesLatest() throws Exception {
    Path output = root.resolve("discovery"), catalog = root.resolve("base.json");
    ObjectNode base = object();
    base.putArray("entries");
    publish(catalog, base);
    String release = "2026-11-17.0";
    var calls = new AtomicInteger();
    try (var server = new Fixture(exchange -> {
      calls.incrementAndGet();
      String query = exchange.getRequestURI().getRawQuery();
      String response;
      if (query == null) {
        response = "{\"latest\":\"" + release + "\"}";
      } else {
        String productPath = query.contains("land_cover") ? "theme=base/type=land_cover/" : "theme=buildings/type=building/";
        String prefix = "release/" + release + "/" + productPath;
        response = "<ListBucketResult><Prefix>" + prefix + "</Prefix><Contents><Key>" + prefix
          + "part.parquet</Key><Size>16</Size><ETag>opaque</ETag><LastModified>2026-11-17</LastModified>"
          + "</Contents><IsTruncated>false</IsTruncated></ListBucketResult>";
      }
      byte[] body = response.getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, body.length);
      exchange.getResponseBody().write(body);
      exchange.close();
    })) {
      ObjectNode request = policy(0).put("checksumPolicy", "listing").put("catalog", catalog.toString())
        .put("store", root.resolve("store").toString()).put("output", output.toString());
      request.putArray("products").add("buildings/building").add("base/land_cover");
      var policy = new AcquisitionPolicy(request);
      var transfer = new SourceTransfer(policy, uri -> URI.create(server.url() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery())));
      var plan = OvertureAcquisition.discover(request, policy, transfer);
      assertEquals(3, calls.get());
      var retry = request.deepCopy();
      retry.putArray("products").add("base/land_cover").add("buildings/building");
      assertTrue(same(plan, OvertureAcquisition.discover(retry, policy, transfer)));

      Path otherCatalog = root.resolve("other.json");
      publish(otherCatalog, object().put("changed", true));
      var subset = retry.deepCopy();
      subset.putArray("products").add("base/land_cover");
      var unchanged = discoveryFiles(output);
      Path untouchedStore = root.resolve("never-opened-store");
      for (var changed : List.of(retry.deepCopy().put("release", release), retry.deepCopy().put("release", "2026-12-01.0"),
          retry.deepCopy().put("catalog", otherCatalog.toString()), retry.deepCopy().put("checksumPolicy", "full-object"), subset)) {
        changed.put("store", untouchedStore.toString());
        var error = assertThrows(java.io.IOException.class, () -> OvertureAcquisition.discover(changed, policy, transfer));
        assertTrue(error.getMessage().contains("fresh output directory"));
      }
      assertFalse(Files.exists(untouchedStore));
      assertEquals(unchanged, discoveryFiles(output));

      Path binding = output.resolve("discovery.json");
      ObjectNode legacy = (ObjectNode)read(binding);
      legacy.remove("checksumPolicy");
      legacy.putArray("products").add("buildings/building").add("base/land_cover");
      checkpoint(binding, legacy);
      assertTrue(same(plan, OvertureAcquisition.discover(retry, policy, transfer)));
      assertThrows(java.io.IOException.class, () -> OvertureAcquisition.discover(retry.deepCopy().put("checksumPolicy", "full-object"), policy, transfer));
      Files.delete(binding);
      var standalone = discoveryFiles(output);
      assertTrue(same(plan, OvertureAcquisition.discover(retry.deepCopy().put("release", release), policy, transfer)));
      assertThrows(java.io.IOException.class, () -> OvertureAcquisition.discover(retry, policy, transfer));
      assertEquals(standalone, discoveryFiles(output));
      checkpoint(binding, legacy);
      Files.delete(output.resolve("plan.json"));
      var interrupted = discoveryFiles(output);
      assertThrows(java.io.IOException.class, () -> OvertureAcquisition.discover(retry, policy, transfer));
      assertEquals(interrupted, discoveryFiles(output));
      assertEquals(3, calls.get());
    }
  }

  private static java.util.Map<String, List<Object>> discoveryFiles(Path directory) throws Exception {
    var result = new java.util.TreeMap<String, List<Object>>();
    try (var files = Files.list(directory)) {
      for (Path file : files.toList())
        result.put(file.getFileName().toString(), List.of(sha(file), Files.getLastModifiedTime(file)));
    }
    return result;
  }

  @Test void overtureWorkersStayBoundedKeepPlanOrderAndResumeCompletedObjectsAfterFailure() throws Exception {
    Path parquet = root.resolve("payload.parquet");
    String geo = "{\"version\":\"1.0.0\",\"primary_column\":\"geometry\",\"columns\":{\"geometry\":{\"encoding\":\"WKB\",\"geometry_types\":[\"Point\"]}}}";
    var properties = new java.util.Properties(); properties.setProperty("autoload_known_extensions", "false"); properties.setProperty("autoinstall_known_extensions", "false");
    Class.forName("org.duckdb.DuckDBDriver");
    try (var database = java.sql.DriverManager.getConnection("jdbc:duckdb:", properties); var sql = database.createStatement()) {
      sql.execute("COPY (SELECT 'test' AS id, from_hex('010100000000000000000032400000000000804d40') AS geometry) TO '" + parquet.toString().replace("'", "''") + "' (FORMAT PARQUET, KV_METADATA {geo: '" + geo + "'})");
    }
    byte[] payload = Files.readAllBytes(parquet); AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger(), gets = new AtomicInteger();
    var arrivals = new AtomicReference<>(new java.util.concurrent.CountDownLatch(2)); var failFirst = new java.util.concurrent.atomic.AtomicBoolean();
    try (var server = new Fixture(exchange -> {
      if (exchange.getRequestURI().getRawQuery() != null) {
        String prefix = "release/2026-11-17.0/theme=buildings/type=building/";
        StringBuilder xml = new StringBuilder("<ListBucketResult xmlns=\"http://s3.amazonaws.com/doc/2006-03-01/\"><Prefix>" + prefix + "</Prefix>");
        for (String name : List.of("first.parquet", "second.parquet")) xml.append("<Contents><Key>").append(prefix).append(name).append("</Key><Size>").append(payload.length).append("</Size><ETag>\"opaque\"</ETag><LastModified>2026-11-17T00:00:00Z</LastModified></Contents>");
        byte[] bytes = xml.append("<IsTruncated>false</IsTruncated></ListBucketResult>").toString().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(200, bytes.length); exchange.getResponseBody().write(bytes); exchange.close(); return;
      }
      gets.incrementAndGet(); peak.accumulateAndGet(active.incrementAndGet(), Math::max);
      try {
        var latch = arrivals.get(); latch.countDown(); assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS));
        boolean first = exchange.getRequestURI().getPath().endsWith("first.parquet"); if (first) Thread.sleep(75);
        exchange.getResponseHeaders().add("ETag", failFirst.get() && first ? "\"changed\"" : "\"opaque\"");
        exchange.sendResponseHeaders(200, payload.length); exchange.getResponseBody().write(payload);
      } finally { active.decrementAndGet(); exchange.close(); }
    })) {
      Path catalog = root.resolve("parallel-catalog.json"); ObjectNode base = object(); base.putArray("entries"); publish(catalog, base);
      ObjectNode request = policy(2L * payload.length).put("release", "2026-11-17.0").put("checksumPolicy", "listing").put("catalog", catalog.toString()).put("store", root.resolve("store").toString()).put("output", root.resolve("plan").toString()).put("workers", 2);
      request.putArray("products").add("buildings/building"); var discoveryPolicy = new AcquisitionPolicy(request);
      OvertureAcquisition.discover(request, discoveryPolicy, new SourceTransfer(discoveryPolicy, uri -> URI.create(server.url() + "?" + uri.getRawQuery())));
      request.put("plan", root.resolve("plan/plan.json").toString()).put("receipt", root.resolve("sync.json").toString());
      assertThrows(Exception.class, () -> syncLocal(request.deepCopy().put("workers", 33), server.url())); assertEquals(0, gets.get());
      ObjectNode result = syncLocal(request, server.url()); assertEquals(2, peak.get()); assertEquals(2, result.path("workers").asInt());
      assertTrue(result.path("files").get(0).path("path").asText().endsWith("first.parquet")); assertTrue(result.path("files").get(1).path("path").asText().endsWith("second.parquet")); assertEquals(2L * payload.length, result.path("downloadedBytes").asLong());
      int before = gets.get(); request.put("offline", true).put("receipt", root.resolve("offline.json").toString()); assertEquals(0, syncLocal(request, server.url()).path("downloadedBytes").asLong()); assertEquals(before, gets.get());
      request.put("offline", false).put("store", root.resolve("failed-store").toString()).put("receipt", root.resolve("failed.json").toString()); failFirst.set(true); arrivals.set(new java.util.concurrent.CountDownLatch(2));
      assertThrows(Exception.class, () -> syncLocal(request, server.url()));
      assertFalse(Files.exists(root.resolve("failed.json")));
      try(var history=Files.list(root)) {
        Path failure=history.filter(path->path.getFileName().toString().startsWith("failed.json.failed-")).findFirst().orElseThrow();
        assertEquals("failed",read(failure).path("status").asText());
      }
      assertTrue(Files.isRegularFile(root.resolve("failed-store/2026-11-17.0/products/buildings/building/second.parquet.source.json")));
      failFirst.set(false); before = gets.get(); result = syncLocal(request, server.url()); assertEquals(1, gets.get() - before); assertEquals(payload.length, result.path("downloadedBytes").asLong()); assertEquals(2, result.path("files").size());
    }
  }

  private ObjectNode syncLocal(JsonNode request, String server) throws Exception {
    var policy = new AcquisitionPolicy(request);
    return OvertureAcquisition.synchronize(request, policy, new SourceTransfer(policy, uri -> URI.create(server + uri.getRawPath().substring(1))));
  }

  private ObjectNode entry(String url, String format) { return object().put("id", "test").put("url", url).put("path", "auxiliary/test.txt").put("format", format).put("zipped", false); }
  private Path zip(String name, List<String> members) throws Exception {
    Path path = root.resolve(name);
    try (var zip = new ZipOutputStream(Files.newOutputStream(path))) {
      for (String member : members) { zip.putNextEntry(new ZipEntry(member)); zip.write("payload".getBytes(StandardCharsets.UTF_8)); zip.closeEntry(); }
    }
    return path;
  }

  interface Handler { void handle(HttpExchange exchange) throws Exception; }
  static final class Fixture implements AutoCloseable {
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(8);
    Fixture(Handler handler) throws Exception {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.setExecutor(executor);
      server.createContext("/", exchange -> { try { handler.handle(exchange); } catch (Exception error) { exchange.close(); throw new java.io.IOException(error); } });
      server.start();
    }
    String url() { return "http://127.0.0.1:" + server.getAddress().getPort() + "/"; }
    @Override public void close() { server.stop(0); executor.shutdownNow(); executor.close(); }
  }
}
