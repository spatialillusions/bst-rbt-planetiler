package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

/** Freeze the transfer size and publisher checksum before downloading an OSM snapshot. */
final class OsmAcquisition {
  private static final String SCHEMA = "bst.rbt.osm-download/v1";
  private static final String INDEX = "https://download.geofabrik.de/index-v1-nogeom.json";
  private static final String PLANET = "https://planet.openstreetmap.org/pbf/planet-latest.osm.pbf";
  private static final Pattern REGION_ID = Pattern.compile("[a-z0-9][a-z0-9_-]*(/[a-z0-9][a-z0-9_-]*)*");
  private static final Pattern MD5 = Pattern.compile("(?i)^\\s*([0-9a-f]{32})(?:\\s|$)");

  private OsmAcquisition() {}

  static ObjectNode run(JsonNode request) throws Exception {
    var policy = new AcquisitionPolicy(request);
    var transfer = new SourceTransfer(policy);
    return switch (text(request, "operation")) {
      case "discover" -> discover(request, transfer);
      case "sync" -> sync(request, policy, transfer);
      default -> throw new IllegalArgumentException("OSM operation must be discover or sync");
    };
  }

  private static ObjectNode discover(JsonNode request, SourceTransfer transfer) throws Exception {
    String area = text(request, "area").toLowerCase(Locale.ROOT);
    require(REGION_ID.matcher(area).matches(), "Use planet, an exact Geofabrik region ID, or an ISO country code");
    String url = area.equals("planet") ? PLANET : regionUrl(JSON.readTree(transfer.metadata(INDEX)), area);
    validateUrl(area, url);
    String checksum = new String(transfer.metadata(url + ".md5"), StandardCharsets.US_ASCII);
    var digest = MD5.matcher(checksum);
    require(digest.find(), "Missing/invalid OSM publisher MD5 at " + url + ".md5");
    ObjectNode result = object().put("schema", SCHEMA).put("area", area)
      .put("scope", area.equals("planet") ? "planet" : "regional")
      .put("publisherMd5", digest.group(1).toLowerCase(Locale.ROOT));
    result.set("remote", transfer.inspect(url));
    return result;
  }

  static String regionUrl(JsonNode index, String area) throws Exception {
    String exact = null;
    var countries = new ArrayList<String>();
    for (JsonNode feature : index.path("features")) {
      var properties = feature.path("properties");
      var url = properties.path("urls").path("pbf");
      if (!url.isTextual()) continue;
      if (area.equals(properties.path("id").asText())) {
        require(exact == null, "Duplicate Geofabrik region ID " + area);
        exact = url.asText();
      }
      for (JsonNode code : properties.path("iso3166-1")) {
        if (area.equalsIgnoreCase(code.asText())) countries.add(url.asText());
      }
    }
    if (exact != null) return exact;
    require(countries.size() == 1, "No unique Geofabrik extract for " + area + ". Use an exact region ID.");
    return countries.getFirst();
  }

  private static ObjectNode sync(JsonNode request, AcquisitionPolicy policy, SourceTransfer transfer) throws Exception {
    JsonNode plan = read(Path.of(text(request, "plan")));
    require(SCHEMA.equals(text(plan, "schema")), "Versioned OSM discovery plan required");
    String area = text(plan, "area"), checksum = text(plan, "publisherMd5");
    require(REGION_ID.matcher(area).matches() && checksum.matches("[0-9a-f]{32}"), "Invalid OSM area or MD5 pin");
    String scope = text(plan, "scope");
    require(scope.equals(area.equals("planet") ? "planet" : "regional"), "OSM plan scope differs from area");
    JsonNode remote = plan.path("remote");
    String url = text(remote, "url");
    validateUrl(area, url);
    Path store = Path.of(text(request, "store"));
    require(store.isAbsolute() && !store.normalize().equals(store.getRoot()), "Absolute owned OSM source store required");
    store = store.normalize();
    Files.createDirectories(store);
    require(store.equals(store.toRealPath()), "OSM source store must be a physical directory");
    String filename = URI.create(url).getPath().substring(URI.create(url).getPath().lastIndexOf('/') + 1);
    String relative = area + "/" + checksum + "/" + filename;
    Path target = child(store, relative);
    try (var lock = new Locked(child(store, ".osm-download.lock"))) {
      var entry = object().put("id", "osm/" + area).put("url", url).put("path", relative).put("format", "osm-pbf")
        .put("expectedMd5", checksum);
      var extra = object().put("providerMd5", checksum).put("sourceScope", scope);
      var downloaded = transfer.acquire(entry, remote, target, extra);
      require(downloaded.path("providerMd5").asText().equals(checksum), "Stored OSM transfer belongs to a different MD5 pin");
      return object().put("schema", SCHEMA).put("status", "downloaded")
        .put("path", target.toString()).put("transferReceipt", target + ".source.json")
        .put("scope", scope).put("sourceUrl", url).put("publisherMd5", checksum)
        .put("sha256", text(downloaded, "sha256")).put("bytes", number(downloaded, "bytes", -1))
        .put("downloadedBytes", policy.downloadedBytes());
    }
  }

  private static void validateUrl(String area, String url) throws Exception {
    URI uri = URI.create(url);
    if (area.equals("planet")) {
      require(PLANET.equals(url), "Unexpected OSM planet source URL");
      return;
    }
    require("https".equals(uri.getScheme()) && "download.geofabrik.de".equals(uri.getHost())
      && uri.getPort() == -1 && uri.getUserInfo() == null && uri.getQuery() == null && uri.getFragment() == null
      && uri.getRawPath().matches("/[a-z0-9/_-]+-latest\\.osm\\.pbf"), "Unexpected Geofabrik extract URL");
  }
}
