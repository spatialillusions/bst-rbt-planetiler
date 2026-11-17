package org.releasablebasemaptiles.rbt.acquisition;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.zip.CRC32;
import java.util.zip.ZipFile;

/** Bounded ZIP extraction with Unix link rejection, CRC checks and restart receipts. */
public final class SourceArchives {
  private SourceArchives() {}

  public static ArrayNode extract(Path archive, Path destination, long maximumBytes, int maximumEntries,
      long reserveBytes) throws Exception {
    return extractVerified(archive, destination, maximumBytes, maximumEntries, reserveBytes, null);
  }

  /** A supplied digest must come from a verified receipt and a held source identity guard. */
  public static ArrayNode extractVerified(Path archive, Path destination, long maximumBytes, int maximumEntries,
      long reserveBytes, String verifiedDigest) throws Exception {
    require(maximumBytes > 0 && maximumEntries > 0 && reserveBytes >= 0, "Finite archive limits required");
    Files.createDirectories(destination);
    destination = destination.toRealPath();
    try (var lock = new Locked(destination.resolve(".extract.lock"))) {
      require(verifiedDigest == null || verifiedDigest.matches("[a-f0-9]{64}"), "Verified archive SHA256 required");
      String digest = verifiedDigest == null ? sha(archive) : verifiedDigest;
      Path receipt = destination.resolve("extracted.json");
      if (Files.exists(receipt)) {
        var old = read(receipt);
        require(old.path("archiveSha256").asText().equals(digest), "Extraction belongs to another archive");
        for (var member : old.path("members")) {
          Path path = child(destination, member.path("name").asText());
          require(Files.size(path) == member.path("bytes").asLong() && sha(path).equals(member.path("sha256").asText()), "Extracted member changed");
        }
        return (ArrayNode) old.path("members");
      }
      rejectLinks(archive, maximumEntries);
      ArrayNode members = JSON.createArrayNode();
      long total = 0;
      var names = new HashSet<String>();
      try (var zip = new ZipFile(archive.toFile())) {
        require(zip.size() <= maximumEntries, "Archive entry count exceeded");
        var entries = zip.entries();
        while (entries.hasMoreElements()) {
          var entry = entries.nextElement();
          Path target = child(destination, entry.getName());
          require(names.add(destination.relativize(target).toString().toLowerCase(java.util.Locale.ROOT)), "Duplicate/case-colliding ZIP member");
          if (entry.isDirectory()) { Files.createDirectories(target); continue; }
          require(entry.getSize() >= 0 && entry.getSize() <= maximumBytes - total, "Archive byte budget exceeded");
          total += entry.getSize();
          require(Files.getFileStore(destination).getUsableSpace() >= Math.addExact(entry.getSize(), reserveBytes), "Archive disk headroom insufficient");
          Files.createDirectories(target.getParent());
          Path temporary = Path.of(target + ".part");
          var crc = new CRC32();
          var memberHash = java.security.MessageDigest.getInstance("SHA-256");
          try (var input = zip.getInputStream(entry);
               var file = FileChannel.open(temporary, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            byte[] buffer = new byte[1024 * 1024];
            long written = 0;
            int count;
            while ((count = input.read(buffer)) >= 0) {
              written += count;
              require(written <= entry.getSize(), "Expanded ZIP member exceeds declared size");
              crc.update(buffer, 0, count);
              memberHash.update(buffer, 0, count);
              ByteBuffer block = ByteBuffer.wrap(buffer, 0, count);
              while (block.hasRemaining()) file.write(block);
            }
            file.force(true);
            require(written == entry.getSize() && crc.getValue() == entry.getCrc(), "ZIP member size/CRC differs");
          }
          String memberDigest = java.util.HexFormat.of().formatHex(memberHash.digest());
          if (Files.exists(target)) {
            require(Files.size(target) == entry.getSize() && sha(target).equals(memberDigest), "Existing extracted member differs");
            Files.delete(temporary);
          } else Files.move(temporary, target);
          var member = members.addObject().put("name", destination.relativize(target).toString().replace('\\', '/'))
            .put("bytes", entry.getSize()).put("crc32", String.format(java.util.Locale.ROOT, "%08x", entry.getCrc())).put("sha256", memberDigest);
          member.set("fileIdentity", JSON.valueToTree(org.releasablebasemaptiles.rbt.SourceAcquisitionSupport.identity(target)));
        }
      }
      if (verifiedDigest == null) require(sha(archive).equals(digest), "Archive changed during extraction");
      var state = object().put("status", "complete").put("archiveSha256", digest).put("bytes", total);
      state.set("members", members); publish(receipt, state);
      return members;
    }
  }

  /** JDK ZipEntry omits Unix modes. Inspect the central directory, including ZIP64. */
  private static void rejectLinks(Path path, int maximumEntries) throws Exception {
    try (var channel = FileChannel.open(path)) {
      int tailSize = (int) Math.min(channel.size(), 65557);
      ByteBuffer tail = readAt(channel, channel.size() - tailSize, tailSize);
      int end = -1;
      for (int i = tailSize - 22; i >= 0; i--) {
        if (tail.getInt(i) == 0x06054b50 && i + 22 + Short.toUnsignedInt(tail.getShort(i + 20)) == tailSize) { end = i; break; }
      }
      require(end >= 0 && tail.getShort(end + 4) == 0 && tail.getShort(end + 6) == 0, "Invalid/multivolume ZIP");
      long count = Short.toUnsignedLong(tail.getShort(end + 10));
      long offset = Integer.toUnsignedLong(tail.getInt(end + 16));
      if (count == 65535 || offset == 0xffffffffL) {
        long locator = channel.size() - tailSize + end - 20;
        ByteBuffer record = readAt(channel, locator, 20);
        require(record.getInt(0) == 0x07064b50 && record.getInt(4) == 0 && record.getInt(16) == 1, "Invalid ZIP64 locator");
        ByteBuffer extended = readAt(channel, record.getLong(8), 56);
        require(extended.getInt(0) == 0x06064b50 && extended.getInt(16) == 0 && extended.getInt(20) == 0, "Invalid ZIP64 directory");
        count = extended.getLong(32); offset = extended.getLong(48);
      }
      require(count >= 0 && count <= maximumEntries, "Archive entry count exceeded");
      for (long index = 0; index < count; index++) {
        ByteBuffer entry = readAt(channel, offset, 46);
        require(entry.getInt(0) == 0x02014b50 && (entry.getShort(8) & 1) == 0, "Invalid/encrypted ZIP entry");
        int kind = (entry.getInt(38) >>> 16) & 0170000;
        require(kind == 0 || kind == 0100000 || kind == 0040000, "ZIP links/special files forbidden");
        offset = Math.addExact(offset, 46L + Short.toUnsignedInt(entry.getShort(28))
          + Short.toUnsignedInt(entry.getShort(30)) + Short.toUnsignedInt(entry.getShort(32)));
      }
    }
  }

  private static ByteBuffer readAt(FileChannel channel, long offset, int bytes) throws Exception {
    require(offset >= 0 && offset <= channel.size() - bytes, "ZIP directory outside file");
    ByteBuffer result = ByteBuffer.allocate(bytes).order(ByteOrder.LITTLE_ENDIAN);
    while (result.hasRemaining()) {
      int count = channel.read(result, offset + result.position());
      require(count > 0, "Truncated ZIP directory");
    }
    return result;
  }
}
