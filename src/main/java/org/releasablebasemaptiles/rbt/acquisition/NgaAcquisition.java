package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.BufferedOutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
    if (!request.has("store")) return acquireInto(request);
    Path store = Path.of(text(request, "store")).toAbsolutePath().normalize();
    Path output = Path.of(text(request, "output")).toAbsolutePath().normalize();
    var policy = new AcquisitionPolicy(request);
    ObjectNode identity = object().put("configurationSha256", sha(Path.of(text(request, "configuration"))))
      .put("family", text(request, "family")).put("scope", request.path("scope").asText("global"));
    identity.set("requestBounds", request.has("requestBounds") ? request.get("requestBounds") : JSON.nullNode());
    String key = SourceAcquisitionSupport.fingerprint(identity);
    Files.createDirectories(store);
    try (var lock = new Locked(store.resolve(".nga.lock"))) {
      Path frozen = output.resolve("acquisition-cohort.json");
      Path cache = child(store, "metadata/nga-" + key + ".json");
      Path pending = child(store, "metadata/nga-" + key + ".pending.json");
      JsonNode selected;
      if (Files.exists(frozen)) {
        selected = read(frozen);
        require(same(selected.path("identity"), identity), "NGA cohort selection differs");
      } else {
        JsonNode previous = Files.exists(cache) ? read(cache) : object();
        if (previous.has("sourceDirectory") && (policy.offline
            || !policy.checkDue("nga_geonames_" + text(request, "family"), previous, Instant.now()))) selected = previous;
        else {
          require(!policy.offline, "Offline NGA has no cached snapshot");
          ObjectNode next;
          if (Files.exists(pending)) next = (ObjectNode) read(pending);
          else {
            next = object().put("sourceDirectory", child(store, "nga/" + key + "/" + java.util.UUID.randomUUID()).toString());
            next.set("identity", identity); publish(pending, next);
          }
          ObjectNode acquisition = ((ObjectNode) request).deepCopy(); acquisition.remove("store");
          acquisition.put("output", next.path("sourceDirectory").asText());
          acquireInto(acquisition);
          next.put("checkedUtc", Instant.now().toString()).put("sourceReceiptSha256", sha(Path.of(next.path("sourceDirectory").asText()).resolve("records.source.json")));
          checkpoint(cache, next); Files.delete(pending); selected = next;
        }
        Files.createDirectories(output); publish(frozen, selected);
      }
      Path source = Path.of(text(selected, "sourceDirectory"));
      require(sha(source.resolve("records.source.json")).equals(selected.path("sourceReceiptSha256").asText()), "Cached NGA source receipt changed");
      List<Path> members;
      try (var paths = Files.walk(source)) {
        members = paths.filter(path -> Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
          && !path.getFileName().toString().equals("download.lock") && !path.getFileName().toString().endsWith(".part")).sorted().toList();
      }
      for (Path member : members) {
        String relative = source.relativize(member).toString().replace('\\', '/');
        child(source, relative); Path target = child(output, relative);
        Files.createDirectories(target.getParent());
        if (Files.exists(target)) require(sha(target).equals(sha(member)), "NGA cohort member differs");
        else Files.createLink(target, member);
      }
      ObjectNode frozenRequest = ((ObjectNode) request).deepCopy(); frozenRequest.remove("store"); frozenRequest.put("offline", true);
      return acquireInto(frozenRequest);
    }
  }

  private static ObjectNode acquireInto(JsonNode request) throws Exception {
    var policy = new AcquisitionPolicy(request);
    var transfer = new SourceTransfer(policy);
    Path configuration = Path.of(text(request, "configuration")).toRealPath();
    JsonNode config = read(configuration);
    String familyId = text(request, "family");
    JsonNode family = null;
    for (JsonNode candidate : config.path("families")) if (candidate.path("id").asText().equals(familyId)) family = candidate;
    require(family != null && config.path("fields").isArray() && !config.path("fields").isEmpty(), "Unknown NGA family/schema");
    long pageSize = number(config, "pageSize", -1);
    require(pageSize > 0 && pageSize <= 5000, "NGA page size must be 1..5000");
    Path output = Path.of(text(request, "output")).toAbsolutePath().normalize();
    Files.createDirectories(output);
    String configDigest = sha(configuration), scope = request.path("scope").asText("global");
    JsonNode bounds = request.has("requestBounds") ? request.get("requestBounds") : JSON.nullNode();
    require(bounds.isNull() || bounds.isArray() && bounds.size() == 4, "NGA bounds must be null or four coordinates");
    String service = text(config, "service") + "/" + family.path("layer").asInt();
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
        require(state.path("configSha256").asText().equals(configDigest) && same(state.path("requestBounds"), bounds)
          && state.path("id").asText().equals("nga_geonames_" + familyId) && state.path("scope").asText().equals(scope)
          && sha(output.resolve("records.tsv")).equals(state.path("sha256").asText()), "Frozen NGA output differs");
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
          byte[] response = transfer.metadata(service + "/query?" + params.replace("where=1%3D1&", "") + "&where=" + encode("objectid >= " + first + " AND objectid <= " + last)
            + "&outFields=" + encode(String.join(",", fields)) + "&returnGeometry=false&orderByFields=objectid%20ASC&resultRecordCount=" + (end - offset));
          policy.charge(response.length);
          value = JSON.readTree(response);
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
    JsonNode value = JSON.readTree(transfer.metadata(url)); require(!value.has("error"), "NGA service error " + value.path("error")); return value;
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
