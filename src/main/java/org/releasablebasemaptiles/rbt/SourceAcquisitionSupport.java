package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.Path;
import java.util.Map;

/** Compatibility bridge for Java acquisition and retained source contracts. */
public final class SourceAcquisitionSupport {
  private SourceAcquisitionSupport() {}

  public static String fingerprint(JsonNode value) throws Exception { return SourceJson.fingerprint(value); }
  public static String canonical(JsonNode value) { return SourceJson.canonical(value); }
  public static String tsvValue(JsonNode value) { return PrepareNgaSnapshot.tsvValue(value); }

  public static String codeIdentity(Class<?>... classes) throws Exception {
    var digest = java.security.MessageDigest.getInstance("SHA-256");
    var names = new java.util.TreeMap<String, Class<?>>();
    for (Class<?> type : classes) names.put(type.getName(), type);
    for (var item : names.entrySet()) {
      String resource = "/" + item.getKey().replace('.', '/') + ".class";
      byte[] bytes;
      try (var input = item.getValue().getResourceAsStream(resource)) {
        if (input == null) throw new java.io.IOException("Missing implementation class " + resource);
        bytes = input.readNBytes(16 * 1024 * 1024 + 1);
      }
      if (bytes.length > 16 * 1024 * 1024) throw new java.io.IOException("Implementation class limit exceeded");
      byte[] name = resource.getBytes(java.nio.charset.StandardCharsets.UTF_8);
      digest.update(java.nio.ByteBuffer.allocate(8).putInt(name.length).putInt(bytes.length).array());
      digest.update(name); digest.update(bytes);
    }
    return java.util.HexFormat.of().formatHex(digest.digest());
  }

  public static Map<String, Object> identity(Path path) throws Exception {
    if (System.getProperty("os.name").startsWith("Windows")) {
      try (var handle = new WindowsFileIdentity(path)) { return handle.stamp().sourceStamp(); }
    }
    var attributes = java.nio.file.Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class);
    return Map.of("size", attributes.size(), "mtime_ns", attributes.lastModifiedTime().to(java.util.concurrent.TimeUnit.NANOSECONDS),
      "fileKey", String.valueOf(attributes.fileKey()));
  }

  public static boolean matchesIdentity(Path path, JsonNode expected) throws Exception {
    if (System.getProperty("os.name").startsWith("Windows")) {
      try (var handle = new WindowsFileIdentity(path)) { return handle.stamp().matches(expected); }
    }
    return org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(
      org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.JSON.valueToTree(identity(path)), expected);
  }

  /** Inherit a digest only through an unchanged local file identity, hashing legacy inputs once. */
  public static String verifiedDigest(Path path, JsonNode state) throws Exception {
    return verifiedDigest(path, state, true);
  }

  public static String verifiedDigestReadOnly(Path path, JsonNode state) throws Exception {
    return verifiedDigest(path, state, false);
  }

  static String verifiedDigest(Path path, JsonNode state, boolean persistBinding) throws Exception {
    String expected = state.path("sha256").asText();
    if (!expected.matches("[a-f0-9]{64}")) throw new java.io.IOException("Source lacks SHA256 receipt");
    Path binding = Path.of(path + ".identity.json");
    if (System.getProperty("os.name").startsWith("Windows")) {
      try (var handle = new WindowsFileIdentity(path)) {
        var before = handle.stamp();
        if (before.size() != state.path("bytes").asLong(-1)) throw new java.io.IOException("Source size differs");
        boolean bound = before.matches(state.path("fileIdentity"));
        if (!bound && java.nio.file.Files.exists(binding)) {
          JsonNode cached = org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(binding);
          bound = cached.path("sha256").asText().equals(expected) && before.matches(cached.path("fileIdentity"));
        }
        if (!bound) {
          if (!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(path).equals(expected)) throw new java.io.IOException("Source SHA256 differs");
          if (!before.equals(handle.stamp())) throw new java.io.IOException("Source changed during digest binding");
          if (persistBinding) {
            var value = org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.object().put("sha256", expected);
            value.set("fileIdentity", org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.JSON.valueToTree(before.sourceStamp()));
            org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.checkpoint(binding, value);
          }
        }
        return expected;
      }
    }
    Map<String, Object> before = identity(path);
    if (!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(path).equals(expected) || !before.equals(identity(path))) throw new java.io.IOException("Source content/identity differs");
    return expected;
  }

  /** Hold read-only Windows sharing for a complete consumer operation and recheck at closure. */
  public static final class SourceGuard implements AutoCloseable {
    private final Path path;
    private final WindowsFileIdentity handle;
    private final Object before;
    public SourceGuard(Path path) throws Exception {
      this.path = path;
      handle = System.getProperty("os.name").startsWith("Windows") ? new WindowsFileIdentity(path) : null;
      before = handle == null ? identity(path) : handle.stamp();
    }
    public void recheck() throws Exception {
      Object after = handle == null ? identity(path) : handle.stamp();
      if (!before.equals(after)) throw new java.io.IOException("Frozen source changed " + path);
    }
    @Override public void close() throws Exception {
      try { recheck(); } finally { if (handle != null) handle.close(); }
    }
  }
}
