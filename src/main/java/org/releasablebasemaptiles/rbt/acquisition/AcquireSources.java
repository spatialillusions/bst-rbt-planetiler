package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashSet;
import java.util.LinkedHashMap;
import org.releasablebasemaptiles.rbt.SourceAcquisitionSupport;

/** Producer-owned source CLI. Each result freezes a cohort for downstream consumers. */
public final class AcquireSources {
  private AcquireSources() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 5 && args[1].equals("--request") && args[3].equals("--result"),
      "Usage AcquireSources static|nga|overture|osm --request REQUEST.json --result RESULT.json");
    JsonNode request = read(Path.of(args[2]));
    ObjectNode result;
    try {
      result = run(args[0], request);
    } catch (NgaAcquisition.Unavailable outage) {
      var outcome = object().put("schema", "bst.source-acquisition-error/v1")
        .put("source", "nga").put("code", "PUBLISHER_UNAVAILABLE");
      System.err.println("BST_SOURCE_OUTCOME " + JSON.writeValueAsString(outcome));
      throw outage;
    }
    publish(Path.of(args[4]), result);
    System.out.println(JSON.writeValueAsString(result));
  }

  public static ObjectNode run(String command, JsonNode request) throws Exception {
    return switch (command) {
      case "static" -> acquireStatic(request);
      case "nga" -> NgaAcquisition.acquire(request);
      case "overture" -> OvertureAcquisition.run(request);
      case "osm" -> OsmAcquisition.run(request);
      default -> throw new IllegalArgumentException("Unknown acquisition command " + command);
    };
  }

  public static ObjectNode acquireStatic(JsonNode request) throws Exception {
    var policy = new AcquisitionPolicy(request);
    var transfer = new SourceTransfer(policy);
    Path store = Path.of(text(request, "store")).toAbsolutePath().normalize();
    Path cohort = Path.of(text(request, "cohort")).toAbsolutePath().normalize();
    JsonNode catalog = read(Path.of(text(request, "catalog")));
    require(catalog.path("entries").isArray(), "Source catalog entries required");
    var entries = new LinkedHashMap<String, JsonNode>();
    for (JsonNode entry : catalog.path("entries")) {
      String id = text(entry, "id");
      if (!entry.path("format").asText().equals("geoparquet")) {
        require(entries.putIfAbsent(id, entry) == null, "Duplicate static catalog source: " + id);
      }
    }
    JsonNode selection = request.has("only") ? request.get("only") : JSON.nullNode();
    if (request.has("only")) {
      require(selection.isArray() && !selection.isEmpty(), "Static only must be a nonempty array of exact source IDs");
      var selected = new HashSet<String>();
      for (JsonNode item : selection) {
        require(item.isTextual() && entries.containsKey(item.asText()), "Unknown static source: " + item);
        require(selected.add(item.asText()), "Duplicate static source selection: " + item.asText());
      }
      entries.keySet().retainAll(selected);
    }
    require(!entries.isEmpty(), "No static sources selected");
    Files.createDirectories(store); Files.createDirectories(cohort);
    try (var lock = new Locked(store.resolve(".acquire.lock"))) {
      Path frozen = cohort.resolve("static-sources.json");
      String catalogDigest = SourceAcquisitionSupport.fingerprint(catalog);
      if (Files.exists(frozen)) {
        ObjectNode saved = (ObjectNode) read(frozen);
        require(saved.path("catalogSha256").asText().equals(catalogDigest), "Frozen cohort belongs to another catalog");
        require(same(saved.path("selection"), selection), "Frozen cohort source selection differs");
        for (JsonNode file : saved.path("files")) {
          require(SourceAcquisitionSupport.verifiedDigest(Path.of(file.path("path").asText()), file.path("source")).equals(file.path("source").path("sha256").asText()), "Frozen static source changed");
        }
        return saved;
      }
      ObjectNode result = object().put("schema", "bst.java-static-cohort/v1").put("status", "complete")
        .put("catalogSha256", catalogDigest).put("createdUtc", Instant.now().toString());
      result.set("selection", selection);
      var files = result.putArray("files");
      for (var selected : entries.entrySet()) {
        String id = selected.getKey();
        JsonNode entry = selected.getValue();
        if (entry.hasNonNull("localSource")) {
          Path local = Path.of(entry.path("localSource").asText());
          if (!local.isAbsolute()) local = child(Path.of(text(request, "localSourceRoot")), entry.path("localSource").asText());
          Path source = local.toRealPath();
          try (var guard = new SourceAcquisitionSupport.SourceGuard(source)) {
            SourceTransfer.validateEnvelope(source, entry.path("format").asText(), entry.path("zipped").asBoolean());
            ObjectNode state = object().put("status", "complete").put("sha256", sha(source)).put("bytes", Files.size(source));
            state.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(source))); guard.recheck();
            files.addObject().put("id", id).put("path", source.toString()).set("source", state);
          }
          continue;
        }
        String key = sha(id.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        Path cache = child(store, "metadata/" + key + ".json");
        JsonNode remote = Files.exists(cache) ? read(cache) : object();
        String url = text(entry, "url");
        Path canonical = child(request.has("existingRoot") ? Path.of(text(request, "existingRoot")) : store, text(entry, "path"));
        JsonNode accepted = Files.exists(canonical) && Files.exists(Path.of(canonical + ".source.json")) ? read(Path.of(canonical + ".source.json")) : object();
        Path verified = child(store, "metadata/" + key + ".verified.json");
        if (policy.offline && Files.exists(verified)) {
          JsonNode pointer = read(verified);
          Path previous = child(store, text(pointer, "relativePath"));
          require(previous.startsWith(child(store, "versions/" + key)), "Static source pointer escapes its owner");
          JsonNode previousRemote = pointer.path("remote");
          if (previousRemote.path("url").asText().equals(url)) {
            ObjectNode state = transfer.acquire(entry, previousRemote, previous, object());
            files.addObject().put("id", id).put("path", previous.toString()).set("source", state);
            continue;
          }
        }
        if (policy.offline && accepted.path("status").asText().equals("complete")
            && accepted.path("url").asText().equals(url)) {
          SourceAcquisitionSupport.verifiedDigestReadOnly(canonical, accepted);
          remote = object().put("url", url).put("bytes", accepted.path("bytes").asLong()).put("etag", acceptedEtag(accepted))
            .put("checkedUtc", accepted.path("completedUtc").asText("1970-01-01T00:00:00Z"));
        }
        if (!remote.has("url") && accepted.path("status").asText().equals("complete") && accepted.path("url").asText().equals(url)) {
          SourceAcquisitionSupport.verifiedDigestReadOnly(canonical, accepted);
          remote = object().put("url", url).put("bytes", accepted.path("bytes").asLong()).put("etag", acceptedEtag(accepted))
            .put("checkedUtc", accepted.path("completedUtc").asText("1970-01-01T00:00:00Z"));
          checkpoint(cache, remote);
        }
        if (!remote.path("url").asText().equals(url) || (!policy.offline && policy.checkDue(id, remote, Instant.now()))) {
          remote = transfer.inspect(url);
          checkpoint(cache, remote);
        }
        require(remote.path("url").asText().equals(url), "Offline source has no matching metadata");
        ObjectNode contentIdentity = ((ObjectNode) remote).deepCopy();
        if (!remote.path("etag").asText().isEmpty() && !remote.path("etag").asText().startsWith("W/")) contentIdentity.remove("checkedUtc");
        String version = SourceAcquisitionSupport.fingerprint(contentIdentity);
        String filename = Path.of(text(entry, "path")).getFileName().toString();
        Path target = child(store, "versions/" + key + "/" + version + "/" + filename);
        ObjectNode additional = object(); additional.set("upstreamCommit", catalog.has("upstreamCommit") ? catalog.get("upstreamCommit") : JSON.nullNode());
        String validator = remote.path("etag").asText();
        boolean reusable = accepted.path("status").asText().equals("complete") && accepted.path("url").asText().equals(url)
          && accepted.path("bytes").asLong() == remote.path("bytes").asLong()
          && ((!validator.isEmpty() && !validator.startsWith("W/") && validator.equals(acceptedEtag(accepted)))
            || entry.hasNonNull("expectedSha256") && entry.path("expectedSha256").equals(accepted.path("sha256"))
            || policy.offline && validator.equals(acceptedEtag(accepted)));
        ObjectNode state = reusable ? transfer.reuse(entry, (ObjectNode) remote, target, canonical, additional,
          accepted.path("sha256").asText())
          : transfer.acquire(entry, remote, target, additional);
        if (!policy.offline) {
          ObjectNode pointer = object().put("relativePath", store.relativize(target).toString().replace('\\', '/'));
          pointer.set("remote", remote);
          checkpoint(verified, pointer);
        }
        files.addObject().put("id", id).put("path", target.toString()).set("source", state);
      }
      result.put("downloadedBytes", policy.downloadedBytes()); publish(frozen, result);
      return result;
    }
  }

  private static String acceptedEtag(JsonNode state) {
    return SourceTransfer.receiptEtag(state);
  }
}
