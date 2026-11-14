package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.*;

/** Explicit default-off original source-reader transport. No renderer/source-ID inference. */
public final class RawWaterSourceReadAdapterV1 {
  public static final String ENABLE_PROPERTY="rbt.raw_water_source_read_adapter_v1";
  private static final byte[] MAGIC="RBTNEGS1".getBytes(StandardCharsets.US_ASCII);
  private RawWaterSourceReadAdapterV1() {}
  public record Snapshot(String fgbSha256,String computedSourceSha256,int srid,
                         boolean sourceFeatureIdsAbsent,long coordinates,List<SourceFeature> features) {
    public Snapshot {
      features=List.copyOf(features);
      if(!fgbSha256.matches("[0-9a-f]{64}")||!computedSourceSha256.matches("[0-9a-f]{64}")||srid!=4326||!sourceFeatureIdsAbsent||coordinates<4||features.isEmpty())throw new IllegalArgumentException("Complete source identity/CRS/ID absence required");
      long actual=0;int sequence=0;
      for(var feature:features){if(feature.originalReadSequence()!=sequence++)throw new IllegalArgumentException("Actual complete source read sequence required");for(var part:feature.parts())for(var ring:part.rings())actual=Math.addExact(actual,ring.positions().size());}
      if(actual!=coordinates||actual>2_000_000||features.size()>10000)throw new IllegalArgumentException("Whole source coordinate/count conservation required");
    }
  }
  private static int bounded(DataInputStream in,int maximum)throws IOException {
    int value=in.readInt();if(value<0||value>maximum)throw new IOException("Complete source count exceeds budget");return value;
  }
  private static String text(DataInputStream in)throws IOException {
    int size=bounded(in,16384);byte[] raw=in.readNBytes(size);if(raw.length!=size)throw new EOFException("Source UTF8 truncated");
    return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(raw)).toString();
  }
  private static void text(DataOutputStream out,String value)throws IOException {byte[] raw=value.getBytes(StandardCharsets.UTF_8);if(raw.length>16384)throw new IOException("Source UTF8 budget exceeded");out.writeInt(raw.length);out.write(raw);}
  public static Snapshot read(Path path,String expectedFgbSha256,String expectedComputedSha256,int expectedSources,long maximumCoordinates)throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY)||Files.size(path)>64L*1024*1024||maximumCoordinates<4||maximumCoordinates>2_000_000)throw new IllegalArgumentException("Explicit admitted source reader required");
    byte[] raw=Files.readAllBytes(path);if(raw.length<124)throw new IOException("Full source transport truncated");
    int length=raw.length-32;byte[] digest=MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(raw,length));
    if(!MessageDigest.isEqual(digest,Arrays.copyOfRange(raw,length,raw.length)))throw new IOException("Full source payload footer differs");
    try(var in=new DataInputStream(new ByteArrayInputStream(raw,0,length))) {
      if(!Arrays.equals(in.readNBytes(8),MAGIC)||in.readInt()!=1)throw new IOException("Source transport schema differs");
      int count=bounded(in,10000);long coordinates=in.readLong();int srid=in.readInt();String fgb=HexFormat.of().formatHex(in.readNBytes(32)),computed=HexFormat.of().formatHex(in.readNBytes(32));
      if(count!=expectedSources||coordinates>maximumCoordinates||coordinates<4||srid!=4326||!fgb.equals(expectedFgbSha256)||!computed.equals(expectedComputedSha256))throw new IOException("Complete original source binding differs");
      var features=new ArrayList<SourceFeature>();long actual=0;
      for(int index=0;index<count;index++) {
        long sequence=in.readLong();if(sequence!=index||in.readUnsignedByte()!=0)throw new IOException("Observed source sequence/actual ID absence differs");
        if(bounded(in,3)!=3)throw new IOException("All source attributes required");var attrs=new ArrayList<Attribute>();
        for(int a=0;a<3;a++) {String name=text(in);int tag=in.readUnsignedByte();Carrier carrier;Object value;
          if(tag==0){carrier=Carrier.STRING;value=text(in);}else if(tag==1){carrier=Carrier.INT32;value=in.readInt();}else if(tag==2){carrier=Carrier.BOOL;int b=in.readUnsignedByte();if(b>1)throw new IOException("Bool differs");value=b==1;}else throw new IOException("Unknown source carrier");
          attrs.add(new Attribute(name,carrier,value));
        }
        int n=bounded(in,100000);if(n==0)throw new IOException("Complete source parts required");var parts=new ArrayList<PolygonPart>();
        for(int part=0;part<n;part++){int nr=bounded(in,100000);if(nr==0)throw new IOException("Complete rings required");var rings=new ArrayList<Ring>();
          for(int r=0;r<nr;r++){int np=bounded(in,1_000_000);actual=Math.addExact(actual,np);if(np<4||actual>maximumCoordinates)throw new IOException("Whole source coordinate budget exceeded");var positions=new ArrayList<Position>();for(int p=0;p<np;p++)positions.add(new Position(in.readLong(),in.readLong()));rings.add(new Ring(positions));}
          parts.add(new PolygonPart(rings));
        }
        features.add(new SourceFeature(sequence,attrs,parts));
      }
      if(in.read()!=-1||actual!=coordinates)throw new IOException("Complete source EOF/coordinate conservation differs");
      return new Snapshot(fgb,computed,srid,true,coordinates,features);
    }
  }
  public static void write(Snapshot source,Path output)throws Exception {
    if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalArgumentException("Default-off reader required");
    var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)) {
      out.write(MAGIC);out.writeInt(1);out.writeInt(source.features.size());out.writeLong(source.coordinates);out.writeInt(source.srid);out.write(HexFormat.of().parseHex(source.fgbSha256));out.write(HexFormat.of().parseHex(source.computedSourceSha256));
      for(var feature:source.features){out.writeLong(feature.originalReadSequence());out.writeByte(0);out.writeInt(feature.attributes().size());
        for(var attr:feature.attributes()){text(out,attr.name());out.writeByte(attr.carrier().ordinal());if(attr.carrier()==Carrier.STRING)text(out,(String)attr.value());else if(attr.carrier()==Carrier.INT32)out.writeInt((Integer)attr.value());else out.writeBoolean((Boolean)attr.value());}
        out.writeInt(feature.parts().size());for(var part:feature.parts()){out.writeInt(part.rings().size());for(var ring:part.rings()){out.writeInt(ring.positions().size());for(var point:ring.positions()){out.writeLong(point.longitudeBits());out.writeLong(point.latitudeBits());}}}
      }
    }
    byte[] body=bytes.toByteArray(),digest=MessageDigest.getInstance("SHA-256").digest(body);
    try(var out=Files.newOutputStream(output,StandardOpenOption.CREATE_NEW)){out.write(body);out.write(digest);}
    try(var channel=java.nio.channels.FileChannel.open(output,StandardOpenOption.WRITE)){channel.force(true);}
  }
}
