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
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.releasablebasemaptiles.rbt.PrepareNgaSnapshot;
import org.releasablebasemaptiles.rbt.SourceAcquisitionSupport;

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

  @Test void resumedTransferRetryKeepsCorrectCheckpointDigest() throws Exception {
    byte[] bytes = "PAR1abcdefghPAR1".getBytes(StandardCharsets.US_ASCII);
    AtomicInteger requests = new AtomicInteger();
    try (var server = new Fixture(exchange -> {
      String range = exchange.getRequestHeaders().getFirst("Range");
      int start = Integer.parseInt(range.substring(6, range.length() - 1));
      exchange.getResponseHeaders().set("ETag", "\"v1\"");
      exchange.getResponseHeaders().set("Content-Range", "bytes " + start + "-" + (bytes.length - 1) + "/" + bytes.length);
      exchange.sendResponseHeaders(206, bytes.length - start);
      int responseBytes = requests.incrementAndGet() == 1 ? 3 : bytes.length - start;
      exchange.getResponseBody().write(bytes, start, responseBytes);
      exchange.close();
    })) {
      Path target = root.resolve("retry.parquet"), part = Path.of(target + ".part");
      Path checkpointPath = Path.of(part + ".json");
      Files.write(part, java.util.Arrays.copyOf(bytes, 5));
      ObjectNode remote = object().put("url", server.url()).put("etag", "v1").put("bytes", bytes.length);
      var saved = object().put("committedBytes", 5).put("prefixSha256", sha(part));
      saved.set("identity", remote);
      checkpoint(checkpointPath, saved);

      var transfer = new SourceTransfer(new AcquisitionPolicy(policy(100)));
      var entry = entry(server.url(), "geoparquet").put("expectedSha256", "0".repeat(64));
      var failure = assertThrows(java.io.IOException.class, () -> transfer.acquire(entry, remote, target, object()));
      assertEquals("Provider SHA256 differs", failure.getMessage());
      assertEquals(2, requests.get());
      assertFalse(Files.exists(target));
      assertEquals(bytes.length, read(checkpointPath).path("committedBytes").asInt());
      assertEquals(sha(bytes), read(checkpointPath).path("prefixSha256").asText());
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

  @Test void publisherMd5IsCheckedBeforePublicationAndDuringOfflineReuse() throws Exception {
    byte[] bytes = "snapshot".getBytes(StandardCharsets.US_ASCII);
    try (var server = new Fixture(exchange -> {
      exchange.getResponseHeaders().set("ETag", "\"v1\"");
      exchange.sendResponseHeaders(200, bytes.length);
      exchange.getResponseBody().write(bytes);
      exchange.close();
    })) {
      var remote = object().put("url", server.url()).put("etag", "v1").put("bytes", bytes.length);
      var transfer = new SourceTransfer(new AcquisitionPolicy(policy(2 * bytes.length)));
      var entry = entry(server.url(), "txt").put("expectedMd5", "0".repeat(32));
      Path bad = root.resolve("wrong-snapshot.txt");
      var failure = assertThrows(java.io.IOException.class, () -> transfer.acquire(entry, remote, bad, object()));
      assertTrue(failure.getMessage().contains("Provider MD5 differs"));
      assertFalse(Files.exists(bad));
      assertFalse(Files.exists(Path.of(bad + ".source.json")));

      String digest = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5").digest(bytes));
      Path good = root.resolve("snapshot.txt");
      var verifiedEntry = entry.deepCopy().put("expectedMd5", digest);
      var accepted = transfer.acquire(verifiedEntry, remote, good, object());
      assertEquals(digest, accepted.path("verifiedProviderMd5").asText());
      var offline = new SourceTransfer(new AcquisitionPolicy(policy(0).put("offline", true)));
      assertTrue(same(accepted, offline.acquire(verifiedEntry, remote, good, object())));
      assertThrows(java.io.IOException.class, () -> offline.acquire(entry, remote, good, object()));
    }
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
    try (var server = ngaFixture(fields, new AtomicInteger())) {
      Path config = root.resolve("nga-config.json"); ObjectNode configuration = object().put("service", server.url().replaceAll("/$", "")).put("pageSize", 10);
      configuration.set("fields", JSON.valueToTree(fields)); configuration.putArray("families").addObject().put("id", "hydrographic").put("layer", 0); publish(config, configuration);
      Path raw = root.resolve("nga"); ObjectNode request = policy(1024 * 1024).put("configuration", config.toString()).put("family", "hydrographic")
        .put("output", raw.toString()).put("store", root.resolve("nga-cache").toString());
      ObjectNode state = NgaAcquisition.acquire(request); assertEquals(2, state.path("rows").asInt());
      assertTrue(same(state, NgaAcquisition.acquire(request.put("offline", true))));
      Path second = root.resolve("nga-second-cohort");
      assertTrue(same(state.deepCopy().put("path", second.resolve("records.tsv").toString()),
        NgaAcquisition.acquire(request.deepCopy().put("output", second.toString()))));
      assertTrue(Files.isSameFile(raw.resolve("records.tsv"), second.resolve("records.tsv")));
      JsonNode converted = PrepareNgaSnapshot.generate(object().put("schema", "bst.nga-fresh-snapshot/v1").put("source_directory", raw.toString())
        .put("output", root.resolve("fresh").toString()).put("configuration", config.toString()).put("maximum_output_bytes", 1024 * 1024));
      assertEquals("fresh-offline-nga-assembly-verified", converted.path("status").asText());

      Path legacy = Files.createDirectory(root.resolve("nga-legacy-cohort"));
      ObjectNode selected = (ObjectNode) read(raw.resolve("acquisition-cohort.json"));
      selected.remove("materializedReceiptSha256");
      publish(legacy.resolve("acquisition-cohort.json"), selected);
      Path source = Path.of(text(selected, "sourceDirectory"));
      Files.copy(source.resolve("records.source.json"), legacy.resolve("records.source.json"));
      assertTrue(same(read(source.resolve("records.source.json")),
        NgaAcquisition.acquire(request.deepCopy().put("output", legacy.toString()))));
      assertEquals(text(selected, "sourceReceiptSha256"), sha(legacy.resolve("records.source.json")));
      assertTrue(same(selected, read(legacy.resolve("acquisition-cohort.json"))));
    }
  }

  @Test @EnabledOnOs(OS.LINUX) void ngaOfflineCacheMaterializesLocalCompleteReceiptAcrossFilesystems() throws Exception {
    Path sharedMemory = Path.of("/dev/shm");
    org.junit.jupiter.api.Assumptions.assumeTrue(Files.isWritable(sharedMemory) &&
      !Files.getFileStore(sharedMemory).equals(Files.getFileStore(root)), "Requires an independent writable filesystem");
    List<String> fields = List.of("objectid", "long_dd", "lat_dd", "cc_ft", "name");
    AtomicInteger networkCalls = new AtomicInteger();
    try (var server = ngaFixture(fields, networkCalls)) {
      Path config = root.resolve("nga-cross-device.json");
      var configBody = object().put("service", server.url().replaceAll("/$", "")).put("pageSize", 10);
      configBody.set("fields", JSON.valueToTree(fields));
      configBody.putArray("families").addObject().put("id", "hydrographic").put("layer", 0);
      publish(config, configBody);
      Path first = root.resolve("first-cohort");
      var request = policy(1024 * 1024).put("configuration", config.toString()).put("family", "hydrographic")
        .put("scope", "stockholm-test").put("store", root.resolve("nga-store").toString()).put("output", first.toString());
      request.putArray("requestBounds").add(17).add(58).add(19).add(60);
      var accepted = NgaAcquisition.acquire(request);
      ObjectNode selected = (ObjectNode) read(first.resolve("acquisition-cohort.json"));
      Path source = Path.of(text(selected, "sourceDirectory"));
      Path originReceipt = source.resolve("records.source.json");
      assertEquals(text(selected, "sourceReceiptSha256"), sha(originReceipt));
      assertTrue(networkCalls.get() > 0);
      int usedNetwork = networkCalls.get();
      Path output = Files.createTempDirectory(sharedMemory, "rbt-nga-cohort-");
      Path frozen = output.resolve("acquisition-cohort.json"), receipt = output.resolve("records.source.json");
      Path records = output.resolve("records.tsv"), snapshot = output.resolve("snapshot.json");
      Path page = Path.of("pages/000000000001-000000000002.json.gz");
      try {
        request.put("output", output.toString()).put("offline", true).put("allowDownloads", false);
        var space = assertThrows(java.io.IOException.class,
          () -> NgaAcquisition.acquire(request.deepCopy().put("reserveBytes", 1L << 60)));
        assertTrue(space.getMessage().contains("Source disk headroom insufficient"));
        assertTrue(Files.exists(frozen));
        assertFalse(Files.exists(receipt));

        // Recreate the legacy marker left behind by an old cross-device link failure.
        selected.remove("materializedReceiptSha256");
        checkpoint(frozen, selected);
        Files.writeString(snapshot, "unrelated snapshot");
        assertThrows(java.io.IOException.class, () -> NgaAcquisition.acquire(request));
        assertFalse(Files.exists(receipt));
        assertEquals("unrelated snapshot", Files.readString(snapshot));
        Files.delete(snapshot);

        JsonNode result = NgaAcquisition.acquire(request);
        assertEquals(usedNetwork, networkCalls.get());
        assertTrue(same(accepted.deepCopy().put("path", records.toString()), result));
        assertTrue(same(result, read(receipt)));
        assertEquals(accepted.path("sha256").asText(), sha(records));
        assertFalse(Files.isSameFile(records, source.resolve("records.tsv")));
        assertEquals(sha(source.resolve(page)), sha(output.resolve(page)));
        assertEquals(text(selected, "sourceReceiptSha256"), sha(originReceipt));
        assertEquals(sha(receipt), text(read(frozen), "materializedReceiptSha256"));
        assertTrue(same(result, NgaAcquisition.acquire(request)));
      } finally {
        for (Path member : List.of(receipt, frozen, records, snapshot, output.resolve("service-metadata.json"),
          output.resolve("download.lock"), output.resolve(page), output.resolve(page + ".source.json"))) Files.deleteIfExists(member);
        Files.deleteIfExists(output.resolve("pages"));
        Files.deleteIfExists(output);
      }
    }
  }

  private static Fixture ngaFixture(List<String> fields, AtomicInteger requestCount) throws Exception {
    return new Fixture(exchange -> {
      requestCount.incrementAndGet();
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
    });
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
    assertFalse(Files.exists(Path.of(original + ".identity.json")));
    ObjectNode entry = entry("https://example.test/other-key", "txt").put("expectedSha256", sha(original));
    Path target = root.resolve("reused.txt");
    new SourceTransfer(new AcquisitionPolicy(policy(0).put("offline", true))).reuse(entry,
      object().put("url", entry.path("url").asText()).put("bytes", Files.size(original)).put("etag", "other"), target, original, object());
    assertTrue(Files.isSameFile(original, target));
  }

  @Test void offlineReusePreservesExistingDestinationAndUnrelatedPartials() throws Exception {
    Path origin = Files.writeString(root.resolve("canonical.txt"), "verified payload");
    Path originReceipt = Path.of(origin + ".source.json");
    String url = "https://example.test/data";
    long bytes = Files.size(origin);
    String digest = sha(origin);
    publish(originReceipt, object().put("status", "complete").put("url", url).put("bytes", bytes).put("sha256", digest));
    var entry = entry(url, "txt");
    var remote = object().put("url", url).put("bytes", bytes).put("etag", "existing");
    var transfer = new SourceTransfer(new AcquisitionPolicy(policy(0).put("offline", true)));
    Path target = root.resolve("destination.txt"), part = Path.of(target + ".part");

    Files.writeString(target, "foreign destination");
    assertThrows(java.io.IOException.class, () -> transfer.reuse(entry, remote, target, origin, object()));
    assertEquals("foreign destination", Files.readString(target));
    Files.delete(target);

    Files.writeString(part, "unrelated partial");
    var mismatch = assertThrows(java.io.IOException.class, () -> transfer.reuse(entry, remote, target, origin, object()));
    assertTrue(mismatch.getMessage().contains("Unfinished reuse content differs"));
    assertEquals("unrelated partial", Files.readString(part));
    Path checkpoint = Files.writeString(Path.of(part + ".json"), "existing download checkpoint");
    var download = assertThrows(java.io.IOException.class, () -> transfer.reuse(entry, remote, target, origin, object()));
    assertTrue(download.getMessage().contains("existing download checkpoint"));
    assertEquals("existing download checkpoint", Files.readString(checkpoint));
    assertEquals("unrelated partial", Files.readString(part));
    assertFalse(Files.exists(target));
    assertFalse(Files.exists(Path.of(target + ".pending.json")));

    Files.delete(part);
    Files.delete(checkpoint);
    assertThrows(java.io.IOException.class,
      () -> transfer.reuse(entry, remote, target, origin, object(), "0".repeat(64)));
    assertFalse(Files.exists(part));
    assertFalse(Files.exists(Path.of(target + ".source.json")));
    assertFalse(Files.exists(Path.of(origin + ".identity.json")));
    Files.copy(origin, part);
    JsonNode accepted = transfer.reuse(entry, remote, target, origin, object());
    assertEquals(digest, sha(target));
    assertTrue(SourceAcquisitionSupport.matchesIdentity(target, accepted.path("fileIdentity")));
    assertFalse(Files.isSameFile(origin, target));
    assertFalse(Files.exists(part));
  }

  @Test @EnabledOnOs(OS.LINUX) void staticAcquisitionCopiesVerifiedSourceAcrossFilesystems() throws Exception {
    Path sharedMemory = Path.of("/dev/shm");
    org.junit.jupiter.api.Assumptions.assumeTrue(Files.isWritable(sharedMemory) &&
      !Files.getFileStore(sharedMemory).equals(Files.getFileStore(root)), "Requires an independent writable filesystem");
    Path existing = Files.createTempDirectory(sharedMemory, "rbt-acquisition-");
    Path sourceDirectory = existing.resolve("auxiliary");
    Path origin = sourceDirectory.resolve("test.txt"), originReceipt = Path.of(origin + ".source.json");
    try {
      Files.createDirectory(sourceDirectory);
      Files.writeString(origin, "verified cross-filesystem payload");
      String digest = sha(origin);
      String url = "https://example.test/data";
      publish(originReceipt, object().put("status", "complete").put("url", url).put("bytes", Files.size(origin))
        .put("sha256", digest).put("etag", "opaque").put("completedUtc", "2026-11-01T00:00:00Z"));
      String originReceiptDigest = sha(originReceipt);
      Path catalog = root.resolve("catalog.json");
      ObjectNode value = object(); value.putArray("entries").add(entry(url, "txt")); publish(catalog, value);
      Path store = root.resolve("store");
      ObjectNode request = policy(0).put("offline", true).put("catalog", catalog.toString())
        .put("store", store.toString()).put("cohort", root.resolve("cohort").toString()).put("existingRoot", existing.toString());
      var disk = assertThrows(java.io.IOException.class,
        () -> AcquireSources.acquireStatic(request.deepCopy().put("reserveBytes", 1L << 60)));
      assertTrue(disk.getMessage().contains("Source disk headroom insufficient"));
      assertFalse(Files.exists(root.resolve("cohort/static-sources.json")));

      ObjectNode result = AcquireSources.acquireStatic(request);
      JsonNode accepted = result.path("files").get(0);
      Path destination = Path.of(accepted.path("path").asText());
      assertEquals(0, result.path("downloadedBytes").asLong());
      assertEquals(digest, sha(destination));
      assertEquals(digest, sha(origin));
      assertEquals(originReceiptDigest, sha(originReceipt));
      assertFalse(Files.isSameFile(origin, destination));
      assertTrue(SourceAcquisitionSupport.matchesIdentity(destination, accepted.path("source").path("fileIdentity")));
      assertFalse(Files.exists(Path.of(origin + ".identity.json")));
      assertTrue(same(result, AcquireSources.acquireStatic(request)));
      try (var files = Files.list(destination.getParent())) {
        assertEquals(2, files.count());
      }
    } finally {
      Files.deleteIfExists(originReceipt);
      Files.deleteIfExists(origin);
      Files.deleteIfExists(sourceDirectory);
      Files.deleteIfExists(existing);
    }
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
