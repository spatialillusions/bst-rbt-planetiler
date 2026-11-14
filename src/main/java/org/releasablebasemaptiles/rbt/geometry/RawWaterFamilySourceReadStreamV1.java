package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.*;

/** Default-off complete original Ocean/seasonal source stream. Read positions are provenance, never feature IDs.
 * Owns at most one decoded feature; the visitor must not retain an unbounded history.
 * The caller binds the original artifact and its derivation; this API does not infer
 * PostgreSQL scan order or original native serializer/Hilbert order from a row number.
 */
public final class RawWaterFamilySourceReadStreamV1 {
  public static final String ENABLE_PROPERTY = "rbt.raw_water_family_source_read_stream_v1";
  private static final byte[] MAGIC = "RBTWF001".getBytes(StandardCharsets.US_ASCII);
  public enum Family {
    OCEAN(1, List.of("subclass", "z_level")), SEASONAL(2, List.of());
    private final int code; private final List<String> names;
    Family(int code, List<String> names) { this.code=code; this.names=names; }
    public int code() { return code; }
    public List<String> names() { return names; }
    private static Family fromCode(int code) throws IOException {
      for (var value:values()) if(value.code==code)return value;
      throw new IOException("Explicit original source family required");
    }
  }
  public record SourceFeature(Family family, long originalReadSequence, List<Attribute> attributes, List<PolygonPart> parts) {
    public SourceFeature {
      Objects.requireNonNull(family); attributes=List.copyOf(attributes); parts=List.copyOf(parts);
      if(originalReadSequence<0||parts.isEmpty()||attributes.size()!=family.names.size())throw new IllegalArgumentException("Whole explicit family source required");
      for(int i=0;i<attributes.size();i++) {
        var value=attributes.get(i); Carrier expected=i==0?Carrier.STRING:Carrier.INT32;
        if(!value.name().equals(family.names.get(i))||value.carrier()!=expected)throw new IllegalArgumentException("Actual family attribute schema/order differs");
      }
    }
  }
  private RawWaterFamilySourceReadStreamV1() {}

  public record Admission(long maximumBytes, long maximumFeatures, long maximumCoordinates,
                          int maximumFeatureCoordinates, int maximumParts, int maximumRings) {
    public Admission {
      if (maximumBytes < 210 || maximumBytes > 2L * 1024 * 1024 * 1024 || maximumFeatures < 1 ||
          maximumFeatures > 2_000_000 || maximumCoordinates < 4 || maximumCoordinates > 100_000_000 ||
          maximumFeatureCoordinates < 4 || maximumFeatureCoordinates > 2_000_000 ||
          maximumParts < 1 || maximumParts > 100_000 || maximumRings < 1 || maximumRings > 100_000)
        throw new IllegalArgumentException("Finite complete source admission required");
    }
  }
  public record Header(Family family, long features, long coordinates, long parts, long rings, int srid,
                       String fgbSha256, String derivationSha256, String sourceProofSha256, String familyDefinitionSha256) {
    public Header {
      Objects.requireNonNull(family);
      if (features < 1 || coordinates < 4 || parts < features || rings < parts || srid != 4326)
        throw new IllegalArgumentException("Complete original source totals required");
      sha(fgbSha256); sha(derivationSha256); sha(sourceProofSha256); sha(familyDefinitionSha256);
    }
  }
  public record Location(long readSequence, long originalFgbByteOffset, int originalFgbBufferBytes) {
    public Location {
      if (readSequence < 0 || originalFgbByteOffset < 12 || originalFgbBufferBytes < 8 ||
          originalFgbBufferBytes > 32 * 1024 * 1024)
        throw new IllegalArgumentException("Actual FGB read location required");
    }
  }
  public record Row(Location location, boolean originalPropertyVectorPresent, byte[] originalPropertyBytes, SourceFeature feature) {
    public Row {
      Objects.requireNonNull(location); Objects.requireNonNull(feature);
      originalPropertyBytes = originalPropertyBytes.clone();
      if (originalPropertyBytes.length > 65536 || location.readSequence != feature.originalReadSequence())
        throw new IllegalArgumentException("Original property/read provenance differs");
      if(!originalPropertyVectorPresent&&originalPropertyBytes.length!=0||feature.family()==Family.OCEAN&&!originalPropertyVectorPresent)throw new IllegalArgumentException("Actual property-vector presence differs");
      propertyBytes(feature.family(), originalPropertyBytes, feature.attributes());
    }
    @Override public byte[] originalPropertyBytes() { return originalPropertyBytes.clone(); }
  }
  public record Totals(Header header, long features, long coordinates, long parts, long rings,
                       long maximumFeatureCoordinates, String payloadSha256) {}
  public interface Visitor {
    void begin(Header header) throws Exception;
    void feature(Row row) throws Exception;
    default void complete(Totals totals) throws Exception {}
  }
  private static void enabled() {
    if (!Boolean.getBoolean(ENABLE_PROPERTY)) throw new IllegalArgumentException("Source stream is default-off");
  }
  private static void sha(String value) {
    if (value == null || !value.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Exact SHA256 required");
  }
  private static void admitted(Header h, Admission a) {
    if (h.features > a.maximumFeatures || h.coordinates > a.maximumCoordinates ||
        h.parts > h.coordinates / 4 || h.rings > h.coordinates / 4)
      throw new IllegalArgumentException("Whole source totals exceed admission");
  }
  private static int count(DataInputStream in, int maximum) throws IOException {
    int value = in.readInt();
    if (value < 0 || value > maximum) throw new IOException("Source count exceeds admission");
    return value;
  }
  private static byte[] exact(DataInputStream in, int n) throws IOException {
    byte[] value = in.readNBytes(n);
    if (value.length != n) throw new EOFException("Whole source truncated");
    return value;
  }
  private static String utf8(byte[] bytes) throws CharacterCodingException {
    return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
  }
  private static String text(DataInputStream in) throws IOException { return utf8(exact(in, count(in, 16384))); }
  private static void text(DataOutputStream out, String value) throws IOException {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    if (bytes.length > 16384) throw new IOException("Original UTF8 field exceeds budget");
    out.writeInt(bytes.length); out.write(bytes);
  }
  private static void propertyBytes(Family family, byte[] raw, List<Attribute> attrs) {
    if (attrs.size() != family.names.size()) throw new IllegalArgumentException("Every original property required");
    ByteBuffer in = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    try {
      for (var attr : attrs) {
        int key = Short.toUnsignedInt(in.getShort());
        if (key >= family.names.size() || !family.names.get(key).equals(attr.name())) throw new IllegalArgumentException("Raw property order differs");
        Object value;
        if (key == 0 && attr.carrier() == Carrier.STRING) {
          int n = in.getInt();
          if (n < 0 || n > 16384 || n > in.remaining()) throw new IllegalArgumentException("Raw property string truncated");
          byte[] bytes = new byte[n]; in.get(bytes); value = utf8(bytes);
        } else if (key == 1 && attr.carrier() == Carrier.INT32) value = in.getInt();
        else if (key == 2 && attr.carrier() == Carrier.BOOL) {
          int b = Byte.toUnsignedInt(in.get());
          if (b > 1) throw new IllegalArgumentException("Raw property boolean differs");
          value = b == 1;
        } else throw new IllegalArgumentException("Raw property type differs");
        if (!value.equals(attr.value())) throw new IllegalArgumentException("Actual raw property value differs from typed value");
      }
      if (in.hasRemaining()) throw new IllegalArgumentException("Trailing original properties");
    } catch (BufferUnderflowException | CharacterCodingException error) {
      throw new IllegalArgumentException("Original property carrier truncated or invalid", error);
    }
  }
  private static Header header(DataInputStream in) throws IOException {
    if (!Arrays.equals(exact(in, 8), MAGIC) || in.readInt() != 1) throw new IOException("Whole source schema differs");
    Family family=Family.fromCode(in.readUnsignedByte());
    long features = in.readLong(), coordinates = in.readLong(), parts = in.readLong(), rings = in.readLong();
    int srid = in.readInt();
    if (in.readUnsignedByte() != 1) throw new IOException("Source feature IDs must remain absent");
    return new Header(family, features, coordinates, parts, rings, srid, HexFormat.of().formatHex(exact(in,32)),
        HexFormat.of().formatHex(exact(in,32)), HexFormat.of().formatHex(exact(in,32)), HexFormat.of().formatHex(exact(in,32)));
  }
  private static void header(DataOutputStream out, Header h) throws IOException {
    out.write(MAGIC); out.writeInt(1); out.writeByte(h.family.code()); out.writeLong(h.features); out.writeLong(h.coordinates);
    out.writeLong(h.parts); out.writeLong(h.rings); out.writeInt(h.srid); out.writeByte(1);
    for (var digest : List.of(h.fgbSha256,h.derivationSha256,h.sourceProofSha256,h.familyDefinitionSha256)) out.write(HexFormat.of().parseHex(digest));
  }
  private static void sameFile(BasicFileAttributes before, BasicFileAttributes after) throws IOException {
    if (!Objects.equals(before.fileKey(),after.fileKey()) || before.size() != after.size() ||
        !before.lastModifiedTime().equals(after.lastModifiedTime())) throw new IOException("Bound source identity changed");
  }
  public static Totals read(Path path, String expectedTransportSha256, Header expected, Admission admission,
                            Visitor visitor) throws Exception {
    enabled(); sha(expectedTransportSha256); admitted(expected, admission); Objects.requireNonNull(visitor);
    var before = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    if (!before.isRegularFile() || before.isSymbolicLink() || before.size() > admission.maximumBytes)
      throw new IOException("Bound ordinary finite source transport required");
    try (var channel = FileChannel.open(path, StandardOpenOption.READ)) {
      // Verify the entire admitted transport through this same opened handle BEFORE
      // publishing a header or feature to any production-stage consumer.
      var digest = MessageDigest.getInstance("SHA-256"); ByteBuffer buffer = ByteBuffer.allocate(1024 * 1024);
      while (channel.read(buffer) != -1) { buffer.flip(); digest.update(buffer); buffer.clear(); }
      if (!HexFormat.of().formatHex(digest.digest()).equals(expectedTransportSha256)) throw new IOException("Whole source transport hash differs");
      channel.position(0);
      var payload = MessageDigest.getInstance("SHA-256");
      var wholeReadDigest=MessageDigest.getInstance("SHA-256");
      var wholeRead=new DigestInputStream(new BufferedInputStream(Channels.newInputStream(channel),1024*1024),wholeReadDigest);
      var hashed = new DigestInputStream(wholeRead,payload);
      var in = new DataInputStream(hashed); Header h = header(in);
      if (!h.equals(expected)) throw new IOException("Actual complete original source binding differs");
      visitor.begin(h); long coordinates=0, parts=0, rings=0, maximum=0, previousOffset=-1;
      for (long sequence=0; sequence<h.features; sequence++) {
        Location location = new Location(in.readLong(),in.readLong(),in.readInt());
        if (location.readSequence != sequence || location.originalFgbByteOffset <= previousOffset || in.readUnsignedByte()!=0)
          throw new IOException("Actual original read sequence/location/ID absence differs");
        previousOffset=location.originalFgbByteOffset;
        int present=in.readUnsignedByte();if(present>1)throw new IOException("Actual property presence flag differs");
        byte[] properties=exact(in,count(in,65536));
        if (count(in,2)!=h.family.names.size()) throw new IOException("Complete original properties required");
        var attrs=new ArrayList<Attribute>(h.family.names.size());
        for (int a=0;a<h.family.names.size();a++) {
          String name=text(in); int tag=in.readUnsignedByte(); Carrier carrier; Object value;
          if (tag==0) { carrier=Carrier.STRING; value=text(in); }
          else if (tag==1) { carrier=Carrier.INT32; value=in.readInt(); }
          else if (tag==2) { carrier=Carrier.BOOL; int b=in.readUnsignedByte(); if(b>1)throw new IOException("Typed boolean differs"); value=b==1; }
          else throw new IOException("Original property type differs");
          attrs.add(new Attribute(name,carrier,value));
        }
        int np=count(in,admission.maximumParts); if(np==0)throw new IOException("Whole source parts absent");
        var polygonParts=new ArrayList<PolygonPart>(np); long featureCoordinates=0; int featureRings=0;
        for(int p=0;p<np;p++) {
          int nr=count(in,admission.maximumRings); featureRings=Math.addExact(featureRings,nr);
          if(nr==0||featureRings>admission.maximumRings)throw new IOException("Whole source ring budget differs");
          var polygonRings=new ArrayList<Ring>(nr);
          for(int r=0;r<nr;r++) {
            int n=count(in,admission.maximumFeatureCoordinates); featureCoordinates=Math.addExact(featureCoordinates,n);
            if(n<4||featureCoordinates>admission.maximumFeatureCoordinates||coordinates+featureCoordinates>h.coordinates)
              throw new IOException("Whole source coordinate budget differs");
            var positions=new ArrayList<Position>(n);
            for(int point=0;point<n;point++)positions.add(new Position(in.readLong(),in.readLong()));
            polygonRings.add(new Ring(positions));
          }
          polygonParts.add(new PolygonPart(polygonRings));
        }
        coordinates=Math.addExact(coordinates,featureCoordinates); parts=Math.addExact(parts,np);
        rings=Math.addExact(rings,featureRings); maximum=Math.max(maximum,featureCoordinates);
        if(parts>h.parts||rings>h.rings)throw new IOException("Whole source part/ring totals exceeded");
        visitor.feature(new Row(location,present==1,properties,new SourceFeature(h.family,sequence,attrs,polygonParts)));
      }
      String payloadSha=HexFormat.of().formatHex(payload.digest()); hashed.on(false);
      if(!payloadSha.equals(HexFormat.of().formatHex(exact(in,32)))||in.read()!=-1||coordinates!=h.coordinates||parts!=h.parts||rings!=h.rings)
        throw new IOException("Whole source footer/EOF/coordinate/part/ring conservation differs");
      if(!HexFormat.of().formatHex(wholeReadDigest.digest()).equals(expectedTransportSha256))throw new IOException("Every actually consumed transport byte differs from bound source");
      var totals=new Totals(h,h.features,coordinates,parts,rings,maximum,payloadSha);
      sameFile(before,Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS));
      visitor.complete(totals); return totals;
    }
  }

  /** Streaming typed output carrier, published only by complete() after exact totals. */
  public static final class Writer implements Visitor, AutoCloseable {
    private final Admission admission;
    private final FileChannel channel;
    private final MessageDigest digest;
    private final DigestOutputStream hashed;
    private final DataOutputStream out;
    private Header header;
    private long features,coordinates,parts,rings,previousOffset=-1;
    private boolean complete;
    public Writer(Path path,Admission admission) throws Exception {
      enabled(); this.admission=admission; channel=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
      digest=MessageDigest.getInstance("SHA-256");hashed=new DigestOutputStream(new BufferedOutputStream(Channels.newOutputStream(channel),1024*1024),digest);out=new DataOutputStream(hashed);
    }
    @Override public void begin(Header value) throws Exception {
      if(header!=null)throw new IOException("Source writer already started");admitted(value,admission);header=value;header(out,value);
    }
    @Override public void feature(Row row) throws Exception {
      if(header==null||complete||features>=header.features||row.location.readSequence!=features||row.location.originalFgbByteOffset<=previousOffset||row.feature.family()!=header.family)
        throw new IOException("Source writer sequence differs");
      previousOffset=row.location.originalFgbByteOffset;
      out.writeLong(row.location.readSequence);out.writeLong(row.location.originalFgbByteOffset);out.writeInt(row.location.originalFgbBufferBytes);out.writeByte(0);out.writeByte(row.originalPropertyVectorPresent?1:0);
      byte[] raw=row.originalPropertyBytes();out.writeInt(raw.length);out.write(raw);out.writeInt(row.feature.attributes().size());
      for(var attr:row.feature.attributes()) {
        text(out,attr.name());out.writeByte(attr.carrier().ordinal());
        if(attr.carrier()==Carrier.STRING)text(out,(String)attr.value());
        else if(attr.carrier()==Carrier.INT32)out.writeInt((Integer)attr.value());else out.writeBoolean((Boolean)attr.value());
      }
      var source=row.feature.parts();out.writeInt(source.size());long featureCoordinates=0,featureRings=0;
      if(source.size()>admission.maximumParts)throw new IOException("Whole source part budget exceeded");
      for(var part:source) {
        out.writeInt(part.rings().size());featureRings=Math.addExact(featureRings,part.rings().size());
        if(featureRings>admission.maximumRings)throw new IOException("Whole source ring budget exceeded");
        for(var ring:part.rings()) {
          out.writeInt(ring.positions().size());featureCoordinates=Math.addExact(featureCoordinates,ring.positions().size());
          if(featureCoordinates>admission.maximumFeatureCoordinates)throw new IOException("Whole feature coordinate budget exceeded");
          for(var point:ring.positions()){out.writeLong(point.longitudeBits());out.writeLong(point.latitudeBits());}
        }
      }
      features++;coordinates=Math.addExact(coordinates,featureCoordinates);parts=Math.addExact(parts,source.size());rings=Math.addExact(rings,featureRings);
      if(coordinates>header.coordinates||parts>header.parts||rings>header.rings||channel.position()>admission.maximumBytes-32)
        throw new IOException("Whole source output budget exceeded");
    }
    @Override public void complete(Totals totals) throws Exception {
      if(complete||header==null||!header.equals(totals.header)||features!=header.features||coordinates!=header.coordinates||parts!=header.parts||rings!=header.rings)
        throw new IOException("Whole source output totals differ");
      out.flush();String actual=HexFormat.of().formatHex(digest.digest());
      if(!actual.equals(totals.payloadSha256))throw new IOException("Typed source output differs from actual input payload");
      hashed.on(false);out.write(HexFormat.of().parseHex(actual));out.flush();channel.force(true);
      if(channel.position()>admission.maximumBytes)throw new IOException("Whole source final byte budget exceeded");complete=true;
    }
    @Override public void close() throws IOException {out.close();}
  }
}
