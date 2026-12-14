package org.releasablebasemaptiles.rbt.acquisition;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NgaOutageTest {
  @TempDir Path directory;

  @Test void cliReportsPublisherOutageWithoutPublishingAResult() throws Exception {
    try (var service = new Service(directory)) {
      Path request = directory.resolve("request.json");
      Path result = directory.resolve("result.json");
      publish(request, service.request("cli").put("maxAgeSeconds", 0));
      String[] args = {"nga", "--request", request.toString(), "--result", result.toString()};
      var diagnostics = new ByteArrayOutputStream();
      var old = System.err;
      try (var capture = new PrintStream(diagnostics, true, StandardCharsets.UTF_8)) {
        System.setErr(capture);
        service.status.set(403);
        assertThrows(NgaAcquisition.Unavailable.class, () -> AcquireSources.main(args));
        String event = diagnostics.toString(StandardCharsets.UTF_8).strip();
        assertTrue(event.startsWith("BST_SOURCE_OUTCOME "));
        assertEquals(object().put("schema", "bst.source-acquisition-error/v1").put("source", "nga")
          .put("code", "PUBLISHER_UNAVAILABLE"), JSON.readTree(event.substring("BST_SOURCE_OUTCOME ".length())));
        assertFalse(Files.exists(result));

        diagnostics.reset();
        service.status.set(400);
        assertThrows(IOException.class, () -> AcquireSources.main(args));
        assertFalse(diagnostics.toString(StandardCharsets.UTF_8).contains("BST_SOURCE_OUTCOME "));
        assertFalse(Files.exists(result));
      } finally {
        System.setErr(old);
      }
    }
  }

  @Test void outagePinsOriginalAndLocalReceiptsIndependently() throws Exception {
    try (var service = new Service(directory)) {
      var first = NgaAcquisition.acquire(service.request("first"));
      assertEquals("complete", first.path("status").asText());
      assertFalse(first.has("ngaFallback"));
      var healthy = NgaAcquisition.acquire(service.request("healthy").put("outagePolicy", "allow-partial"));
      assertEquals(first.deepCopy().put("path", directory.resolve("healthy/records.tsv").toRealPath().toString()), healthy);
      assertEquals(healthy, read(directory.resolve("healthy/records.source.json")));

      service.status.set(503);
      var refresh = service.request("refresh").put("maxAgeSeconds", 0);
      assertThrows(IOException.class, () -> NgaAcquisition.acquire(refresh));
      refresh.put("outagePolicy", "verified-cache");
      var cached = NgaAcquisition.acquire(refresh);
      var fallback = cached.remove("ngaFallback");
      assertEquals("verified-cache", fallback.path("mode").asText());
      var frozen = read(directory.resolve("refresh/acquisition-cohort.json"));
      Path original = Path.of(text(frozen, "sourceDirectory")).resolve("records.source.json");
      assertEquals(sha(original), fallback.path("selectedReceiptSha256").asText());
      assertEquals(first.deepCopy().put("path", directory.resolve("refresh/records.tsv").toRealPath().toString()), cached);
      assertEquals(cached, read(directory.resolve("refresh/records.source.json")));
      assertEquals(sha(directory.resolve("refresh/records.source.json")), text(frozen, "materializedReceiptSha256"));
      assertEquals(fallback, frozen.path("ngaFallback"));
      assertEquals(fallback, NgaAcquisition.acquire(refresh).path("ngaFallback"));
      assertThrows(IOException.class, () -> NgaAcquisition.acquire(refresh.put("outagePolicy", "strict")));
    }
  }

  @Test void unavailableIsExplicitAndARegionalRequestCannotUseAnotherCoverage() throws Exception {
    try (var service = new Service(directory)) {
      var cached = service.request("regional-cache").put("scope", "test-country");
      cached.putArray("requestBounds").add(10).add(40).add(12).add(41);
      assertEquals("complete", NgaAcquisition.acquire(cached).path("status").asText());
      service.status.set(503);
      var otherBounds = service.request("other-bounds").put("scope", "test-country")
        .put("outagePolicy", "allow-partial");
      otherBounds.putArray("requestBounds").add(10).add(40).add(13).add(41);
      assertEquals("unavailable", NgaAcquisition.acquire(otherBounds).path("status").asText());
      assertFalse(Files.exists(directory.resolve("other-bounds/records.source.json")));
      assertFalse(Files.exists(directory.resolve("other-bounds/acquisition-cohort.json")));
      assertThrows(IOException.class, () -> NgaAcquisition.acquire(otherBounds.put("outagePolicy", "verified-cache")));
    }
  }

  @Test void invalidLiveResponsesAndCorruptCachesRemainErrors() throws Exception {
    try (var service = new Service(directory)) {
      var first = NgaAcquisition.acquire(service.request("first"));
      var refresh = service.request("refresh").put("maxAgeSeconds", 0).put("outagePolicy", "allow-partial");
      service.status.set(400);
      assertThrows(IOException.class, () -> NgaAcquisition.acquire(refresh));
      service.status.set(503);
      Path page = directory.resolve("first/pages/000000000001-000000000001.json.gz");
      byte[] originalPage = Files.readAllBytes(page);
      Files.writeString(page, "tampered page");
      assertThrows(IOException.class, () -> NgaAcquisition.acquire(refresh));
      Files.write(page, originalPage);
      Files.writeString(Path.of(first.path("path").asText()), "tampered");
      assertThrows(IOException.class, () -> NgaAcquisition.acquire(refresh));
      assertFalse(Files.exists(directory.resolve("refresh/acquisition-cohort.json")));
    }
  }

  private static final class Service implements AutoCloseable {
    private final HttpServer server;
    private final Path directory, config;
    private final AtomicInteger status = new AtomicInteger(200);

    Service(Path directory) throws Exception {
      this.directory = directory;
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext("/nga/3", exchange -> {
        int responseStatus = status.get();
        try (exchange) {
          String query = exchange.getRequestURI().getQuery();
          String body;
          if (responseStatus != 200) body = "{}";
          else if (query.equals("f=json")) body = """
            {"fields":[{"name":"objectid"},{"name":"long_dd"},{"name":"lat_dd"},{"name":"cc_ft"}],
             "advancedQueryCapabilities":{"supportsOrderBy":true}}
            """;
          else if (query.contains("returnIdsOnly=true")) body = "{\"objectIds\":[1]}";
          else if (query.contains("returnCountOnly=true")) body = "{\"count\":1}";
          else body = """
            {"features":[{"attributes":{"objectid":1,"long_dd":11,"lat_dd":40.5,"cc_ft":"TST"}}]}
            """;
          byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
          exchange.sendResponseHeaders(responseStatus, bytes.length);
          exchange.getResponseBody().write(bytes);
        }
      });
      server.start();
      config = directory.resolve("nga.json");
      ObjectNode value = object().put("service", "http://127.0.0.1:" + server.getAddress().getPort() + "/nga")
        .put("pageSize", 2);
      value.putArray("families").addObject().put("id", "populated_places").put("layer", 3);
      value.putArray("fields").add("objectid").add("long_dd").add("lat_dd").add("cc_ft");
      publish(config, value);
    }

    ObjectNode request(String output) {
      return object().put("store", directory.resolve("store").toString())
        .put("output", directory.resolve(output).toString()).put("configuration", config.toString())
        .put("family", "populated_places").put("allowDownloads", true).put("maximumDownloadBytes", 8192);
    }

    @Override public void close() {
      server.stop(0);
    }
  }
}
