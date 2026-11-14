package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Coordinate;

/** Default-off whole-operand cleanup transport. One request/reply at a time,
 * bounded physical files, full source/provider/nonce/XYZ/raw-command identity.
 * No native process launch or acceptance of its lifecycle is supplied here.
 * The owner must qualify actual binary/runtime, physical identities, CPU and
 * process closure; a reply file is not an independent native execution receipt.
 */
public final class RawWaterCleanupStreamV1 {
  public static final String ENABLE_PROPERTY = "rbt.raw_water_cleanup_stream_v1";
  private static final byte[] REQUEST_MAGIC = "RBWREQ01".getBytes(StandardCharsets.US_ASCII);
  private static final byte[] REPLY_MAGIC = "RBWREP01".getBytes(StandardCharsets.US_ASCII);
  private RawWaterCleanupStreamV1() {}
  public enum Kind { PER_FEATURE, COALESCED }
  public record Header(int family, Kind kind, String sourceSignatureSha256, String providerBinarySha256,
                       String providerHelperSha256, String providerConfigurationSha256, String runNonceSha256,
                       int maximumCommands, long maximumRequests, long maximumBytes) {
    public Header {
      Objects.requireNonNull(kind);
      for (String digest : List.of(sourceSignatureSha256, providerBinarySha256, providerHelperSha256,
          providerConfigurationSha256, runNonceSha256)) sha(digest);
      if (family < 1 || family > 3 || maximumCommands < 1 || maximumCommands > 2_000_000 ||
          maximumRequests < 1 || maximumBytes < 512 || maximumBytes > 128L << 30)
        throw new IllegalArgumentException("Finite complete cleanup provider/source/file admission required");
    }
  }
  public record Request(long sequence, Coordinate coordinate, long sourceReadSequence, List<Command> commands,
                        String commandsSha256, String requestSha256) {
    public Request {
      commands = List.copyOf(commands); Objects.requireNonNull(coordinate); sha(commandsSha256); sha(requestSha256);
      if (sequence < 1 || sourceReadSequence < 0) throw new IllegalArgumentException("Actual cleanup sequence/source provenance required");
    }
  }
  public record Reply(long sequence, String requestSha256, List<Command> commands, String commandsSha256) {
    public Reply { commands = List.copyOf(commands); sha(requestSha256); sha(commandsSha256); }
  }
  public record Complete(long requests, long commands, long bytes, String payloadSha256, String wholeSha256) {}
  private static void enabled() {
    if (!Boolean.getBoolean(ENABLE_PROPERTY)) throw new IllegalStateException("Whole cleanup stream is default-off");
  }
  private static void sha(String value) {
    if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact SHA256 required");
  }
  private static MessageDigest digest() {
    try { return MessageDigest.getInstance("SHA-256"); } catch (NoSuchAlgorithmException error) { throw new IllegalStateException(error); }
  }
  private static byte[] exact(DataInputStream in, int count) throws IOException {
    byte[] bytes = in.readNBytes(count); if (bytes.length != count) throw new EOFException("Whole cleanup transport truncated"); return bytes;
  }
  private static void header(DataOutputStream out, Header h, boolean reply) throws IOException {
    out.write(reply ? REPLY_MAGIC : REQUEST_MAGIC); out.writeInt(1); out.writeByte(h.family); out.writeByte(h.kind.ordinal() + 1);
    for (String hash : List.of(h.sourceSignatureSha256, h.providerBinarySha256, h.providerHelperSha256,
        h.providerConfigurationSha256, h.runNonceSha256)) out.write(HexFormat.of().parseHex(hash));
    out.writeInt(h.maximumCommands); out.writeLong(h.maximumRequests); out.writeLong(h.maximumBytes);
  }
  private static Header header(DataInputStream in, boolean reply) throws IOException {
    if (!Arrays.equals(exact(in, 8), reply ? REPLY_MAGIC : REQUEST_MAGIC) || in.readInt() != 1)
      throw new IOException("Cleanup stream schema differs");
    int family = in.readUnsignedByte(), kind = in.readUnsignedByte(); if (kind < 1 || kind > 2) throw new IOException("Cleanup kind differs");
    String[] hashes = new String[5]; for (int i = 0; i < hashes.length; i++) hashes[i] = HexFormat.of().formatHex(exact(in, 32));
    return new Header(family, Kind.values()[kind - 1], hashes[0], hashes[1], hashes[2], hashes[3], hashes[4], in.readInt(), in.readLong(), in.readLong());
  }
  public static String headerSha256(Header header) {
    try {
      var bytes = new ByteArrayOutputStream(); header(new DataOutputStream(bytes), header, false);
      return HexFormat.of().formatHex(digest().digest(bytes.toByteArray()));
    } catch (IOException error) { throw new IllegalStateException(error); }
  }
  private static void raw(Command c, boolean reply) throws IOException {
    if ((c.operation() != 1 && c.operation() != 2) || Math.abs(c.x()) > 1L << 25 || Math.abs(c.y()) > 1L << 25 ||
        reply && c.necessary() != 0) throw new IOException("Exact cleanup opcode/grid/necessary fields required");
  }
  public static String commandsSha256(List<Command> commands) throws IOException {
    var digest = digest(); var bytes = ByteBuffer.allocate(18).order(ByteOrder.BIG_ENDIAN);
    for (var c : commands) {
      raw(c, false); bytes.clear(); bytes.put((byte) c.operation()).put((byte) c.necessary()).putLong(c.x()).putLong(c.y()); digest.update(bytes.array());
    }
    return HexFormat.of().formatHex(digest.digest());
  }
  public static String requestSha256(Header header, long sequence, Coordinate xyz, long source, int count, String commandSha) {
    var digest = digest(); digest.update(HexFormat.of().parseHex(headerSha256(header)));
    var bytes = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN);
    bytes.putLong(sequence).putInt(xyz.z()).putInt(xyz.x()).putInt(xyz.y()).putLong(source).putInt(count);
    digest.update(bytes.array()); digest.update(HexFormat.of().parseHex(commandSha)); return HexFormat.of().formatHex(digest.digest());
  }
  private static final class Sink extends OutputStream {
    final FileChannel channel; final OutputStream out; final MessageDigest payload = digest(), whole = digest();
    final long maximum; long bytes; boolean payloadEnabled = true, finished;
    Sink(Path path, long maximum) throws IOException {
      this.maximum = maximum; channel = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
      out = new BufferedOutputStream(Channels.newOutputStream(channel), 1 << 20);
    }
    @Override public void write(int value) throws IOException { byte[] one = {(byte) value}; write(one, 0, 1); }
    @Override public void write(byte[] value, int offset, int count) throws IOException {
      if (finished || count < 0 || bytes > maximum - count) throw new IOException("Whole cleanup stream byte budget/state exceeded");
      out.write(value, offset, count); whole.update(value, offset, count); if (payloadEnabled) payload.update(value, offset, count); bytes += count;
    }
    Complete finish(long requests, long commands) throws IOException {
      String hash = HexFormat.of().formatHex(payload.digest()); payloadEnabled = false;
      var footer = new DataOutputStream(this); footer.writeInt(-1); footer.writeLong(requests); footer.write(HexFormat.of().parseHex(hash));
      out.flush(); channel.force(true); finished = true;
      return new Complete(requests, commands, bytes, hash, HexFormat.of().formatHex(whole.digest()));
    }
    @Override public void close() throws IOException { out.close(); }
  }
  private static void commands(DataOutputStream out, List<Command> commands, boolean reply) throws IOException {
    byte[] block = new byte[18 * 2048]; var buffer = ByteBuffer.wrap(block).order(ByteOrder.BIG_ENDIAN);
    for (var c : commands) {
      raw(c, reply); if (buffer.remaining() < 18) { out.write(block, 0, buffer.position()); buffer.clear(); }
      buffer.put((byte) c.operation()).put((byte) c.necessary()).putLong(c.x()).putLong(c.y());
    }
    out.write(block, 0, buffer.position());
  }
  public static final class RequestWriter implements AutoCloseable {
    private final Header header; private final Sink sink; private final DataOutputStream out;
    private long requests, commands; private Complete complete;
    public RequestWriter(Path path, Header header) throws IOException {
      enabled(); this.header = header; sink = new Sink(path, header.maximumBytes); out = new DataOutputStream(sink); header(out, header, false);
    }
    public Request append(Coordinate xyz, long source, List<Command> value) throws IOException {
      if (complete != null || requests >= header.maximumRequests || value.size() > header.maximumCommands || source < 0)
        throw new IOException("Whole request count/operand admission/state exceeded");
      long sequence = Math.addExact(requests, 1); String commandSha = commandsSha256(value);
      String identity = requestSha256(header, sequence, xyz, source, value.size(), commandSha);
      out.writeInt(value.size()); out.writeLong(sequence); out.writeInt(xyz.z()); out.writeInt(xyz.x()); out.writeInt(xyz.y()); out.writeLong(source);
      out.write(HexFormat.of().parseHex(commandSha)); out.write(HexFormat.of().parseHex(identity)); commands(out, value, false);
      requests = sequence; commands = Math.addExact(commands, value.size()); return new Request(sequence, xyz, source, value, commandSha, identity);
    }
    public Complete finish() throws IOException {
      if (complete != null) throw new IOException("Request stream finishes once"); return complete = sink.finish(requests, commands);
    }
    @Override public void close() throws IOException { sink.close(); }
  }
  public static final class ReplyWriter implements AutoCloseable {
    private final Header header; private final Sink sink; private final DataOutputStream out;
    private long requests, commands; private Complete complete;
    public ReplyWriter(Path path, Header header, String requestTransportSha256) throws IOException {
      enabled(); sha(requestTransportSha256); this.header = header; sink = new Sink(path, header.maximumBytes);
      out = new DataOutputStream(sink); header(out, header, true); out.write(HexFormat.of().parseHex(requestTransportSha256));
    }
    public void append(Request request, List<Command> value) throws IOException {
      if (complete != null || request.sequence != requests + 1 || requests >= header.maximumRequests || value.size() > header.maximumCommands ||
          !commandsSha256(request.commands).equals(request.commandsSha256) ||
          !requestSha256(header, request.sequence, request.coordinate, request.sourceReadSequence, request.commands.size(), request.commandsSha256).equals(request.requestSha256))
        throw new IOException("Whole ordered reply binding/admission/state differs");
      String outputSha = commandsSha256(value); out.writeInt(value.size()); out.writeLong(request.sequence);
      out.write(HexFormat.of().parseHex(request.requestSha256)); out.write(HexFormat.of().parseHex(outputSha)); commands(out, value, true);
      requests++; commands = Math.addExact(commands, value.size());
    }
    public Complete finish() throws IOException {
      if (complete != null) throw new IOException("Reply stream finishes once"); return complete = sink.finish(requests, commands);
    }
    @Override public void close() throws IOException { sink.close(); }
  }
  private static final class Source implements AutoCloseable {
    final Path path; final String expected; final FileChannel channel; final BasicFileAttributes before;
    final MessageDigest payload = digest(); final DigestInputStream hashed; final DataInputStream in;
    final byte[] block = new byte[18 * 2048]; long records, commands; boolean complete;
    Source(Path path, String expected, long maximum) throws Exception {
      sha(expected); this.path = path; this.expected = expected;
      before = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      if (!before.isRegularFile() || before.isSymbolicLink() || before.size() > maximum) throw new IOException("Finite bound cleanup file required");
      channel = FileChannel.open(path, StandardOpenOption.READ);
      try { hash(); channel.position(0); } catch (Exception error) { channel.close(); throw error; }
      hashed = new DigestInputStream(new BufferedInputStream(Channels.newInputStream(channel), 1 << 20), payload); in = new DataInputStream(hashed);
    }
    private void hash() throws Exception {
      channel.position(0); var digest = digest(); var buffer = ByteBuffer.allocate(1 << 20);
      while (channel.read(buffer) != -1) { buffer.flip(); digest.update(buffer); buffer.clear(); }
      if (!HexFormat.of().formatHex(digest.digest()).equals(expected)) throw new IOException("Whole opened cleanup transport SHA differs");
    }
    int nextCount(Header header) throws Exception {
      // The footer marker is excluded from its payload hash.
      hashed.on(false); byte[] prefix = exact(in, 4); int n = ByteBuffer.wrap(prefix).getInt();
      if (n == -1) {
        String actual = HexFormat.of().formatHex(payload.digest());
        if (in.readLong() != records || !actual.equals(HexFormat.of().formatHex(exact(in, 32))) || in.read() != -1)
          throw new IOException("Complete cleanup footer/count/EOF differs");
        hash(); var after = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        if (!Objects.equals(before.fileKey(), after.fileKey()) || before.size() != after.size() ||
            !before.creationTime().equals(after.creationTime()) || !before.lastModifiedTime().equals(after.lastModifiedTime()))
          throw new IOException("Cleanup file identity changed; outer physical binding remains mandatory");
        complete = true; return -1;
      }
      payload.update(prefix); hashed.on(true);
      if (n < 0 || n > header.maximumCommands || records >= header.maximumRequests) throw new IOException("Whole cleanup record/operand count exceeds admission");
      return n;
    }
    List<Command> commands(int n, boolean reply) throws IOException {
      var result = new ArrayList<Command>(n); var bytes = ByteBuffer.wrap(block).order(ByteOrder.BIG_ENDIAN);
      for (int offset = 0; offset < n;) {
        int count = Math.min(2048, n - offset); in.readFully(block, 0, count * 18); bytes.clear(); bytes.limit(count * 18);
        for (int i = 0; i < count; i++) {
          int op = Byte.toUnsignedInt(bytes.get()), necessary = Byte.toUnsignedInt(bytes.get()); long x = bytes.getLong(), y = bytes.getLong();
          var value = new Command(op, x, y, necessary); raw(value, reply); result.add(value);
        }
        offset += count;
      }
      commands = Math.addExact(commands, n); return result;
    }
    @Override public void close() throws IOException { channel.close(); }
  }
  public static final class RequestReader implements AutoCloseable {
    private final Source source; private final Header header;
    public RequestReader(Path path, String expectedSha256, Header expectedHeader) throws Exception {
      enabled(); header = expectedHeader; source = new Source(path, expectedSha256, header.maximumBytes);
      try { if (!header(source.in, false).equals(header)) throw new IOException("Exact source/provider/request header differs"); }
      catch (Exception error) { source.close(); throw error; }
    }
    public Request next() throws Exception {
      if (source.complete) throw new IOException("Request reader already complete"); int n = source.nextCount(header); if (n < 0) return null;
      long sequence = source.in.readLong(); var xyz = new Coordinate(source.in.readInt(), source.in.readInt(), source.in.readInt()); long raw = source.in.readLong();
      String commandSha = HexFormat.of().formatHex(exact(source.in, 32)), identity = HexFormat.of().formatHex(exact(source.in, 32));
      var commands = source.commands(n, false);
      if (sequence != source.records + 1 || raw < 0 || !commandsSha256(commands).equals(commandSha) ||
          !requestSha256(header, sequence, xyz, raw, n, commandSha).equals(identity)) throw new IOException("Whole ordered cleanup request/raw metadata differs");
      source.records++; return new Request(sequence, xyz, raw, commands, commandSha, identity);
    }
    public long completeRequests() { if (!source.complete) throw new IllegalStateException("Request footer not verified"); return source.records; }
    @Override public void close() throws IOException { source.close(); }
  }
  public static final class ReplyReader implements AutoCloseable {
    private final Source source; private final Header header;
    public ReplyReader(Path path, String expectedSha256, Header expectedHeader, String requestTransportSha256) throws Exception {
      enabled(); header = expectedHeader; source = new Source(path, expectedSha256, header.maximumBytes);
      try {
        if (!header(source.in, true).equals(header) || !HexFormat.of().formatHex(exact(source.in, 32)).equals(requestTransportSha256))
          throw new IOException("Exact provider/reply/input-transport header differs");
      } catch (Exception error) { source.close(); throw error; }
    }
    public Reply next(Request request) throws Exception {
      if (source.complete) throw new IOException("Reply reader already complete"); int n = source.nextCount(header);
      if (n < 0) { if (request != null) throw new IOException("Native reply missing"); return null; }
      long sequence = source.in.readLong(); String identity = HexFormat.of().formatHex(exact(source.in, 32));
      String commandSha = HexFormat.of().formatHex(exact(source.in, 32)); var commands = source.commands(n, true);
      if (request == null || sequence != source.records + 1 || sequence != request.sequence ||
          !identity.equals(request.requestSha256) || !commandsSha256(commands).equals(commandSha))
        throw new IOException("Whole native reply/source/XYZ/order/output binding differs");
      source.records++; return new Reply(sequence, identity, commands, commandSha);
    }
    public long completeRequests() { if (!source.complete) throw new IllegalStateException("Reply footer not verified"); return source.records; }
    @Override public void close() throws IOException { source.close(); }
  }
}
