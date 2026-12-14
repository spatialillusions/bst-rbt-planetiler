package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.core.JsonParser;
import java.io.*;
import java.nio.*;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.GZIPInputStream;
import static org.releasablebasemaptiles.rbt.DirectPmtilesFormat.*;

/** Bounded reader for checking this producer's clustered MVT output and looking up individual addresses. */
final class DirectPmtilesReader implements AutoCloseable {
  private static final long TILE_ID_LIMIT=((1L<<28)-1)/3;
  private static final ObjectMapper METADATA_JSON = new ObjectMapper()
    .enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private final RandomAccessFile file;
  private final List<Entry> root;
  private final LinkedHashMap<Long,List<Entry>> cached=new LinkedHashMap<>(8,.75f,true);
  final long leafOffset,leafBytes,dataOffset,dataBytes,addressed,entries,contents;
  final int minZoom,maxZoom,centerZoom;
  final int[] bounds=new int[4], center=new int[2];
  final JsonNode metadata;
  final String metadataGzipSha256;

  DirectPmtilesReader(Path path) throws IOException {
    file=new RandomAccessFile(path.toFile(),"r");
    try{
      byte[] header=new byte[HEADER];file.readFully(header);
      var b=ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
      if(!Arrays.equals(Arrays.copyOf(header,8),new byte[]{80,77,84,105,108,101,115,3}))throw new IOException("Invalid PMTiles v3 header");
      b.position(8);
      long rootOffset=b.getLong(),rootBytes=b.getLong(),metaOffset=b.getLong(),metaBytes=b.getLong();
      leafOffset=b.getLong();leafBytes=b.getLong();dataOffset=b.getLong();dataBytes=b.getLong();
      addressed=b.getLong();entries=b.getLong();contents=b.getLong();
      if(rootOffset!=HEADER||rootBytes<1||rootBytes>PREFIX-HEADER||dataOffset!=PREFIX
          ||dataBytes<1||dataBytes>file.length()-dataOffset||metaOffset!=dataOffset+dataBytes
          ||metaBytes<1||metaBytes>(2<<20)||metaBytes>file.length()-metaOffset
          ||leafOffset!=metaOffset+metaBytes||leafBytes!=file.length()-leafOffset
          ||addressed<1||entries<1||contents<1||entries>addressed||contents>entries
          ||b.get()!=1||b.get()!=2||b.get()!=2||b.get()!=1)throw new IOException("Invalid direct PMTiles sections, counts or encoding");
      minZoom=b.get()&255;maxZoom=b.get()&255;
      if(maxZoom>13||minZoom>maxZoom)throw new IOException("Invalid RBT zoom range");
      for(int i=0;i<4;i++)bounds[i]=b.getInt();
      centerZoom=b.get()&255;center[0]=b.getInt();center[1]=b.getInt();
      root=directoryAt(rootOffset,(int)rootBytes);
      byte[] storedMetadata=block(metaOffset,(int)metaBytes);
      try { metadataGzipSha256=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(storedMetadata)); }
      catch(java.security.NoSuchAlgorithmException failure){throw new AssertionError(failure);}
      metadata=METADATA_JSON.readTree(inflate(storedMetadata,1<<20));
      if(metadata==null||!metadata.isObject())throw new IOException("Missing PMTiles metadata");
    }catch(IOException|RuntimeException failure){try{file.close();}catch(IOException closing){failure.addSuppressed(closing);}throw failure;}
  }
  private byte[] block(long pos,int n) throws IOException {
    byte[] result=new byte[n];file.seek(pos);file.readFully(result);return result;
  }
  static byte[] inflate(byte[] bytes,int limit) throws IOException {
    try(var in=new GZIPInputStream(new ByteArrayInputStream(bytes))){
      byte[] decoded=in.readNBytes(limit+1);if(decoded.length>limit)throw new IOException("Exceeded decompression budget");return decoded;
    }
  }
  private static long varint(InputStream in) throws IOException {
    long value=0;
    for(int shift=0;shift<63;shift+=7){
      int b=in.read();if(b<0)throw new EOFException("Short PMTiles varint");
      value|=(long)(b&127)<<shift;if((b&128)==0)return value;
    }
    throw new IOException("Oversized PMTiles varint");
  }
  private List<Entry> directoryAt(long pos,int length) throws IOException {
    if(length<1||length>1<<20)throw new IOException("Invalid directory byte count");
    var input=new ByteArrayInputStream(inflate(block(pos,length),1<<20));
    long n=varint(input);if(n<1||n>2048)throw new IOException("Invalid direct directory entry count");
    int count=(int)n;long[] ids=new long[count];int[] runs=new int[count],sizes=new int[count];
    long previous=0;
    for(int i=0;i<count;i++){
      long delta=varint(input);if(i>0&&delta==0)throw new IOException("Duplicate PMTiles ID");
      if(delta>=TILE_ID_LIMIT-previous)throw new IOException("PMTiles directory ID outside the supported zoom range");
      previous+=delta;
      ids[i]=previous;
    }
    for(int i=0;i<count;i++){
      long run=varint(input);
      if(run>TILE_ID_LIMIT-ids[i])throw new IOException("PMTiles directory run exceeds the supported zoom range");
      runs[i]=(int)run;
    }
    for(int i=0;i<count;i++)sizes[i]=Math.toIntExact(varint(input));
    var result=new ArrayList<Entry>(count);long end=-1;
    for(int i=0;i<count;i++){
      long off=varint(input);off=off==0?end:off-1;
      long section=runs[i]==0?leafBytes:dataBytes;
      if(off<0||sizes[i]<1||sizes[i]>section-off||sizes[i]>(runs[i]==0?1<<20:MAX_TILE))throw new IOException("PMTiles directory reference outside section");
      if(i+1<count && runs[i]>ids[i+1]-ids[i])throw new IOException("Overlapping PMTiles address runs");
      result.add(new Entry(ids[i],off,sizes[i],runs[i]));end=off+sizes[i];
    }
    if(input.available()!=0)throw new IOException("Trailing PMTiles directory bytes");
    return result;
  }
  Entry locate(long id) throws IOException {
    List<Entry> directory=root;
    for(int depth=0;depth<3;depth++){
      int lo=0,hi=directory.size();
      while(lo<hi){int mid=(lo+hi)>>>1;if(directory.get(mid).id()<=id)lo=mid+1;else hi=mid;}
      if(lo==0)return null;
      Entry entry=directory.get(lo-1);
      if(entry.run()!=0)return id-entry.id()<entry.run()?entry:null;
      long pos=leafOffset+entry.offset();
      directory=cached.get(pos);
      if(directory==null){directory=directoryAt(pos,entry.length());if(cached.size()>=8)cached.pollFirstEntry();cached.put(pos,directory);}
    }
    throw new IOException("Excessive PMTiles directory depth");
  }
  byte[] tile(long id) throws IOException {
    var entry=locate(id);return entry==null?null:block(dataOffset+entry.offset(),entry.length());
  }
  long edgeTile(int zoom,boolean first) throws IOException {
    long from=((1L<<(2*zoom))-1)/3,to=((1L<<(2*(zoom+1)))-1)/3;
    return edgeTile(root,from,to,first,0,new int[]{8});
  }
  private long edgeTile(List<Entry> directory,long from,long to,boolean first,int depth,int[] remaining) throws IOException {
    if (--remaining[0]<0 || depth>2) throw new IOException("PMTiles sample directory budget exceeded");
    for (int step=0;step<directory.size();step++) {
      int i=first?step:directory.size()-1-step;
      var entry=directory.get(i);
      if (entry.id()>=to) continue;
      long end=i+1<directory.size()?directory.get(i+1).id():to;
      if (entry.run()!=0) {
        long lower=Math.max(from,entry.id()),upper=Math.min(to,entry.id()+entry.run());
        if (lower<upper) return first?lower:upper-1;
      } else if (from<end) {
        var children=directoryAt(leafOffset+entry.offset(),entry.length());
        if (children.getFirst().id()!=entry.id()) throw new IOException("PMTiles child start ID differs");
        long match=edgeTile(children,from,Math.min(to,end),first,depth+1,remaining);
        if (match>=0) return match;
      }
    }
    return -1;
  }
  @FunctionalInterface interface Visitor { void tile(long id,byte[] stored) throws Exception; }
  void visit(Visitor visitor) throws Exception {
    visitRuns((first, count, stored) -> {
      for (int i = 0; i < count; i++) visitor.tile(first + i, stored);
    });
  }
  @FunctionalInterface interface RunVisitor { void run(long first, int count, byte[] stored) throws Exception; }
  @FunctionalInterface interface RunAdmission { void beforeRead(int length) throws Exception; }
  void visitRuns(RunVisitor visitor) throws Exception {
    visitRuns(length -> {},visitor);
  }
  void visitRuns(RunAdmission admission, RunVisitor visitor) throws Exception {
    long[] totals={0,0,-1};
    visitRuns(root,admission,visitor,0,totals);
    if(totals[0]!=addressed || totals[1]!=entries)throw new IOException("PMTiles traversal count mismatch");
  }
  private void visitRuns(List<Entry> dir,RunAdmission admission,RunVisitor visitor,int depth,long[] totals) throws Exception {
    for(Entry e:dir){
      if(e.run()==0){
        if(depth>=2)throw new IOException("PMTiles directory depth exceeds writer bound");
        var children=directoryAt(leafOffset+e.offset(),e.length());
        if(children.getFirst().id()!=e.id())throw new IOException("PMTiles child start ID differs");
        visitRuns(children,admission,visitor,depth+1,totals);
      }else{
        if(e.id()<=totals[2])throw new IOException("Invalid direct PMTiles address run");
        admission.beforeRead(e.length());
        byte[] data=block(dataOffset+e.offset(),e.length());
        visitor.run(e.id(), e.run(), data);
        totals[0]+=e.run();totals[1]++;totals[2]=e.id()+e.run()-1;
      }
    }
  }
  @Override public void close() throws IOException {file.close();}
}
