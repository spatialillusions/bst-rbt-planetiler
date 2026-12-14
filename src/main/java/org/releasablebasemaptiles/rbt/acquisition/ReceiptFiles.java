package org.releasablebasemaptiles.rbt.acquisition;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

/** Bounded metadata and exclusive receipts shared by acquisition/preparation commands. */
public final class ReceiptFiles {
  public static final ObjectMapper JSON = new ObjectMapper();
  public static final long MIB = 1024 * 1024;
  private ReceiptFiles() {}

  public static void require(boolean condition, String message) throws IOException {
    if (!condition) throw new IOException(message);
  }

  public static JsonNode read(Path path) throws IOException {
    return JSON.readTree(readBytes(path, 256 * MIB));
  }

  public static byte[] readBytes(Path path, long maximum) throws IOException {
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) <= maximum,
      "Missing, linked or oversized metadata file " + path);
    try (var input = Files.newInputStream(path)) {
      byte[] result = input.readNBytes(Math.toIntExact(maximum + 1));
      require(result.length <= maximum, "Metadata grew beyond limit " + path);
      return result;
    }
  }

  public static String sha(Path path) throws Exception {
    return hash(path, false).sha256();
  }

  public record FileDigests(String sha256, String md5) {}

  public static FileDigests hash(Path path, boolean verifyMd5) throws Exception {
    var digest = MessageDigest.getInstance("SHA-256");
    var md5 = verifyMd5 ? MessageDigest.getInstance("MD5") : null;
    try (var input = Files.newInputStream(path)) {
      byte[] buffer = new byte[1024 * 1024];
      int count;
      while ((count = input.read(buffer)) >= 0) {
        digest.update(buffer, 0, count);
        if (md5 != null) md5.update(buffer, 0, count);
      }
    }
    return new FileDigests(HexFormat.of().formatHex(digest.digest()), md5 == null ? "" : HexFormat.of().formatHex(md5.digest()));
  }

  public static String sha(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  public static void publish(Path path, JsonNode value) throws Exception {
    write(path, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(value), false);
  }

  public static void checkpoint(Path path, JsonNode value) throws Exception {
    write(path, JSON.writeValueAsBytes(value), true);
  }

  public static void write(Path path, byte[] bytes, boolean replace) throws IOException {
    Files.createDirectories(path.toAbsolutePath().getParent());
    Path temporary = path.resolveSibling(path.getFileName() + ".tmp-" + UUID.randomUUID());
    try {
      try (var channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) channel.write(buffer);
        channel.force(true);
      }
      if (replace) Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      else Files.move(temporary, path);
    } finally { Files.deleteIfExists(temporary); }
  }

  /** Resolve portable child names and reject existing links at every child component. */
  public static Path child(Path root, String relative) throws IOException {
    require(!relative.isBlank() && !relative.contains("\\") && !relative.contains(":") && !relative.startsWith("/"),
      "Portable relative path required");
    for (String part : relative.split("/")) require(!part.equals("..") && !part.equals("."), "Dot path component forbidden");
    Path base = root.toAbsolutePath().normalize();
    Path result = base.resolve(relative).normalize();
    require(result.startsWith(base) && !result.equals(base), "Path escapes owned root");
    Path cursor = base;
    for (Path part : base.relativize(result)) {
      require(!part.toString().equals(".."), "Parent path component forbidden");
      cursor = cursor.resolve(part);
      if (Files.exists(cursor, LinkOption.NOFOLLOW_LINKS)) {
        var attributes = Files.readAttributes(cursor, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        require(!attributes.isSymbolicLink() && !attributes.isOther(), "Linked/reparse child forbidden " + cursor);
      }
    }
    return result;
  }

  public static String text(JsonNode node, String name) throws IOException {
    require(node.path(name).isTextual() && !node.path(name).asText().isBlank(), "Missing string " + name);
    return node.path(name).asText();
  }

  public static long number(JsonNode node, String name, long fallback) throws IOException {
    if (!node.has(name)) return fallback;
    require(node.path(name).isIntegralNumber() && node.path(name).canConvertToLong(), "Integral value required " + name);
    return node.path(name).longValue();
  }

  public static final class Locked implements AutoCloseable {
    private final FileChannel channel;
    private final FileLock lock;
    public Locked(Path path) throws Exception {
      Files.createDirectories(path.toAbsolutePath().getParent());
      channel = FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
      FileLock acquired;
      try {
        if (channel.size() == 0) { channel.write(ByteBuffer.wrap(new byte[]{'0'}), 0); channel.force(true); }
        acquired = channel.tryLock(0, 1, false);
        require(acquired != null, "Source lock held " + path);
      } catch (Exception error) { channel.close(); throw error; }
      lock = acquired;
    }
    @Override public void close() throws IOException {
      try { lock.release(); } finally { channel.close(); }
    }
  }

  public static ObjectNode object() { return JSON.createObjectNode(); }
  public static boolean same(JsonNode left, JsonNode right) {
    return org.releasablebasemaptiles.rbt.SourceAcquisitionSupport.canonical(left)
      .equals(org.releasablebasemaptiles.rbt.SourceAcquisitionSupport.canonical(right));
  }
}
