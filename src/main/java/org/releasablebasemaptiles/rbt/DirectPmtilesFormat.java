package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.GZIPOutputStream;

/** PMTiles v3 representation used by the bounded family writer. */
final class DirectPmtilesFormat {
  static final int HEADER=127, PREFIX=16384, MAX_TILE=128<<20;
  private static final ObjectMapper JSON=new ObjectMapper();
  record Entry(long id,long offset,int length,int run) {}
  record Metadata(byte[] compressed,int west,int south,int east,int north,int lon,int lat,int zoom) {}

  static long id(int z,int x,int tms) throws IOException {
    if(z<0 || z>13 || x<0 || tms<0 || x>=1<<z || tms>=1<<z)throw new IOException("Invalid RBT TMS address");
    int side=1<<z, y=side-1-tms;
    long offset=((1L<<(2*z))-1)/3;
    for(int scale=side/2;scale>0;scale/=2){
      int rx=(x & scale)==0?0:1, ry=(y & scale)==0?0:1;
      offset+=(long)scale*scale*((3*rx)^ry);
      if(ry==0){
        if(rx==1){ x=scale-1-x; y=scale-1-y; }
        int old=x; x=y; y=old;
      }
    }
    return offset;
  }
  static byte[] gzip(byte[] bytes) throws IOException {
    var out=new ByteArrayOutputStream();
    try(var gz=new GZIPOutputStream(out)){gz.write(bytes);}
    return out.toByteArray();
  }
  private static void varint(OutputStream out,long n) throws IOException {
    if(n<0)throw new IOException("Negative PMTiles directory value");
    while(n>=128){out.write((int)(n&127)|128); n>>>=7;}
    out.write((int)n);
  }
  static byte[] directory(List<Entry> entries) throws IOException {
    var out=new ByteArrayOutputStream();
    try(var gzip=new GZIPOutputStream(out)){
      var data=new BufferedOutputStream(gzip);
      varint(data,entries.size()); long last=0;
      for(var entry:entries){varint(data,entry.id()-last); last=entry.id();}
      for(var entry:entries)varint(data,entry.run());
      for(var entry:entries)varint(data,entry.length());
      long end=-1;
      for(var entry:entries){varint(data,entry.offset()==end?0:entry.offset()+1); end=entry.offset()+entry.length();}
      data.flush();
    }
    return out.toByteArray();
  }
  static Metadata metadata(JsonNode input,int minZoom,int maxZoom) throws IOException {
    if(!input.isObject() || !"pbf".equals(input.path("format").asText()))throw new IOException("Direct PMTiles requires PBF metadata");
    var json=JSON.createObjectNode();
    int west=-1800000000,south=-850000000,east=1800000000,north=850000000,lon=0,lat=0,zoom=0;
    for(var field:input.properties()){
      String key=field.getKey();
      String value=field.getValue().isTextual()?field.getValue().textValue():field.getValue().toString();
      switch(key){
        case "bounds" -> {
          String[] v=fields(value,4);
          west=coordinate(v[0],180); south=coordinate(v[1],90); east=coordinate(v[2],180); north=coordinate(v[3],90);
          if(east<=west || north<=south)throw new IOException("Invalid PMTiles bounds");
        }
        case "center" -> {
          String[] v=fields(value,3);lon=coordinate(v[0],180);lat=coordinate(v[1],90);
          try{zoom=Integer.parseInt(v[2].trim());}catch(NumberFormatException error){throw new IOException("Invalid PMTiles center zoom",error);}
          if(zoom<0 || zoom>30)throw new IOException("Invalid PMTiles center zoom");
        }
        case "json" -> {
          JsonNode nested=JSON.readTree(value);
          if(nested==null || !nested.isObject())throw new IOException("Invalid MBTiles JSON metadata");
          json.setAll((com.fasterxml.jackson.databind.node.ObjectNode)nested);
        }
        case "scheme" -> {}
        default -> json.put(key,value);
      }
    }
    if(zoom==0 && lon==0 && lat==0){zoom=minZoom;lon=(int)(((long)west+east)/2);lat=(int)(((long)south+north)/2);}
    zoom=Math.clamp(zoom,minZoom,maxZoom);
    byte[] metadata=JSON.writeValueAsBytes(json);
    if(metadata.length>1<<20)throw new IOException("Oversized merged archive metadata");
    return new Metadata(gzip(metadata),west,south,east,north,lon,lat,zoom);
  }
  private static String[] fields(String text,int count) throws IOException {
    String[] values=text.split(",",-1); if(values.length!=count)throw new IOException("Invalid coordinate metadata"); return values;
  }
  private static int coordinate(String text,int limit) throws IOException {
    try {
      double d=Double.parseDouble(text.trim());
      if(!Double.isFinite(d)||Math.abs(d)>limit)throw new IOException("Invalid coordinate in metadata");
      return (int)(d*10000000);
    } catch(NumberFormatException error){throw new IOException("Invalid coordinate metadata",error);}
  }
  static byte[] header(int rootLength,long metadataOffset,Metadata metadata,long leafOffset,long leafLength,long dataLength,
      long addressed,long entries,long contents,int minZoom,int maxZoom){
    var b=ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN);
    b.put("PMTiles".getBytes(StandardCharsets.US_ASCII)).put((byte)3);
    for(long value:new long[]{HEADER,rootLength,metadataOffset,metadata.compressed.length,leafOffset,leafLength,
        PREFIX,dataLength,addressed,entries,contents})b.putLong(value);
    b.put((byte)1).put((byte)2).put((byte)2).put((byte)1).put((byte)minZoom).put((byte)maxZoom);
    b.putInt(metadata.west).putInt(metadata.south).putInt(metadata.east).putInt(metadata.north)
      .put((byte)metadata.zoom).putInt(metadata.lon).putInt(metadata.lat);
    return b.array();
  }
}
