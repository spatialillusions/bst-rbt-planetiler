package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.*;
import com.google.protobuf.CodedInputStream;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.sql.*;
import java.util.*;
import java.util.zip.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.LongAdder;

/** Streaming disjoint-layer merge. Feature messages are retained byte-for-byte. */
public final class MergeOwnedArchives {
  private static final ObjectMapper JSON=new ObjectMapper();
  private static final int MAX_BYTES=128*1024*1024;
  private static final String QUERY="SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row";
  private MergeOwnedArchives() {}
  static String implementationIdentity() throws Exception {
    // Nested policy/reader implementations are separate class resources too.
    var classes=new ArrayList<Class<?>>();classes.add(MergeOwnedArchives.class);
    for(int index=0;index<classes.size();index++)classes.addAll(List.of(classes.get(index).getDeclaredClasses()));
    return SourceAcquisitionSupport.codeIdentity(classes.toArray(Class<?>[]::new));
  }
  static int defaultCompressionWorkers(int processors) {
    return Integer.highestOneBit(Math.max(1,Math.min(8,processors)));
  }
  /** Resolve strict production policy before creating outputs or binding recovery. */
  static com.fasterxml.jackson.databind.node.ObjectNode productionOptions(JsonNode options) throws IOException {
    if(!options.isMissingNode() && !options.isObject())throw new IOException("mergeOptions must be an object");
    var allowed=Set.of("transactionRows","transactionBytes","compressionWorkers","compressionQueueBytes");
    var names=options.fieldNames();while(names.hasNext())if(!allowed.contains(names.next()))throw new IOException("Unknown mergeOptions field");
    long rows=optionInteger(options,"transactionRows",8000,Integer.MAX_VALUE);
    long bytes=optionInteger(options,"transactionBytes",64L<<20,MAX_BYTES);
    long workers=optionInteger(options,"compressionWorkers",defaultCompressionWorkers(Runtime.getRuntime().availableProcessors()),8);
    long queue=optionInteger(options,"compressionQueueBytes",64L<<20,MAX_BYTES);
    if(!Set.of(1L,2L,4L,8L).contains(workers))throw new IOException("compressionWorkers must be 1/2/4/8");
    return JSON.createObjectNode().put("transactionRows",(int)rows).put("transactionBytes",bytes).put("compressionWorkers",(int)workers).put("compressionQueueBytes",queue);
  }
  private static long optionInteger(JsonNode options,String name,long fallback,long maximum) throws IOException {
    var value=options.path(name);if(value.isMissingNode())return fallback;
    if(!value.isIntegralNumber()||!value.canConvertToLong()||value.longValue()<1||value.longValue()>maximum)
      throw new IOException("Invalid mergeOptions "+name+": positive integral value <= "+maximum+" required");
    return value.longValue();
  }
  static com.fasterxml.jackson.databind.node.ObjectNode materializedPlan(JsonNode plan) throws IOException {
    if(!plan.isObject())throw new IOException("Owned merge plan must be an object");
    if(plan.has("mergeOptions")&&plan.has("mergeQualification"))throw new IOException("mergeOptions and mergeQualification cannot be combined");
    var resolved=((com.fasterxml.jackson.databind.node.ObjectNode)plan).deepCopy();
    if(!plan.has("mergeQualification"))resolved.set("mergeOptions",productionOptions(plan.path("mergeOptions")));
    return resolved;
  }
  /** Qualification retains its explicit replay policy and optional phase timers. */
  private record Transactions(boolean qualification,int rows,long bytes) {
    static Transactions from(JsonNode plan) throws IOException {
      JsonNode option=plan.path("mergeQualification");
      if(option.isMissingNode()){var selected=productionOptions(plan.path("mergeOptions"));return new Transactions(false,selected.path("transactionRows").intValue(),selected.path("transactionBytes").longValue());}
      int rows=option.path("transactionRows").asInt();long bytes=option.path("transactionBytes").asLong();
      if(!option.isObject()||!option.path("enabled").asBoolean()||!Set.of(500,2000,8000).contains(rows)||bytes<1||bytes>MAX_BYTES)
        throw new IOException("Qualification requires enabled=true, 500/2000/8000 rows and 1..128 MiB transactionBytes");
      return new Transactions(true,rows,bytes);
    }
  }
  private static final class Timings {
    long commits,commitNanos,parseNanos,combineNanos,writeNanos,advanceNanos,payloadBytes,maxJournalBytes,maxTransactionBytes,maxTransactionRows;
    void commit(Connection db,Path output,long rows,long bytes) throws Exception {
      Path journal=Path.of(output+"-journal");
      if(Files.exists(journal))maxJournalBytes=Math.max(maxJournalBytes,Files.size(journal));
      long started=System.nanoTime();db.commit();commitNanos+=System.nanoTime()-started;commits++;
      maxTransactionBytes=Math.max(maxTransactionBytes,bytes);maxTransactionRows=Math.max(maxTransactionRows,rows);
    }
  }
  private record Layer(String name,byte[] payload,int features) {}
  private record Tile(int z,int x,int y,byte[] data) implements Comparable<Tile> {
    public int compareTo(Tile other){int value=Integer.compare(z,other.z);if(value==0)value=Integer.compare(x,other.x);return value==0?Integer.compare(y,other.y):value;}
    void validate() throws IOException {if(z<0||z>13||x<0||y<0||x>=(1<<z)||y>=(1<<z))throw new IOException("Invalid source tile address");}
  }

  public static void main(String[] arguments) throws Exception {
    if(arguments.length!=2||!arguments[0].equals("--request"))throw new IllegalArgumentException("Usage: merge --request OWNED_PLAN.json");
    System.out.println(JSON.writeValueAsString(merge(JSON.readTree(Path.of(arguments[1]).toFile()))));
  }

  static List<Layer> layers(byte[] stored,int zoom,Set<String> allowed) throws IOException {
    if(stored.length>MAX_BYTES)throw new IOException("Compressed tile exceeds byte budget");
    byte[] raw=stored;
    if(stored.length>=2&&(stored[0]&255)==31&&(stored[1]&255)==139)try(var input=new GZIPInputStream(new ByteArrayInputStream(stored))){raw=input.readNBytes(MAX_BYTES+1);}
    if(raw.length>MAX_BYTES)throw new IOException("Decoded tile exceeds byte budget");
    var tile=CodedInputStream.newInstance(raw);var result=new ArrayList<Layer>();var names=new HashSet<String>();
    while(!tile.isAtEnd()) {
      if(tile.readTag()!=26)throw new IOException("Unsupported top-level MVT field");
      byte[] payload=tile.readByteArray();var layer=CodedInputStream.newInstance(payload);
      String name=null;Integer extent=null,version=null;int features=0;
      while(!layer.isAtEnd()) {
        int tag=layer.readTag(),field=tag>>>3,wire=tag&7;
        if(!Set.of(0,1,2,5).contains(wire)||field==0)throw new IOException("Unsupported MVT wire type");
        if(field==1){if(wire!=2||name!=null)throw new IOException("Invalid duplicate layer name");name=layer.readStringRequireUtf8();}
        else if(field==5){if(wire!=0||extent!=null)throw new IOException("Invalid MVT extent");extent=layer.readUInt32();}
        else if(field==15){if(wire!=0||version!=null)throw new IOException("Invalid MVT version");version=layer.readUInt32();}
        else {if(field==2){if(wire!=2)throw new IOException("Invalid MVT feature wire");features++;}if(!layer.skipField(tag))throw new IOException("Truncated MVT field");}
      }
      if(name==null||name.isEmpty()||!Objects.equals(version,2)||!Objects.equals(extent,zoom==13?16384:4096)||!names.add(name)||!allowed.contains(name))throw new IOException("Unexpected layer ownership, extent or version");
      result.add(new Layer(name,payload,features));
    }
    return result;
  }

  private static byte[] assemble(List<Layer> layers) throws IOException {
    layers.sort(Comparator.comparing(Layer::name));var names=new HashSet<String>();
    var raw=new ByteArrayOutputStream();
    for(var layer:layers) {
      if(!names.add(layer.name()))throw new IOException("Overlapping layer ownership within merged tile");
      raw.write(26);int size=layer.payload().length;
      do{int low=size&127;size>>>=7;raw.write(low|(size==0?0:128));}while(size!=0);
      raw.write(layer.payload());if(raw.size()>MAX_BYTES)throw new IOException("Merged tile exceeds byte budget");
    }
    return raw.toByteArray();
  }

  @FunctionalInterface interface Compressor { byte[] gzip(byte[] raw) throws IOException; }
  private static byte[] compress(byte[] raw) throws IOException {
    var stored=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(stored)){gzip.write(raw);}
    if(stored.size()>MAX_BYTES)throw new IOException("Merged gzip tile exceeds byte budget");return stored.toByteArray();
  }

  private record Compression(int workers, long budget) {
    static Compression from(JsonNode plan) throws IOException {
      if(!plan.has("mergeQualification")) {
        var selected=productionOptions(plan.path("mergeOptions"));return new Compression(selected.path("compressionWorkers").intValue(),selected.path("compressionQueueBytes").longValue());
      }
      var options = plan.path("mergeQualification");
      var workers = options.path("compressionWorkers");
      var bytes = options.path("compressionQueueBytes");
      int count = workers.isMissingNode() ? 1 : workers.intValue();
      long budget = bytes.isMissingNode() ? 64L << 20 : bytes.longValue();
      if ((!workers.isMissingNode() && (!workers.isIntegralNumber() || !workers.canConvertToInt()))
          || !Set.of(1, 2, 4, 8).contains(count)
          || (!bytes.isMissingNode() && (!bytes.isIntegralNumber() || !bytes.canConvertToLong()))
          || budget < 1 || budget > MAX_BYTES)
        throw new IOException("Compression requires 1/2/4/8 workers and 1..128 MiB compressionQueueBytes");
      return new Compression(count, budget);
    }
  }

  private record Pending(int z, int x, int y, long reserve, Future<byte[]> result) {}

  /** The caller owns every SQLite operation and consumes results in source-coordinate order. */
  private static final class TileWriter {
    final Connection db;
    final PreparedStatement insert;
    final Path output;
    final Transactions transactions;
    final Timings timing;
    long tiles, transactionRows, transactionBytes;

    TileWriter(Connection db, PreparedStatement insert, Path output, Transactions transactions, Timings timing) {
      this.db=db; this.insert=insert; this.output=output; this.transactions=transactions; this.timing=timing;
    }
    void commit() throws Exception {
      if (timing == null) db.commit(); else timing.commit(db, output, transactionRows, transactionBytes);
      transactionRows=0; transactionBytes=0;
    }
    void write(int z, int x, int y, byte[] data) throws Exception {
      if (transactionRows > 0 && data.length > transactions.bytes() - transactionBytes) commit();
      long phase = timing == null ? 0 : System.nanoTime();
      insert.setInt(1,z); insert.setInt(2,x); insert.setInt(3,y); insert.setBytes(4,data); insert.executeUpdate();
      tiles++; transactionRows++; transactionBytes+=data.length;
      if (timing != null) { timing.writeNanos+=System.nanoTime()-phase; timing.payloadBytes+=data.length; }
      if (transactionRows>=transactions.rows() || transactionBytes>=transactions.bytes()) commit();
      if (tiles%10000==0) System.out.println("Merged tiles="+tiles);
    }
  }

  private static final class CompressionQueue implements AutoCloseable {
    final Compression policy;
    final Compressor compressor;
    final BoundedPmtiles.TileSink sink;
    final Timings timing;
    final ExecutorService pool;
    final Deque<Pending> pending = new ArrayDeque<>();
    final LongAdder workerNanos = new LongAdder();
    long retained, peakBytes, scheduled, serialFallbacks, waitNanos;
    int peakItems;
    CompressionQueue(Compression policy, Compressor compressor, BoundedPmtiles.TileSink sink, Timings timing) {
      this.policy=policy; this.compressor=compressor; this.sink=sink; this.timing=timing;
      pool=policy.workers()>1 ? Executors.newFixedThreadPool(policy.workers()) : null;
    }
    void submit(Tile tile, boolean singleton, List<Layer> layers) throws Exception {
      long reserve = singleton ? tile.data().length : 0;
      if (!singleton && pool != null) {
        long rawLength = 0;
        for (Layer layer : layers) {
          int bytes = layer.payload().length;
          int lengthPrefix = Math.max(1, (32 - Integer.numberOfLeadingZeros(bytes) + 6) / 7);
          rawLength += 1L + lengthPrefix + bytes;
        }
        if (rawLength > MAX_BYTES) throw new IOException("Merged tile exceeds byte budget");
        // Reserve immutable input, growing gzip buffer and its final result copy.
        long gzipBound = rawLength + (rawLength + 7) / 8 + 1024;
        reserve = rawLength + 3 * gzipBound;
      }
      boolean fallback = pool != null && reserve > policy.budget();
      if (fallback) { drain(); serialFallbacks++; }
      else if (pool != null) {
        while (pending.size() >= policy.workers()*2 || reserve > policy.budget()-retained) flushFirst();
      }
      long started = timing == null ? 0 : System.nanoTime();
      byte[] input = singleton ? tile.data() : assemble(layers);
      if (pool == null || fallback || singleton && pending.isEmpty()) {
        byte[] data = singleton ? input : compressor.gzip(input);
        if (timing != null) timing.combineNanos += System.nanoTime()-started;
        sink.put(tile.z(),tile.x(),tile.y(),data);
        return;
      }
      if (timing != null) timing.combineNanos += System.nanoTime()-started;
      Future<byte[]> result;
      if (singleton) result=CompletableFuture.completedFuture(input);
      else {
        scheduled++;
        result=pool.submit(() -> {
          long begin=timing==null?0:System.nanoTime();
          try { return compressor.gzip(input); }
          finally { if(timing!=null)workerNanos.add(System.nanoTime()-begin); }
        });
      }
      pending.addLast(new Pending(tile.z(),tile.x(),tile.y(),reserve,result));
      retained+=reserve; peakBytes=Math.max(peakBytes,retained); peakItems=Math.max(peakItems,pending.size());
    }
    private void flushFirst() throws Exception {
      Pending next=pending.getFirst();
      long begin=timing==null?0:System.nanoTime();
      byte[] data;
      try { data=next.result().get(); }
      catch (ExecutionException failure) {
        if (failure.getCause() instanceof Exception cause) throw cause;
        if (failure.getCause() instanceof Error cause) throw cause;
        throw failure;
      }
      if(timing!=null)waitNanos+=System.nanoTime()-begin;
      sink.put(next.z(),next.x(),next.y(),data);
      pending.removeFirst(); retained-=next.reserve();
    }
    void drain() throws Exception { while (!pending.isEmpty()) flushFirst(); }
    Map<String,Object> diagnostics() {
      return Map.of("workers",policy.workers(),"byteBudget",policy.budget(),"peakReservedBytes",peakBytes,
        "peakPending",peakItems,"maxPending",policy.workers()*2,"submittedCombined",scheduled,
        "serialFallbacks",serialFallbacks,"overlappingWorkerNanos",workerNanos.sum(),"orderedResultWaitNanos",waitNanos);
    }
    @Override public void close() {
      if (pool!=null) {
        for (Pending item : pending) item.result().cancel(true);
        pool.shutdownNow();
        pool.close();
      }
    }
  }

  private static final class Source implements AutoCloseable {
    final Path path;final Set<String> allowed;final Connection db;final Statement statement;final ResultSet rows;final long expected;
    long count;Tile tile,previous;
    Source(JsonNode source,Path root) throws Exception {
      path=owned(root,Path.of(source.path("archive").asText()),true);
      for(String suffix:List.of("-wal","-journal"))if(Files.exists(Path.of(path+suffix)))throw new IOException("Source archive has a live/recovery journal");
      allowed=new HashSet<>();source.path("layers").forEach(value->allowed.add(value.asText()));expected=source.path("expectedTiles").asLong(-1);
      db=DriverManager.getConnection("jdbc:sqlite:"+path.toUri()+"?mode=ro");
      try {
      try(var sql=db.createStatement()){sql.execute("PRAGMA query_only=ON");sql.execute("PRAGMA cache_size=-2048");
        try(var plan=sql.executeQuery("EXPLAIN QUERY PLAN "+QUERY)){while(plan.next())if(plan.getString("detail").toUpperCase(Locale.ROOT).contains("TEMP B-TREE"))throw new IOException("Source needs an indexed coordinate scan");}}
      statement=db.createStatement();rows=statement.executeQuery(QUERY);next();
      } catch(Exception failure) { db.close(); throw failure; }
    }
    void next() throws Exception {
      if(!rows.next()){tile=null;return;}
      tile=new Tile(rows.getInt(1),rows.getInt(2),rows.getInt(3),rows.getBytes(4));tile.validate();
      if(previous!=null&&previous.compareTo(tile)>=0)throw new IOException("Duplicate/unsorted tile coordinate");previous=tile;
    }
    public void close() throws SQLException {try{rows.close();statement.close();}finally{db.close();}}
  }

  private static Path owned(Path root,Path path,boolean exists) throws IOException {
    path=path.toAbsolutePath().normalize();
    Path ancestor=path;
    while(!Files.exists(ancestor,LinkOption.NOFOLLOW_LINKS))ancestor=ancestor.getParent();
    path=ancestor.toRealPath().resolve(ancestor.relativize(path));
    if(!path.startsWith(root)||path.equals(root))throw new IOException("Archive path escapes owned root");
    for(Path current=path;current!=null;current=current.getParent())if(Files.exists(current,LinkOption.NOFOLLOW_LINKS)&&!current.toRealPath().equals(current))throw new IOException("Archive path traverses alias");
    if(exists&&!Files.isRegularFile(path)||!exists&&Files.exists(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Fresh output or existing regular source required");return path;
  }

  private static void count(List<Layer> layers,Tile tile,Map<String,long[]> counts,Map<String,MessageDigest> hashes) throws Exception {
    for(var layer:layers) {
      long[] count=counts.computeIfAbsent(layer.name(),ignored->new long[2]);count[0]++;count[1]+=layer.features();
      if(hashes!=null){var hash=hashes.get(layer.name());if(hash==null){hash=MessageDigest.getInstance("SHA-256");hashes.put(layer.name(),hash);}
        byte[] name=layer.name().getBytes(StandardCharsets.UTF_8);hash.update(ByteBuffer.allocate(24).putInt(tile.z()).putInt(tile.x()).putInt(tile.y()).putInt(name.length).putLong(layer.payload().length).array());hash.update(name);hash.update(layer.payload());}
    }
  }

  public static Map<String,Object> merge(JsonNode plan) throws Exception {
    return merge(plan, MergeOwnedArchives::compress);
  }

  static Map<String,Object> merge(JsonNode plan, Compressor compressor) throws Exception {
    String format=archiveFormat(plan.path("archiveFormat"));
    Compression.from(plan);
    plan=materializedPlan(plan);
    Transactions.from(plan); // Reject invalid tuning before recovery bindings or output creation.
    if(!plan.path("schema").asText().equals("bst.rbt.owned-layer-merge/v1"))throw new IOException("Owned merge plan required");
    if(!validSourceCount(plan,format) ||
       !Set.of("routine","deep").contains(plan.path("verificationMode").asText("routine")) ||
       plan.path("maximumOutputBytes").asLong()<4096)throw new IOException("Invalid merge mode or size budget");
    Path root=Path.of(plan.path("ownedRoot").asText()).toRealPath();
    Path output=Path.of(plan.path("output").asText()).toAbsolutePath().normalize(),report=Path.of(plan.path("report").asText()).toAbsolutePath().normalize();
    if(!output.startsWith(root)||!report.startsWith(root)) {
      root=Path.of(plan.path("ownedRoot").asText()).toAbsolutePath().normalize();
      if(!output.startsWith(root)||!report.startsWith(root))throw new IOException("Owned merge outputs required");
      output=root.toRealPath().resolve(root.relativize(output));report=root.toRealPath().resolve(root.relativize(report));root=root.toRealPath();
    }
    String digest=SourceAcquisitionSupport.fingerprint(plan);
    Path recovery=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.child(root,"merge-recovery/"+digest);
    Files.createDirectories(recovery);
    var sources=new ArrayList<Map<String,Object>>();
    for(var source:plan.path("sources")){Path path=owned(root,Path.of(source.path("archive").asText()),true);sources.add(Map.of("path",path.toString(),"identity",SourceAcquisitionSupport.identity(path)));}
    var binding=JSON.valueToTree(Map.of("plan",plan,"inputs",sources,"code",implementationIdentity()));
    if(format.equals("pmtiles"))((com.fasterxml.jackson.databind.node.ObjectNode)binding).put("writerCode",BoundedPmtiles.implementationIdentity());
    try(var lock=new org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.Locked(Path.of(output+".merge.lock"))) {
      Path bound=recovery.resolve("binding.json"),pending=recovery.resolve("pending.json");
      if(Files.exists(bound)) {
        if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(binding,JSON.readTree(bound.toFile())))throw new IOException("Merge inputs/runtime changed; use fresh merge output");
      }else org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.publish(bound,binding);
      Path stagedOutput=recovery.resolve("output."+format),stagedReport=recovery.resolve("report.json");
      JsonNode accepted;
      if(Files.exists(pending))accepted=JSON.readTree(pending.toFile());
      else {
        if(Files.exists(output)||Files.exists(report))throw new IOException("Unowned merge output already exists");
        for(Path file:List.of(stagedOutput,Path.of(stagedOutput+"-journal"),Path.of(stagedOutput+"-wal"),Path.of(stagedOutput+"-shm"),stagedReport)) {
          if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)) {
            if(Files.isSymbolicLink(file)||!file.toRealPath().getParent().equals(recovery))throw new IOException("Unfinished merge file escapes recovery root");
            Files.writeString(recovery.resolve("retired.jsonl"),JSON.writeValueAsString(Map.of("path",file.toString(),"bytes",Files.size(file),"reason","closed incomplete merge attempt"))+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            Files.delete(file);
          }
        }
        if(format.equals("pmtiles"))BoundedPmtiles.retireInterrupted(recovery);
        var staged=((com.fasterxml.jackson.databind.node.ObjectNode)plan).deepCopy();
        staged.put("output",stagedOutput.toString());staged.put("report",stagedReport.toString());
        Map<String,Object> result=execute(staged, compressor);
        for(int i=0;i<sources.size();i++)if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(sources.get(i).get("identity")),JSON.valueToTree(SourceAcquisitionSupport.identity(Path.of(sources.get(i).get("path").toString())))))throw new IOException("Merge source changed");
        accepted=JSON.valueToTree(Map.of("result",result,"outputIdentity",SourceAcquisitionSupport.identity(stagedOutput),"reportIdentity",SourceAcquisitionSupport.identity(stagedReport)));
        org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.publish(pending,accepted);
      }
      promote(stagedOutput,output,accepted.path("outputIdentity"));promote(stagedReport,report,accepted.path("reportIdentity"));
      @SuppressWarnings("unchecked") Map<String,Object> result=JSON.convertValue(accepted.path("result"),Map.class);
      return result;
    }
  }

  private static void promote(Path staging,Path destination,JsonNode expected) throws Exception {
    promote(staging,destination,expected,()->{});
  }

  @FunctionalInterface interface BeforeClaim { void run() throws Exception; }

  /** The recovery lock owns staging. Creating the final name is atomic and never replaces a competing file. */
  static void promote(Path staging,Path destination,JsonNode expected,BeforeClaim beforeClaim) throws Exception {
    Files.createDirectories(destination.getParent());
    if (!Files.exists(destination,LinkOption.NOFOLLOW_LINKS)) {
      checkPromotionIdentity(staging,expected);
      if (!Files.getFileStore(staging).equals(Files.getFileStore(destination.getParent())))
        throw new IOException("Merge promotion must remain on one volume");
      beforeClaim.run();
      try { Files.createLink(destination,staging); }
      catch (FileAlreadyExistsException collision) {
        // Only a name bound to the pending identity can be accepted below.
      }
    }
    checkPromotionIdentity(destination,expected);
    if (Files.exists(staging,LinkOption.NOFOLLOW_LINKS)) {
      checkPromotionIdentity(staging,expected);
      if (!Files.isSameFile(staging,destination))throw new IOException("Merge staging and destination differ");
      Files.delete(staging);
    }
  }

  private static void checkPromotionIdentity(Path file,JsonNode expected) throws Exception {
    if (!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)
        || !SourceAcquisitionSupport.matchesIdentity(file,expected))
      throw new IOException("Merge publication identity differs: "+file);
  }

  static String archiveFormat(JsonNode value) throws IOException {
    if(value.isMissingNode())return "mbtiles";
    if(!value.isTextual()||!Set.of("mbtiles","pmtiles").contains(value.textValue()))throw new IOException("Use archive format mbtiles or pmtiles");
    return value.textValue();
  }
  private static final class Pass {
    long copied,combined;
    Map<String,Object> compressionStats=Map.of();
  }
  private static void stream(JsonNode plan,Compressor compressor,Timings timing,List<Source> sources,
      Map<String,long[]> counts,Map<String,MessageDigest> hashes,Pass pass,BoundedPmtiles.TileSink sink) throws Exception {
    try(var queue=new CompressionQueue(Compression.from(plan),compressor,sink,timing)) {
      while(true) {
        Tile first=null;for(var source:sources)if(source.tile!=null&&(first==null||source.tile.compareTo(first)<0))first=source.tile;if(first==null)break;
        var group=new ArrayList<Source>();var layers=new ArrayList<Layer>();
        long phase=timing==null?0:System.nanoTime();
        for(var source:sources)if(source.tile!=null&&source.tile.compareTo(first)==0){var parsed=layers(source.tile.data(),first.z(),source.allowed);count(parsed,first,counts,hashes);layers.addAll(parsed);group.add(source);source.count++;}
        if(timing!=null){timing.parseNanos+=System.nanoTime()-phase;phase=System.nanoTime();}
        queue.submit(first,group.size()==1,layers);
        if(group.size()==1)pass.copied++;else pass.combined++;
        phase=timing==null?0:System.nanoTime();
        for(var source:group)source.next();
        if(timing!=null)timing.advanceNanos+=System.nanoTime()-phase;
      }
      queue.drain();
      pass.compressionStats=queue.diagnostics();
    }
    if(pass.copied+pass.combined==0)throw new IOException("No source tiles to merge");
    for(var source:sources)if(source.expected>=0&&source.count!=source.expected)throw new IOException("Source tile count differs from family QA");
  }

  private static Map<String,Object> execute(JsonNode plan, Compressor compressor) throws Exception {
    Transactions transactions=Transactions.from(plan);Timings timing=transactions.qualification()?new Timings():null;
    long started=timing==null?0:System.nanoTime();
    if(!plan.path("schema").asText().equals("bst.rbt.owned-layer-merge/v1"))throw new IOException("Owned merge plan required");
    Path root=Path.of(plan.path("ownedRoot").asText()).toRealPath();Path output=owned(root,Path.of(plan.path("output").asText()),false),report=owned(root,Path.of(plan.path("report").asText()),false);
    int sourceCount=plan.path("sources").size();long maximum=plan.path("maximumOutputBytes").asLong();
    String mode=plan.path("verificationMode").asText("routine");boolean deep=mode.equals("deep");
    if(!Set.of("routine","deep").contains(mode)||!validSourceCount(plan,archiveFormat(plan.path("archiveFormat")))||maximum<4096)throw new IOException("Invalid merge mode or size budget");
    Files.createDirectories(output.getParent());Files.createDirectories(report.getParent());
    var sources=new ArrayList<Source>();var owners=new HashSet<String>();
    var counts=new TreeMap<String,long[]>();Map<String,MessageDigest> hashes=deep?new TreeMap<>():null;
    var conserved=new TreeMap<String,String>();
    long tiles;
    var pass=new Pass();
    String format=archiveFormat(plan.path("archiveFormat"));
    Map<String,Object> direct=null;
    Class.forName("org.sqlite.JDBC");
    try {
      for(var source:plan.path("sources")){var selected=new Source(source,root);sources.add(selected);if(selected.allowed.isEmpty())throw new IOException("Declared layer owners required");for(String name:selected.allowed)if(name.equals("contours")||!owners.add(name))throw new IOException("Overlapping/excluded layer owner");}
      if(format.equals("pmtiles")){
        JsonNode reserve=plan.path("minimumFreeBytes");
        if(!reserve.isIntegralNumber()||!reserve.canConvertToLong()||reserve.longValue()<0)throw new IOException("Direct PMTiles requires minimumFreeBytes");
        direct=BoundedPmtiles.write(output,output.resolveSibling("direct-scratch"),plan.path("metadata"),reserve.longValue(),deep,
          sink->stream(plan,compressor,timing,sources,counts,hashes,pass,sink));
        if(Files.size(output)>maximum)throw new IOException("Direct PMTiles exceeds the output byte budget");
        tiles=pass.copied+pass.combined;
        if(deep)for(var hash:hashes.entrySet())conserved.put(hash.getKey(),HexFormat.of().formatHex(hash.getValue().digest()));
      }else
      try(var db=DriverManager.getConnection("jdbc:sqlite:"+output);var sql=db.createStatement()) {
        sql.execute("PRAGMA page_size=4096");sql.execute("PRAGMA journal_mode=DELETE");sql.execute("PRAGMA synchronous=FULL");sql.execute("PRAGMA cache_size=-8192");sql.execute("PRAGMA max_page_count="+maximum/4096);
        sql.execute("CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT NOT NULL)");sql.execute("CREATE TABLE tiles(zoom_level INTEGER NOT NULL,tile_column INTEGER NOT NULL,tile_row INTEGER NOT NULL,tile_data BLOB NOT NULL,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");db.setAutoCommit(false);
        TileWriter writer;
        try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(?,?,?,?)")) {
          writer=new TileWriter(db,insert,output,transactions,timing);
          stream(plan,compressor,timing,sources,counts,hashes,pass,writer::write);
          tiles=writer.tiles;
        }
        try(var insert=db.prepareStatement("INSERT INTO metadata VALUES(?,?)")){var fields=plan.path("metadata").fields();while(fields.hasNext()){var field=fields.next();insert.setString(1,field.getKey());insert.setString(2,field.getValue().isTextual()?field.getValue().asText():JSON.writeValueAsString(field.getValue()));insert.executeUpdate();}}
        writer.commit();
        if(deep) {
          try(var check=sql.executeQuery("PRAGMA quick_check")){if(!check.next()||!check.getString(1).equals("ok"))throw new IOException("Merged database integrity failed");}
          var actual=new TreeMap<String,MessageDigest>();var actualCounts=new TreeMap<String,long[]>();long checked=0;
          try(var rows=sql.executeQuery(QUERY)){while(rows.next()){var tile=new Tile(rows.getInt(1),rows.getInt(2),rows.getInt(3),rows.getBytes(4));count(layers(tile.data(),tile.z(),owners),tile,actualCounts,actual);checked++;}}
          if(checked!=tiles||!counts.keySet().equals(actualCounts.keySet())||!hashes.keySet().equals(actual.keySet()))throw new IOException("Merged conservation inventory differs");
          for(String name:counts.keySet()) {
            byte[] expected=hashes.get(name).digest();
            if(!Arrays.equals(counts.get(name),actualCounts.get(name))||!Arrays.equals(expected,actual.get(name).digest()))throw new IOException("Stored layer payload conservation differs");
            conserved.put(name,HexFormat.of().formatHex(expected));
          }
        }
      }
      var result=new LinkedHashMap<String,Object>();
      if(!transactions.qualification())result.put("mergeOptions",JSON.convertValue(plan.path("mergeOptions"),Map.class));
      result.put("archiveFormat",format);
      if(direct!=null)result.put("directPmtiles",direct);
      result.put("status","pass");result.put("verificationMode",mode);result.put("parityAccepted",false);result.put("tiles",tiles);result.put("copiedTiles",pass.copied);result.put("combinedTiles",pass.combined);
      var layerCounts=new TreeMap<String,Object>();for(var entry:counts.entrySet())layerCounts.put(entry.getKey(),Map.of("tiles",entry.getValue()[0],"features",entry.getValue()[1]));result.put("layerCounts",layerCounts);
      result.put("sourceCount",sources.size());result.put("completedSources",sources.size());result.put("sources",sources.stream().map(source->Map.of("archive",source.path.toString(),"tiles",source.count,"complete",true)).toList());
      result.put("coverage",Map.of("inlineSourcePayloadValidation",true,"mergeCounters",true,"fullStoredPayloadConservation",deep,"wholeDatabaseIntegrity",deep && direct==null));
      if(deep)result.put("layerPayloadSha256",conserved);
      if(timing!=null) {
        var metrics=new LinkedHashMap<String,Object>();
        metrics.put("compression",pass.compressionStats);
        metrics.put("transactionRows",transactions.rows());metrics.put("transactionBytes",transactions.bytes());
        metrics.put("commits",timing.commits);metrics.put("commitNanos",timing.commitNanos);
        metrics.put("parseCountNanos",timing.parseNanos);metrics.put("combineNanos",timing.combineNanos);
        metrics.put("writeNanos",timing.writeNanos);metrics.put("sourceAdvanceNanos",timing.advanceNanos);
        metrics.put("executeNanos",System.nanoTime()-started);metrics.put("payloadBytes",timing.payloadBytes);
        metrics.put("maxRollbackJournalBytes",timing.maxJournalBytes);metrics.put("maxTransactionPayloadBytes",timing.maxTransactionBytes);
        metrics.put("maxTransactionRows",timing.maxTransactionRows);metrics.put("durability","FULL");
        metrics.put("journalMode","DELETE");metrics.put("partialDatabaseResumable",false);
        result.put("mergeQualification",metrics);
      }
      Files.writeString(report,JSON.writeValueAsString(result)+"\n",StandardOpenOption.CREATE_NEW);return result;
    } finally {for(var source:sources)source.close();}
  }

  private static boolean validSourceCount(JsonNode plan,String format) {
    JsonNode sources=plan.path("sources");
    if(!sources.isArray())return false;
    if(plan.path("publicSingleArchive").asBoolean(false))return format.equals("pmtiles")&&sources.size()==1;
    return sources.size()>=2&&sources.size()<=64;
  }
}
