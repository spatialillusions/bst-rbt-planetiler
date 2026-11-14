package org.releasablebasemaptiles.rbt.diagnostics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.collection.SortableFeature;
import com.onthegomap.planetiler.geo.TileCoord;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.PrintWriter;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.zip.GZIPOutputStream;
import org.releasablebasemaptiles.rbt.GeneratedPaths;

/** Experimental lossless tile input capture. It changes no successful geometry operation. */
public final class TilePostprocessEvidenceV1 {
  public static final long MAGIC = 0x52425454494C4531L; // RBTTILE1
  private static final ObjectMapper JSON = new ObjectMapper();
  private TilePostprocessEvidenceV1() {}

  /**
   * Capture original sortable inputs, not the profile's possibly mutated feature lists.
   * The string tables make the MessagePack values self-contained and preserve numeric carriers.
   * A manifest is published only after the complete data stream is closed, forced and hashed.
   * If capture fails the caller must preserve the primary exception and a recovery checkpoint.
   */
  public static Path capture(TileCoord tile, String entity, Throwable primary,
    List<SortableFeature> entries, List<String> layers, List<String> values,
    String tileOrder, long processed) throws IOException {
    String configured = System.getProperty("rbt.tile_failure_directory");
    if (configured == null || configured.isBlank()) {
      throw new IOException("No owned rbt.tile_failure_directory; retain the canonical recovery store");
    }
    Path generated = GeneratedPaths.canonical(Path.of("test-output"));
    Path root = Path.of(configured).toAbsolutePath().normalize();
    if (!root.startsWith(generated) || root.equals(generated)) {
      throw new IOException("Tile evidence root must be an explicit canonical child of test-output");
    }
    for (Path p = root; p != null && !p.equals(generated); p = p.getParent()) {
      if (Files.exists(p, LinkOption.NOFOLLOW_LINKS) &&
        (Files.isSymbolicLink(p) || !p.toRealPath().equals(p))) {
        throw new IOException("Tile evidence root traverses a reparse point: " + p);
      }
    }
    Files.createDirectories(root);
    if (!root.toRealPath().equals(root)) throw new IOException("Tile evidence root identity changed");
    long budget = Long.getLong("rbt.tile_failure_max_input_bytes", 64L * 1024 * 1024);
    if (budget < 12) throw new IOException("Tile evidence byte budget cannot contain its header");
    String key = "tile-" + tile.z() + "-" + tile.x() + "-" + tile.y() + "-" + UUID.randomUUID();
    Path temporary = root.resolve(key + ".inputs.gz.partial");
    Path data = root.resolve(key + ".inputs.gz");
    long inputBytes = 12;
    try (var channel = FileChannel.open(temporary, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
      var gzip = new GZIPOutputStream(Channels.newOutputStream(channel));
      var output = new DataOutputStream(gzip)) {
      output.writeLong(MAGIC);
      output.writeInt(entries.size());
      for (var entry : entries) {
        inputBytes = Math.addExact(inputBytes, 12L + entry.value().length);
        if (inputBytes > budget) {
          throw new IOException("Complete tile capture exceeds input byte budget; retain canonical recovery store");
        }
        output.writeLong(entry.key());
        output.writeInt(entry.value().length);
        output.write(entry.value());
      }
      output.flush();
      gzip.finish();
      channel.force(true);
    }
    Files.move(temporary, data, StandardCopyOption.ATOMIC_MOVE);
    String sha;
    try (var input = Files.newInputStream(data)) {
      var digest = MessageDigest.getInstance("SHA-256");
      byte[] buffer = new byte[64 * 1024];
      for (int size; (size = input.read(buffer)) >= 0;) digest.update(buffer, 0, size);
      sha = HexFormat.of().formatHex(digest.digest());
    } catch (java.security.NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
    var trace = new StringWriter();
    primary.printStackTrace(new PrintWriter(trace));
    var manifest = new LinkedHashMap<String, Object>();
    manifest.put("format", "rbt-tile-postprocess-evidence-v1");
    manifest.put("complete", true);
    manifest.put("tileXYZ", List.of(tile.x(), tile.y(), tile.z()));
    manifest.put("entity", entity);
    manifest.put("primaryClass", primary.getClass().getName());
    manifest.put("primaryMessage", String.valueOf(primary.getMessage()));
    manifest.put("primaryStack", trace.toString());
    manifest.put("profileArtifactSha256", System.getProperty("rbt.profile.sha256", "unbound-component-test"));
    manifest.put("profilePath", System.getProperty("rbt.profile.path", "unbound-component-test"));
    manifest.put("overlaySha256", System.getProperty("rbt.tile_failure_overlay_sha256", "unbound"));
    manifest.put("tileOrder", tileOrder);
    manifest.put("featuresProcessedIncludingGroupDrops", processed);
    manifest.put("featuresInCompleteTileInput", entries.size());
    manifest.put("inputUncompressedBytes", inputBytes);
    manifest.put("inputFile", data.getFileName().toString());
    manifest.put("inputBytes", Files.size(data));
    manifest.put("inputSha256", sha);
    manifest.put("stringEncoders", java.util.Map.of("layerStrings", layers, "valueStrings", values));
    manifest.put("scope", "Complete original sorted tile input before profile tile/layer postprocessing; not transformed intermediates or a resumable planet checkpoint");
    Path staged = root.resolve(key + ".json.partial");
    try (var channel = FileChannel.open(staged, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
      var bytes = JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(manifest);
      var buffer = java.nio.ByteBuffer.wrap(bytes);
      while (buffer.hasRemaining()) channel.write(buffer);
      channel.force(true);
    }
    Path published = root.resolve(key + ".json");
    Files.move(staged, published, StandardCopyOption.ATOMIC_MOVE);
    return published;
  }
}
