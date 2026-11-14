package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.*;
import org.releasablebasemaptiles.rbt.geometry.RawWaterTileStageV1.OutputFeature;
import org.releasablebasemaptiles.rbt.geometry.RawWaterTileStageV1.OutputTile;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandJournalV1.Family;

/** NEW default-off complete-family candidate. External SQLite btrees hold
 * propagation and prepared/group state. Heap owns one source/operand, one
 * adjacent attribute group, and finally one explicitly bounded encoded tile.
 * Separate owner-controlled native phases consume whole binary request files.
 * No native oracle/trace, source selector, normalization or order waiver.
 * The deterministic virtual shard assignment is a candidate scheduling choice,
 * not a claim to reproduce an unrecorded historical pthread task assignment.
 * Actual complete native/every-tile parity remains required before acceptance.
 */
public final class RawWaterExternalTilerV8 {
  public static final String ENABLE_PROPERTY = "rbt.raw_water_external_tiler_v8";
  private RawWaterExternalTilerV8() {}
  public record Limits(long maximumDatabaseBytes, long maximumPlacedRows, long maximumPlacedCommands,
                       long maximumVisitedTiles, long maximumSelectedFeatures, int maximumGroupCommands,
                       int maximumTileCommands, int maximumTileFeatures, int maximumTileBytes, long maximumArchiveBytes) {
    public Limits {
      if (maximumDatabaseBytes < 65536 || maximumDatabaseBytes > 96L << 30 || maximumPlacedRows < 1 ||
          maximumPlacedCommands < 1 || maximumVisitedTiles < 1 || maximumSelectedFeatures < 1 ||
          maximumGroupCommands < 1 || maximumGroupCommands > 2_000_000 || maximumTileCommands < 1 ||
          maximumTileCommands > 4_000_000 || maximumTileFeatures < 1 || maximumTileFeatures > 1_000_000 ||
          maximumTileBytes < 32 || maximumTileBytes > 64 << 20 || maximumArchiveBytes < 65536 || maximumArchiveBytes > 96L << 30)
        throw new IllegalArgumentException("Finite complete storage/whole-operand/tile/archive admission required");
    }
  }
  public record Configuration(Family family, Coordinate initialTile, int minimumZoom, Filter filter,
                              String sourceSignatureSha256, RawWaterCleanupStreamV1.Header perFeatureHeader,
                              RawWaterCleanupStreamV1.Header coalescedHeader, Limits limits) {
    public Configuration {
      Objects.requireNonNull(family); Objects.requireNonNull(initialTile); Objects.requireNonNull(limits);
      if (!sourceSignatureSha256.matches("[0-9a-f]{64}") || minimumZoom != (family == Family.SEASONAL ? 8 : 0) ||
          !initialTile.equals(family == Family.SEASONAL ? new Coordinate(1, 1, 0) : new Coordinate(0, 0, 0)) ||
          (filter == null) != (family == Family.SEASONAL) || perFeatureHeader.family() != family.ordinal() + 1 ||
          coalescedHeader.family() != family.ordinal() + 1 || perFeatureHeader.kind() != RawWaterCleanupStreamV1.Kind.PER_FEATURE ||
          coalescedHeader.kind() != RawWaterCleanupStreamV1.Kind.COALESCED ||
          !perFeatureHeader.sourceSignatureSha256().equals(sourceSignatureSha256) ||
          !coalescedHeader.sourceSignatureSha256().equals(sourceSignatureSha256) ||
          !perFeatureHeader.providerBinarySha256().equals(coalescedHeader.providerBinarySha256()) ||
          !perFeatureHeader.providerHelperSha256().equals(coalescedHeader.providerHelperSha256()) ||
          !perFeatureHeader.providerConfigurationSha256().equals(coalescedHeader.providerConfigurationSha256()) ||
          !perFeatureHeader.runNonceSha256().equals(coalescedHeader.runNonceSha256()) ||
          perFeatureHeader.maximumCommands() != limits.maximumGroupCommands || coalescedHeader.maximumCommands() != limits.maximumGroupCommands)
        throw new IllegalArgumentException("Whole original family/initial tile/filter/provider/source configuration differs");
    }
  }
  public record Event(String stage, Coordinate coordinate, long sourceReadSequence, List<Command> commands, int flag) {}
  @FunctionalInterface public interface Observer { void accept(Event event) throws Exception; }
  public record Preparation(long sourceFeatures, long sourcePositions, long placedRows, long placedCommands,
                            long visitedTiles, long selectedFeatures, long selectedCommands,
                            RawWaterCleanupStreamV1.Complete requests, List<String> candidateShardRounds) {}
  public record Grouping(long perFeatureReplies, long groups, long revivedFeatures, long coalescedRequests,
                         RawWaterCleanupStreamV1.Complete requests) {}
  public record Archive(long tiles, long features, long commands, long encodedBytes, long perFeatureCalls, long coalescedCalls) {}
  private record Placed(long order, long rawSource, List<Attribute> attrs, List<Command> commands) {}
  private static void enabled() {
    if (!Boolean.getBoolean(ENABLE_PROPERTY)) throw new IllegalStateException("External water tiler is default-off");
  }
  private static long tileKey(Coordinate c) { return ((long) c.z() << 28) | ((long) c.x() << 14) | c.y(); }
  private static Coordinate tile(long key) { return new Coordinate((int) (key >>> 28), (int) ((key >>> 14) & 16383), (int) (key & 16383)); }
  private static long round(double value) {
    if (!Double.isFinite(value) || Math.abs(value) >= 0x1.0p52) throw new IllegalArgumentException("Finite exact-range native rounding required");
    return NativeWaterClipV3.signedRound(value);
  }
  private static long[] bounds(List<Command> commands) {
    long[] box = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MIN_VALUE, Long.MIN_VALUE};
    for (var c : commands) if (c.operation() == 1 || c.operation() == 2) {
      box[0] = Math.min(box[0], c.x()); box[1] = Math.min(box[1], c.y()); box[2] = Math.max(box[2], c.x()); box[3] = Math.max(box[3], c.y());
    }
    return box;
  }
  private static List<Command> translate(List<Command> commands, long x, long y) {
    var result = new ArrayList<Command>(commands.size());
    for (var c : commands) result.add(new Command(c.operation(), c.operation() == 7 ? 0 : c.x() + x,
        c.operation() == 7 ? 0 : c.y() + y, 0));
    return result;
  }
  private static boolean small(List<Command> commands, int z) {
    if (commands.isEmpty()) return true; double divisor = Math.scalb(1d, 20 - z); long x = 0, y = 0;
    for (var c : commands) {
      long xx = round(c.x() / divisor), yy = round(c.y() / divisor);
      if (c.operation() == 1) { x = xx; y = yy; } else if (xx != x || yy != y) return false;
    }
    return true;
  }
  private static double area(List<Command> commands) {
    var raw = new ArrayList<TinyPolygonReducer.Command>(commands.size());
    for (var c : commands) raw.add(new TinyPolygonReducer.Command(c.operation(), c.x(), c.y()));
    double area = 0;
    for (int start = 0; start < raw.size();) {
      int end = start + 1; while (end < raw.size() && raw.get(end).operation() == 2) end++;
      area += TinyPolygonReducer.signedArea(raw, start, end); start = end;
    }
    return area;
  }
  private static byte[] commandBytes(List<Command> commands) {
    var out = ByteBuffer.allocate(Math.addExact(4, Math.multiplyExact(commands.size(), 18))).order(ByteOrder.BIG_ENDIAN);
    out.putInt(commands.size()); for (var c : commands) out.put((byte) c.operation()).put((byte) c.necessary()).putLong(c.x()).putLong(c.y());
    return out.array();
  }
  private static List<Command> commands(byte[] bytes, int maximum) throws IOException {
    var in = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
    if (bytes.length < 4) throw new IOException("Prepared command carrier truncated");
    int n = in.getInt(); if (n < 0 || n > maximum || bytes.length != 4L + 18L * n) throw new IOException("Whole stored command carrier exceeds admission");
    var result = new ArrayList<Command>(n);
    for (int i = 0; i < n; i++) {
      int op = Byte.toUnsignedInt(in.get()), necessary = Byte.toUnsignedInt(in.get()); result.add(new Command(op, in.getLong(), in.getLong(), necessary));
    }
    return result;
  }
  private static byte[] attributes(List<Attribute> values) throws IOException {
    var bytes = new ByteArrayOutputStream(); var out = new DataOutputStream(bytes); out.writeInt(values.size());
    for (var a : values) {
      text(out, a.name()); out.writeByte(a.carrier().ordinal());
      if (a.carrier() == Carrier.STRING) text(out, (String) a.value());
      else if (a.carrier() == Carrier.INT32) out.writeInt((Integer) a.value()); else out.writeBoolean((Boolean) a.value());
    }
    return bytes.toByteArray();
  }
  private static void text(DataOutputStream out, String value) throws IOException {
    byte[] raw = value.getBytes(StandardCharsets.UTF_8); if (raw.length > 65536) throw new IOException("Attribute UTF8 exceeds budget");
    out.writeInt(raw.length); out.write(raw);
  }
  private static String text(DataInputStream in) throws IOException {
    int n = in.readInt(); if (n < 0 || n > 65536) throw new IOException("Stored UTF8 exceeds budget");
    byte[] bytes = in.readNBytes(n); if (bytes.length != n) throw new EOFException("Stored UTF8 truncated");
    return StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
        .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
  }
  private static List<Attribute> attributes(byte[] bytes) throws IOException {
    var in = new DataInputStream(new ByteArrayInputStream(bytes)); int n = in.readInt(); if (n < 0 || n > 3) throw new IOException("Whole stored attribute schema differs");
    var out = new ArrayList<Attribute>(n);
    for (int i = 0; i < n; i++) {
      String name = text(in); int tag = in.readUnsignedByte(); if (tag > 2) throw new IOException("Stored attribute carrier differs");
      Object value; if (tag == 0) value = text(in); else if (tag == 1) value = in.readInt();
      else { int b = in.readUnsignedByte(); if (b > 1) throw new IOException("Stored BOOL differs"); value = b == 1; }
      out.add(new Attribute(name, Carrier.values()[tag], value));
    }
    if (in.read() != -1) throw new IOException("Trailing stored attributes"); return out;
  }
  private static Connection database(Path path, long maximum, boolean create) throws Exception {
    if (create && Files.exists(path)) throw new IOException("Fresh owned database required");
    if (!create && (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path))) throw new IOException("Bound owned checkpoint database required");
    var connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
    try (var sql = connection.createStatement()) {
      if (create) sql.execute("PRAGMA page_size=4096");
      sql.execute("PRAGMA journal_mode=DELETE"); sql.execute("PRAGMA synchronous=FULL"); sql.execute("PRAGMA cache_size=-16384");
      // All queries are primary-key ranges: no unbounded sorter/temp table is requested.
      sql.execute("PRAGMA temp_store=MEMORY"); sql.execute("PRAGMA mmap_size=0");
      try (var row = sql.executeQuery("PRAGMA max_page_count=" + maximum / 4096)) {
        if (!row.next() || row.getLong(1) > maximum / 4096) throw new IOException("Actual SQLite page cap refused");
      }
    } catch (Exception error) { connection.close(); throw error; }
    return connection;
  }
  public static final class Store implements AutoCloseable {
    private final Connection db; private final Configuration config;
    private long placedRows, placedCommands, visits, selected, selectedCommands;
    public Store(Path path, Configuration config, boolean create) throws Exception {
      enabled(); this.config = config; db = database(path, config.limits.maximumDatabaseBytes, create);
      try (var sql = db.createStatement()) {
        if (create) {
          sql.execute("CREATE TABLE state(k TEXT PRIMARY KEY,v TEXT NOT NULL) WITHOUT ROWID");
          sql.execute("CREATE TABLE sources(raw INTEGER PRIMARY KEY,position INTEGER NOT NULL,fgboffset INTEGER NOT NULL,fgbbytes INTEGER NOT NULL,queue INTEGER NOT NULL,segment INTEGER NOT NULL,serializer INTEGER NOT NULL,hilbert INTEGER NOT NULL,worldoffset INTEGER NOT NULL,propertiespresent INTEGER NOT NULL,properties BLOB NOT NULL,attrs BLOB NOT NULL,parts BLOB NOT NULL) WITHOUT ROWID");
          sql.execute("CREATE TABLE route(gen INTEGER NOT NULL,tile INTEGER NOT NULL,shard INTEGER NOT NULL CHECK(shard>=0 AND shard<64),PRIMARY KEY(gen,tile)) WITHOUT ROWID");
          sql.execute("CREATE TABLE placed(gen INTEGER NOT NULL,shard INTEGER NOT NULL,tile INTEGER NOT NULL,ord INTEGER NOT NULL,raw INTEGER NOT NULL,attrs BLOB NOT NULL,commands BLOB NOT NULL,PRIMARY KEY(gen,shard,tile,ord)) WITHOUT ROWID");
          sql.execute("CREATE TABLE prepared(seq INTEGER PRIMARY KEY,tile INTEGER NOT NULL,raw INTEGER NOT NULL,attrs BLOB NOT NULL,area INTEGER NOT NULL,commands BLOB NOT NULL,requestsha TEXT NOT NULL) WITHOUT ROWID");
          sql.execute("CREATE TABLE groups(seq INTEGER PRIMARY KEY,tile INTEGER NOT NULL,raw INTEGER NOT NULL,attrs BLOB NOT NULL,commands BLOB NOT NULL,native_sequence INTEGER NOT NULL,requestsha TEXT NOT NULL) WITHOUT ROWID");
          put("source", config.sourceSignatureSha256); put("phase", "empty");
        } else if (!get("source").equals(config.sourceSignatureSha256)) throw new IOException("Exact whole source checkpoint signature differs");
      }
      db.setAutoCommit(false);
      org.releasablebasemaptiles.rbt.runtime.SqliteJournalAdmissionV3.verifyBeforePayload(db,path,org.releasablebasemaptiles.rbt.runtime.SqliteJournalAdmissionV3.Kind.STATE,config.limits.maximumDatabaseBytes);
    }
    private String get(String key) throws SQLException {
      try (var query = db.prepareStatement("SELECT v FROM state WHERE k=?")) {
        query.setString(1, key); try (var rows = query.executeQuery()) { if (!rows.next()) throw new SQLException("Required checkpoint state absent"); return rows.getString(1); }
      }
    }
    private void put(String key, String value) throws SQLException {
      try (var query = db.prepareStatement("INSERT OR REPLACE INTO state VALUES(?,?)")) { query.setString(1, key); query.setString(2, value); query.executeUpdate(); }
    }
    private void phase(String expected) throws Exception { if (!get("phase").equals(expected)) throw new IOException("Whole stage checkpoint phase differs"); }
    private void placed(PreparedStatement insert, int generation, int shard, Coordinate xyz, Placed row) throws Exception {
      if (placedRows >= config.limits.maximumPlacedRows || Math.addExact(placedCommands, row.commands.size()) > config.limits.maximumPlacedCommands)
        throw new IOException("Complete cumulative propagation budget exceeded: rows="+placedRows+"/"+config.limits.maximumPlacedRows+", commands="+placedCommands+"+"+row.commands.size()+"/"+config.limits.maximumPlacedCommands+"; live database cap is separate="+config.limits.maximumDatabaseBytes);
      try (var route = db.prepareStatement("INSERT INTO route VALUES(?,?,?) ON CONFLICT(gen,tile) DO UPDATE SET shard=CASE WHEN route.shard=excluded.shard THEN route.shard ELSE -1 END")) {
        route.setInt(1,generation);route.setLong(2,tileKey(xyz));route.setInt(3,shard);route.executeUpdate();
      }
      insert.setInt(1, generation); insert.setInt(2, shard); insert.setLong(3, tileKey(xyz)); insert.setLong(4, row.order);
      insert.setLong(5, row.rawSource); insert.setBytes(6, attributes(row.attrs)); insert.setBytes(7, commandBytes(row.commands)); insert.executeUpdate();
      placedRows++; placedCommands += row.commands.size();
    }
    public void seed(RawWaterWorldReadStreamV2.Input source, RawWaterWorldReadStreamV2.Admission admission) throws Exception {
      phase("empty"); if (source.binding().family() != config.family) throw new IOException("Whole source family differs");
      try (var add = db.prepareStatement("INSERT INTO placed VALUES(?,?,?,?,?,?,?)");
           var original = db.prepareStatement("INSERT INTO sources VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
        long[] position = {0};
        var totals = RawWaterWorldReadStreamV2.read(source, admission, new RawWaterWorldReadStreamV2.Visitor() {
          @Override public void begin(RawWaterWorldReadStreamV2.Input input) {}
          @Override public void feature(RawWaterWorldReadStreamV2.Row row) throws Exception {
            var p = row.provenance(); long order = position[0]++;
            original.setLong(1, p.rawReadSequence()); original.setLong(2, order); original.setLong(3, p.originalFgbByteOffset());
            original.setInt(4, p.originalFgbBufferBytes()); original.setLong(5, p.queueNumber()); original.setInt(6, p.segment());
            original.setLong(7, p.serializerSequence()); original.setLong(8, p.unsignedHilbertIndex()); original.setLong(9, p.worldRecordOffset());
            original.setInt(10, row.originalPropertyVectorPresent() ? 1 : 0); original.setBytes(11, row.originalPropertyBytes()); original.setBytes(12, attributes(row.attributes()));
            var parts = new ByteArrayOutputStream(); var out = new DataOutputStream(parts); out.writeInt(row.originalPartRingLengths().size());
            for (var part : row.originalPartRingLengths()) { out.writeInt(part.size()); for (int ring : part) out.writeInt(ring); }
            original.setBytes(13, parts.toByteArray()); original.executeUpdate();
            int z = config.initialTile.z(); long x = z == 0 ? 0 : (long) config.initialTile.x() << (32 - z), y = z == 0 ? 0 : (long) config.initialTile.y() << (32 - z);
            placed(add, 0, 0, config.initialTile, new Placed(order, p.rawReadSequence(), row.attributes(), translate(row.importedCommands(), -x, -y)));
            if (position[0] % 512 == 0) db.commit();
          }
          @Override public void complete(RawWaterWorldReadStreamV2.Totals value) {}
        });
        if (totals.features() != position[0]) throw new IOException("Complete seed source conservation differs");
        put("features", Long.toString(totals.features())); put("positions", Long.toString(totals.coordinates())); put("phase", "seeded"); db.commit();
      } catch (Exception error) { rollbackPreserving(db,error); throw error; }
    }
    public Preparation prepare(Path requestFile, Observer observer) throws Exception {
      return prepareFrom(requestFile, observer, 0, 0, 0);
    }
    /** This is own source-derived staged data, never native/reference trace
     * substitution. Owner must bind the qualified audit and byte-exact terminal
     * checkpoint BEFORE opening this store. The full original active-shard list
     * is retained; a resumed suffix never changes task%threads scheduling. */
    public Map<String,Object> resumePreparation(Path requestFile, Observer observer, int generation,
        int firstTask, long committedRequests, Path originalPartial) throws Exception {
      if (!Boolean.getBoolean("rbt.raw_water_checkpoint_resume_v1") || generation < 0 || generation > 13 || firstTask < 0 || committedRequests < 1)
        throw new IOException("Default-off qualified source checkpoint continuation required");
      phase("seeded");
      try (var sql=db.createStatement(); var rows=sql.executeQuery("SELECT COUNT(*),MIN(seq),MAX(seq) FROM prepared")) {
        rows.next(); if (rows.getLong(1)!=committedRequests || rows.getLong(2)!=1 || rows.getLong(3)!=committedRequests)
          throw new IOException("Every committed prepared prefix sequence must exist exactly once");
      }
      try (var sql=db.createStatement();var rows=sql.executeQuery("SELECT MIN(gen),MAX(gen) FROM placed")) {
        rows.next(); if(rows.getInt(1)!=generation || rows.getInt(2)>generation+1)
          throw new IOException("Exact adjacent-generation checkpoint frontier required");
      }
      int[] active=activeShards(generation);
      if(firstTask>active.length)throw new IOException("Qualified committed task boundary exceeds FULL active task list");
      var before=Files.readAttributes(originalPartial,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
      if(!before.isRegularFile() || Files.isSymbolicLink(originalPartial) || before.size()>config.perFeatureHeader.maximumBytes())
        throw new IOException("Whole actual original failed transport binding required");
      Preparation result=prepareFrom(requestFile,observer,generation,firstTask,committedRequests);
      // Exact equality includes the rolled-back task tail. It must be computed
      // again in the same source order and may not be silently discarded.
      try(var original=Files.newInputStream(originalPartial);var actual=Files.newInputStream(requestFile)) {
        byte[] left=new byte[1<<20],right=new byte[1<<20];long position=0;int count;
        while((count=original.read(left))!=-1){int n=0;while(n<count){int amount=actual.read(right,n,count-n);if(amount<0)throw new IOException("New complete transport shorter than actual failed prefix");n+=amount;}
          for(int i=0;i<count;i++)if(left[i]!=right[i])throw new IOException("Actual failed transport prefix differs at byte "+(position+i));position+=count;}
        if(position!=before.size())throw new IOException("Every old partial byte must be conserved");
      }
      var after=Files.readAttributes(originalPartial,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
      if(after.size()!=before.size() || !after.lastModifiedTime().equals(before.lastModifiedTime()) || !Objects.equals(after.fileKey(),before.fileKey()))
        throw new IOException("Original partial transport changed during continuation");
      return Map.of("preparation",result,"inheritedCommittedRequests",committedRequests,
          "originalPartialPrefixBytesExact",before.size(),"firstGeneration",generation,"firstTask",firstTask,
          "historicalUnloggedCountersReconstructed",false,"counterScope","Placed counters charge the initial checkpoint frontier plus NEW placements; selected count includes the verified committed prefix. Stage digest/visits cover NEW computation only.");
    }
    private Preparation prepareFrom(Path requestFile, Observer observer, int firstGeneration, int firstTask, long committedRequests) throws Exception {
      phase("seeded"); Objects.requireNonNull(observer); var rounds = new ArrayList<String>();
      // Source seed storage is counted in the same finite cumulative propagation budget.
      try (var sql = db.createStatement(); var rows = sql.executeQuery("SELECT COUNT(*),COALESCE(SUM((LENGTH(commands)-4)/18),0) FROM placed")) {
        rows.next(); placedRows = rows.getLong(1); placedCommands = rows.getLong(2);
      }
      try (var output = new RawWaterCleanupStreamV1.RequestWriter(requestFile, config.perFeatureHeader);
           var add = db.prepareStatement("INSERT INTO placed VALUES(?,?,?,?,?,?,?)");
           var save = db.prepareStatement("INSERT INTO prepared VALUES(?,?,?,?,?,?,?)")) {
        if(committedRequests>0) {
          try(var sql=db.createStatement();var rows=sql.executeQuery("SELECT seq,tile,raw,commands,requestsha FROM prepared ORDER BY seq")) {
            long next=1;
            while(rows.next()) {
              if(rows.getLong(1)!=next++)throw new IOException("Committed prefix sequence gap/reorder");
              var raw=commands(rows.getBytes(4),config.limits.maximumGroupCommands);
              var request=output.append(tile(rows.getLong(2)),rows.getLong(3),raw);
              if(request.sequence()!=rows.getLong(1) || !request.requestSha256().equals(rows.getString(5)))
                throw new IOException("Every rebuilt committed source/XYZ/four-field request SHA must remain exact");
              selected++;selectedCommands=Math.addExact(selectedCommands,raw.size());
            }
            if(selected!=committedRequests)throw new IOException("Every committed prefix request required before new geometry");
          }
        }
        for (int generation = firstGeneration; generation < 14; generation++) {
          int[] active = activeShards(generation); if (active.length == 0) break;
          int threads = Integer.highestOneBit(Math.max(1, Math.min(16, active.length))), childShards = 64 / threads;
          int increment = (31 - Integer.numberOfLeadingZeros(childShards)) / 2;
          rounds.add("generation="+generation+",nonempty="+active.length+",threads="+threads+",childShards="+childShards+",maxIncrement="+increment+",assignment=candidate-shard-order-round-robin");
          for (int task = generation == firstGeneration ? firstTask : 0; task < active.length; task++) {
            int shard = active[task], worker = task % threads;
            try (var query = db.prepareStatement("SELECT tile,ord,raw,attrs,commands FROM placed WHERE gen=? AND shard=? ORDER BY tile,ord")) {
              query.setInt(1, generation); query.setInt(2, shard);
              try (var rows = query.executeQuery()) {
                long previousTile = -1; TinyPolygonReducer reducer = null;
                while (rows.next()) {
                  long key = rows.getLong(1); Coordinate xyz = tile(key); int z = xyz.z();
                  if (key != previousTile) {
                    if (++visits > config.limits.maximumVisitedTiles) throw new IOException("Complete tile visitation budget exceeded");
                    previousTile = key; reducer = new TinyPolygonReducer(z, 12, 2, 0);
                  }
                  var placed = new Placed(rows.getLong(2), rows.getLong(3), attributes(rows.getBytes(4)), commands(rows.getBytes(5), 2_000_000));
                  var raw = placed.commands; long[] box = bounds(raw); observer.accept(new Event("clip-before", xyz, placed.rawSource, raw, -1));
                  var clipped = NativeWaterClipV3.clipToTile(raw, z, 5); raw = clipped.commands(); observer.accept(new Event("clip-after", xyz, placed.rawSource, raw, clipped.clippedAway() ? 1 : 0));
                  if (clipped.clippedAway()) continue;
                  int nextzoom = z + 1; if (nextzoom < config.minimumZoom) nextzoom = Math.min(config.minimumZoom, z + increment);
                  if (z < 13 && !raw.isEmpty()) {
                    if (clipped.wrapCopies() > 0) { box[0] = 0; box[2] = 1L << 32; }
                    int span = 1 << (nextzoom - z); long divisor = 1L << (32 - nextzoom - 8); int[] child = new int[4];
                    for (int k = 0; k < 4; k++) { long value = box[k] / divisor + (k < 2 ? -6 : 5); if (value < 0) value = 0; if (value >= 256L * span) value = 256L * (span - 1); child[k] = (int) (value / 256); }
                    long extent = 1L << (32 - nextzoom);
                    for (int xo = child[0]; xo <= child[2]; xo++) for (int yo = child[1]; yo <= child[3]; yo++) {
                      var childTile = new Coordinate(nextzoom, xyz.x() * span + xo, xyz.y() * span + yo);
                      int local = ((childTile.x() << increment) | (childTile.y() & ((1 << increment) - 1))) & (childShards - 1);
                      placed(add, generation + 1, worker * childShards + local, childTile,
                          new Placed(placed.order, placed.rawSource, placed.attrs, translate(raw, -xo * extent, -yo * extent)));
                    }
                  }
                  if (z < config.minimumZoom) continue;
                  var attrs = new LinkedHashMap<String, Object>(); for (var a : placed.attrs) attrs.put(a.name(), a.value());
                  boolean include = config.filter == null || config.filter.accepts(attrs, z); observer.accept(new Event("filter", xyz, placed.rawSource, raw, include ? 1 : 0)); if (!include) continue;
                  boolean simplify = true;
                  if (z < 13) {
                    var before = new ArrayList<TinyPolygonReducer.Command>(raw.size()); for (var c : raw) before.add(new TinyPolygonReducer.Command(c.operation(), c.x(), c.y()));
                    var reduced = reducer.reduce(before); var value = new ArrayList<Command>(reduced.commands().size());
                    for (var c : reduced.commands()) value.add(new Command(c.operation(), c.x(), c.y(), 0)); raw = value; simplify = reduced.stillNeedsSimplification();
                    observer.accept(new Event("tiny", xyz, placed.rawSource, raw, reduced.reducedAway() ? 1 : 0)); if (raw.isEmpty()) continue;
                  }
                  if (small(raw, z)) continue; double area = area(raw);
                  if (z < 13 && simplify) { var value = z < 4 ? NativeWaterLowZoomSimplifyV1.simplify(raw, z, 12) : NativeWaterCommandsV1.simplify(raw, z, 12); if (value.size() >= 3) raw = value; }
                  observer.accept(new Event("simplify", xyz, placed.rawSource, raw, -1)); int detail = z == 13 ? 14 : 12; double scale = Math.scalb(1d, 32 - detail - z);
                  var scaled = new ArrayList<Command>(raw.size()); for (var c : raw) scaled.add(new Command(c.operation(), round(c.x() / scale), round(c.y() / scale), c.necessary()));
                  if (selected >= config.limits.maximumSelectedFeatures) throw new IOException("Complete selected feature budget exceeded");
                  var request = output.append(xyz, placed.rawSource, scaled); observer.accept(new Event("scale", xyz, placed.rawSource, scaled, -1)); selected++; selectedCommands = Math.addExact(selectedCommands, scaled.size());
                  save.setLong(1, request.sequence()); save.setLong(2, key); save.setLong(3, placed.rawSource); save.setBytes(4, attributes(placed.attrs));
                  save.setLong(5, Double.doubleToRawLongBits(area)); save.setBytes(6, commandBytes(scaled)); save.setString(7, request.requestSha256()); save.executeUpdate();
                }
              }
            }
            db.commit();
          }
          try (var remove = db.prepareStatement("DELETE FROM placed WHERE gen=?")) { remove.setInt(1, generation); remove.executeUpdate(); } db.commit();
        }
        var complete = output.finish(); if (complete.requests() != selected) throw new IOException("Prepared/native request conservation differs");
        put("phase", "prepared"); put("per_feature_calls", Long.toString(selected)); db.commit();
        return new Preparation(Long.parseLong(get("features")), Long.parseLong(get("positions")), placedRows, placedCommands, visits, selected, selectedCommands, complete, List.copyOf(rounds));
      } catch (Exception error) { rollbackPreserving(db,error); throw error; }
    }
    private int[] activeShards(int generation) throws SQLException {
      var active = new ArrayList<Integer>();
      try (var query = db.prepareStatement("SELECT shard FROM placed WHERE gen=? GROUP BY shard ORDER BY shard")) {
        query.setInt(1, generation); try (var rows = query.executeQuery()) { while (rows.next()) { int n = rows.getInt(1); if (n < 0 || n >= 64) throw new SQLException("Original shard index differs"); active.add(n); } }
      }
      return active.stream().mapToInt(Integer::intValue).toArray();
    }
    public Grouping group(Path perFeatureRequests, String requestSha, Path perFeatureReplies, String replySha, Path coalescedRequests) throws Exception {
      phase("prepared"); long replies = 0, groups = 0, revived = 0; long lastTile = -1, firstSource = -1, members = 0;
      List<Attribute> lastAttrs = List.of(); var accumulated = new ArrayList<Command>();
      try (var requests = new RawWaterCleanupStreamV1.RequestReader(perFeatureRequests, requestSha, config.perFeatureHeader);
           var outputs = new RawWaterCleanupStreamV1.ReplyReader(perFeatureReplies, replySha, config.perFeatureHeader, requestSha);
           var nativeGroups = new RawWaterCleanupStreamV1.RequestWriter(coalescedRequests, config.coalescedHeader);
           var sql = db.createStatement(); var rows = sql.executeQuery("SELECT seq,tile,raw,attrs,area,commands,requestsha FROM prepared ORDER BY seq");
           var save = db.prepareStatement("INSERT INTO groups VALUES(?,?,?,?,?,?,?)")) {
        while (rows.next()) {
          var request = requests.next(); long key = rows.getLong(2), source = rows.getLong(3); var xyz = tile(key);
          var before = commands(rows.getBytes(6), config.limits.maximumGroupCommands);
          if (request == null || request.sequence() != rows.getLong(1) || request.sourceReadSequence() != source || !request.coordinate().equals(xyz) ||
              !request.commands().equals(before) || !request.requestSha256().equals(rows.getString(7))) throw new IOException("Every prepared/native request/source/XYZ/sequence differs");
          var reply = outputs.next(request); replies++; var clean = reply.commands();
          if (clean.size() < 3) { clean = revive(before, Double.longBitsToDouble(rows.getLong(5)), xyz); if (!clean.isEmpty()) revived++; }
          var attrs = attributes(rows.getBytes(4));
          if (members != 0 && (key != lastTile || !attrs.equals(lastAttrs))) {
            saveGroup(save, ++groups, lastTile, firstSource, lastAttrs, accumulated, members, nativeGroups); accumulated = new ArrayList<>(); members = 0;
          }
          if (members == 0) { lastTile = key; firstSource = source; lastAttrs = attrs; }
          if ((long) accumulated.size() + clean.size() > config.limits.maximumGroupCommands) throw new IOException("Whole adjacent group exceeds admitted native operand; splitting forbidden");
          accumulated.addAll(clean); members++;
          if (replies % 512 == 0) db.commit();
        }
        if (members != 0) saveGroup(save, ++groups, lastTile, firstSource, lastAttrs, accumulated, members, nativeGroups);
        if (requests.next() != null || outputs.next(null) != null || requests.completeRequests() != replies || outputs.completeRequests() != replies || replies != Long.parseLong(get("per_feature_calls")))
          throw new IOException("Complete native per-feature footer/conservation differs");
        var complete = nativeGroups.finish(); put("coalesced_calls", Long.toString(complete.requests())); put("phase", "grouped"); db.commit();
        return new Grouping(replies, groups, revived, complete.requests(), complete);
      } catch (Exception error) { rollbackPreserving(db,error); throw error; }
    }
    private void saveGroup(PreparedStatement save, long sequence, long key, long raw, List<Attribute> attrs, List<Command> commands,
                           long members, RawWaterCleanupStreamV1.RequestWriter writer) throws Exception {
      long call = 0; String identity = ""; if (members > 1) { var request = writer.append(tile(key), raw, commands); call = request.sequence(); identity = request.requestSha256(); }
      save.setLong(1, sequence); save.setLong(2, key); save.setLong(3, raw); save.setBytes(4, attributes(attrs)); save.setBytes(5, commandBytes(commands)); save.setLong(6, call); save.setString(7, identity); save.executeUpdate();
    }
    public Archive archive(Path requestsPath, String requestSha, Path repliesPath, String replySha, Path archivePath) throws Exception {
      phase("grouped"); long tiles = 0, features = 0, commands = 0, bytes = 0, calls = 0, lastTile = -1; int tileCommands = 0;
      var tileFeatures = new ArrayList<OutputFeature>();
      try (var requests = new RawWaterCleanupStreamV1.RequestReader(requestsPath, requestSha, config.coalescedHeader);
           var outputs = new RawWaterCleanupStreamV1.ReplyReader(repliesPath, replySha, config.coalescedHeader, requestSha);
           var archive = database(archivePath, config.limits.maximumArchiveBytes, true); var schema = archive.createStatement();
           var sql = db.createStatement(); var rows = sql.executeQuery("SELECT tile,raw,attrs,commands,native_sequence,requestsha FROM groups ORDER BY seq")) {
        schema.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");
        schema.execute("CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT NOT NULL) WITHOUT ROWID"); archive.setAutoCommit(false);
        org.releasablebasemaptiles.rbt.runtime.SqliteJournalAdmissionV3.verifyBeforePayload(archive,archivePath,org.releasablebasemaptiles.rbt.runtime.SqliteJournalAdmissionV3.Kind.ARCHIVE,config.limits.maximumArchiveBytes);
        try (var insert = archive.prepareStatement("INSERT INTO tiles VALUES(?,?,?,?)")) {
          while (rows.next()) {
            long key = rows.getLong(1), source = rows.getLong(2); var value = commands(rows.getBytes(4), config.limits.maximumGroupCommands);
            if (rows.getLong(5) != 0) {
              var request = requests.next();
              if (request == null || request.sequence() != rows.getLong(5) || !request.coordinate().equals(tile(key)) || request.sourceReadSequence() != source ||
                  !request.commands().equals(value) || !request.requestSha256().equals(rows.getString(6))) throw new IOException("Whole coalesced group/source/XYZ/order differs");
              value = outputs.next(request).commands(); calls++;
            }
            if (lastTile != -1 && key != lastTile) {
              if (!tileFeatures.isEmpty()) { bytes += writeTile(insert, tile(lastTile), tileFeatures); tiles++; features += tileFeatures.size(); commands += tileCommands; }
              tileFeatures = new ArrayList<>(); tileCommands = 0; archive.commit();
            }
            lastTile = key; value = RawWaterExternalTilerV8.close(value);
            if (!value.isEmpty()) {
              if ((long) tileCommands + value.size() > config.limits.maximumTileCommands || tileFeatures.size() >= config.limits.maximumTileFeatures)
                throw new IOException("Whole tile command/feature heap admission exceeded");
              tileCommands += value.size(); tileFeatures.add(new OutputFeature(source, attributes(rows.getBytes(3)), value));
            }
          }
          if (lastTile != -1 && !tileFeatures.isEmpty()) { bytes += writeTile(insert, tile(lastTile), tileFeatures); tiles++; features += tileFeatures.size(); commands += tileCommands; }
          if (requests.next() != null || outputs.next(null) != null || requests.completeRequests() != calls || outputs.completeRequests() != calls || calls != Long.parseLong(get("coalesced_calls")))
            throw new IOException("Complete coalesced native footer/conservation differs");
          try (var meta = archive.prepareStatement("INSERT INTO metadata VALUES(?,?)")) {
            String layer = switch (config.family) { case INLAND -> "water_polygon"; case OCEAN -> "ocean_polygon"; case SEASONAL -> "inland_water_intermittent_polygon"; };
            for (var entry : Map.of("name", layer, "format", "pbf", "type", "overlay", "version", "1", "minzoom", Integer.toString(config.minimumZoom), "maxzoom", "13",
                "rbt:raw_water_source_signature", config.sourceSignatureSha256).entrySet()) { meta.setString(1, entry.getKey()); meta.setString(2, entry.getValue()); meta.executeUpdate(); }
          }
          archive.commit(); put("phase", "finished"); db.commit();
          return new Archive(tiles, features, commands, bytes, Long.parseLong(get("per_feature_calls")), calls);
        }
      } catch (Exception error) { rollbackPreserving(db,error); throw error; }
    }
    private long writeTile(PreparedStatement insert, Coordinate xyz, List<OutputFeature> features) throws Exception {
      byte[] raw = RawWaterFamilyMvtEncoderV1.encode(config.family, new OutputTile(xyz, xyz.z() == 13 ? 14 : 12, features), config.limits.maximumTileBytes);
      insert.setInt(1, xyz.z()); insert.setInt(2, xyz.x()); insert.setInt(3, (1 << xyz.z()) - 1 - xyz.y()); insert.setBytes(4, raw); insert.executeUpdate(); return raw.length;
    }
    @Override public void close() throws SQLException { db.close(); }
  }
  /** Preserve actual producer failure if SQLite already aborted its transaction. */
  private static void rollbackPreserving(Connection db,Exception primary) {
    try { db.rollback(); } catch (Exception cleanup) { primary.addSuppressed(cleanup); }
  }
  private static List<Command> revive(List<Command> before, double area, Coordinate xyz) throws IOException {
    int detail = xyz.z() == 13 ? 14 : 12; long divisor = 1L << (32 - detail - xyz.z()); area /= divisor * divisor;
    if (area <= 0) return List.of(); double h = Math.ceil(Math.sqrt(area));
    if (!Double.isFinite(h) || h < 1 || h > 1L << 25) throw new IOException("Whole original revived rectangle exceeds budget");
    long height = (long) h, width = round(area / height); if (width == 0) width = 1;
    long x = 0, y = 0, n = 0; for (var c : before) if (c.operation() == 1 || c.operation() == 2) { x += c.x(); y += c.y(); n++; }
    if (n == 0) return List.of(); x = x / n - width / 2; y = y / n - height / 2;
    return List.of(new Command(1, x, y, 0), new Command(2, x + width, y, 0), new Command(2, x + width, y + height, 0), new Command(2, x, y + height, 0), new Command(2, x, y, 0));
  }
  private static List<Command> close(List<Command> input) throws IOException {
    var closed = new ArrayList<Command>();
    for (int start = 0; start < input.size();) {
      if (input.get(start).operation() != 1) throw new IOException("Whole final native ring lacks MoveTo");
      int end = start + 1; while (end < input.size() && input.get(end).operation() == 2) end++;
      if (end - start > 1 && (input.get(start).x() != input.get(end - 1).x() || input.get(start).y() != input.get(end - 1).y())) throw new IOException("Final native ring not closed");
      closed.addAll(input.subList(start, end - 1)); closed.add(new Command(7, 0, 0, 0)); start = end;
    }
    var first = new ArrayList<Command>(); long x = 0, y = 0;
    for (var c : closed) { if (c.operation() == 2 && c.x() == x && c.y() == y) continue; first.add(c); if (c.operation() != 7) { x = c.x(); y = c.y(); } }
    var out = new ArrayList<Command>();
    for (int i = 0; i < first.size(); i++) {
      var c = first.get(i); if (c.operation() == 1) { if (i + 1 == first.size() || first.get(i + 1).operation() == 1) continue; if (first.get(i + 1).operation() == 7) { i++; continue; } } out.add(c);
    }
    return out;
  }
}
