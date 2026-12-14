package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.archive.TileArchiveMetadata;
import com.onthegomap.planetiler.archive.TileArchiveMetadataDeSer;
import com.onthegomap.planetiler.archive.TileCompression;
import com.onthegomap.planetiler.archive.TileEncodingResult;
import com.onthegomap.planetiler.archive.TileFormat;
import com.onthegomap.planetiler.archive.WriteableTileArchive;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.TileOrder;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;
import static org.releasablebasemaptiles.rbt.DirectPmtilesFormat.*;

/** Ordered SDK output. The index contains content fingerprints, never tile payloads. */
public final class DirectTileArchive implements WriteableTileArchive {
  private static final ThreadLocal<Binding> ACTIVE = new ThreadLocal<>();
  private static final String CANDIDATE = "archive.pmtiles", INDEX = "content.sqlite", ENTRIES = "entries.bin";
  static final int REPEAT_CACHE_BYTES=4<<20;
  private static final int MAX_CACHE_ENTRY=64<<10, MAX_CACHE_ENTRIES=512;

  static Binding bind(Path output,long maximumBytes,long minimumFree,String planSha) throws IOException {
    return bind(output,maximumBytes,minimumFree,planSha,sha256(),REPEAT_CACHE_BYTES);
  }

  static Binding bind(Path output,long maximumBytes,long minimumFree,String planSha,BoundedPmtiles.Hash hash) throws IOException {
    return bind(output,maximumBytes,minimumFree,planSha,hash,REPEAT_CACHE_BYTES);
  }

  static Binding benchmarkBinding(Path output,long maximumBytes,int cacheBytes) throws IOException {
    return bind(output,maximumBytes,0,"",sha256(),cacheBytes);
  }

  private static Binding bind(Path output,long maximumBytes,long minimumFree,String planSha,BoundedPmtiles.Hash hash,int cacheBytes) throws IOException {
    if (cacheBytes<0 || cacheBytes>REPEAT_CACHE_BYTES) throw new IllegalArgumentException("Invalid direct tile repeat cache budget");
    if (ACTIVE.get()!=null) throw new IllegalStateException("A direct PMTiles binding is already active");
    var binding = new Binding(output,maximumBytes,minimumFree,planSha,hash,cacheBytes);
    ACTIVE.set(binding);
    return binding;
  }

  private static BoundedPmtiles.Hash sha256() {
    try { return MessageDigest.getInstance("SHA-256")::digest; }
    catch (java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
  }

  /** Called by the pinned SDK factory on the RbtMain caller thread. */
  public static WriteableTileArchive openIfBound(Path path,PlanetilerConfig config) throws IOException {
    var binding = ACTIVE.get();
    if (binding==null) return null;
    if (config.tileWriteThreads()!=1 || config.tileCompression()!=TileCompression.GZIP || config.tileFormat()!=TileFormat.MVT
        || config.append()) throw new IOException("Direct PMTiles requires one writer, gzip MVT, and a fresh output");
    return binding.open(path);
  }

  /** The pinned archive writer invokes this before constructing tile input/encode workers. */
  public static void sealBeforeEncoding(WriteableTileArchive archive) {
    if (!(archive instanceof DirectTileArchive direct) || direct.binding.checkpointHook==null) return;
    if (direct.binding.checkpointReady) throw new IllegalStateException("Duplicate direct checkpoint gate");
    try {
      direct.binding.checkpointHook.collect();
      direct.binding.checkpointReady=true;
    } catch (Exception e) { throw direct.failure("Cannot validate post-sort render checkpoint",e); }
  }

  static final class Binding implements AutoCloseable {
    private final Path output, root, candidate;
    private final java.nio.file.attribute.BasicFileAttributes rootIdentity;
    private final BoundedPmtiles.Reserve reserve;
    private final BoundedPmtiles.Hash hash;
    private final String planSha;
    private final int cacheBytes;
    private DirectTileArchive writer;
    private Map<String,Object> receipt;
    private RenderCheckpoint.Evidence checkpointHook;
    private boolean checkpointReady, closed;

    private Binding(Path output,long maximumBytes,long minimumFree,String planSha,BoundedPmtiles.Hash hash,int cacheBytes) throws IOException {
      if (maximumBytes<PREFIX+1 || minimumFree<0 || !planSha.isEmpty() && !planSha.matches("[0-9a-f]{64}"))
        throw new IllegalArgumentException("Invalid direct PMTiles byte limits or public render plan digest");
      Path requested=output.toAbsolutePath().normalize();
      Files.createDirectories(requested.getParent());
      Path parent=requested.getParent().toRealPath();
      this.output=parent.resolve(requested.getFileName());
      if (Files.exists(this.output,LinkOption.NOFOLLOW_LINKS)) throw new FileAlreadyExistsException(this.output.toString());
      this.hash=hash;
      this.planSha=planSha;
      this.cacheBytes=cacheBytes;
      reserve=new BoundedPmtiles.Reserve(parent,minimumFree,maximumBytes);
      reserve.check();
      root=Files.createTempDirectory(parent,".rbt-pmtiles-");
      rootIdentity=attributes(root);
      candidate=root.resolve(CANDIDATE);
      try {
        verifyPublishSupport();
      } catch (IOException|UnsupportedOperationException failure) {
        try { Files.delete(root); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
        throw new IOException("Direct PMTiles requires same-volume atomic hard-link publication: "+parent,failure);
      }
    }

    private void verifyPublishSupport() throws IOException {
      Path probe=Files.createFile(root.resolve("publish-check.bin"));
      try {
        Path link=Files.createLink(root.resolve("publish-check-link.bin"),probe);
        try {
          if (!Files.isSameFile(probe,link)) throw new IOException("Cannot verify direct PMTiles publication support");
        } finally { Files.delete(link); }
      } finally { Files.delete(probe); }
    }

    Path candidate() { return candidate; }

    void beforeArchive(RenderCheckpoint.Evidence checkpointHook) {
      if (writer!=null || this.checkpointHook!=null) throw new IllegalStateException("Direct PMTiles checkpoint hook already configured");
      this.checkpointHook=checkpointHook;
    }

    private DirectTileArchive open(Path requested) throws IOException {
      if (closed || writer!=null || !candidate.equals(requested.toAbsolutePath().normalize()))
        throw new IOException("Unexpected bound direct PMTiles output: "+requested);
      verifyRoot();
      writer=new DirectTileArchive(this);
      return writer;
    }

    private void verifyRoot() throws IOException {
      var current=attributes(root);
      if (!current.isDirectory() || !root.toRealPath().equals(root) ||
          !Objects.equals(current.fileKey(),rootIdentity.fileKey()) || !current.creationTime().equals(rootIdentity.creationTime()))
        throw new IOException("Direct PMTiles scratch ownership changed: "+root);
    }

    Map<String,Object> receipt() throws IOException {
      if (receipt==null || writer==null || !writer.closed) throw new IOException("Direct PMTiles SDK writer did not finish and close");
      return receipt;
    }

    Map<String,Object> verifiedIdentity() throws Exception {
      receipt();
      verifyRoot();
      if (!attributes(candidate).isRegularFile() || !candidate.toRealPath().equals(candidate))
        throw new IOException("Direct PMTiles candidate identity changed");
      return SourceAcquisitionSupport.identity(candidate);
    }

    void publish(Map<String,Object> expectedIdentity) throws Exception {
      if (!verifiedIdentity().equals(expectedIdentity)) throw new IOException("Direct PMTiles candidate changed before publication");
      reserve.check();
      // Same-volume hard link publishes a fully written file, atomically refusing
      // any racing target instead of relying on ATOMIC_MOVE replacement semantics.
      Files.createLink(output,candidate);
    }

    @Override public void close() throws IOException {
      if (closed) return;
      closed=true;
      ACTIVE.remove();
      try {
        if (writer!=null) writer.close();
      } finally {
        verifyRoot();
        for (String name : List.of(CANDIDATE,INDEX,INDEX+"-journal",ENTRIES)) {
          Path file=root.resolve(name);
          if (!Files.exists(file,LinkOption.NOFOLLOW_LINKS)) continue;
          if (!attributes(file).isRegularFile() || !file.toRealPath().equals(file))
            throw new IOException("Unexpected direct PMTiles scratch entry: "+file);
          Files.delete(file);
        }
        Files.delete(root);
      }
    }

    private static java.nio.file.attribute.BasicFileAttributes attributes(Path path) throws IOException {
      return Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
    }
  }

  private record CacheKey(int length,long fragment) {}
  private record CachedTile(long offset,byte[] data) {}
  private static final class RepeatCache {
    final int maximum;
    final LinkedHashMap<CacheKey,CachedTile> entries=new LinkedHashMap<>(16,.75f,true);
    int bytes,peakBytes;
    long hits,lookups;
    RepeatCache(int maximum) { this.maximum=maximum; }

    CacheKey key(byte[] data) {
      if (data.length>Math.min(maximum,MAX_CACHE_ENTRY)) return null;
      long sample=0;
      // The trailer and a middle sample only select the single memory candidate.
      // Byte equality is still required before an offset can be reused.
      int middle=data.length/2;
      for (int i=0;i<8;i++) {
        sample=Long.rotateLeft(sample,8) ^ (data[Math.min(middle+i,data.length-1)]&255L);
        sample=Long.rotateLeft(sample,8) ^ (data[Math.max(0,data.length-8+i)]&255L);
      }
      return new CacheKey(data.length,sample);
    }

    long lookup(CacheKey key,byte[] data) {
      var candidate=key==null?null:entries.get(key);
      if (candidate==null || !Arrays.equals(candidate.data,data)) { lookups++; return -1; }
      hits++;
      return candidate.offset;
    }

    void remember(CacheKey key,byte[] data,long offset) {
      if (key==null) return;
      var previous=entries.remove(key);
      if (previous!=null) bytes-=previous.data.length;
      while (entries.size()>=MAX_CACHE_ENTRIES || maximum-bytes<data.length)
        bytes-=entries.pollFirstEntry().getValue().data.length;
      entries.put(key,new CachedTile(offset,data.clone()));
      bytes+=data.length;
      peakBytes=Math.max(peakBytes,bytes);
    }
  }

  private final Binding binding;
  private final RepeatCache cache;
  private final byte[] comparison=new byte[64<<10];
  private RandomAccessFile out;
  private Connection db;
  private PreparedStatement find, add;
  private DataOutputStream entries;
  private Entry last;
  private long lastId=-1, tiles, empty, contents, directoryEntries, payloadBytes;
  private int min=14, max=-1;
  private volatile long written;
  private boolean writerIssued, writerClosed, failed, finished, closed;

  private DirectTileArchive(Binding binding) { this.binding=binding; this.cache=new RepeatCache(binding.cacheBytes); }
  @Override public boolean deduplicates() { return false; } // own exact-comparison disk index
  @Override public TileOrder tileOrder() { return TileOrder.HILBERT; }
  @Override public long bytesWritten() { return written; }

  @Override public void initialize() {
    if (out!=null || closed) throw new IllegalStateException("Unexpected direct PMTiles initialization");
    try {
      if (binding.checkpointHook!=null && !binding.checkpointReady)
        throw new IOException("Direct PMTiles started before its checkpoint gate");
      binding.reserve.check();
      binding.reserve.archiveBefore(0,PREFIX);
      binding.reserve.before(32L<<10);
      out=new RandomAccessFile(Files.createFile(binding.candidate).toFile(),"rw");
      out.setLength(PREFIX);
      written=PREFIX;
      Path index=Files.createFile(binding.root.resolve(INDEX));
      db=DriverManager.getConnection("jdbc:sqlite:"+index);
      try (var sql=db.createStatement()) {
        sql.execute("PRAGMA cache_size=-16384");
        sql.execute("PRAGMA mmap_size=0");
        sql.execute("PRAGMA temp_store=FILE");
        sql.execute("PRAGMA journal_mode=OFF");
        sql.execute("CREATE TABLE content(digest BLOB NOT NULL,n INTEGER NOT NULL,pos INTEGER NOT NULL,"
          +"PRIMARY KEY(digest,n,pos)) WITHOUT ROWID");
      }
      db.setAutoCommit(false);
      find=db.prepareStatement("SELECT pos FROM content WHERE digest=? AND n=? ORDER BY pos");
      add=db.prepareStatement("INSERT INTO content VALUES(?,?,?)");
      entries=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(binding.root.resolve(ENTRIES),StandardOpenOption.CREATE_NEW)));
    } catch (Exception e) { throw failure("Cannot initialize direct PMTiles",e); }
  }

  @Override public TileWriter newTileWriter() {
    if (entries==null || failed || closed || writerIssued) {
      failed=true;
      throw new IllegalStateException("Direct PMTiles requires exactly one tile writer");
    }
    writerIssued=true;
    return new TileWriter() {
      @Override public void write(TileEncodingResult result) {
        try { put(result); }
        catch (IOException|SQLException e) { throw failure("Cannot write direct PMTiles tile "+result.coord(),e); }
      }
      @Override public void close() { writerClosed=true; }
    };
  }

  private void put(TileEncodingResult result) throws IOException,SQLException {
    if (writerClosed || failed || finished || closed) throw new IOException("Direct PMTiles sink is unavailable");
    BoundedPmtiles.checkInterrupted();
    var coord=result.coord();
    long tileId=id(coord.z(),coord.x(),(1<<coord.z())-1-coord.y());
    if (tileId!=TileOrder.HILBERT.encode(coord) || tileId<=lastId)
      throw new IOException("Duplicate or out-of-order Hilbert tile");
    lastId=tileId;
    byte[] data=result.tileData();
    tiles++;
    if (data.length==0) { empty++; return; }
    if (data.length<2 || data.length>MAX_TILE || (data[0]&255)!=31 || (data[1]&255)!=139)
      throw new IOException("PMTiles tile is not a bounded gzip payload");
    var key=cache.key(data);
    long offset=cache.lookup(key,data);
    if (offset<0) {
      byte[] digest=binding.hash.digest(data);
      offset=storedOffset(digest,data);
      if (offset>=0) cache.remember(key,data,offset); // Admit proven repeats only.
      else {
        offset=payloadBytes;
        binding.reserve.archiveBefore(PREFIX+offset,data.length);
        binding.reserve.before(512); // SQLite page/index growth between actual free-space checks.
        out.seek(PREFIX+offset);
        out.write(data);
        add.setBytes(1,digest);add.setInt(2,data.length);add.setLong(3,offset);
        add.executeUpdate();
        payloadBytes+=data.length;
        contents++;
        written=PREFIX+payloadBytes;
      }
    }
    if (last!=null && coord.z()==max && last.offset()==offset && tileId==last.id()+last.run()) {
      last=new Entry(last.id(),offset,data.length,last.run()+1);
    } else {
      flushEntry();
      last=new Entry(tileId,offset,data.length,1);
    }
    min=Math.min(min,coord.z());max=coord.z();
    if (tiles%BoundedPmtiles.BATCH==0) { db.commit(); binding.reserve.check(); }
  }

  private long storedOffset(byte[] digest,byte[] data) throws SQLException,IOException {
    find.setBytes(1,digest); find.setInt(2,data.length);
    try (var rows=find.executeQuery()) {
      while (rows.next()) {
        long offset=rows.getLong(1);
        out.seek(PREFIX+offset);
        int start=0;
        while (start<data.length) {
          int length=Math.min(comparison.length,data.length-start);
          out.readFully(comparison,0,length);
          if (Arrays.mismatch(comparison,0,length,data,start,start+length)>=0) break;
          start+=length;
        }
        if (start==data.length) return offset;
      }
    }
    return -1;
  }

  private void flushEntry() throws IOException {
    if (last==null) return;
    binding.reserve.before(24);
    BoundedPmtiles.writeEntry(entries,last);
    directoryEntries++;
  }

  @Override public void finish(TileArchiveMetadata sdkMetadata) {
    if (!writerClosed || failed || closed || finished) throw new IllegalStateException("Direct PMTiles cannot finish");
    try {
      if (tiles==empty) throw new IOException("No nonempty tiles for direct PMTiles");
      flushEntry();
      entries.close();entries=null;
      db.commit();
      var attributes=TileArchiveMetadataDeSer.mbtilesMapper().convertValue(sdkMetadata,new TypeReference<Map<String,String>>() {});
      var json=new ObjectMapper().<com.fasterxml.jackson.databind.node.ObjectNode>valueToTree(attributes);
      json.put("rbt:direct_pmtiles","producer-v1");
      if (!binding.planSha.isEmpty()) json.put("rbt:public_render_plan_sha256",binding.planSha);
      var meta=metadata(json,min,max);
      long metadataOffset=PREFIX+payloadBytes;
      binding.reserve.archiveBefore(metadataOffset,meta.compressed().length);
      out.seek(metadataOffset);out.write(meta.compressed());
      long leafOffset=out.getFilePointer();
      Path entryPath=binding.root.resolve(ENTRIES);
      byte[] root=BoundedPmtiles.directories(entryPath,out,directoryEntries,binding.reserve,BoundedPmtiles.LEAF_ITEMS,BoundedPmtiles.ROOT_ITEMS);
      long end=out.getFilePointer();
      if (root.length>PREFIX-HEADER) throw new IOException("PMTiles root exceeds initial range");
      out.seek(HEADER);out.write(root);
      out.seek(0);out.write(header(root.length,metadataOffset,meta,leafOffset,end-leafOffset,payloadBytes,
        tiles-empty,directoryEntries,contents,min,max));
      out.getFD().sync();
      binding.reserve.check();
      written=end;
      var result=new LinkedHashMap<String,Object>();
      result.put("schema","bst.direct-pmtiles/v1");result.put("status","complete");
      result.put("sourceTiles",tiles);result.put("addressedTiles",tiles-empty);result.put("omittedEmptyTiles",empty);
      result.put("tileEntries",directoryEntries);result.put("tileContents",contents);result.put("tileDataBytes",payloadBytes);
      result.put("metadataGzipSha256",HexFormat.of().formatHex(sha256().digest(meta.compressed())));
      result.put("boundsE7",List.of(meta.west(),meta.south(),meta.east(),meta.north()));
      result.put("center",List.of(meta.lon(),meta.lat(),meta.zoom()));
      result.put("minZoom",min);result.put("maxZoom",max);result.put("leafBytes",end-leafOffset);
      result.put("spoolBytes",0L);result.put("indexBytes",Files.size(binding.root.resolve(INDEX)));
      result.put("repeatCacheHits",cache.hits);result.put("indexLookups",cache.lookups);
      result.put("repeatCachePeakPayloadBytes",cache.peakBytes);result.put("repeatCacheMaximumPayloadBytes",cache.maximum);
      result.put("entryScratchBytes",Files.size(entryPath));result.put("outputBytes",end);
      binding.receipt=Map.copyOf(result);
      finished=true;
    } catch (IOException|SQLException e) { throw failure("Cannot finish direct PMTiles",e); }
  }

  private UncheckedIOException failure(String message,Exception cause) {
    failed=true;
    return new UncheckedIOException(message,new IOException(cause));
  }

  @Override public void close() throws IOException {
    if (closed) return;
    closed=true;
    IOException failure=null;
    for (AutoCloseable resource : new AutoCloseable[]{entries,find,add,db,out}) {
      if (resource==null) continue;
      try { resource.close(); }
      catch (Exception e) {
        if (failure==null) failure=new IOException("Cannot close direct PMTiles resources");
        failure.addSuppressed(e);
      }
    }
    if (failure!=null) { binding.receipt=null; throw failure; }
  }
}
