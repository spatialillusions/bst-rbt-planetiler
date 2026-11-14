package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.channels.FileChannel;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Default-off immutable classified-source boundary. No classifier, geometry
 * provider, source selection, rendering, ID inference or family routing.
 */
public final class ClassifiedWaterSourceV1 {
  public static final String ENABLE_PROPERTY="rbt.classified_water_source_v1";
  private static final byte[] MAGIC={'P','G','C','O','P','Y','\n',(byte)255,'\r','\n',0};
  private ClassifiedWaterSourceV1() {}
  public enum Stage { PERMANENT_PARTS,PERMANENT,SEASONAL }
  public enum Kind { LONG64,TEXT,FLOAT32_BITS,GEOMETRY }
  public record Column(String name,int oid,int typmod,String sqlType,Kind kind,boolean notNull) {
    public Column {Objects.requireNonNull(name);Objects.requireNonNull(sqlType);Objects.requireNonNull(kind);if(name.isEmpty()||oid<1)throw new IllegalArgumentException("Actual typed column metadata required");}
  }
  public record Limits(long maximumRows,long maximumCoordinates,int maximumFieldBytes,int maximumRowCoordinates,long maximumInputBytes) {
    public Limits {if(maximumRows<1||maximumCoordinates<1||maximumFieldBytes<16||maximumFieldBytes>32*1024*1024||maximumRowCoordinates<4||maximumRowCoordinates>2_000_000||maximumInputBytes<21)throw new IllegalArgumentException("Whole finite source budgets required");}
  }
  public record Binding(Stage stage,List<String> logicalRoles,String sourceSha256,String schemaSha256,String provenanceSha256,long rows,long coordinates,Limits limits) {
    public Binding {Objects.requireNonNull(stage);Objects.requireNonNull(limits);logicalRoles=List.copyOf(logicalRoles);sha(sourceSha256);sha(schemaSha256);sha(provenanceSha256);if(rows<1||rows>limits.maximumRows||coordinates<4||coordinates>limits.maximumCoordinates)throw new IllegalArgumentException("Whole input conservation/budget required");
      List<String> expected=stage==Stage.PERMANENT_PARTS?List.of("water.water_surface_parts"):stage==Stage.PERMANENT?List.of("water.water_surface"):List.of("water.inland_water_intermittent_parts","export.inland_water_intermittent_polygon");if(!logicalRoles.equals(expected))throw new IllegalArgumentException("Exact logical source roles required; storage alias is not stage identity");}
  }
  public record GeometryMetrics(int kind,int srid,long coordinates,long parts,long rings) {
    public GeometryMetrics {if((kind!=3&&kind!=6)||srid!=4326||coordinates<4||parts<1||rings<1)throw new IllegalArgumentException("Complete original 2D polygon metrics required");}
  }
  public static final class GeometryValue {
    private final byte[] ewkb;private final GeometryMetrics metrics;
    private GeometryValue(byte[] raw,GeometryMetrics metrics){ewkb=raw.clone();this.metrics=Objects.requireNonNull(metrics);}
    public byte[] copyEwkb(){return ewkb.clone();}
    public int bytes(){return ewkb.length;}
    public GeometryMetrics metrics(){return metrics;}
  }
  public record Cell(Kind kind,Object value) {
    public Cell {Objects.requireNonNull(kind);if(value!=null&&!(kind==Kind.LONG64&&value instanceof Long||kind==Kind.TEXT&&value instanceof String||kind==Kind.FLOAT32_BITS&&value instanceof Integer||kind==Kind.GEOMETRY&&value instanceof GeometryValue))throw new IllegalArgumentException("Immutable exact typed carrier required");}
    public boolean isNull(){return value==null;}
  }
  public record Row(long readSequence,List<Cell> fields) {public Row {fields=List.copyOf(fields);if(readSequence<0||fields.isEmpty())throw new IllegalArgumentException("Actual source sequence and complete fields required");}}
  public record Summary(long sources,long coordinates,long parts,long rings,long polygonSources,long multiPolygonSources,List<Long> nullCounts,String typedAttributesSha256,String coordinateAxesSha256,String geometryStructureSha256,String sourceSha256,long sourceBytes,String bindingSignatureSha256,int maximumFieldBytes,long maximumRowCoordinates) {public Summary{nullCounts=List.copyOf(nullCounts);}}
  private static void sha(String value){if(value==null||!value.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Exact lowercase SHA required");}
  private static MessageDigest digest()throws NoSuchAlgorithmException{return MessageDigest.getInstance("SHA-256");}
  private static String hex(MessageDigest digest){return HexFormat.of().formatHex(digest.digest());}
  private static int bounded(int n,int minimum,int maximum)throws IOException{if(n<minimum||n>maximum)throw new IOException("Whole field/count budget exceeded");return n;}
  private static byte[] exact(DataInputStream in,int n)throws IOException{byte[] raw=in.readNBytes(n);if(raw.length!=n)throw new EOFException("Whole source field truncated");return raw;}
  private static String text(byte[] raw)throws CharacterCodingException{return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();}
  private static byte[] utf8(String value)throws CharacterCodingException{var buffer=StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(java.nio.CharBuffer.wrap(value));byte[] raw=new byte[buffer.remaining()];buffer.get(raw);return raw;}
  private static void text(DataOutputStream out,String value)throws Exception{byte[] raw=utf8(value);out.writeInt(raw.length);out.write(raw);}
  public static String signature(Binding binding)throws Exception {
    MessageDigest hash=digest();try(var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),hash))){text(out,"classified-water-source-v1");text(out,binding.stage.name());text(out,binding.sourceSha256);text(out,binding.schemaSha256);text(out,binding.provenanceSha256);out.writeInt(binding.logicalRoles.size());for(String role:binding.logicalRoles)text(out,role);out.writeLong(binding.rows);out.writeLong(binding.coordinates);out.writeLong(binding.limits.maximumRows);out.writeLong(binding.limits.maximumCoordinates);out.writeInt(binding.limits.maximumFieldBytes);out.writeInt(binding.limits.maximumRowCoordinates);out.writeLong(binding.limits.maximumInputBytes);}return hex(hash);
  }
  public static List<Column> schema(Path file,Binding binding)throws Exception {
    if(!digest(file).equals(binding.schemaSha256))throw new IOException("Actual schema metadata SHA differs");var columns=new ArrayList<Column>();
    for(String line:Files.readAllLines(file,StandardCharsets.UTF_8)){String[] f=line.split("\t",-1);if(f.length!=6||!f[5].equals("0")&&!f[5].equals("1"))throw new IOException("Complete column carrier metadata required");columns.add(new Column(f[0],Integer.parseInt(f[1]),Integer.parseInt(f[2]),f[3],Kind.valueOf(f[4]),f[5].equals("1")));}
    List<String> names=binding.stage==Stage.PERMANENT_PARTS?List.of("osm_id","name","subclass","water_tag","area","geometry","intermittent"):binding.stage==Stage.PERMANENT?List.of("osm_id","name","subclass","water_type","intermittent","area","geometry"):List.of("osm_id","name","subclass","geometry","area","intermittent");
    if(!columns.stream().map(Column::name).toList().equals(names))throw new IOException("Exact original stage column order differs");
    for(var column:columns){boolean valid=column.kind==Kind.LONG64&&column.oid==20&&column.sqlType.equals("bigint")||column.kind==Kind.TEXT&&column.oid==25&&column.sqlType.equals("text")||column.kind==Kind.FLOAT32_BITS&&column.oid==700&&column.sqlType.equals("real")||column.kind==Kind.GEOMETRY&&column.oid==16391&&column.sqlType.startsWith("geometry(")&&column.sqlType.endsWith(",4326)");if(!valid)throw new IOException("Actual current original typed OID/carrier differs");}return List.copyOf(columns);
  }
  private static byte[] encode(Cell cell)throws Exception {
    if(cell.value==null)return null;if(cell.kind==Kind.LONG64)return ByteBuffer.allocate(8).putLong((Long)cell.value).array();if(cell.kind==Kind.TEXT)return utf8((String)cell.value);if(cell.kind==Kind.FLOAT32_BITS)return ByteBuffer.allocate(4).putInt((Integer)cell.value).array();return ((GeometryValue)cell.value).copyEwkb();
  }
  private static void field(DataOutputStream out,byte[] raw)throws IOException{out.writeInt(raw==null?-1:raw.length);if(raw!=null)out.write(raw);}
  private static final class GeometryScanner {
    final ByteBuffer in;final Binding binding;final DataOutputStream axes,structure;long coordinates,parts,rings;int rootKind;
    GeometryScanner(byte[] raw,Binding binding,DataOutputStream axes,DataOutputStream structure){in=ByteBuffer.wrap(raw);this.binding=binding;this.axes=axes;this.structure=structure;}
    int node(boolean root)throws IOException {
      if(in.remaining()<5)throw new EOFException("Whole EWKB header truncated");int endian=Byte.toUnsignedInt(in.get());if(endian>1)throw new IOException("EWKB byte order differs");in.order(endian==1?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);int encoded=in.getInt(),kind=encoded&0x1fffffff;boolean sridPresent=(encoded&0x20000000)!=0;
      if((encoded&0xc0000000)!=0||kind!=3&&kind!=6||root&&!sridPresent)throw new IOException("Actual 2D EWKB polygon/SRID carrier differs");int srid=sridPresent?in.getInt():4326;if(srid!=4326)throw new IOException("Source CRS differs");int n=bounded(in.getInt(),1,100000);structure.writeBoolean(endian==1);structure.writeInt(kind);structure.writeBoolean(sridPresent);structure.writeInt(srid);structure.writeInt(n);
      if(root){rootKind=kind;if(binding.stage==Stage.SEASONAL&&kind!=3)throw new IOException("Actual seasonal Polygon typmod differs");}
      if(kind==6){for(int p=0;p<n;p++)if(node(false)!=3)throw new IOException("Actual MultiPolygon child differs");}
      else{parts++;for(int r=0;r<n;r++){int points=bounded(in.getInt(),4,binding.limits.maximumRowCoordinates);coordinates=Math.addExact(coordinates,points);rings++;if(coordinates>binding.limits.maximumRowCoordinates||(long)points*16>in.remaining())throw new IOException("Whole source ring/coordinate budget exceeded");structure.writeInt(points);for(int p=0;p<points;p++){long x=in.getLong(),y=in.getLong();if(!Double.isFinite(Double.longBitsToDouble(x))||!Double.isFinite(Double.longBitsToDouble(y)))throw new IOException("Actual finite binary64 coordinates required");axes.writeLong(x);axes.writeLong(y);}}}return kind;
    }
    GeometryMetrics scan()throws IOException{try{node(true);}catch(BufferUnderflowException error){throw new EOFException("Actual EWKB truncated");}if(in.hasRemaining())throw new IOException("Actual EWKB trailing bytes");return new GeometryMetrics(rootKind,4326,coordinates,parts,rings);}
  }
  private static final class Counted extends FilterInputStream {long count;Counted(InputStream in){super(in);}@Override public int read()throws IOException{int n=in.read();if(n!=-1)count++;return n;}@Override public int read(byte[] raw,int off,int n)throws IOException{int got=in.read(raw,off,n);if(got>0)count+=got;return got;}}
  public static final class Cursor implements AutoCloseable {
    final Binding binding;final List<Column> columns;final Counted counted;final DataInputStream in;final MessageDigest sourceHash=digest(),attributes=digest(),axes=digest(),structure=digest();
    final DataOutputStream attrOut=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),attributes)),axesOut=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),axes)),structureOut=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),structure));
    final long[] nulls;long rows,coordinates,parts,rings,polygons,multis,maxRow;int maxField;Summary result;
    public Cursor(Path path,Path schema,Binding binding)throws Exception {
      if(!Boolean.getBoolean(ENABLE_PROPERTY)||Files.size(path)>binding.limits.maximumInputBytes)throw new IllegalStateException("Default-off whole admitted classified source required");this.binding=binding;columns=schema(schema,binding);nulls=new long[columns.size()];counted=new Counted(new DigestInputStream(new BufferedInputStream(Files.newInputStream(path),1024*1024),sourceHash));in=new DataInputStream(counted);
      try{if(!Arrays.equals(exact(in,11),MAGIC)||in.readInt()!=0||in.readInt()!=0)throw new IOException("Actual COPY header/flags differ");}catch(Exception error){in.close();throw error;}
    }
    public Row next()throws Exception {
      if(result!=null)return null;int fields=in.readShort();if(fields==-1){if(rows!=binding.rows||coordinates!=binding.coordinates||in.read()!=-1||counted.count>binding.limits.maximumInputBytes)throw new IOException("Whole source EOF/coordinate/count budget differs");String sha=hex(sourceHash);if(!sha.equals(binding.sourceSha256))throw new IOException("Actual complete source SHA differs");var counts=new ArrayList<Long>();for(long n:nulls)counts.add(n);result=new Summary(rows,coordinates,parts,rings,polygons,multis,counts,hex(attributes),hex(axes),hex(structure),sha,counted.count,signature(binding),maxField,maxRow);return null;}
      if(fields!=columns.size()||rows>=binding.rows||rows>=binding.limits.maximumRows)throw new IOException("Complete row/column count differs");var values=new ArrayList<Cell>();attrOut.writeLong(rows);structureOut.writeLong(rows);
      for(int i=0;i<fields;i++){var column=columns.get(i);int n=in.readInt();byte[] raw=n==-1?null:exact(in,bounded(n,0,binding.limits.maximumFieldBytes));Object value=null;if(raw==null){nulls[i]++;if(column.notNull)throw new IOException("Original not-null source carrier differs");}else{maxField=Math.max(maxField,raw.length);if(column.kind==Kind.LONG64){if(raw.length!=8)throw new IOException("Bigint carrier differs");value=ByteBuffer.wrap(raw).getLong();}else if(column.kind==Kind.TEXT)value=text(raw);else if(column.kind==Kind.FLOAT32_BITS){if(raw.length!=4)throw new IOException("Raw float32 carrier differs");value=ByteBuffer.wrap(raw).getInt();}}
        if(column.kind==Kind.GEOMETRY){structureOut.writeBoolean(raw!=null);if(raw!=null){var metrics=new GeometryScanner(raw,binding,axesOut,structureOut).scan();value=new GeometryValue(raw,metrics);coordinates=Math.addExact(coordinates,metrics.coordinates);parts=Math.addExact(parts,metrics.parts);rings=Math.addExact(rings,metrics.rings);if(metrics.kind==3)polygons++;else multis++;maxRow=Math.max(maxRow,metrics.coordinates);if(coordinates>binding.limits.maximumCoordinates)throw new IOException("Whole coordinate budget exceeded");}}
        Cell cell=new Cell(column.kind,value);byte[] rebuilt=encode(cell);if(!Arrays.equals(raw,rebuilt))throw new IOException("Actual typed field reconstruction differs");if(column.kind!=Kind.GEOMETRY)field(attrOut,rebuilt);values.add(cell);
      }
      if(counted.count>binding.limits.maximumInputBytes)throw new IOException("Whole source bytes exceed budget");return new Row(rows++,values);
    }
    public Summary summary(){if(result==null)throw new IllegalStateException("Consume complete source/EOF before using signature");return result;}
    @Override public void close()throws IOException{in.close();}
  }
  public static Summary writeTypedCopy(Cursor cursor,Path output)throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Classified source stage is default-off");long rows=0,bytes=19;try(cursor;var out=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(output,StandardOpenOption.CREATE_NEW),1024*1024))){out.write(MAGIC);out.writeInt(0);out.writeInt(0);for(Row row;(row=cursor.next())!=null;){if(row.readSequence!=rows++)throw new IOException("Actual source read sequence changed");out.writeShort(row.fields.size());bytes+=2;for(Cell cell:row.fields){byte[] raw=encode(cell);bytes=Math.addExact(bytes,4+(raw==null?0:raw.length));if(bytes+2>cursor.binding.limits.maximumInputBytes)throw new IOException("Whole output budget exceeded");field(out,raw);}}out.writeShort(-1);}
    try(var channel=FileChannel.open(output,StandardOpenOption.WRITE)){channel.force(true);}if(Files.size(output)!=bytes+2)throw new IOException("Whole typed output byte conservation differs");return cursor.summary();
  }
  public static String digest(Path path)throws Exception {MessageDigest hash=digest();try(var in=Files.newInputStream(path)){byte[] raw=new byte[1024*1024];for(int n;(n=in.read(raw))!=-1;)hash.update(raw,0,n);}return hex(hash);}
}
