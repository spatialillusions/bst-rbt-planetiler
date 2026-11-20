package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.releasablebasemaptiles.rbt.SourceAcquisitionSupport;
import org.w3c.dom.Element;

/** Complete release listing and frozen v2 plan synchronization. */
public final class OvertureAcquisition {
  public static final String BUCKET = "https://overturemaps-us-west-2.s3.us-west-2.amazonaws.com/";
  public static final String STAC = "https://stac.overturemaps.org/catalog.json";
  private OvertureAcquisition() {}

  public static ObjectNode run(JsonNode request) throws Exception {
    return switch (request.path("operation").asText("sync")) {
      case "check" -> discover(request);
      case "sync" -> synchronize(request);
      default -> throw new IllegalArgumentException("Use overture operation check or sync");
    };
  }

  public static ObjectNode discover(JsonNode request) throws Exception {
    var policy = new AcquisitionPolicy(request);
    var transfer = new SourceTransfer(policy);
    return discover(request, policy, transfer);
  }

  static ObjectNode discover(JsonNode request, AcquisitionPolicy policy, SourceTransfer transfer) throws Exception {
    Path store = Path.of(text(request, "store")).toAbsolutePath().normalize();
    Path output = Path.of(text(request, "output")).toAbsolutePath().normalize();
    Path catalogPath = Path.of(text(request, "catalog"));
    String releaseSelector = request.has("release") ? text(request, "release") : "latest";
    require(releaseSelector.equals("latest") || releaseSelector.matches("\\d{4}-\\d{2}-\\d{2}\\.\\d+"), "Invalid Overture release selector");
    String checksumPolicy = request.has("checksumPolicy") ? text(request, "checksumPolicy") : "full-object";
    require(Set.of("full-object", "listing").contains(checksumPolicy), "Use listing or full-object checksum policy");
    List<String> products = requestedProducts(request);
    byte[] baseBytes = readBytes(catalogPath, 256 * MIB);
    ObjectNode binding = object().put("catalogSha256", sha(baseBytes)).put("release", releaseSelector)
      .put("checksumPolicy", checksumPolicy);
    binding.set("products", JSON.valueToTree(products));
    // A completed plan is published last. Checking immutable metadata first also avoids
    // creating a store or lock for an incompatible retry.
    ObjectNode reusable = verifyDiscovery(output, binding);
    if (reusable != null) return reusable;
    Files.createDirectories(store); Files.createDirectories(output);
    try (var lock = new Locked(store.resolve(".update.lock"))) {
      Path planPath = output.resolve("plan.json");
      reusable = verifyDiscovery(output, binding);
      if (reusable != null) return reusable;
      JsonNode base = JSON.readTree(baseBytes);
      Path bindingPath = output.resolve("discovery.json");
      if (!Files.exists(bindingPath)) publish(bindingPath, binding);
      String release = releaseSelector;
      Path releasePath = output.resolve("release.json");
      if (Files.exists(releasePath)) release = text(read(releasePath), "release");
      if (release.equals("latest")) {
        Path cached = child(store, "metadata/latest-release.json");
        JsonNode state = Files.exists(cached) ? read(cached) : object();
        if (!state.has("release") || !policy.offline && policy.checkDue("overture", state, Instant.now())) {
          JsonNode catalog = JSON.readTree(transfer.metadata(STAC));
          state = object().put("release", text(catalog, "latest")).put("checkedUtc", Instant.now().toString());
          checkpoint(cached, state);
        }
        release = text(state, "release");
      }
      require(release.matches("\\d{4}-\\d{2}-\\d{2}\\.\\d+"), "Explicit Overture release required");
      if (!Files.exists(releasePath)) publish(releasePath, object().put("release", release));
      var entries = new ArrayList<ObjectNode>();
      ArrayNode listings = JSON.createArrayNode();
      for (String product : products) {
        String[] parts = product.split("/");
        String prefix = "release/" + release + "/theme=" + parts[0] + "/type=" + parts[1] + "/";
        String token = "";
        Set<String> tokens = new HashSet<>(), keys = new HashSet<>();
        ArrayNode pages = JSON.createArrayNode();
        for (int page = 0; ; page++) {
          require(page < 10000, "Overture listing page ceiling exceeded");
          String url = BUCKET + "?list-type=2&prefix=" + encode(prefix) + (token.isEmpty() ? "" : "&continuation-token=" + encode(token));
          String filename = "objects-" + product.replace('/', '-') + "-" + String.format(java.util.Locale.ROOT, "%04d", page) + ".xml";
          Path proof = output.resolve(filename);
          byte[] bytes = Files.exists(proof) ? readBytes(proof, policy.maximumMetadataBytes) : transfer.metadata(url);
          if (!Files.exists(proof)) write(proof, bytes, false);
          pages.addObject().put("path", filename).put("sha256", sha(bytes));
          Element document = document(bytes);
          require(elementText(document, "Prefix").equals(prefix), "Overture listing prefix differs");
          var children = document.getChildNodes();
          for (int i = 0; i < children.getLength(); i++) {
            if (!(children.item(i) instanceof Element item) || !item.getLocalName().equals("Contents")) continue;
            String key = elementText(item, "Key");
            if (!key.endsWith(".parquet")) continue;
            require(key.startsWith(prefix), "Object outside release prefix");
            String name = key.substring(prefix.length());
            require(!name.isBlank() && !name.contains("/") && !name.contains("\\") && !name.contains(":") && keys.add(key), "Invalid/duplicate release object");
            long size = Long.parseLong(elementText(item, "Size"));
            String etag = SourceTransfer.etag(elementText(item, "ETag"));
            require(size >= 8 && size <= policy.maximumObjectBytes && etag.matches("[A-Za-z0-9_-]+"), "Invalid release object identity");
            String objectUrl = objectUrl(release, product, name);
            ObjectNode entry = object().put("id", "overture/" + product + "/" + name).put("url", objectUrl)
              .put("path", "overture/" + release + "/products/" + product + "/" + name).put("format", "geoparquet")
              .put("zipped", false).put("expectedBytes", size).put("etag", etag).put("lastModified", elementText(item, "LastModified")).put("product", product);
            if (checksumPolicy.equals("full-object")) {
              ObjectNode identity = transfer.inspect(objectUrl);
              require(identity.path("bytes").asLong() == size && identity.path("etag").asText().equals(etag), "Object changed during listing discovery");
              if (identity.has("expectedSha256")) entry.set("expectedSha256", identity.get("expectedSha256"));
            }
            entries.add(entry);
          }
          String truncated = elementText(document, "IsTruncated");
          require(truncated.equals("true") || truncated.equals("false"), "Missing listing completion flag");
          if (truncated.equals("false")) break;
          token = elementText(document, "NextContinuationToken");
          require(!token.isBlank() && tokens.add(token), "Missing/repeated listing continuation token");
        }
        require(!keys.isEmpty(), "No objects in release product " + product);
        ObjectNode listing = listings.addObject().put("product", product).put("prefix", prefix).put("objects", keys.size()).put("complete", true);
        listing.set("pages", pages);
      }
      entries.sort(Comparator.comparing(value -> value.path("path").asText()));
      ObjectNode catalog = ((ObjectNode) base).deepCopy();
      ArrayNode catalogEntries = catalog.putArray("entries");
      for (JsonNode entry : base.path("entries")) if (!entry.path("id").asText().startsWith("overture/")) catalogEntries.add(entry);
      entries.forEach(catalogEntries::add);
      catalog.put("createdUtc", Instant.now().toString()).put("overtureRelease", release);
      ObjectNode plan = object().put("kind", "overture-update-plan-v2").put("createdUtc", Instant.now().toString())
        .put("release", release).put("observedStore", store.toString()).put("baseCatalogSha256", binding.path("catalogSha256").asText())
        .put("catalogSha256", SourceAcquisitionSupport.fingerprint(catalog)).put("checksumPolicy", checksumPolicy);
      plan.set("products", JSON.valueToTree(products)); plan.set("listings", listings);
      ArrayNode files = plan.putArray("files");
      long bytes = 0;
      for (ObjectNode entry : entries) {
        bytes = Math.addExact(bytes, entry.path("expectedBytes").asLong());
        ObjectNode file = files.addObject().put("relativePath", entry.path("path").asText().substring("overture/".length())).put("action", "download");
        file.set("entry", entry); file.putArray("reuseCandidates");
      }
      plan.set("summary", object().put("files", entries.size()).put("bytes", bytes));
      plan.put("planSha256", SourceAcquisitionSupport.fingerprint(plan));
      Path publishedCatalog = output.resolve("catalog.json");
      if (Files.exists(publishedCatalog)) {
        JsonNode saved = read(publishedCatalog);
        require(same(saved.path("entries"), catalog.path("entries")) && saved.path("overtureRelease").equals(catalog.path("overtureRelease")), "Incomplete plan catalog differs");
        plan.put("catalogSha256", SourceAcquisitionSupport.fingerprint(saved));
        plan.remove("planSha256"); plan.put("planSha256", SourceAcquisitionSupport.fingerprint(plan));
      } else publish(publishedCatalog, catalog);
      publish(planPath, plan); return plan;
    }
  }

  public static ObjectNode synchronize(JsonNode request) throws Exception {
    var policy = new AcquisitionPolicy(request);
    var transfer = new SourceTransfer(policy);
    return synchronize(request, policy, transfer);
  }

  static ObjectNode synchronize(JsonNode request, AcquisitionPolicy policy, SourceTransfer transfer) throws Exception {
    int workers = workers(request.path("workers"));
    Path planPath = Path.of(text(request, "plan")).toAbsolutePath().normalize();
    ObjectNode plan = loadPlan(planPath);
    Path store = Path.of(text(request, "store")).toAbsolutePath().normalize();
    Files.createDirectories(store);
    try (var lock = new Locked(store.resolve(".update.lock"))) {
      ObjectNode report = object().put("kind", "overture-sync-receipt-v2").put("status", "complete")
        .put("planSha256", plan.path("planSha256").asText()).put("release", plan.path("release").asText())
        .put("store", store.toRealPath().toString()).put("validationMode", "routine").put("workers", workers).put("offline", policy.offline);
      report.set("products", plan.path("products")); report.putArray("errors");
      ArrayNode files = report.putArray("files");
      Path receipt = Path.of(text(request, "receipt"));
      require(!Files.exists(receipt), "Use a fresh sync receipt path");
      try {
        ReuseIndex available = inventory(store);
        long missing = 0;
        for (JsonNode item : plan.path("files")) {
          Path target = child(store, item.path("relativePath").asText());
          if (!Files.exists(target) && !Files.exists(Path.of(target + ".pending.json")) && reusable(item.path("entry"), available) == null) missing = Math.addExact(missing, item.path("entry").path("expectedBytes").asLong());
        }
        if (missing > 0) policy.admit(missing);
        require(Files.getFileStore(store).getUsableSpace() >= Math.addExact(missing, policy.reserveBytes), "Overture aggregate disk admission failed");
        synchronizeFiles(plan, store, read(planPath.getParent().resolve("catalog.json")), available, transfer, workers, files);
        require(loadPlan(planPath).equals(plan), "Overture plan changed during synchronization");
      } catch (Exception error) {
        report.put("status", "failed"); ((ArrayNode) report.path("errors")).addObject().put("error", error.toString());
        report.put("downloadedBytes", policy.downloadedBytes()).put("completedUtc", Instant.now().toString());
        Path failure = request.path("resumableReceipt").asBoolean(true)
          ? receipt.resolveSibling(receipt.getFileName()+".failed-"+java.util.UUID.randomUUID()+".json") : receipt;
        publish(failure, report);
        throw error;
      }
      report.put("downloadedBytes", policy.downloadedBytes()).put("completedUtc", Instant.now().toString()); publish(receipt, report); return report;
    }
  }

  private record CompletedFile(int index, ObjectNode row) {}

  private static int workers(JsonNode value) throws Exception {
    if (value.isMissingNode()) return 1;
    if (value.isTextual() && value.textValue().equals("auto")) return Math.max(1, Math.min(8, (Runtime.getRuntime().availableProcessors() + 3) / 4));
    require(value.isIntegralNumber() || value.isTextual() && value.textValue().matches("[1-9][0-9]?"), "Use auto or 1..32 Overture workers");
    long workers = value.isTextual() ? Long.parseLong(value.textValue()) : number(object().set("workers", value), "workers", 1);
    require(workers >= 1 && workers <= 32, "Use auto or 1..32 Overture workers"); return (int) workers;
  }

  /** At most workers tasks are queued/running. Only the owner thread writes the ordered report. */
  private static void synchronizeFiles(JsonNode plan, Path store, JsonNode catalog, ReuseIndex available,
    SourceTransfer transfer, int workers, ArrayNode files) throws Exception {
    int count = plan.path("files").size(), submitted = 0, completed = 0;
    ObjectNode[] rows = new ObjectNode[count];
    var outstanding = new HashSet<Future<CompletedFile>>();
    try (var pool = Executors.newFixedThreadPool(workers)) {
      var queue = new ExecutorCompletionService<CompletedFile>(pool);
      try {
        while (completed < count) {
          while (submitted < count && outstanding.size() < workers) {
            int index = submitted++;
            outstanding.add(queue.submit(() -> new CompletedFile(index, synchronizeFile(plan.path("files").get(index), plan, store, catalog, available, transfer))));
          }
          Future<CompletedFile> future = queue.take(); outstanding.remove(future);
          CompletedFile result;
          try { result = future.get(); }
          catch (java.util.concurrent.ExecutionException error) { if (error.getCause() instanceof Exception exception) throw exception; throw error; }
          rows[result.index()] = result.row(); completed++;
          System.err.println("Overture verified " + completed + "/" + count);
        }
      } finally {
        for (var future : outstanding) future.cancel(true);
        pool.shutdownNow();
        // close() waits for bounded HTTP/JDBC operations before releasing the shared store lock.
        for (ObjectNode row : rows) if (row != null) files.add(row);
      }
    }
  }

  private static ObjectNode synchronizeFile(JsonNode item, JsonNode plan, Path store, JsonNode catalog,
    ReuseIndex available, SourceTransfer transfer) throws Exception {
    JsonNode entry = item.path("entry"); String relative = text(item, "relativePath"), product = text(entry, "product");
    Path target = child(store, relative);
    ObjectNode remote = object().put("url", text(entry, "url")).put("bytes", entry.path("expectedBytes").asLong()).put("etag", text(entry, "etag"));
    ObjectNode additional = object().put("overtureRelease", plan.path("release").asText()).put("planSha256", plan.path("planSha256").asText()).put("product", product);
    additional.set("upstreamCommit", catalog.has("upstreamCommit") ? catalog.get("upstreamCommit") : JSON.nullNode());
    Path candidate = reusable(entry, available);
    ObjectNode state = candidate == null ? transfer.acquire(entry, remote, target, additional)
      : transfer.reuse(entry, remote, target, candidate, additional);
    try (var guard = new SourceAcquisitionSupport.SourceGuard(target)) {
      JsonNode before = JSON.valueToTree(SourceAcquisitionSupport.identity(target));
      ObjectNode parquet = ParquetVerification.verify(target, product); guard.recheck();
      ObjectNode row = object().put("path", relative).put("product", product).put("bytes", Files.size(target)).put("sha256", state.path("sha256").asText()).put("action", "verified-java");
      row.set("fileIdentity", before); row.set("parquet", parquet); return row;
    }
  }

  static ReuseIndex inventory(Path store) throws Exception {
    var result = new ReuseIndex();
    try (var paths = Files.walk(store, 7)) {
      for (Path receipt : paths.filter(path -> path.getFileName().toString().endsWith(".parquet.source.json"))
          .sorted(Comparator.comparing(path -> store.relativize(path).toString())).toList()) {
        Path source = Path.of(receipt.toString().substring(0, receipt.toString().length() - ".source.json".length()));
        child(store, store.relativize(source).toString().replace('\\', '/'));
        if (!Files.isRegularFile(source, java.nio.file.LinkOption.NOFOLLOW_LINKS)) continue;
        JsonNode state = read(receipt); result.receiptsRead++;
        String product = state.path("product").asText("buildings/building"), digest = state.path("sha256").asText();
        long bytes = state.path("bytes").asLong(-1);
        if (!state.path("status").asText().equals("complete") || Files.size(source) != bytes || !digest.matches("[a-f0-9]{64}")) continue;
        result.sameKey.computeIfAbsent(new RemoteKey(product, state.path("url").asText(), SourceTransfer.receiptEtag(state), bytes), ignored -> new ArrayList<>()).add(source);
        result.digest.computeIfAbsent(new DigestKey(product, digest, bytes), ignored -> new ArrayList<>()).add(source);
      }
    }
    return result;
  }

  private record RemoteKey(String product, String url, String etag, long bytes) {}
  private record DigestKey(String product, String sha256, long bytes) {}
  static final class ReuseIndex {
    final java.util.Map<RemoteKey, List<Path>> sameKey = new java.util.HashMap<>();
    final java.util.Map<DigestKey, List<Path>> digest = new java.util.HashMap<>();
    long receiptsRead;
  }
  static Path reusable(JsonNode entry, ReuseIndex available) {
    String product = entry.path("product").asText(); long bytes = entry.path("expectedBytes").asLong();
    List<Path> same = available.sameKey.get(new RemoteKey(product, entry.path("url").asText(), entry.path("etag").asText(), bytes));
    if (same != null && !same.isEmpty()) return same.getFirst();
    List<Path> content = entry.hasNonNull("expectedSha256") ? available.digest.get(new DigestKey(product, entry.path("expectedSha256").asText(), bytes)) : null;
    return content == null || content.isEmpty() ? null : content.getFirst();
  }

  private static List<String> requestedProducts(JsonNode node) throws Exception {
    if (!node.has("products")) return List.of("base/land_cover", "buildings/building");
    var values = node.get("products");
    require(values.isArray() && !values.isEmpty(), "Complete unique supported Overture products required");
    var products = new java.util.TreeSet<String>();
    for (var value : values) {
      require(value.isTextual() && Set.of("base/land_cover", "buildings/building").contains(value.textValue())
        && products.add(value.textValue()), "Complete unique supported Overture products required");
    }
    return List.copyOf(products);
  }

  private static ObjectNode verifyDiscovery(Path output, ObjectNode binding) throws Exception {
    final String mismatch = "Overture discovery belongs to different or unbound inputs; use a fresh output directory";
    Path path = output.resolve("plan.json"), savedPath = output.resolve("discovery.json");
    boolean complete = Files.exists(path);
    String selector = text(binding, "release");
    if (Files.exists(savedPath)) {
      JsonNode saved = read(savedPath);
      require(saved.path("catalogSha256").equals(binding.path("catalogSha256"))
        && saved.path("release").equals(binding.path("release"))
        && saved.has("products") && JSON.valueToTree(requestedProducts(saved)).equals(binding.path("products")), mismatch);
      if (saved.has("checksumPolicy")) require(saved.path("checksumPolicy").equals(binding.path("checksumPolicy")), mismatch);
      else require(complete, "Interrupted legacy discovery has no checksum policy; use a fresh output directory");
    } else {
      // Older standalone plans can prove an explicit release, but cannot prove they were requested as latest.
      require(!complete || !selector.equals("latest"), mismatch);
      require(complete || !Files.exists(output.resolve("release.json")), mismatch);
    }
    Path releasePath = output.resolve("release.json");
    String frozen = Files.exists(releasePath) ? text(read(releasePath), "release") : null;
    if (frozen != null) require(frozen.matches("\\d{4}-\\d{2}-\\d{2}\\.\\d+")
      && (selector.equals("latest") || selector.equals(frozen)), mismatch);
    if (!complete) return null;
    ObjectNode plan = loadPlan(path);
    require(plan.path("baseCatalogSha256").equals(binding.path("catalogSha256"))
      && plan.path("checksumPolicy").equals(binding.path("checksumPolicy"))
      && plan.path("products").equals(binding.path("products"))
      && (selector.equals("latest") || selector.equals(text(plan, "release")))
      && (frozen == null || frozen.equals(text(plan, "release"))), mismatch);
    return plan;
  }

  public static ObjectNode loadPlan(Path path) throws Exception {
    ObjectNode plan = (ObjectNode) read(path);
    JsonNode signature = plan.remove("planSha256");
    require(signature != null && signature.asText().equals(SourceAcquisitionSupport.fingerprint(plan)) && plan.path("kind").asText().equals("overture-update-plan-v2"), "Overture plan digest/kind differs");
    plan.set("planSha256", signature);
    JsonNode catalog = read(path.getParent().resolve("catalog.json"));
    require(SourceAcquisitionSupport.fingerprint(catalog).equals(plan.path("catalogSha256").asText()), "Overture catalog differs");
    String release = text(plan, "release"); require(release.matches("\\d{4}-\\d{2}-\\d{2}\\.\\d+"), "Invalid release");
    ArrayNode catalogEntries = JSON.createArrayNode(), entries = JSON.createArrayNode();
    for (JsonNode entry : catalog.path("entries")) if (entry.path("id").asText().startsWith("overture/")) catalogEntries.add(entry);
    Set<String> paths = new HashSet<>(), products = new HashSet<>();
    for (JsonNode item : plan.path("files")) {
      JsonNode entry = item.path("entry"); String product = text(entry, "product");
      require(Set.of("base/land_cover", "buildings/building").contains(product), "Unsupported Overture product");
      String relative = text(item, "relativePath"), name = Path.of(relative).getFileName().toString();
      require(relative.equals(release + "/products/" + product + "/" + name) && name.endsWith(".parquet") && !name.contains("\\")
        && paths.add(System.getProperty("os.name").startsWith("Windows") ? relative.toLowerCase(java.util.Locale.ROOT) : relative) && entry.path("path").asText().equals("overture/" + relative)
        && entry.path("id").asText().equals("overture/" + product + "/" + name)
        && entry.path("url").asText().equals(objectUrl(release, product, name)) && entry.path("expectedBytes").asLong() >= 8
        && entry.path("etag").asText().matches("[A-Za-z0-9_-]+"), "Invalid planned release object");
      entries.add(entry); products.add(product);
    }
    require(!paths.isEmpty() && catalogEntries.equals(entries) && JSON.valueToTree(products.stream().sorted().toList()).equals(plan.path("products")), "Incomplete plan/catalog inventory");
    Set<String> proofs = new HashSet<>();
    for (JsonNode listing : plan.path("listings")) {
      String product = text(listing, "product");
      long count = 0; for (JsonNode entry : entries) if (entry.path("product").asText().equals(product)) count++;
      require(proofs.add(product) && products.contains(product) && listing.path("complete").asBoolean() && listing.path("objects").asLong() == count
        && listing.path("pages").isArray() && !listing.path("pages").isEmpty(), "Incomplete listing proof");
      for (JsonNode page : listing.path("pages")) require(sha(child(path.getParent(), text(page, "path"))).equals(page.path("sha256").asText()), "Listing proof changed");
    }
    require(proofs.equals(products), "Missing product listing proof"); return plan;
  }

  private static String objectUrl(String release, String product, String name) {
    String[] parts = product.split("/");
    return BUCKET + "release/" + release + "/theme%3D" + parts[0] + "/type%3D" + parts[1] + "/" + encode(name);
  }
  private static String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }
  private static Element document(byte[] bytes) throws Exception {
    var factory = DocumentBuilderFactory.newInstance(); factory.setNamespaceAware(true);
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, ""); factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes)).getDocumentElement();
  }
  private static String elementText(Element parent, String name) {
    var nodes = parent.getChildNodes();
    for (int i = 0; i < nodes.getLength(); i++) if (nodes.item(i) instanceof Element element && name.equals(element.getLocalName())) return element.getTextContent();
    return "";
  }
}
