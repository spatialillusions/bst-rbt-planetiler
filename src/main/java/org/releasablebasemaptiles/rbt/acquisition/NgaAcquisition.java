package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.releasablebasemaptiles.rbt.SourceAcquisitionSupport;

/** Live fixed-ID NGA snapshot compatible with PrepareNgaSnapshot's frozen inputs. */
public final class NgaAcquisition {
  private NgaAcquisition() {}

  public static ObjectNode acquire(JsonNode request) throws Exception {
    String outagePolicy = request.path("outagePolicy").asText("strict");
    require(List.of("strict", "verified-cache", "allow-partial").contains(outagePolicy), "Unknown NGA outagePolicy");
    var policy = new AcquisitionPolicy(request);
    String family = text(request, "family"), scope = request.path("scope").asText("global");
    JsonNode bounds = request.has("requestBounds") ? request.get("requestBounds") : JSON.nullNode();
    verifyScope(scope, bounds);
    Path configuration = Path.of(text(request, "configuration")).toRealPath();
    ObjectNode identity = object().put("configurationSha256", sha(configuration))
      .put("family", family).put("scope", scope);
    identity.set("requestBounds", bounds);
    if (!request.has("store")) {
      try {
        return acquireInto(request);
      } catch (Unavailable error) {
        if (!outagePolicy.equals("allow-partial") || !policy.allowDownloads) throw error;
        return unavailable(identity, error);
      }
    }
    Path store = Path.of(text(request, "store")).toAbsolutePath().normalize();
    Path output = Path.of(text(request, "output")).toAbsolutePath().normalize();
    String key = SourceAcquisitionSupport.fingerprint(identity);
    Files.createDirectories(store);
    try (var lock = new Locked(store.resolve(".nga.lock"))) {
      Path frozen = child(output, "acquisition-cohort.json");
      Path cache = child(store, "metadata/nga-" + key + ".json");
      Path pending = child(store, "metadata/nga-" + key + ".pending.json");
      JsonNode selected;
      boolean previouslyFrozen = Files.exists(frozen);
      if (previouslyFrozen) {
        selected = read(frozen);
        if (selected.has("ngaFallback")) require(!outagePolicy.equals("strict"),
          "Frozen NGA cohort used outage fallback; select verified-cache or allow-partial");
      } else {
        JsonNode previous = Files.exists(cache) ? read(cache) : null;
        if (previous != null && (policy.offline
            || !policy.checkDue("nga_geonames_" + family, previous, Instant.now()))) selected = previous;
        else {
          require(!policy.offline, "Offline NGA has no cached snapshot");
          ObjectNode next;
          if (Files.exists(pending)) next = (ObjectNode) read(pending);
          else {
            next = object().put("sourceDirectory", child(store, "nga/" + key + "/" + java.util.UUID.randomUUID()).toString());
            next.set("identity", identity); publish(pending, next);
          }
          Path pendingSource = selectedSource(store, key, next, identity);
          ObjectNode acquisition = ((ObjectNode) request).deepCopy(); acquisition.remove("store");
          acquisition.put("output", pendingSource.toString());
          try {
            acquireInto(acquisition);
            next.put("checkedUtc", Instant.now().toString()).put("sourceReceiptSha256", sha(pendingSource.resolve("records.source.json")));
            checkpoint(cache, next); Files.delete(pending); selected = next;
          } catch (Unavailable error) {
            if (outagePolicy.equals("strict") || !policy.allowDownloads) throw error;
            if (previous == null) {
              if (!outagePolicy.equals("allow-partial")) throw error;
              return unavailable(identity, error);
            }
            ObjectNode fallback = previous.deepCopy();
            fallback.set("ngaFallback", outage("verified-cache", identity, error)
              .put("selectedReceiptSha256", text(previous, "sourceReceiptSha256"))
              .put("selectedCheckedUtc", text(previous, "checkedUtc")));
            selected = fallback;
          }
        }
      }
      Path source = selectedSource(store, key, selected, identity);
      Path sourceReceipt = child(source, "records.source.json");
      byte[] originalBytes = readBytes(sourceReceipt, 256 * MIB);
      String sourceDigest = text(selected, "sourceReceiptSha256");
      require(sha(originalBytes).equals(sourceDigest), "Cached NGA source receipt changed");
      ObjectNode original = (ObjectNode) JSON.readTree(originalBytes);
      byte[] configurationBytes = readBytes(configuration, 256 * MIB);
      require(sha(configurationBytes).equals(identity.path("configurationSha256").asText()), "NGA configuration changed during acquisition");
      JsonNode config = JSON.readTree(configurationBytes);
      verifyFinalState(original, family, scope, bounds, service(config, family), identity.path("configurationSha256").asText());
      if (selected.has("ngaFallback")) {
        verifyRecords(child(source, "records.tsv"), original);
        verifyRetainedProof(source, original, config);
      }
      ObjectNode result = materialize(source, output, selected, previouslyFrozen, original, originalBytes, config, policy);
      if (selected.has("ngaFallback")) {
        JsonNode fallback = selected.get("ngaFallback");
        result.set("ngaFallback", fallback);
        System.err.println("WARNING: NGA " + family + " live service unavailable (" + fallback.path("reason").asText()
          + "). Using a verified cached " + scope + " snapshot.");
      }
      return result;
    }
  }

  private static ObjectNode materialize(Path source, Path output, JsonNode selected, boolean previouslyFrozen,
    ObjectNode original, byte[] originalBytes, JsonNode config, AcquisitionPolicy policy) throws Exception {
    Path existing = output;
    while (!Files.exists(existing)) existing = existing.getParent();
    Path destination = existing.toRealPath().resolve(existing.relativize(output));
    Path origin = source.toRealPath();
    require(!destination.startsWith(origin) && !origin.startsWith(destination), "NGA destination overlaps its cached source");
    Files.createDirectories(destination);
    Path frozen = child(destination, "acquisition-cohort.json");
    Path finalReceipt = child(destination, "records.source.json");
    Path records = child(destination, "records.tsv");
    ObjectNode local = original.deepCopy().put("path", records.toString());
    byte[] localBytes = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(local);
    String localDigest = sha(localBytes);
    try (var outputLock = new Locked(child(destination, "download.lock"))) {
      boolean hasFinalReceipt = Files.exists(finalReceipt);
      boolean hasLocalPin = selected.has("materializedReceiptSha256");
      boolean legacy = previouslyFrozen && !hasLocalPin && hasFinalReceipt;
      String receiptDigest = legacy ? text(selected, "sourceReceiptSha256") : localDigest;
      if (hasFinalReceipt) require(sha(finalReceipt).equals(receiptDigest), "NGA cohort receipt differs");
      if (previouslyFrozen) {
        require(same(read(frozen), selected), "Frozen NGA cohort changed during acquisition");
        if (hasLocalPin) require(localDigest.equals(text(selected, "materializedReceiptSha256")), "NGA destination receipt binding differs");
        else if (!legacy) checkpoint(frozen, ((ObjectNode) selected).deepCopy().put("materializedReceiptSha256", localDigest));
      } else {
        ObjectNode cohort = ((ObjectNode) selected).deepCopy().put("materializedReceiptSha256", localDigest);
        publish(frozen, cohort);
      }
      var transfer = new SourceTransfer(policy);
      List<Path> members;
      try (var paths = Files.walk(source)) {
        members = paths.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)
          && !List.of("download.lock", "records.source.json").contains(path.getFileName().toString())
          && !path.getFileName().toString().endsWith(".part")).sorted().toList();
      }
      for (Path member : members) {
        String relative = source.relativize(member).toString().replace('\\', '/');
        Path target = child(destination, relative);
        String digest = relative.equals("records.tsv") ? text(original, "sha256") : null;
        materializeMember(transfer, child(source, relative), target, digest);
      }
      verifyRecords(records, original);
      if (selected.has("ngaFallback")) verifyRetainedProof(destination, original, config);
      // The final receipt is the readiness marker after all selected members arrive.
      if (!Files.exists(finalReceipt)) write(finalReceipt, legacy ? originalBytes : localBytes, false);
      return legacy ? original : local;
    }
  }

  private static void materializeMember(SourceTransfer transfer, Path member, Path target, String digest) throws Exception {
    try (var source = new SourceAcquisitionSupport.SourceGuard(member)) {
      long bytes = Files.size(member);
      if (Files.exists(target)) {
        try (var destination = new SourceAcquisitionSupport.SourceGuard(target)) {
          require(Files.size(target) == bytes && (Files.isSameFile(target, member) || sha(target).equals(sha(member))),
            "NGA cohort member differs " + target);
        }
      } else {
        Files.createDirectories(target.getParent());
        transfer.linkOrCopyForReuse(member, target, bytes, digest);
      }
    }
  }

  private static Path selectedSource(Path store, String key, JsonNode selected, JsonNode identity) throws Exception {
    require(same(selected.path("identity"), identity), "NGA cohort selection differs");
    Path owner = child(store, "nga/" + key);
    Path source = Path.of(text(selected, "sourceDirectory")).toAbsolutePath().normalize();
    require(owner.equals(source.getParent()), "NGA source directory escapes its snapshot owner");
    return child(owner, source.getFileName().toString());
  }

  private static ObjectNode outage(String mode, JsonNode identity, Unavailable error) {
    ObjectNode result = object().put("mode", mode).put("reason", error.getMessage())
      .put("observedUtc", Instant.now().toString());
    result.set("identity", identity);
    return result;
  }

  private static ObjectNode unavailable(JsonNode identity, Unavailable error) {
    String id = "nga_geonames_" + identity.path("family").asText();
    System.err.println("WARNING: " + id + " live service unavailable (" + error.getMessage()
      + "). No verified snapshot is available.");
    ObjectNode result = object().put("status", "unavailable").put("id", id);
    result.set("ngaFallback", outage("unavailable", identity, error));
    return result;
  }

  private static void verifyScope(String scope, JsonNode bounds) throws IOException {
    require(scope.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,95}"), "Invalid NGA scope");
    if (scope.equals("global")) {
      require(bounds.isNull(), "Global NGA scope must have null requestBounds");
      return;
    }
    require(bounds.isArray() && bounds.size() == 4, "Regional NGA scope requires four requestBounds coordinates");
    for (JsonNode coordinate : bounds) require(coordinate.isNumber() && Double.isFinite(coordinate.asDouble()), "Invalid NGA bound");
    double west = bounds.get(0).asDouble(), south = bounds.get(1).asDouble();
    double east = bounds.get(2).asDouble(), north = bounds.get(3).asDouble();
    require(west >= -180 && east <= 180 && west < east && south >= -90 && north <= 90 && south < north,
      "Invalid NGA bounds coverage");
  }

  private static void verifyRetainedProof(Path source, JsonNode state, JsonNode config) throws Exception {
    Path snapshotPath = child(source, "snapshot.json");
    require(sha(snapshotPath).equals(text(state, "snapshotSha256")), "Cached NGA snapshot differs");
    JsonNode snapshot = read(snapshotPath);
    JsonNode ids = snapshot.path("objectIds");
    int pageSize = config.path("pageSize").asInt();
    require(pageSize > 0 && pageSize <= 5000 && same(snapshot.path("requestBounds"), state.path("requestBounds")) &&
      snapshot.path("configSha256").equals(state.path("configSha256")) &&
      snapshot.path("service").equals(state.path("service")) &&
      ids.isArray() && ids.size() == state.path("rows").asLong() && ids.size() == snapshot.path("count").asLong() &&
      sha(child(source, "service-metadata.json")).equals(text(snapshot, "metadataSha256")), "Cached NGA snapshot proof differs");
    for (int offset = 0; offset < ids.size(); offset += pageSize) {
      int end = Math.min(ids.size(), offset + pageSize);
      long first = ids.get(offset).asLong(), last = ids.get(end - 1).asLong();
      String name = String.format(java.util.Locale.ROOT, "%012d-%012d.json.gz", first, last);
      Path page = child(source, "pages/" + name);
      JsonNode receipt = read(child(source, "pages/" + name + ".source.json"));
      require(receipt.path("status").asText().equals("complete") && receipt.path("firstId").asLong() == first &&
        receipt.path("lastId").asLong() == last && receipt.path("rows").asInt() == end - offset &&
        sha(page).equals(text(receipt, "sha256")), "Cached NGA page proof differs");
    }
  }

  private static String service(JsonNode config, String familyId) throws IOException {
    require(config.path("fields").isArray() && !config.path("fields").isEmpty(), "Unknown NGA family/schema");
    for (JsonNode family : config.path("families")) {
      if (family.path("id").asText().equals(familyId)) return text(config, "service") + "/" + family.path("layer").asInt();
    }
    throw new IOException("Unknown NGA family/schema");
  }

  private static void verifyFinalState(JsonNode state, String familyId, String scope, JsonNode bounds,
    String service, String configDigest) throws IOException {
    require(state.path("status").asText().equals("complete") && state.path("configSha256").asText().equals(configDigest)
      && same(state.path("requestBounds"), bounds) && ("nga_geonames_" + familyId).equals(state.path("id").asText())
      && state.path("scope").asText().equals(scope) && state.path("service").asText().equals(service)
      && state.path("rows").asLong(-1) > 0, "Frozen NGA output differs");
  }

  private static void verifyRecords(Path records, JsonNode state) throws Exception {
    try (var guard = new SourceAcquisitionSupport.SourceGuard(records)) {
      require(state.path("bytes").asLong(-1) == Files.size(records) && sha(records).equals(state.path("sha256").asText()),
        "Frozen NGA output differs");
    }
  }

  private static ObjectNode acquireInto(JsonNode request) throws Exception {
    var policy = new AcquisitionPolicy(request);
    var transfer = new SourceTransfer(policy);
    Path configuration = Path.of(text(request, "configuration")).toRealPath();
    JsonNode config = read(configuration);
    String familyId = text(request, "family");
    String service = service(config, familyId);
    long pageSize = number(config, "pageSize", -1);
    require(pageSize > 0 && pageSize <= 5000, "NGA page size must be 1..5000");
    Path output = Path.of(text(request, "output")).toAbsolutePath().normalize();
    Files.createDirectories(output);
    String configDigest = sha(configuration), scope = request.path("scope").asText("global");
    JsonNode bounds = request.has("requestBounds") ? request.get("requestBounds") : JSON.nullNode();
    require(bounds.isNull() || bounds.isArray() && bounds.size() == 4, "NGA bounds must be null or four coordinates");
    String params = "where=1%3D1&f=json";
    if (!bounds.isNull()) {
      var coordinates = new ArrayList<String>();
      for (JsonNode coordinate : bounds) { require(coordinate.isNumber() && Double.isFinite(coordinate.asDouble()), "Invalid NGA bound"); coordinates.add(coordinate.asText()); }
      params += "&geometry=" + encode(String.join(",", coordinates)) + "&geometryType=esriGeometryEnvelope&inSR=4326&spatialRel=esriSpatialRelIntersects";
    }
    try (var lock = new Locked(output.resolve("download.lock"))) {
      Path finalReceipt = output.resolve("records.source.json"), snapshotPath = output.resolve("snapshot.json");
      if (Files.exists(finalReceipt)) {
        ObjectNode state = (ObjectNode) read(finalReceipt);
        verifyFinalState(state, familyId, scope, bounds, service, configDigest);
        verifyRecords(child(output, "records.tsv"), state);
        return state;
      }
      ObjectNode snapshot;
      if (Files.exists(snapshotPath)) {
        snapshot = (ObjectNode) read(snapshotPath);
        require(snapshot.path("configSha256").asText().equals(configDigest) && same(snapshot.path("requestBounds"), bounds)
          && snapshot.path("service").asText().equals(service), "NGA snapshot belongs to different inputs");
      } else {
        JsonNode metadata = query(transfer, service + "?f=json");
        var available = new TreeSet<String>();
        for (JsonNode field : metadata.path("fields")) available.add(field.path("name").asText());
        for (JsonNode field : config.path("fields")) require(available.contains(field.asText()), "NGA service schema changed");
        require(metadata.path("advancedQueryCapabilities").path("supportsOrderBy").asBoolean(), "NGA ordered queries unsupported");
        JsonNode idResponse = query(transfer, service + "/query?" + params + "&returnIdsOnly=true");
        require(idResponse.path("objectIds").isArray() && idResponse.path("objectIds").size() <= 20_000_000, "NGA ID snapshot ceiling exceeded");
        var ids = new TreeSet<Long>();
        for (JsonNode id : idResponse.path("objectIds")) require(id.isIntegralNumber() && id.canConvertToLong() && id.asLong() > 0 && ids.add(id.asLong()), "Invalid/duplicate NGA ID");
        require(!ids.isEmpty() && query(transfer, service + "/query?" + params + "&returnCountOnly=true").path("count").asLong(-1) == ids.size(), "NGA snapshot count differs");
        Path metadataPath = output.resolve("service-metadata.json");
        if (Files.exists(metadataPath)) require(same(read(metadataPath), metadata), "Unfinished NGA metadata differs");
        else publish(metadataPath, metadata);
        snapshot = object().put("configSha256", configDigest).put("service", service).put("count", ids.size())
          .put("startedUtc", Instant.now().toString()).put("metadataSha256", sha(metadataPath));
        snapshot.set("requestBounds", bounds); snapshot.set("objectIds", JSON.valueToTree(ids)); publish(snapshotPath, snapshot);
      }
      JsonNode ids = snapshot.path("objectIds");
      require(ids.isArray() && ids.size() == snapshot.path("count").asLong() && !ids.isEmpty(), "NGA retained snapshot count differs");
      long previous = 0;
      for (JsonNode id : ids) { require(id.isIntegralNumber() && id.asLong() > previous, "NGA retained IDs unordered/duplicated"); previous = id.asLong(); }
      Path pages = output.resolve("pages"); Files.createDirectories(pages);
      List<String> fields = new ArrayList<>(); for (JsonNode field : config.path("fields")) fields.add(field.asText());
      for (int offset = 0; offset < ids.size(); offset += (int) pageSize) {
        int end = Math.min(ids.size(), offset + (int) pageSize);
        long first = ids.get(offset).asLong(), last = ids.get(end - 1).asLong();
        Path page = pages.resolve(String.format(java.util.Locale.ROOT, "%012d-%012d.json.gz", first, last));
        Path receipt = Path.of(page + ".source.json");
        JsonNode value;
        if (Files.exists(receipt)) {
          JsonNode state = read(receipt);
          require(sha(page).equals(state.path("sha256").asText()), "NGA cached page SHA differs");
          value = readPage(page);
        } else {
          policy.admit(0);
          byte[] response = fetch(transfer, service + "/query?" + params.replace("where=1%3D1&", "") + "&where=" + encode("objectid >= " + first + " AND objectid <= " + last)
            + "&outFields=" + encode(String.join(",", fields)) + "&returnGeometry=false&orderByFields=objectid%20ASC&resultRecordCount=" + (end - offset));
          policy.charge(response.length);
          value = JSON.readTree(response);
          checkServiceError(value);
          verifyPage(value, ids, offset, end);
          Path temporary = Path.of(page + ".part");
          try (var target = new GZIPOutputStream(Files.newOutputStream(temporary))) { target.write(response); }
          if (Files.exists(page)) require(same(readPage(page), value), "Unreceipted NGA page differs");
          else Files.move(temporary, page);
          Files.deleteIfExists(temporary);
          publish(receipt, object().put("status", "complete").put("sha256", sha(page)).put("rows", end - offset)
            .put("firstId", first).put("lastId", last).put("completedUtc", Instant.now().toString()));
        }
        verifyPage(value, ids, offset, end);
        System.err.println("NGA " + familyId + " pages rows " + end + "/" + ids.size());
      }
      if (!policy.offline) require(query(transfer, service + "/query?" + params + "&returnCountOnly=true").path("count").asLong(-1) == ids.size(), "NGA live membership changed during acquisition");
      Path staging = output.resolve("records.tsv.part");
      ObjectNode counts = object();
      try (var target = new BufferedOutputStream(Files.newOutputStream(staging))) {
        long bytes = row(target, fields, 0, policy.maximumObjectBytes);
        for (int offset = 0; offset < ids.size(); offset += (int) pageSize) {
          int end = Math.min(ids.size(), offset + (int) pageSize);
          JsonNode page = readPage(pages.resolve(String.format(java.util.Locale.ROOT, "%012d-%012d.json.gz", ids.get(offset).asLong(), ids.get(end - 1).asLong())));
          for (JsonNode feature : page.path("features")) {
            JsonNode attributes = feature.path("attributes");
            double lon = attributes.path("long_dd").asDouble(Double.NaN), lat = attributes.path("lat_dd").asDouble(Double.NaN);
            require(Double.isFinite(lon) && Double.isFinite(lat) && lon >= -180 && lon <= 180 && lat >= -90 && lat <= 90, "Invalid NGA coordinates");
            List<String> values = new ArrayList<>();
            for (String field : fields) values.add(SourceAcquisitionSupport.tsvValue(attributes.path(field)));
            bytes = row(target, values, bytes, policy.maximumObjectBytes);
            String country = SourceAcquisitionSupport.tsvValue(attributes.path("cc_ft")); counts.put(country, counts.path(country).asLong() + 1);
          }
        }
      }
      Path records = output.resolve("records.tsv");
      if (Files.exists(records)) require(sha(records).equals(sha(staging)), "Unreceipted NGA assembly differs");
      else Files.move(staging, records);
      Files.deleteIfExists(staging);
      ObjectNode state = object().put("status", "complete").put("id", "nga_geonames_" + familyId).put("scope", scope)
        .put("path", records.toString()).put("bytes", Files.size(records)).put("sha256", sha(records)).put("rows", ids.size())
        .put("configSha256", configDigest).put("snapshotSha256", sha(snapshotPath)).put("service", service).put("publisher", "NGA")
        .put("startedUtc", snapshot.path("startedUtc").asText()).put("completedUtc", Instant.now().toString()).put("implementation", "java");
      state.set("countryCounts", counts); state.set("requestBounds", bounds);
      state.putArray("knownLimitations").add("Live attributes are not transactional. Fixed object IDs, exact pages and final counts checked.");
      publish(finalReceipt, state); return state;
    }
  }

  private static JsonNode query(SourceTransfer transfer, String url) throws Exception {
    JsonNode value = JSON.readTree(fetch(transfer, url));
    checkServiceError(value);
    return value;
  }
  private static byte[] fetch(SourceTransfer transfer, String url) throws Exception {
    try {
      return transfer.metadata(url);
    } catch (IOException error) {
      String message = error.getMessage();
      if (error instanceof UnknownHostException || error instanceof SocketTimeoutException || error instanceof SocketException
          || message != null && message.matches("(?:Retryable metadata HTTP (?:429|5[0-9]{2})|Metadata HTTP (?:403|404|408|410))")) {
        throw new Unavailable("NGA upstream request failed: " + (message == null ? error.getClass().getSimpleName() : message), error);
      }
      throw error;
    }
  }
  private static void checkServiceError(JsonNode response) throws Exception {
    require(response != null && response.isObject(), "Invalid NGA response envelope");
    if (!response.has("error")) return;
    int status = response.path("error").path("code").asInt(-1);
    if (status == 403 || status == 404 || status == 408 || status == 410 || status == 429 || status >= 500 && status <= 599)
      throw new Unavailable("NGA service returned error " + status, null);
    throw new IOException("NGA service error " + response.path("error"));
  }
  private static final class Unavailable extends IOException {
    Unavailable(String message, Throwable cause) { super(message, cause); }
  }
  private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
  private static JsonNode readPage(Path path) throws Exception {
    try (var input = new GZIPInputStream(Files.newInputStream(path))) {
      byte[] bytes = input.readNBytes((int) (64 * MIB + 1)); require(bytes.length <= 64 * MIB, "NGA expanded page limit exceeded"); return JSON.readTree(bytes);
    }
  }
  private static void verifyPage(JsonNode value, JsonNode ids, int start, int end) throws Exception {
    JsonNode features = value.path("features");
    require(!value.has("error") && !value.path("exceededTransferLimit").asBoolean() && features.isArray() && features.size() == end - start, "NGA page changed/truncated");
    for (int i = start; i < end; i++) require(features.get(i - start).path("attributes").path("objectid").asLong(-1) == ids.get(i).asLong(), "NGA page membership differs");
  }
  private static long row(java.io.OutputStream target, List<String> values, long bytes, long maximum) throws Exception {
    List<String> escaped = new ArrayList<>();
    for (String value : values) escaped.add(value.contains("\t") || value.contains("\n") || value.contains("\r") || value.contains("\"") ? '"' + value.replace("\"", "\"\"") + '"' : value);
    byte[] line = (String.join("\t", escaped) + "\n").getBytes(StandardCharsets.UTF_8);
    require(line.length <= maximum - bytes, "NGA assembly byte limit exceeded"); target.write(line); return bytes + line.length;
  }
}
