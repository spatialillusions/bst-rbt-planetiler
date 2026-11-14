package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Attribute;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Carrier;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandJournalV1.Binding;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandJournalV1.Family;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandsV1.Bounds;

/** Default-off reader for the retained complete FGB-derived world/index pair.
 * Holds primitive provenance and one feature, never all source geometries. The
 * caller must additionally hold its qualified physical input/runtime bindings.
 * Windows BasicFileAttributes supplies no fileKey on the actual current JVM;
 * nullable Java keys are reported, never presented as NTFS identity proof. The
 * outer exact NTFS volume/file ID/link/reparse and before/after SHA gate remains
 * mandatory. Content is validated through the same opened channels.
 * No native checkpoint, oracle, projection, import, sort or public feature ID is
 * used here. A consumer must not publish output until complete() is delivered.
 */
public final class RawWaterWorldReadStreamV2 {
  public static final String ENABLE_PROPERTY = "rbt.raw_water_world_read_stream_v2";
  private static final int WORLD_HEADER_BYTES = 192, INDEX_HEADER_BYTES = 69;
  private RawWaterWorldReadStreamV2() {}

  public record Admission(long maximumWorldBytes, long maximumIndexBytes, long maximumIndexHeapBytes,
                          int maximumFeatures, int maximumFeatureCoordinates, int maximumParts,
                          int maximumRings, int maximumPhaseCommands, long maximumAllPhaseCommands) {
    public Admission {
      if (maximumWorldBytes < 224 || maximumWorldBytes > 16L << 30 || maximumIndexBytes < 101 ||
          maximumIndexHeapBytes < 1 || maximumIndexHeapBytes > 384L << 20 || maximumFeatures < 1 ||
          maximumFeatures > 2_000_000 || maximumFeatureCoordinates < 4 || maximumFeatureCoordinates > 2_000_000 ||
          maximumParts < 1 || maximumParts > 100_000 || maximumRings < 1 || maximumRings > 100_000 ||
          maximumPhaseCommands < 1 || maximumPhaseCommands > 2_200_000 || maximumAllPhaseCommands < 1)
        throw new IllegalArgumentException("Finite complete world/index/one-feature admission required");
    }
  }
  public record Input(Path world, String worldSha256, Path index, String indexSha256, Binding binding,
                      long finalSerializerCounter) {
    public Input {
      Objects.requireNonNull(world); Objects.requireNonNull(index); Objects.requireNonNull(binding);
      sha(worldSha256); sha(indexSha256);
      if (finalSerializerCounter < binding.features()) throw new IllegalArgumentException("Actual final counter required");
    }
  }
  public record Provenance(long rawReadSequence, long originalFgbByteOffset, int originalFgbBufferBytes,
                           long queueNumber, int segment, long serializerSequence, long unsignedHilbertIndex,
                           long worldRecordOffset) {}
  public record Row(Provenance provenance, boolean originalPropertyVectorPresent, byte[] originalPropertyBytes,
                    List<Attribute> attributes, List<List<Integer>> originalPartRingLengths,
                    List<Command> importedCommands, Bounds originalSerializerBounds,
                    long sourceCoordinates, long wrapAdjustedEdges) {
    public Row {
      originalPropertyBytes = originalPropertyBytes.clone(); attributes = List.copyOf(attributes);
      originalPartRingLengths = originalPartRingLengths.stream().map(List::copyOf).toList();
      importedCommands = List.copyOf(importedCommands);
      Objects.requireNonNull(provenance); Objects.requireNonNull(originalSerializerBounds);
    }
    @Override public byte[] originalPropertyBytes() { return originalPropertyBytes.clone(); }
  }
  public record Totals(long features, long coordinates, long parts, long rings, long allPhaseCommands,
                       long importedCommands, long wrapAdjustedEdges, long maximumFeatureCoordinates,
                       long maximumPhaseCommands, String worldPayloadSha256, String indexPayloadSha256, boolean javaFileKeysAvailable,
                       boolean qualifiedOuterPhysicalBindingsRequired) {}
  public interface Visitor {
    void begin(Input input) throws Exception;
    /** Already in the original unsigned Hilbert/actual serializer-sequence order. */
    void feature(Row row) throws Exception;
    void complete(Totals totals) throws Exception;
  }
  private static void sha(String value) {
    if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact SHA256 required");
  }
  private static MessageDigest digest() throws NoSuchAlgorithmException { return MessageDigest.getInstance("SHA-256"); }
  private static byte[] exact(DataInputStream in, int count) throws IOException {
    byte[] bytes = in.readNBytes(count); if (bytes.length != count) throw new EOFException("World/index truncated"); return bytes;
  }
  private static int count(DataInputStream in, int maximum) throws IOException {
    int n = in.readInt(); if (n < 0 || n > maximum) throw new IOException("World count exceeds admission"); return n;
  }
  private static boolean flag(DataInputStream in) throws IOException {
    int value = in.readUnsignedByte(); if (value > 1) throw new IOException("Noncanonical boolean"); return value == 1;
  }
  private static String text(DataInputStream in) throws IOException {
    return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(exact(in, count(in, 16384)))).toString();
  }
  private static List<String> names(Family family) {
    return switch (family) {
      case INLAND -> List.of("subclass", "z_level", "capped");
      case OCEAN -> List.of("subclass", "z_level");
      case SEASONAL -> List.of();
    };
  }
  private static BasicFileAttributes ordinary(Path path, long maximum) throws IOException {
    var value = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if (!value.isRegularFile() || value.isSymbolicLink() || value.size() > maximum)
      throw new IOException("Bound ordinary finite input required");
    return value;
  }
  private static void same(Path path, BasicFileAttributes before) throws IOException {
    var after = ordinary(path, before.size());
    if (!Objects.equals(before.fileKey(), after.fileKey()) || !before.creationTime().equals(after.creationTime()) || before.size() != after.size() ||
        !before.lastModifiedTime().equals(after.lastModifiedTime())) throw new IOException("World/index identity changed");
  }
  private static void wholeHash(FileChannel channel, String expected) throws Exception {
    channel.position(0); var digest = digest(); var buffer = ByteBuffer.allocate(1 << 20);
    while (channel.read(buffer) != -1) { buffer.flip(); digest.update(buffer); buffer.clear(); }
    if (!HexFormat.of().formatHex(digest.digest()).equals(expected)) throw new IOException("Whole opened input SHA differs");
    channel.position(0);
  }
  private static final class Counted extends FilterInputStream {
    long bytes;
    Counted(InputStream in) { super(in); }
    @Override public int read() throws IOException { int n = in.read(); if (n >= 0) bytes++; return n; }
    @Override public int read(byte[] b, int offset, int n) throws IOException {
      int actual = in.read(b, offset, n); if (actual > 0) bytes = Math.addExact(bytes, actual); return actual;
    }
  }
  private static final class Index {
    final int[] order, segments; final long[] offsets, queues, sequences, keys, ends;
    String payloadSha;
    Index(int n) {
      order = new int[n]; segments = new int[n]; offsets = new long[n]; queues = new long[n];
      sequences = new long[n]; keys = new long[n]; ends = new long[n];
    }
  }
  private static Index index(FileChannel channel, Input input, Admission admission) throws Exception {
    wholeHash(channel, input.indexSha256); var payload = digest();
    var hashed = new DigestInputStream(new BufferedInputStream(Channels.newInputStream(channel), 1 << 20), payload);
    var in = new DataInputStream(hashed); var binding = input.binding;
    if (!Arrays.equals(exact(in, 8), "RBTWI001".getBytes(StandardCharsets.US_ASCII)) || in.readInt() != 1 ||
        in.readUnsignedByte() != binding.family().ordinal() + 1 ||
        !HexFormat.of().formatHex(exact(in, 32)).equals(input.worldSha256) ||
        in.readLong() != binding.features() || in.readLong() != binding.features() ||
        in.readLong() != input.finalSerializerCounter) throw new IOException("Complete all-accepted index binding differs");
    int n = Math.toIntExact(binding.features());
    if (Math.addExact(INDEX_HEADER_BYTES + 32L, Math.multiplyExact(n, 44L)) != channel.size())
      throw new IOException("Complete index size differs");
    var result = new Index(n); var seen = new BitSet(n);
    long lastKey = 0, lastSequence = -1;
    for (int i = 0; i < n; i++) {
      long raw = in.readLong(), queue = in.readLong(); int segment = in.readInt();
      long sequence = in.readLong(), key = in.readLong(), offset = in.readLong();
      if (raw < 0 || raw >= n || seen.get((int) raw) || queue < 0 || segment < 0 ||
          segment >= binding.originalCpus() || sequence < binding.originalInitialSequence() ||
          sequence >= input.finalSerializerCounter || offset < WORLD_HEADER_BYTES ||
          i > 0 && (Long.compareUnsigned(lastKey, key) > 0 || lastKey == key && lastSequence >= sequence))
        throw new IOException("Original index bijection/unsigned Hilbert/serializer provenance differs");
      int r = (int) raw; seen.set(r); result.order[i] = r; result.offsets[r] = offset;
      result.queues[r] = queue; result.segments[r] = segment; result.sequences[r] = sequence; result.keys[r] = key;
      lastKey = key; lastSequence = sequence;
    }
    result.payloadSha = HexFormat.of().formatHex(payload.digest()); hashed.on(false);
    if (!result.payloadSha.equals(HexFormat.of().formatHex(exact(in, 32))) || in.read() != -1 || seen.cardinality() != n)
      throw new IOException("Whole index footer/EOF/bijection differs");
    return result;
  }
  private static void header(DataInputStream in, Binding binding) throws IOException {
    var config = binding.originalConfiguration();
    if (!Arrays.equals(exact(in, 8), "RBTWW001".getBytes(StandardCharsets.US_ASCII)) || in.readInt() != 1 ||
        in.readUnsignedByte() != binding.family().ordinal() + 1) throw new IOException("World family/schema differs");
    for (String hash : List.of(binding.typedSourceSha256(), binding.fgbSha256(), config.originalCommandSha256(), config.originalSourceSha256()))
      if (!HexFormat.of().formatHex(exact(in, 32)).equals(hash)) throw new IOException("World source/config binding differs");
    if (in.readLong() != binding.features() || in.readLong() != binding.coordinates() || in.readLong() != binding.parts() ||
        in.readLong() != binding.rings() || in.readInt() != binding.originalCpus() ||
        in.readLong() != binding.originalInitialSequence() || in.readInt() != config.geometryScale() ||
        flag(in) != config.detectWrap() || flag(in) != config.useSourceWinding() || flag(in) != config.reverseSourceWinding())
      throw new IOException("Whole world totals/original configuration differs");
  }
  private static void properties(Family family, boolean present, byte[] raw, List<Attribute> attributes) throws IOException {
    if (!present && raw.length != 0 || family != Family.SEASONAL && !present) throw new IOException("Property presence differs");
    var in = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    try {
      for (var attr : attributes) {
        int key = Short.toUnsignedInt(in.getShort());
        if (key >= attributes.size() || !names(family).get(key).equals(attr.name())) throw new IOException("Raw property order differs");
        Object value;
        if (attr.carrier() == Carrier.STRING) {
          int n = in.getInt(); if (n < 0 || n > 16384 || n > in.remaining()) throw new IOException("Raw UTF8 truncated");
          byte[] bytes = new byte[n]; in.get(bytes);
          value = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
              .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } else if (attr.carrier() == Carrier.INT32) value = in.getInt();
        else { int b = Byte.toUnsignedInt(in.get()); if (b > 1) throw new IOException("Raw boolean differs"); value = b == 1; }
        if (!value.equals(attr.value())) throw new IOException("Raw/typed property value differs");
      }
      if (in.hasRemaining()) throw new IOException("Trailing raw property bytes");
    } catch (BufferUnderflowException ex) { throw new IOException("Raw property truncated", ex); }
  }
  private record Parsed(Row row, long coordinates, long parts, long rings, long allCommands,
                        int importedCommands, long adjusted, int maximumPhaseCommands) {}
  private static Parsed row(DataInputStream in, Binding binding, Admission a, Index index, int raw,
                            boolean retain, byte[] block) throws IOException {
    long sequence = in.readLong(), fgb = in.readLong(); int fgbBytes = in.readInt();
    if (sequence != raw || fgb < 12 || fgbBytes < 8 || fgbBytes > 32 << 20) throw new IOException("Actual FGB provenance differs");
    boolean present = flag(in); byte[] original = exact(in, count(in, 65536));
    var names = names(binding.family()); if (count(in, 3) != names.size()) throw new IOException("Whole family attributes differ");
    var attrs = new ArrayList<Attribute>(names.size());
    for (int i = 0; i < names.size(); i++) {
      String name = text(in); int carrier = in.readUnsignedByte();
      if (!name.equals(names.get(i)) || carrier != i) throw new IOException("Actual family property name/type/order differs");
      Object value = switch (carrier) { case 0 -> text(in); case 1 -> in.readInt(); case 2 -> flag(in); default -> throw new IOException("Carrier differs"); };
      attrs.add(new Attribute(name, Carrier.values()[carrier], value));
    }
    properties(binding.family(), present, original, attrs);
    int parts = count(in, a.maximumParts); if (parts < 1) throw new IOException("Whole source parts absent");
    var lengths = new ArrayList<List<Integer>>(parts); long coordinates = 0, rings = 0;
    for (int p = 0; p < parts; p++) {
      int nr = count(in, a.maximumRings); rings = Math.addExact(rings, nr);
      if (nr < 1 || rings > a.maximumRings) throw new IOException("Source ring budget exceeded");
      var part = new ArrayList<Integer>(nr);
      for (int r = 0; r < nr; r++) {
        int points = count(in, a.maximumFeatureCoordinates); coordinates = Math.addExact(coordinates, points);
        if (points < 4 || coordinates > a.maximumFeatureCoordinates) throw new IOException("Source coordinate budget exceeded");
        part.add(points);
      }
      lengths.add(part);
    }
    long allCommands = 0; int imported = 0, maximum = 0; List<Command> commands = List.of();
    var buffer = ByteBuffer.wrap(block).order(ByteOrder.BIG_ENDIAN);
    for (int phase = 0; phase < 3; phase++) {
      int n = count(in, a.maximumPhaseCommands); allCommands = Math.addExact(allCommands, n); maximum = Math.max(maximum, n);
      if (phase == 2) imported = n;
      var saved = retain && phase == 2 ? new ArrayList<Command>(n) : null;
      for (int start = 0; start < n;) {
        int batch = Math.min(2048, n - start); in.readFully(block, 0, batch * 18); buffer.clear(); buffer.limit(batch * 18);
        for (int c = 0; c < batch; c++) {
          int op = Byte.toUnsignedInt(buffer.get()), necessary = Byte.toUnsignedInt(buffer.get());
          long x = buffer.getLong(), y = buffer.getLong();
          if ((op != 1 && op != 2 && op != 7) || necessary > 1 || x < -(1L << 39) || x >= 1L << 39 ||
              y < -(1L << 39) || y >= 1L << 39) throw new IOException("Raw four-field world command differs");
          if (saved != null) saved.add(new Command(op, x, y, necessary));
        }
        start += batch;
      }
      if (saved != null) commands = saved;
    }
    var bounds = new Bounds(in.readLong(), in.readLong(), in.readLong(), in.readLong());
    long points = in.readLong(), adjusted = in.readLong(), key = in.readLong(); boolean emitted = flag(in);
    if (points != coordinates || adjusted < 0 || key != index.keys[raw] || !emitted || imported == 0)
      throw new IOException("World counts/key/all-accepted serialization differs");
    var location = new Provenance(raw, fgb, fgbBytes, index.queues[raw], index.segments[raw],
        index.sequences[raw], key, index.offsets[raw]);
    return new Parsed(new Row(location, present, original, attrs, lengths, commands, bounds, points, adjusted),
        coordinates, parts, rings, allCommands, imported, adjusted, maximum);
  }
  public static Totals read(Input input, Admission admission, Visitor visitor) throws Exception {
    if (!Boolean.getBoolean(ENABLE_PROPERTY)) throw new IllegalStateException("Complete world reader is default-off");
    Objects.requireNonNull(visitor); var binding = input.binding;
    if (binding.features() > admission.maximumFeatures ||
        Math.addExact(Math.multiplyExact(binding.features(), 128), 2L << 20) > admission.maximumIndexHeapBytes)
      throw new IOException("Complete provenance heap admission exceeded");
    var worldBefore = ordinary(input.world, admission.maximumWorldBytes);
    var indexBefore = ordinary(input.index, admission.maximumIndexBytes);
    try (var world = FileChannel.open(input.world, StandardOpenOption.READ);
         var sourceOrder = FileChannel.open(input.index, StandardOpenOption.READ)) {
      var index = index(sourceOrder, input, admission);
      // Validate every row/phase and the WHOLE world SHA before any consumer callback.
      var whole = digest(); var payload = digest();
      var counted = new Counted(new BufferedInputStream(Channels.newInputStream(world), 1 << 20));
      var wholeRead = new DigestInputStream(counted, whole); var hashed = new DigestInputStream(wholeRead, payload);
      var in = new DataInputStream(hashed); header(in, binding); byte[] commandBlock = new byte[18 * 2048];
      long coordinates = 0, parts = 0, rings = 0, allCommands = 0, imported = 0, adjusted = 0, maximumPoints = 0, maximumCommands = 0;
      long previousFgb = -1;
      for (int raw = 0; raw < index.order.length; raw++) {
        if (counted.bytes != index.offsets[raw]) throw new IOException("Index points outside exact source row boundary");
        var parsed = row(in, binding, admission, index, raw, false, commandBlock); index.ends[raw] = counted.bytes;
        if (parsed.row.provenance.originalFgbByteOffset <= previousFgb) throw new IOException("Original FGB read order differs");
        previousFgb = parsed.row.provenance.originalFgbByteOffset;
        coordinates = Math.addExact(coordinates, parsed.coordinates); parts = Math.addExact(parts, parsed.parts);
        rings = Math.addExact(rings, parsed.rings); allCommands = Math.addExact(allCommands, parsed.allCommands);
        imported = Math.addExact(imported, parsed.importedCommands); adjusted = Math.addExact(adjusted, parsed.adjusted);
        maximumPoints = Math.max(maximumPoints, parsed.coordinates); maximumCommands = Math.max(maximumCommands, parsed.maximumPhaseCommands);
        if (coordinates > binding.coordinates() || parts > binding.parts() || rings > binding.rings() ||
            allCommands > admission.maximumAllPhaseCommands) throw new IOException("Whole input totals/admission exceeded");
      }
      String payloadSha = HexFormat.of().formatHex(payload.digest()); hashed.on(false);
      if (!payloadSha.equals(HexFormat.of().formatHex(exact(in, 32))) || in.read() != -1 ||
          !HexFormat.of().formatHex(whole.digest()).equals(input.worldSha256) || coordinates != binding.coordinates() ||
          parts != binding.parts() || rings != binding.rings() || counted.bytes != worldBefore.size())
        throw new IOException("Complete world SHA/footer/EOF/conservation differs");
      same(input.world, worldBefore); same(input.index, indexBefore); visitor.begin(input);
      for (int raw : index.order) {
        long length = index.ends[raw] - index.offsets[raw];
        if (length < 1 || length > Integer.MAX_VALUE) throw new IOException("Finite complete feature row required");
        // The bounded slice prevents a corrupt row count consuming the next row.
        world.position(index.offsets[raw]); var slice = new Slice(world, length);
        var rowInput = new DataInputStream(new BufferedInputStream(slice, 65536));
        var parsed = row(rowInput, binding, admission, index, raw, true, commandBlock);
        if (rowInput.read() != -1 || slice.remaining != 0) throw new IOException("Exact feature boundary differs");
        visitor.feature(parsed.row);
      }
      wholeHash(world, input.worldSha256); wholeHash(sourceOrder, input.indexSha256);
      same(input.world, worldBefore); same(input.index, indexBefore);
      var totals = new Totals(binding.features(), coordinates, parts, rings, allCommands, imported, adjusted,
          maximumPoints, maximumCommands, payloadSha, index.payloadSha,
          worldBefore.fileKey() != null && indexBefore.fileKey() != null, true);
      visitor.complete(totals); return totals;
    }
  }
  private static final class Slice extends InputStream {
    private final FileChannel channel; private long remaining;
    Slice(FileChannel channel, long remaining) { this.channel = channel; this.remaining = remaining; }
    @Override public int read() throws IOException { byte[] one = new byte[1]; return read(one, 0, 1) < 0 ? -1 : Byte.toUnsignedInt(one[0]); }
    @Override public int read(byte[] bytes, int offset, int count) throws IOException {
      Objects.checkFromIndexSize(offset, count, bytes.length); if (count == 0) return 0; if (remaining == 0) return -1;
      int actual = channel.read(ByteBuffer.wrap(bytes, offset, (int) Math.min(count, remaining)));
      if (actual < 0) throw new EOFException("Opened world feature truncated"); remaining -= actual; return actual;
    }
  }
}
