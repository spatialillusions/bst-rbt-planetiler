package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Default-off streaming original Imposm source boundary, before classification.
 * Physical id, osm_id and read sequence are separate provenance. No renderer,
 * projection, normalization, source selection or family routing is performed.
 */
public final class OriginalOsmWaterSourceV1 {
  public static final String ENABLE_PROPERTY="rbt.original_osm_water_source_v1";
  private static final byte[] MAGIC={'P','G','C','O','P','Y','\n',(byte)255,'\r','\n',0};
  private OriginalOsmWaterSourceV1() {}
  public record Limits(long maximumRows,long maximumCoordinates,int maximumFieldBytes,int maximumRowCoordinates,long maximumInputBytes) {
    public Limits {if(maximumRows<1||maximumCoordinates<1||maximumFieldBytes<16||maximumFieldBytes>32*1024*1024||maximumRowCoordinates<4||maximumRowCoordinates>2_000_000||maximumInputBytes<21)throw new IllegalArgumentException("Explicit finite whole-source budgets required");}
  }
  public record Header(boolean littleEndian,int kind,boolean hasSrid,int srid) {
    public Header {if((kind!=3&&kind!=6)||srid!=4326)throw new IllegalArgumentException("Original two-dimensional polygon SRID4326 required");}
  }
  public static final class Ring {
    private final long[] axes;
    public Ring(long[] axes){if(axes.length<8||(axes.length&1)!=0)throw new IllegalArgumentException("Whole original ring required");this.axes=axes.clone();for(long bits:this.axes)if(!Double.isFinite(Double.longBitsToDouble(bits)))throw new IllegalArgumentException("Original finite binary64 axis required");}
    public int size(){return axes.length/2;}
    public long longitudeBits(int position){return axes[Math.multiplyExact(position,2)];}
    public long latitudeBits(int position){return axes[Math.addExact(Math.multiplyExact(position,2),1)];}
    public long[] copyAxes(){return axes.clone();}
  }
  public sealed interface Geometry permits Polygon,MultiPolygon {Header header();}
  public record Polygon(Header header,List<Ring> rings)implements Geometry {
    public Polygon {Objects.requireNonNull(header);rings=List.copyOf(rings);if(header.kind!=3||rings.isEmpty())throw new IllegalArgumentException("Exact nonempty original polygon required");}
  }
  public record MultiPolygon(Header header,List<Polygon> polygons)implements Geometry {
    public MultiPolygon {Objects.requireNonNull(header);polygons=List.copyOf(polygons);if(header.kind!=6||polygons.isEmpty())throw new IllegalArgumentException("Exact nonempty original multipart required");}
  }
  public record Tag(String key,String value){public Tag{Objects.requireNonNull(key);}}
  public record Source(long readSequence,long id,long osmId,String name,String nameEn,String sourceClass,String subclass,Boolean intermittent,Integer areaBits,List<Tag> tags,Geometry geometry) {
    public Source {if(readSequence<0)throw new IllegalArgumentException("Actual original read sequence required");if(tags!=null)tags=List.copyOf(tags);}
  }
  public record Summary(long rows,long coordinates,long parts,long rings,long polygonSources,long multiPolygonSources,long hstoreEntries,List<Long> nullCounts,String typedAttributesSha256,String coordinateAxesSha256,String geometryStructureSha256,String originalCopySha256,long originalCopyBytes) {
    public Summary {nullCounts=List.copyOf(nullCounts);}
  }
  private static String hex(MessageDigest digest){return HexFormat.of().formatHex(digest.digest());}
  private static MessageDigest sha()throws NoSuchAlgorithmException{return MessageDigest.getInstance("SHA-256");}
  private static String text(byte[] raw)throws CharacterCodingException {return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();}
  private static byte[] utf8(String value)throws CharacterCodingException {if(value==null)return null;ByteBuffer bytes=StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(value));byte[] raw=new byte[bytes.remaining()];bytes.get(raw);return raw;}
  private static int bounded(int value,int minimum,int maximum)throws IOException {if(value<minimum||value>maximum)throw new IOException("Complete source field/count budget exceeded");return value;}
  private static byte[] exact(DataInputStream in,int size)throws IOException {byte[] raw=in.readNBytes(size);if(raw.length!=size)throw new EOFException("Complete source field truncated");return raw;}
  private static byte[] scalar(long value,int size){ByteBuffer out=ByteBuffer.allocate(size);if(size==8)out.putLong(value);else out.putInt((int)value);return out.array();}
  private static List<Tag> tags(byte[] raw,int maximum)throws Exception {
    if(raw==null)return null;var tags=new ArrayList<Tag>();var seen=new HashSet<String>();
    try(var in=new DataInputStream(new ByteArrayInputStream(raw))){int count=bounded(in.readInt(),0,maximum/8);
      for(int i=0;i<count;i++){String key=text(exact(in,bounded(in.readInt(),0,maximum)));int n=in.readInt();String value=n==-1?null:text(exact(in,bounded(n,0,maximum)));if(!seen.add(key))throw new IOException("Actual hstore duplicate key is invalid");tags.add(new Tag(key,value));}
      if(in.read()!=-1)throw new IOException("Trailing original hstore bytes");
    }return List.copyOf(tags);
  }
  private static byte[] tags(List<Tag> tags)throws Exception {
    if(tags==null)return null;var raw=new ByteArrayOutputStream();try(var out=new DataOutputStream(raw)){out.writeInt(tags.size());for(var tag:tags){field(out,utf8(tag.key));field(out,utf8(tag.value));}}return raw.toByteArray();
  }
  private static final class GeometryReader {
    final ByteBuffer in;final Limits limits;long coordinates;
    GeometryReader(byte[] raw,Limits limits){in=ByteBuffer.wrap(raw);this.limits=limits;}
    Geometry read(boolean root)throws IOException {
      if(in.remaining()<5)throw new EOFException("Original EWKB header truncated");int endian=Byte.toUnsignedInt(in.get());if(endian>1)throw new IOException("Original EWKB byte order differs");in.order(endian==1?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);
      int encoded=in.getInt(),kind=encoded&0x1fffffff;boolean explicit=(encoded&0x20000000)!=0;
      if((encoded&0xc0000000)!=0||kind!=3&&kind!=6||root&&!explicit)throw new IOException("Unqualified original geometry axes/type/SRID");
      int srid=explicit?in.getInt():4326;Header header=new Header(endian==1,kind,explicit,srid);int count=bounded(in.getInt(),1,100000);
      if(kind==6){var polygons=new ArrayList<Polygon>();for(int i=0;i<count;i++){Geometry child=read(false);if(!(child instanceof Polygon polygon))throw new IOException("Actual MultiPolygon child differs");polygons.add(polygon);}return new MultiPolygon(header,polygons);}
      var rings=new ArrayList<Ring>();for(int r=0;r<count;r++){int points=bounded(in.getInt(),4,limits.maximumRowCoordinates);coordinates=Math.addExact(coordinates,points);if(coordinates>limits.maximumRowCoordinates||(long)points*16>in.remaining())throw new IOException("Whole original geometry coordinate budget/truncation differs");long[] axes=new long[points*2];for(int p=0;p<axes.length;p++)axes[p]=in.getLong();rings.add(new Ring(axes));}return new Polygon(header,rings);
    }
  }
  private static Geometry geometry(byte[] raw,Limits limits)throws IOException {
    if(raw==null)return null;var reader=new GeometryReader(raw,limits);try{Geometry geometry=reader.read(true);if(reader.in.hasRemaining())throw new IOException("Trailing original EWKB bytes");return geometry;}catch(BufferUnderflowException error){throw new EOFException("Original EWKB truncated");}
  }
  private static void integer(DataOutputStream out,int value,boolean little)throws IOException {out.writeInt(little?Integer.reverseBytes(value):value);}
  private static void longBits(DataOutputStream out,long value,boolean little)throws IOException {out.writeLong(little?Long.reverseBytes(value):value);}
  private static void geometry(DataOutputStream out,Geometry geometry)throws IOException {
    Header h=geometry.header();out.write(h.littleEndian?1:0);integer(out,h.kind|(h.hasSrid?0x20000000:0),h.littleEndian);if(h.hasSrid)integer(out,h.srid,h.littleEndian);
    if(geometry instanceof MultiPolygon multi){integer(out,multi.polygons.size(),h.littleEndian);for(var polygon:multi.polygons)geometry(out,polygon);}
    else if(geometry instanceof Polygon polygon){integer(out,polygon.rings.size(),h.littleEndian);for(var ring:polygon.rings){integer(out,ring.size(),h.littleEndian);for(int i=0;i<ring.size();i++){longBits(out,ring.longitudeBits(i),h.littleEndian);longBits(out,ring.latitudeBits(i),h.littleEndian);}}}
  }
  private static byte[] geometry(Geometry geometry)throws IOException {if(geometry==null)return null;var raw=new ByteArrayOutputStream();try(var out=new DataOutputStream(raw)){geometry(out,geometry);}return raw.toByteArray();}
  private static byte[][] fields(Source source)throws Exception {return new byte[][]{scalar(source.id,8),scalar(source.osmId,8),utf8(source.name),utf8(source.nameEn),utf8(source.sourceClass),utf8(source.subclass),source.intermittent==null?null:new byte[]{(byte)(source.intermittent?1:0)},source.areaBits==null?null:scalar(source.areaBits,4),tags(source.tags),geometry(source.geometry)};}
  private static void field(DataOutputStream out,byte[] raw)throws IOException {out.writeInt(raw==null?-1:raw.length);if(raw!=null)out.write(raw);}
  private static String string(byte[] raw)throws Exception{return raw==null?null:text(raw);}
  private static long id(byte[] raw)throws IOException {if(raw==null||raw.length!=8)throw new IOException("Original bigint identity carrier differs");return ByteBuffer.wrap(raw).getLong();}
  private static Boolean bool(byte[] raw)throws IOException {if(raw==null)return null;if(raw.length!=1||raw[0]!=0&&raw[0]!=1)throw new IOException("Original bool carrier differs");return raw[0]==1;}
  private static Integer area(byte[] raw)throws IOException {if(raw==null)return null;if(raw.length!=4)throw new IOException("Original float4 raw bits differ");return ByteBuffer.wrap(raw).getInt();}
  private static final class Counted extends FilterInputStream {long count;Counted(InputStream in){super(in);}@Override public int read()throws IOException{int value=super.read();if(value!=-1)count++;return value;}@Override public int read(byte[] raw,int off,int n)throws IOException{int got=in.read(raw,off,n);if(got>0)count+=got;return got;}}
  public static final class Cursor implements AutoCloseable {
    private final Limits limits;private final long expectedRows;private final String expectedSha;private final Counted counted;private final DataInputStream in;
    private final MessageDigest inputHash,attributes=sha(),axes=sha(),structure=sha();
    private final DataOutputStream attrOut=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),attributes));
    private final DataOutputStream axesOut=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),axes));
    private final DataOutputStream structureOut=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),structure));
    private final long[] nulls=new long[10];private long rows,coordinates,parts,rings,polygons,multis,entries;private Summary result;
    public Cursor(Path path,String expectedSha,long expectedRows,Limits limits)throws Exception {
      if(!Boolean.getBoolean(ENABLE_PROPERTY)||!expectedSha.matches("[0-9a-f]{64}")||expectedRows<1||expectedRows>limits.maximumRows||Files.size(path)>limits.maximumInputBytes)throw new IllegalArgumentException("Default-off complete admitted original source required");
      this.limits=limits;this.expectedSha=expectedSha;this.expectedRows=expectedRows;inputHash=sha();counted=new Counted(new DigestInputStream(new BufferedInputStream(Files.newInputStream(path),1024*1024),inputHash));in=new DataInputStream(counted);
      try{if(!Arrays.equals(exact(in,11),MAGIC)||in.readInt()!=0||in.readInt()!=0)throw new IOException("Original COPY flags/header differ");}catch(Exception error){in.close();throw error;}
    }
    private void measure(Geometry geometry)throws IOException {
      Header h=geometry.header();structureOut.writeBoolean(h.littleEndian);structureOut.writeInt(h.kind);structureOut.writeBoolean(h.hasSrid);structureOut.writeInt(h.srid);
      if(geometry instanceof MultiPolygon multi){structureOut.writeInt(multi.polygons.size());for(var polygon:multi.polygons)measure(polygon);}
      else if(geometry instanceof Polygon polygon){parts++;structureOut.writeInt(polygon.rings.size());for(var ring:polygon.rings){rings++;coordinates=Math.addExact(coordinates,ring.size());if(coordinates>limits.maximumCoordinates)throw new IOException("Complete source coordinate budget exceeded");structureOut.writeInt(ring.size());for(int p=0;p<ring.size();p++){axesOut.writeLong(ring.longitudeBits(p));axesOut.writeLong(ring.latitudeBits(p));}}}
    }
    public Source next()throws Exception {
      if(result!=null)return null;int count=in.readShort();if(count==-1){if(rows!=expectedRows||in.read()!=-1||counted.count>limits.maximumInputBytes)throw new IOException("Complete source EOF/count/byte budget differs");String digest=hex(inputHash);if(!digest.equals(expectedSha))throw new IOException("Complete original source SHA differs");var nullable=new ArrayList<Long>();for(long n:nulls)nullable.add(n);result=new Summary(rows,coordinates,parts,rings,polygons,multis,entries,nullable,hex(attributes),hex(axes),hex(structure),digest,counted.count);return null;}
      if(count!=10||rows>=expectedRows||rows>=limits.maximumRows)throw new IOException("Whole original ten-field row/count differs");byte[][] raw=new byte[10][];
      for(int i=0;i<10;i++){int n=in.readInt();if(n==-1){nulls[i]++;raw[i]=null;}else raw[i]=exact(in,bounded(n,0,limits.maximumFieldBytes));}
      if(counted.count>limits.maximumInputBytes)throw new IOException("Whole source byte budget exceeded");var source=new Source(rows,id(raw[0]),id(raw[1]),string(raw[2]),string(raw[3]),string(raw[4]),string(raw[5]),bool(raw[6]),area(raw[7]),tags(raw[8],limits.maximumFieldBytes),geometry(raw[9],limits));
      byte[][] rebuilt=fields(source);attrOut.writeLong(rows);for(int i=0;i<9;i++){if(!Arrays.equals(raw[i],rebuilt[i]))throw new IOException("Typed original field reconstruction differs");field(attrOut,rebuilt[i]);}
      if(!Arrays.equals(raw[9],rebuilt[9]))throw new IOException("Typed whole original EWKB reconstruction differs");structureOut.writeLong(rows);structureOut.writeBoolean(source.geometry!=null);if(source.geometry instanceof Polygon)polygons++;if(source.geometry instanceof MultiPolygon)multis++;if(source.geometry!=null)measure(source.geometry);if(source.tags!=null)entries+=source.tags.size();rows++;return source;
    }
    public Summary summary(){if(result==null)throw new IllegalStateException("All original source rows and EOF must be consumed");return result;}
    @Override public void close()throws IOException{in.close();}
  }
  public static Summary writeTypedCopy(Cursor cursor,Path output,Limits limits)throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Original source API is default-off");long bytes=19,rows=0;
    try(cursor;var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(output,StandardOpenOption.CREATE_NEW),1024*1024))){out.write(MAGIC);out.writeInt(0);out.writeInt(0);
      for(Source source;(source=cursor.next())!=null;){if(source.readSequence!=rows++)throw new IOException("Original source read sequence changed");out.writeShort(10);bytes+=2;for(byte[] raw:fields(source)){if(raw!=null&&raw.length>limits.maximumFieldBytes)throw new IOException("Typed source field budget exceeded");bytes=Math.addExact(bytes,4+(raw==null?0:raw.length));if(bytes+2>limits.maximumInputBytes)throw new IOException("Whole typed source output budget exceeded");field(out,raw);}}out.writeShort(-1);
    }
    try(var channel=FileChannel.open(output,StandardOpenOption.WRITE)){channel.force(true);}if(Files.size(output)!=bytes+2)throw new IOException("Whole typed source output byte conservation differs");return cursor.summary();
  }
  public static String digest(Path path)throws Exception {MessageDigest digest=sha();try(var in=Files.newInputStream(path)){byte[] bytes=new byte[1024*1024];for(int n;(n=in.read(bytes))!=-1;)digest.update(bytes,0,n);}return hex(digest);}
}
