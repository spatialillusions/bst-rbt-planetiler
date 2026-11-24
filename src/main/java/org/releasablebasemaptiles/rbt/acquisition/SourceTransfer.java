package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import org.releasablebasemaptiles.rbt.SourceAcquisitionSupport;

/** Durable single-object transfer. The caller holds the source/store lock. */
public final class SourceTransfer {
  private final AcquisitionPolicy policy;
  private final java.util.function.UnaryOperator<URI> endpoint;
  public SourceTransfer(AcquisitionPolicy policy) { this(policy, java.util.function.UnaryOperator.identity()); }
  SourceTransfer(AcquisitionPolicy policy, java.util.function.UnaryOperator<URI> endpoint) {
    this.policy = policy; this.endpoint = endpoint;
  }

  public static String etag(String value) {
    if (value == null) return "";
    String result = value.strip();
    if (result.startsWith("\"") && result.endsWith("\"")) return result.substring(1, result.length() - 1);
    return result;
  }

  public static String receiptEtag(JsonNode state) {
    if (state.hasNonNull("etag")) return etag(state.path("etag").asText());
    if (state.path("remote").hasNonNull("etag")) return etag(state.path("remote").path("etag").asText());
    var matcher = java.util.regex.Pattern.compile("(?im)^ETag:\\s*(.+?)\\s*$").matcher(state.path("responseHeaders").asText(""));
    String result = ""; while (matcher.find()) result = etag(matcher.group(1)); return result;
  }

  private HttpURLConnection connection(String url, String method, JsonNode headers) throws Exception {
    require(!policy.offline, "Offline mode forbids remote metadata/transfer");
    URI uri = URI.create(url);
    for (int redirects = 0; redirects <= 5; redirects++) {
      require(uri.getScheme().equals("https") || uri.getScheme().equals("http"), "HTTP source URL required");
      require(uri.getUserInfo() == null, "Credential-bearing source URL forbidden");
      var connection = (HttpURLConnection) endpoint.apply(uri).toURL().openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(60_000);
      connection.setReadTimeout(120_000);
      connection.setRequestMethod(method);
      connection.setRequestProperty("User-Agent", "bst-rbt-planetiler-java-acquisition/1");
      connection.setRequestProperty("Accept-Encoding", "identity");
      var iterator = headers.fields();
      while (iterator.hasNext()) {
        var item = iterator.next();
        connection.setRequestProperty(item.getKey(), item.getValue().asText());
      }
      int status = connection.getResponseCode();
      if (status >= 300 && status <= 399 && status != 304) {
        String location = connection.getHeaderField("Location");
        connection.disconnect();
        require(location != null && redirects < 5, "Invalid/excessive source redirects");
        URI next = uri.resolve(location);
        require(!uri.getScheme().equals("https") || next.getScheme().equals("https"), "Source redirect downgrades HTTPS");
        uri = next;
      } else return connection;
    }
    throw new IOException("Excessive redirects");
  }

  public byte[] metadata(String url) throws Exception {
    IOException failure = null;
    for (int attempt = 0; attempt < 3; attempt++) {
      HttpURLConnection connection = connection(url, "GET", object());
      try {
        int status = connection.getResponseCode();
        if (status == 429 || status >= 500) throw new IOException("Retryable metadata HTTP " + status);
        require(status == 200, "Metadata HTTP " + status);
        try (var input = connection.getInputStream()) {
          byte[] bytes = input.readNBytes(Math.toIntExact(policy.maximumMetadataBytes + 1));
          require(bytes.length <= policy.maximumMetadataBytes, "Source metadata byte limit exceeded");
          return bytes;
        }
      } catch (IOException error) {
        failure = error;
        if (attempt < 2) Thread.sleep(250L << attempt);
      } finally { connection.disconnect(); }
    }
    throw failure;
  }

  public ObjectNode inspect(String url) throws Exception {
    HttpURLConnection connection = connection(url, "HEAD", object().put("x-amz-checksum-mode", "ENABLED"));
    try {
      require(connection.getResponseCode() == 200, "Source HEAD HTTP " + connection.getResponseCode());
      long bytes = connection.getContentLengthLong();
      require(bytes > 0 && bytes <= policy.maximumObjectBytes, "Missing/oversized source length");
      ObjectNode result = object().put("url", url).put("bytes", bytes).put("etag", etag(connection.getHeaderField("ETag")))
        .put("lastModified", connection.getHeaderField("Last-Modified")).put("checkedUtc", Instant.now().toString());
      String checksum = connection.getHeaderField("x-amz-checksum-sha256");
      if (checksum != null && "FULL_OBJECT".equals(connection.getHeaderField("x-amz-checksum-type"))) {
        byte[] digest = java.util.Base64.getDecoder().decode(checksum);
        require(digest.length == 32, "Invalid provider SHA256");
        result.put("expectedSha256", HexFormat.of().formatHex(digest));
      }
      return result;
    } finally { connection.disconnect(); }
  }

  public ObjectNode acquire(JsonNode entry, JsonNode remote, Path target, ObjectNode additional) throws Exception {
    String url = text(entry, "url");
    long expected = number(remote, "bytes", -1);
    require(expected > 0 && expected <= policy.maximumObjectBytes && url.equals(remote.path("url").asText()), "Invalid frozen remote identity");
    if (entry.has("expectedBytes")) require(entry.path("expectedBytes").asLong() == expected, "Catalog source length differs");
    Path receipt = Path.of(target + ".source.json"), pending = Path.of(target + ".pending.json");
    Path part = Path.of(target + ".part"), checkpoint = Path.of(part + ".json");
    Files.createDirectories(target.toAbsolutePath().getParent());
    for (Path file : new Path[]{target, receipt, pending, part, checkpoint}) child(file.toAbsolutePath().getParent(), file.getFileName().toString());
    if (Files.exists(pending)) recover(target, part, receipt, pending, remote);
    if (Files.exists(target)) {
      JsonNode state = read(receipt);
      require(state.path("status").asText().equals("complete") && state.path("url").asText().equals(url)
        && state.path("bytes").asLong() == expected && receiptEtag(state).equals(remote.path("etag").asText())
        && Files.size(target) == expected && SourceAcquisitionSupport.verifiedDigest(target, state).equals(state.path("sha256").asText()), "Existing source differs from frozen identity " + target);
      expectedDigest(entry, remote, state.path("sha256").asText());
      return (ObjectNode) state;
    }
    require(!Files.exists(receipt), "Completed receipt has missing data " + target);
    require(Files.getFileStore(target.getParent()).getUsableSpace() >= Math.addExact(expected, policy.reserveBytes), "Source disk headroom insufficient");
    ObjectNode identity = object().put("url", url).put("etag", remote.path("etag").asText()).put("bytes", expected);
    long committed = 0;
    if (Files.exists(checkpoint)) {
      JsonNode saved = read(checkpoint);
      require(same(saved.path("identity"), identity), "Partial source identity differs");
      committed = number(saved, "committedBytes", -1);
      require(committed >= 0 && committed <= expected && (Files.exists(part) ? Files.size(part) >= committed : committed == 0), "Partial source/checkpoint length differs");
      String prefix = committed == 0 ? sha(new byte[0]) : hashPrefix(part, committed);
      require(prefix.equals(saved.path("prefixSha256").asText()), "Partial prefix SHA256 differs");
      if (Files.exists(part)) try (var channel = FileChannel.open(part, StandardOpenOption.WRITE)) { channel.truncate(committed); channel.force(true); }
      if (remote.path("etag").asText().isEmpty() || remote.path("etag").asText().startsWith("W/")) committed = 0;
    } else require(!Files.exists(part), "Unidentified partial source retained " + part);
    policy.admit(expected - committed);
    // Publish identity before creating the partial. A crash before the first
    // 8-MiB checkpoint can then restart a known transfer from its empty prefix.
    if (!Files.exists(checkpoint)) saveCheckpoint(checkpoint, identity, 0, MessageDigest.getInstance("SHA-256"));
    IOException failure = null;
    for (int attempt = 0; committed < expected && attempt < 3; attempt++) {
      if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Source transfer cancelled");
      ObjectNode headers = object();
      String validator = remote.path("etag").asText();
      if (!validator.isEmpty() && !validator.startsWith("W/")) headers.put("If-Match", '"' + validator + '"');
      if (committed > 0) headers.put("Range", "bytes=" + committed + "-");
      HttpURLConnection connection = connection(url, "GET", headers);
      try {
        int status = connection.getResponseCode();
        switch (status) {
          case 403, 404, 408, 410, 429, 500, 502, 503, 504 ->
            throw new IOException("BST_SOURCE_HTTP_UNAVAILABLE method=GET status=" + status);
          default -> require(status == (committed > 0 ? 206 : 200), "Server did not honor exact source transfer mode");
        }
        require(validator.isEmpty() || etag(connection.getHeaderField("ETag")).equals(validator), "Source ETag changed");
        require(connection.getContentLengthLong() == expected - committed, "Source response length differs");
        if (committed > 0) require(("bytes " + committed + "-" + (expected - 1) + "/" + expected)
          .equals(connection.getHeaderField("Content-Range")), "Source Content-Range differs");
        try (var input = connection.getInputStream();
             var file = FileChannel.open(part, StandardOpenOption.CREATE, StandardOpenOption.WRITE)) {
          file.truncate(committed);
          file.position(committed);
          var digest = prefixDigest(part, committed);
          byte[] buffer = new byte[1024 * 1024];
          long savedAt = committed;
          int count;
          while ((count = input.read(buffer)) >= 0) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Source transfer cancelled");
            policy.charge(count);
            require(count <= expected - committed, "Source response exceeds frozen length");
            ByteBuffer block = ByteBuffer.wrap(buffer, 0, count);
            while (block.hasRemaining()) file.write(block);
            digest.update(buffer, 0, count);
            committed += count;
            if (committed - savedAt >= 8 * MIB || committed == expected) {
              file.force(true);
              saveCheckpoint(checkpoint, identity, committed, digest);
              savedAt = committed;
              System.err.println("Source " + entry.path("id").asText() + " bytes " + committed + "/" + expected);
            }
          }
          file.force(true);
          saveCheckpoint(checkpoint, identity, committed, digest);
          require(committed == expected, "Source response truncated");
          failure = null;
        }
      } catch (IOException error) {
        failure = error;
        if (Files.exists(checkpoint)) committed = read(checkpoint).path("committedBytes").asLong();
        else committed = 0;
        if (validator.isEmpty() || validator.startsWith("W/")) committed = 0;
        if (attempt < 2) Thread.sleep(250L << attempt);
      } finally { connection.disconnect(); }
    }
    if (failure != null) throw failure;
    require(committed == expected, "Source transfer incomplete");
    String digest = sha(part);
    expectedDigest(entry, remote, digest);
    validateEnvelope(part, entry.path("format").asText(), entry.path("zipped").asBoolean());
    ObjectNode state = additional.deepCopy();
    state.put("status", "complete").put("id", entry.path("id").asText()).put("path", entry.path("path").asText())
      .put("url", url).put("etag", remote.path("etag").asText()).put("bytes", expected).put("sha256", digest)
      .put("completedUtc", Instant.now().toString()).put("implementation", "java");
    state.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(part)));
    ObjectNode marker = object(); marker.set("state", state); marker.set("remote", stableRemote(remote));
    publish(pending, marker);
    recover(target, part, receipt, pending, remote);
    return state;
  }

  /** Reuse requires a provider digest for a different release key. Caller verifies candidate eligibility. */
  public ObjectNode reuse(JsonNode entry, ObjectNode remote, Path target, Path origin, ObjectNode additional) throws Exception {
    if (Files.exists(target) || Files.exists(Path.of(target + ".pending.json"))) return acquire(entry, remote, target, additional);
    try (var guard = new SourceAcquisitionSupport.SourceGuard(origin)) {
    JsonNode original = read(Path.of(origin + ".source.json"));
    String digest = SourceAcquisitionSupport.verifiedDigest(origin, original);
    require(original.path("status").asText().equals("complete") && original.path("sha256").asText().equals(digest)
      && Files.size(origin) == remote.path("bytes").asLong(), "Reuse candidate changed");
    expectedDigest(entry, remote, digest);
    validateEnvelope(origin, entry.path("format").asText(), entry.path("zipped").asBoolean());
    Files.createDirectories(target.getParent());
    Path part = Path.of(target + ".part");
    if (Files.exists(part)) require(sha(part).equals(digest), "Unfinished reuse content differs");
    else Files.createLink(part, origin);
    ObjectNode state = additional.deepCopy();
    state.put("status", "complete").put("id", entry.path("id").asText()).put("path", entry.path("path").asText())
      .put("url", entry.path("url").asText()).put("etag", remote.path("etag").asText()).put("bytes", Files.size(origin))
      .put("sha256", digest).put("completedUtc", Instant.now().toString()).put("implementation", "java");
    state.set("reusedFrom", object().put("path", origin.toString()).put("receiptSha256", sha(Path.of(origin + ".source.json"))));
    state.set("fileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(origin)));
    ObjectNode marker = object(); marker.set("state", state); marker.set("remote", stableRemote(remote));
    publish(Path.of(target + ".pending.json"), marker);
    guard.recheck();
    }
    return acquire(entry, remote, target, additional);
  }

  private static void expectedDigest(JsonNode entry, JsonNode remote, String digest) throws Exception {
    for (JsonNode pin : new JsonNode[]{entry, remote}) {
      if (pin.hasNonNull("expectedSha256")) require(pin.path("expectedSha256").asText().equals(digest), "Provider SHA256 differs");
    }
  }

  private static void recover(Path target, Path part, Path receipt, Path pending, JsonNode remote) throws Exception {
    JsonNode marker = read(pending), state = marker.path("state");
    require(same(marker.path("remote"), stableRemote(remote)), "Pending source identity differs");
    Path existing = Files.exists(target) ? target : part;
    require(Files.size(existing) == remote.path("bytes").asLong() && SourceAcquisitionSupport.verifiedDigest(existing, state).equals(state.path("sha256").asText()), "Pending source content differs");
    if (!Files.exists(target)) Files.move(part, target);
    if (Files.exists(receipt)) require(same(read(receipt), state), "Pending/completed receipts differ");
    else publish(receipt, state);
    Files.delete(pending);
    Files.deleteIfExists(Path.of(part + ".json"));
  }

  private static ObjectNode stableRemote(JsonNode remote) {
    ObjectNode result = ((ObjectNode) remote).deepCopy(); result.remove("checkedUtc"); return result;
  }

  private static MessageDigest prefixDigest(Path path, long length) throws Exception {
    var digest = MessageDigest.getInstance("SHA-256");
    try (var input = Files.newInputStream(path)) {
      byte[] buffer = new byte[1024 * 1024];
      long remaining = length;
      while (remaining > 0) {
        int count = input.read(buffer, 0, (int) Math.min(buffer.length, remaining));
        require(count > 0, "Partial prefix became shorter");
        digest.update(buffer, 0, count); remaining -= count;
      }
    }
    return digest;
  }

  private static String hashPrefix(Path path, long length) throws Exception { return HexFormat.of().formatHex(prefixDigest(path, length).digest()); }
  private static void saveCheckpoint(Path path, ObjectNode identity, long length, MessageDigest digest) throws Exception {
    ObjectNode value = object().put("committedBytes", length)
      .put("prefixSha256", HexFormat.of().formatHex(((MessageDigest) digest.clone()).digest()));
    value.set("identity", identity); checkpoint(path, value);
  }

  public static void validateEnvelope(Path path, String format, boolean zipped) throws Exception {
    byte[] head = new byte[16];
    try (var input = Files.newInputStream(path)) { require(input.read(head) >= 4, "Source is empty/truncated"); }
    if (zipped) {
      require(head[0] == 'P' && head[1] == 'K', "Expected ZIP source");
      try (var archive = new java.util.zip.ZipFile(path.toFile())) { require(archive.size() > 0, "Empty ZIP source"); }
    } else if (format.equals("gpkg")) {
      require(new String(head, java.nio.charset.StandardCharsets.US_ASCII).equals("SQLite format 3\0"), "Expected GeoPackage source");
    } else if (format.equals("geoparquet")) {
      byte[] tail = new byte[4];
      try (var file = FileChannel.open(path)) { file.read(ByteBuffer.wrap(tail), Files.size(path) - 4); }
      require(new String(head, 0, 4, java.nio.charset.StandardCharsets.US_ASCII).equals("PAR1")
        && new String(tail, java.nio.charset.StandardCharsets.US_ASCII).equals("PAR1"), "Expected Parquet envelope");
    }
  }
}
