package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import static org.releasablebasemaptiles.rbt.DirectPmtilesFormat.*;

/** Consumes already validated MVT containers. All output and scratch names must be attempt-owned. */
final class BoundedPmtiles {
  @FunctionalInterface interface TileSink { void put(int z,int x,int tmsRow,byte[] data) throws Exception; }
  @FunctionalInterface interface TileProducer { void send(TileSink sink) throws Exception; }
  @FunctionalInterface interface Hash { byte[] digest(byte[] bytes); }
  static final int BATCH=8000, BUF=64<<10, ROOT_ITEMS=512, LEAF_ITEMS=2048;
  private static final long FIRST_DETAIL_ID=(1+4+16+64); // first z4 address

  static Map<String,Object> write(Path output,Path scratch,JsonNode metadata,long reserveBytes,TileProducer producer) throws Exception {
    return write(output,scratch,metadata,reserveBytes,false,producer);
  }
  static Map<String,Object> write(Path output,Path scratch,JsonNode metadata,long reserveBytes,boolean deep,TileProducer producer) throws Exception {
    return write(output,scratch,metadata,reserveBytes,deep,producer,MessageDigest.getInstance("SHA-256")::digest,LEAF_ITEMS,ROOT_ITEMS);
  }
  /** Bounded qualification seam for exercising the planet-scale directory depth on small inputs. */
  static Map<String,Object> write(Path output,Path scratch,JsonNode metadata,long reserveBytes,TileProducer producer,
      int leafItems,int rootItems) throws Exception {
    if(leafItems<1 || leafItems>LEAF_ITEMS || rootItems<1 || rootItems>ROOT_ITEMS)throw new IllegalArgumentException("Invalid directory fanout");
    return write(output,scratch,metadata,reserveBytes,false,producer,MessageDigest.getInstance("SHA-256")::digest,leafItems,rootItems);
  }

  /** The injected hash lets tests force actual collisions on distinct, same-length compressed payloads. */
  static Map<String,Object> write(Path output,Path scratch,JsonNode metadata,long reserveBytes,TileProducer producer,Hash hash) throws Exception {
    return write(output,scratch,metadata,reserveBytes,false,producer,hash,LEAF_ITEMS,ROOT_ITEMS);
  }
  private static Map<String,Object> write(Path output,Path scratch,JsonNode metadata,long reserveBytes,boolean deep,TileProducer producer,Hash hash,int leafItems,int rootItems) throws Exception {
    if(reserveBytes<0 || !Files.getFileStore(output.getParent()).equals(Files.getFileStore(scratch.getParent())))
      throw new IOException("Direct PMTiles requires nonnegative reserve and same-volume staging");
    if(Files.exists(output,LinkOption.NOFOLLOW_LINKS))throw new FileAlreadyExistsException(output.toString());
    Files.createDirectory(scratch);
    Path dbFile=scratch.resolve("sort.sqlite"),spoolFile=scratch.resolve("payloads.bin"),entryFile=scratch.resolve("entries.bin");
    var reserve=new Reserve(output.getParent(),reserveBytes);
    reserve.check();
    Files.createFile(output); // exclusive, private to this attempt; no valid header until finish
    Map<String,Object> result;
    try(var db=DriverManager.getConnection("jdbc:sqlite:"+dbFile);
        var out=new RandomAccessFile(output.toFile(),"rw");
        var spool=new RandomAccessFile(spoolFile.toFile(),"rw");
        var sql=db.createStatement()){
      sql.execute("PRAGMA cache_size=-16384"); sql.execute("PRAGMA mmap_size=0");
      sql.execute("PRAGMA temp_store=FILE"); sql.execute("PRAGMA journal_mode=OFF");
      // Scratch is rebuilt from retained family archives on retry.
      sql.execute("CREATE TABLE address(id INTEGER PRIMARY KEY, pos INTEGER NOT NULL, n INTEGER NOT NULL, digest BLOB NOT NULL, raw INTEGER NOT NULL)");
      sql.execute("CREATE TABLE content(digest BLOB,raw INTEGER,n INTEGER,pos INTEGER,PRIMARY KEY(digest,raw,n,pos)) WITHOUT ROWID");
      db.setAutoCommit(false);
      var counts=new Counts();
      try(var put=db.prepareStatement("INSERT INTO address VALUES(?,?,?,?,?)")){
        producer.send((z,x,y,data)->{
          long tileId=id(z,x,y);
          if(data.length>MAX_TILE)throw new IOException("Tile exceeds byte bound");
          counts.input++;
          if(data.length==0){counts.empty++;return;}
          boolean raw=data.length<2 || (data[0]&255)!=31 || (data[1]&255)!=139;
          byte[] stored=raw?gzip(data):data;
          if(stored.length>MAX_TILE)throw new IOException("Normalized tile exceeds byte bound");
          reserve.before(stored.length);
          long pos=spool.getFilePointer();
          put.setLong(1,tileId);put.setLong(2,pos);put.setInt(3,stored.length);put.setBytes(4,hash.digest(stored));put.setInt(5,raw?1:0);
          put.executeUpdate();spool.write(stored);
          counts.addressed++;counts.min=Math.min(counts.min,z);counts.max=Math.max(counts.max,z);
          if(counts.addressed%BATCH==0){reserve.check();db.commit();}
        });
      }
      db.commit();
      if(counts.addressed==0)throw new IOException("No nonempty tiles for direct PMTiles");
      out.setLength(PREFIX);
      try(var entries=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(entryFile,StandardOpenOption.CREATE_NEW)));
          var read=db.createStatement();var rows=read.executeQuery("SELECT id,pos,n,digest,raw FROM address ORDER BY id");
          var lookup=db.prepareStatement("SELECT pos FROM content WHERE digest=? AND raw=? AND n=? ORDER BY pos");
          var add=db.prepareStatement("INSERT INTO content VALUES(?,?,?,?)")){
        byte[] left=new byte[BUF],right=new byte[BUF];
        Entry last=null; long nextZoomStart=1;
        while(rows.next()){
          checkInterrupted();
          long tileId=rows.getLong(1),source=rows.getLong(2);int bytes=rows.getInt(3),raw=rows.getInt(5);byte[] digest=rows.getBytes(4);
          lookup.setBytes(1,digest);lookup.setInt(2,raw);lookup.setInt(3,bytes);
          long offset=-1;
          try(var candidates=lookup.executeQuery()){
            while(candidates.next()){
              long candidate=candidates.getLong(1);
              if(equal(spool,source,out,PREFIX+candidate,bytes,left,right)){offset=candidate;break;}
            }
          }
          if(offset<0){
            offset=counts.tileBytes;
            reserve.before(bytes);
            copy(spool,source,out,PREFIX+offset,bytes,left);
            add.setBytes(1,digest);add.setInt(2,raw);add.setInt(3,bytes);add.setLong(4,offset);add.executeUpdate();
            counts.contents++;counts.tileBytes+=bytes;
          }
          boolean crossedZoom=tileId>=nextZoomStart;
          while(tileId>=nextZoomStart)nextZoomStart=4*nextZoomStart+1;
          if(!crossedZoom && last!=null && last.offset()==offset && tileId==last.id()+last.run()){
            last=new Entry(last.id(),offset,bytes,last.run()+1);
          } else {
            if(last!=null){writeEntry(entries,last);counts.entries++;}
            last=new Entry(tileId,offset,bytes,1);
          }
          if(++counts.walked%BATCH==0)reserve.check();
        }
        writeEntry(entries,last); counts.entries++;
      }
      db.commit();
      var meta=metadata(metadata,counts.min,counts.max);
      long metaOffset=PREFIX+counts.tileBytes;
      out.seek(metaOffset);out.write(meta.compressed());
      long leafOffset=out.getFilePointer();
      byte[] root=directories(entryFile,out,counts.entries,reserve,leafItems,rootItems);
      long end=out.getFilePointer();
      if(root.length>PREFIX-HEADER)throw new IOException("PMTiles root exceeds initial range");
      reserve.check();
      out.seek(HEADER);out.write(root);
      out.seek(0);out.write(header(root.length,metaOffset,meta,leafOffset,end-leafOffset,counts.tileBytes,counts.addressed,counts.entries,counts.contents,counts.min,counts.max));
      out.getFD().sync();
      if(deep){
        try(var reader=new DirectPmtilesReader(output);var scan=db.createStatement();
            var rows=scan.executeQuery("SELECT id,pos,n FROM address ORDER BY id")){
          long checked=0;
          byte[] left=new byte[BUF],right=new byte[BUF];
          while(rows.next()){
            checkInterrupted();
            var entry=reader.locate(rows.getLong(1));int bytes=rows.getInt(3);
            if(entry==null||bytes!=entry.length()||!equal(spool,rows.getLong(2),out,PREFIX+entry.offset(),bytes,left,right))
              throw new IOException("Stored direct tile differs from validated merged payload");
            checked++;
          }
          if(checked!=reader.addressed)throw new IOException("Direct stored address conservation differs");
        }
      }
      result=new LinkedHashMap<>();
      result.put("schema","bst.direct-pmtiles/v1");result.put("status","complete");result.put("sourceTiles",counts.input);
      result.put("addressedTiles",counts.addressed);result.put("omittedEmptyTiles",counts.empty);
      result.put("tileEntries",counts.entries);result.put("tileContents",counts.contents);
      result.put("metadataGzipSha256",org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(meta.compressed()));
      result.put("boundsE7",List.of(meta.west(),meta.south(),meta.east(),meta.north()));
      result.put("center",List.of(meta.lon(),meta.lat(),meta.zoom()));result.put("minZoom",counts.min);result.put("maxZoom",counts.max);
      result.put("tileDataBytes",counts.tileBytes);result.put("leafBytes",end-leafOffset);
      result.put("spoolBytes",spool.length());result.put("indexBytes",Files.size(dbFile));result.put("entryScratchBytes",Files.size(entryFile));result.put("outputBytes",end);
    }
    // The method exclusively created the scratch directory and these three regular files.
    for(Path owned:List.of(entryFile,spoolFile,dbFile))Files.delete(owned);
    Files.delete(scratch);
    return result;
  }

  static String implementationIdentity() throws Exception {
    var classes=new ArrayList<Class<?>>(List.of(BoundedPmtiles.class,DirectPmtilesFormat.class,DirectPmtilesReader.class));
    for(int i=0;i<classes.size();i++)classes.addAll(List.of(classes.get(i).getDeclaredClasses()));
    return SourceAcquisitionSupport.codeIdentity(classes.toArray(Class<?>[]::new));
  }
  static void retireInterrupted(Path recovery) throws IOException {
    Path scratch=recovery.resolve("direct-scratch");
    if(!Files.exists(scratch,LinkOption.NOFOLLOW_LINKS))return;
    if(!Files.isDirectory(scratch,LinkOption.NOFOLLOW_LINKS)||!scratch.toRealPath().equals(scratch))throw new IOException("Direct scratch path changed");
    Set<String> allowed=Set.of("sort.sqlite","sort.sqlite-journal","payloads.bin","entries.bin");
    List<Path> files;
    try(var listed=Files.list(scratch)){files=listed.toList();}
    for(Path file:files)if(!allowed.contains(file.getFileName().toString())||!file.toRealPath().equals(file)||!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Unowned entry in interrupted direct scratch: "+file);
    for(Path file:files){
      Files.writeString(recovery.resolve("retired.jsonl"),new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(
        Map.of("path",file.toString(),"bytes",Files.size(file),"reason","closed incomplete direct PMTiles attempt"))+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
      Files.delete(file);
    }
    Files.delete(scratch);
  }

  private static final class Counts {
    int min=14,max=-1;
    long input,empty,addressed,walked,entries,contents,tileBytes;
  }
  static final class Reserve {
    final Path volume;
    final long minimum, maximumArchive;
    long remaining;
    long pending;
    Reserve(Path volume,long minimum) { this(volume,minimum,Long.MAX_VALUE); }
    Reserve(Path volume,long minimum,long maximumArchive) {
      this.volume=volume; this.minimum=minimum; this.maximumArchive=maximumArchive;
    }
    void before(long bytes) throws IOException {
      checkInterrupted();
      if (bytes < 0) throw new IllegalArgumentException("Invalid PMTiles disk reservation");
      if (pending >= 1<<20 || remaining-pending < bytes) check();
      if (remaining < bytes) throw new IOException("Direct PMTiles volume reserve reached");
      pending += bytes;
    }
    void archiveBefore(long pos,long bytes) throws IOException {
      if (pos<0 || bytes<0 || pos>maximumArchive || bytes>maximumArchive-pos)
        throw new IOException("Direct PMTiles maximum archive bytes exceeded");
      before(bytes);
    }
    void check() throws IOException {
      checkInterrupted();
      long available=Files.getFileStore(volume).getUsableSpace();
      if (available<minimum) throw new IOException("Direct PMTiles volume reserve reached");
      remaining=available-minimum;
      pending=0;
    }
  }
  static void checkInterrupted() throws InterruptedIOException {
    if(Thread.currentThread().isInterrupted())throw new InterruptedIOException("Direct PMTiles cancelled");
  }
  private static boolean equal(RandomAccessFile a,long from,RandomAccessFile b,long to,int n,byte[] x,byte[] y) throws IOException {
    a.seek(from);b.seek(to);
    while(n>0){int take=Math.min(n,x.length);a.readFully(x,0,take);b.readFully(y,0,take);if(Arrays.mismatch(x,0,take,y,0,take)!=-1)return false;n-=take;}
    return true;
  }
  private static void copy(RandomAccessFile a,long from,RandomAccessFile b,long to,int n,byte[] x) throws IOException {
    a.seek(from);b.seek(to);
    while(n>0){int take=Math.min(n,x.length);a.readFully(x,0,take);b.write(x,0,take);n-=take;}
  }
  static void writeEntry(DataOutput out,Entry e) throws IOException {
    out.writeLong(e.id());out.writeLong(e.offset());out.writeInt(e.length());out.writeInt(e.run());
  }
  static byte[] directories(Path entries,RandomAccessFile out,long count,Reserve reserve,int leafItems,int rootItems) throws IOException {
    long leafBase=out.getFilePointer();
    byte[] root=writeDirectories(entries,out,count,reserve,leafItems,rootItems,true);
    if(root.length<=PREFIX-HEADER)return root;

    // Keep the conventional layout if the mixed root cannot fit in the initial range.
    out.setLength(leafBase);
    out.seek(leafBase);
    return writeDirectories(entries,out,count,reserve,leafItems,rootItems,false);
  }

  private static byte[] writeDirectories(Path entries,RandomAccessFile out,long count,Reserve reserve,
      int leafItems,int rootItems,boolean promoteOverview) throws IOException {
    long leafBase=out.getFilePointer();
    var root=new ArrayList<Entry>();var children=new ArrayList<Entry>();
    try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(entries)))){
      long read=0;
      if(count<=rootItems){
        for(;read<count;read++)root.add(readEntry(in));
        return directory(root);
      }
      if(promoteOverview){
        // The spool keeps runs within a zoom, so no run can straddle FIRST_DETAIL_ID.
        while(read<count){
          in.mark(24); // long ID + long offset + int length + int run
          Entry entry=readEntry(in);
          if(entry.id()>=FIRST_DETAIL_ID){in.reset();break;}
          root.add(entry);
          read++;
        }
      }
      long detailCount=count-read;
      for(;read<count;){
        var block=new ArrayList<Entry>();
        int n=(int)Math.min(leafItems,count-read);
        for(int i=0;i<n;i++)block.add(readEntry(in));
        read+=n;
        children.add(appendDirectory(block,out,leafBase,reserve));
        if(detailCount>(long)leafItems*rootItems && (children.size()==rootItems || read==count)){
          root.add(appendDirectory(children,out,leafBase,reserve));children.clear();
        }
      }
    }
    // Use real child start IDs after removing the promoted entries from the leaves.
    root.addAll(children);
    return directory(root);
  }

  private static Entry readEntry(DataInput in) throws IOException {
    return new Entry(in.readLong(),in.readLong(),in.readInt(),in.readInt());
  }

  private static Entry appendDirectory(List<Entry> entries,RandomAccessFile out,long base,Reserve reserve) throws IOException {
    byte[] data=directory(entries);long pos=out.getFilePointer();reserve.archiveBefore(pos,data.length);
    out.write(data);return new Entry(entries.getFirst().id(),pos-base,data.length,0);
  }
}
