package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;
import org.releasablebasemaptiles.rbt.layers.BuildingRules;
import org.releasablebasemaptiles.rbt.layers.LandcoverLayers;

/** 009's two-phase 100 km / 1 mm dissolve, one source cascade level at a time.
 * Whole polygons are assigned by bbox centre, never clipped at the cell boundary.
 * Only the current original-feature cascade and current per-cell results stay on disk.
 */
public final class DeferredLandcover {
  private static final String RAW = "landcover_source", PARTS = "landcover_pass1";
  private static final double CIRC = OsmMappings.EARTH_CIRCUMFERENCE;
  private static final AffineTransformation TO_METRES = new AffineTransformation(CIRC,0,-CIRC/2,0,-CIRC,CIRC/2);
  private static final AffineTransformation TO_WORLD = new AffineTransformation(1/CIRC,0,0.5,0,-1/CIRC,0.5);
  private static final PrecisionModel GRID = new PrecisionModel(1000);
  private final SpatialStore store;
  private final int maximumRecords, maximumVertices;
  private final boolean partitionEnabled;
  private final boolean nativeUnionEnabled;
  private final int threads;
  /** Experimental source loading; eager remains the production oracle until regional qualification. */
  public enum AdjacencySourceMode { EAGER, LAZY }
  private final AdjacencySourceMode adjacencySourceMode;
  private ParallelWaterUnion parallelJts;
  private final AtomicLong sourceRows = new AtomicLong();
  private final ObjectMapper json = new ObjectMapper();
  private final WKBReader reader = new WKBReader();
  public DeferredLandcover(SpatialStore store, int maximumRecords, int maximumVertices) {
    this(store,maximumRecords,maximumVertices,false);
  }
  public DeferredLandcover(SpatialStore store, int maximumRecords, int maximumVertices, boolean partitionEnabled) {
    this(store,maximumRecords,maximumVertices,partitionEnabled,"jts");
  }
  public DeferredLandcover(SpatialStore store, int maximumRecords, int maximumVertices, boolean partitionEnabled, String kernel) {
    this(store,maximumRecords,maximumVertices,partitionEnabled,kernel,1);
  }
  public DeferredLandcover(SpatialStore store, int maximumRecords, int maximumVertices, boolean partitionEnabled, String kernel, int threads) {
    this(store,maximumRecords,maximumVertices,partitionEnabled,kernel,threads,
      AdjacencySourceMode.valueOf(System.getProperty("rbt.landcover_adjacency_source_mode","eager").toUpperCase(java.util.Locale.ROOT)));
  }
  public DeferredLandcover(SpatialStore store, int maximumRecords, int maximumVertices, boolean partitionEnabled, String kernel,
      int threads, AdjacencySourceMode adjacencySourceMode) {
    this.adjacencySourceMode=java.util.Objects.requireNonNull(adjacencySourceMode);
    if (!List.of("jts","geos").contains(kernel) || partitionEnabled && kernel.equals("geos")) throw new IllegalArgumentException("Select JTS with optional partition, or whole-group GEOS");
    this.store = store; this.maximumRecords = maximumRecords; this.maximumVertices = maximumVertices; this.partitionEnabled = partitionEnabled;
    this.nativeUnionEnabled = kernel.equals("geos");
    if(threads<1 || threads>64)throw new IllegalArgumentException("Land-cover threads must be 1..64");
    this.threads=threads;
  }
  public void add(long id, Geometry world, Map<String,Object> attributes, int currentZoom, int joinTop, int minimumZoom) {
    addMetres(id,TO_METRES.transform(world),attributes,currentZoom,joinTop,minimumZoom);
  }
  /** Preserve an already projected source cascade without a world/metres round trip. */
  public void addMetres(long id, Geometry metres, Map<String,Object> attributes, int currentZoom, int joinTop, int minimumZoom) {
    if (metres.isEmpty()) return;
    if (sourceRows.incrementAndGet() > maximumRecords) throw new SourceBudgetExceeded("Land-cover source row budget exceeded: " + maximumRecords);
    var attrs = new LinkedHashMap<>(attributes); attrs.put("_currentZoom",currentZoom); attrs.put("_joinTop",joinTop); attrs.put("_minimumZoom",minimumZoom);
    try { attrs.put("_key",json.writeValueAsString(Arrays.asList(attrs.get("subclass"),attrs.get("leaf_type"),attrs.get("leaf_cycle"),attrs.get("intermittent")))); }
    catch (Exception e) { throw new IllegalArgumentException("Cannot encode land-cover dissolve key",e); }
    store.add(RAW,id,attrs,metres);
  }
  public static final class SourceBudgetExceeded extends Error { public SourceBudgetExceeded(String message) { super(message); } }

  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    var timing=new JoinTiming();
    var connection = store.connection(); var levels = new ArrayList<Map<String,Object>>(); long largestIndex = 0;
    // The partial index orders grouping keys without sorting/copying all geometry blobs.
    // The cascade scan below explicitly uses the independent family/FID index while keys change.
    try (var sql = connection.createStatement()) {
      sql.execute("CREATE INDEX landcover_groups ON features(json_extract(attrs,'$._key'),json_extract(attrs,'$._cellx'),json_extract(attrs,'$._celly'),source_id,fid) WHERE family='landcover_source'");
    }
    boolean sharedNative=nativeUnionEnabled && NativeGeometryWorkers.configuredWorkers()>1;
    var nativeUnion = nativeUnionEnabled && !sharedNative && sourceRows.get()>0 ? new NativeLandcoverUnion(store.path.resolveSibling(store.path.getFileName()+".geos"),maximumVertices) : null;
    parallelJts=!nativeUnionEnabled && threads>1?new ParallelWaterUnion(threads):null;
    Map<String,Object> workDiagnostics;
    try (nativeUnion;var jts=parallelJts;
         var work=new OrderedWorkQueue<ComputedGroup>("landcover-group",threads,maximumVertices);
         var sourceWork=new OrderedWorkQueue<SourceUpdate>("landcover-cascade",threads,64L*1024*1024);
         var partition = partitionEnabled ? new LandcoverCellPartition(connection,maximumRecords,maximumVertices) : null) {
      for (int zoom = 13; zoom >= 4; zoom--) {
        timing.phase("sourceCascadeAndDrain");
        long[] updates = new long[3]; final int level=zoom;
        try (var query = connection.prepareStatement("SELECT fid,attrs,geom,xmin,xmax,ymin,ymax FROM features INDEXED BY features_family WHERE family='landcover_source' AND json_extract(attrs,'$._joinTop')>=? AND json_extract(attrs,'$._minimumZoom')<=? ORDER BY fid")) {
          query.setInt(1,zoom); query.setInt(2,zoom);
          try (var rows = query.executeQuery()) {
            while (rows.next()) {
              long fid = rows.getLong(1); var attrs = attributes(rows.getString(2));
              int previous = ((Number)attrs.get("_currentZoom")).intValue();
              // add() rejects empty geometry, and every later geometry update below does too.
              // An unchanged level needs only the already stored double-precision envelope.
              var box = new org.locationtech.jts.geom.Envelope(rows.getDouble(4),rows.getDouble(5),rows.getDouble(6),rows.getDouble(7));
              byte[] raw=previous==zoom?null:rows.getBytes(3);
              sourceWork.submit(Math.max(1,raw==null?256:raw.length),()->cascade(fid,attrs,previous,level,box,raw),update->{
                if(update.deleted){store.delete(update.fid);return;}
                if(update.geometry==null){store.updateAttributes(update.fid,update.attrs);updates[1]++;}
                else{store.update(update.fid,update.attrs,update.geometry);updates[2]++;}
                updates[0]++;
              });
            }
          }
        }
        sourceWork.drain();connection.commit();
        timing.phase("cellGroupsAndDrain");
        int[] partCount = {0};
        var cellStats = new LinkedHashMap<String,Long>();
        cellStats.put("cellGroups",0L); cellStats.put("maximumCellInputVertices",0L); cellStats.put("maximumCellComponentVertices",0L);
        cellStats.put("partitionedCells",0L); cellStats.put("partitionedCellComponents",0L);
        cellStats.put("partitionedCellVertices",0L); cellStats.put("cellEnvelopeAdjacencyPairs",0L); cellStats.put("cellComponentIndexBytes",0L);
        var group = new ArrayList<Geometry>(); Map<String,Object> groupAttrs = null; String previousKey = null;
        int previousX = 0, previousY = 0; long vertices = 0; boolean oversized = false;
        try (var query = connection.prepareStatement("SELECT attrs,geom FROM features INDEXED BY landcover_groups WHERE family='landcover_source' AND json_extract(attrs,'$._joinTop')>=? AND json_extract(attrs,'$._minimumZoom')<=? AND json_extract(attrs,'$._currentZoom')=? ORDER BY json_extract(attrs,'$._key'),json_extract(attrs,'$._cellx'),json_extract(attrs,'$._celly'),source_id,fid")) {
          query.setInt(1,zoom); query.setInt(2,zoom); query.setInt(3,zoom);
          try (var rows = query.executeQuery()) {
            while (rows.next()) {
              var attrs = attributes(rows.getString(1)); String key = string(attrs,"_key"); int x = ((Number)attrs.get("_cellx")).intValue(), y = ((Number)attrs.get("_celly")).intValue();
              if (groupAttrs!=null && (!key.equals(previousKey) || x!=previousX || y!=previousY)) {
                finishCell(group,groupAttrs,partCount,oversized,zoom,partition,cellStats,nativeUnion,work);
                group.clear(); vertices = 0; oversized = false; groupAttrs = null;
              }
              groupAttrs = attrs; previousKey = key; previousX = x; previousY = y;
              if (oversized) continue; // Re-read this entire cell from disk, one component at a time.
              Geometry shape = areal(reader.read(rows.getBytes(2))); if (shape.isEmpty()) continue;
              vertices += shape.getNumPoints();
              if (vertices > maximumVertices) {
                if (!partitionEnabled) throw new IllegalStateException("Land-cover z"+zoom+" cell "+x+","+y+" exceeds union vertex budget "+maximumVertices+"; experimental cell partition is disabled pending geometry acceptance");
                oversized = true; group.clear();
              }
              else group.add(shape);
            }
          }
        }
        if (groupAttrs!=null) finishCell(group,groupAttrs,partCount,oversized,zoom,partition,cellStats,nativeUnion,work);
        work.drain();
        connection.commit();
        Map<String,Object> joined = reconcile(zoom,partCount[0],profile,collectors,next,nativeUnion,work,timing);
        var record = new LinkedHashMap<>(joined); record.putAll(cellStats); record.put("zoom",zoom); record.put("sourceRows",updates[0]); record.put("sourceMetadataOnlyUpdates",updates[1]); record.put("sourceGeometryUpdates",updates[2]); record.put("cellPolygonParts",partCount[0]); levels.add(record);
        largestIndex = Math.max(largestIndex,((Number)joined.get("componentIndexBytes")).longValue());
        store.deleteFamily(PARTS);
      }
      timing.phase("queueAndWorkerClose");
      workDiagnostics=Map.of("groups",work.diagnostics(),"sourceCascade",sourceWork.diagnostics(),"jtsUnion",parallelJts==null?Map.of():parallelJts.diagnostics());
    }
    timing.phase("finalCleanupAndReport");
    store.deleteFamily(RAW);
    var result=Map.<String,Object>of("sourceRows",sourceRows.get(),"levels",levels,"maximumComponentIndexBytes",largestIndex,"precisionGridMetres",0.001,"cellWidthMetres",100000,
      "unionKernel",nativeUnionEnabled?"geos":"jts","workers",workDiagnostics,"nativeUnion",sharedNative?Map.of("mode","shared-native-pool","pool",NativeGeometryWorkers.diagnostics()):nativeUnion==null?Map.of("completedCalls",0):nativeUnion.summary());
    if(timing.enabled) {
      var measured=new LinkedHashMap<>(result);measured.put("qualificationTiming",timing.report());return measured;
    }
    return result;
  }
  /** Qualification-only contiguous caller-wall intervals; worker sums are not additive to these phases. */
  private static final class JoinTiming {
    final boolean enabled=Boolean.getBoolean("rbt.landcover_join_qualification");
    private final long started=enabled?System.nanoTime():0;
    private long boundary=started;
    private String current="setup";
    private final Map<String,Long> phases=new LinkedHashMap<>();
    void phase(String next) {
      if(!enabled)return;
      long now=System.nanoTime(),elapsed=now-boundary;
      phases.merge(current,elapsed,Long::sum);
      PerformanceTrace.event("landcover-qualification/"+current,"complete",elapsed/1e9);
      boundary=now;current=next;
    }
    Map<String,Object> report() {
      long ended=System.nanoTime();phases.merge(current,ended-boundary,Long::sum);
      return Map.of("wallNanos",ended-started,"phaseNanos",Map.copyOf(phases),
        "overlap","Caller wall phases are contiguous and disjoint. Source, group, adjacency and emission workers overlap inside their owning phase; all are drained before the next phase. Native per-worker sums overlap these phases and may exceed wall time. Downstream rendering can overlap every emission phase; its final drain is outside finish and remains the separate PerformanceTrace render-drain stage. Phase trace-write overhead is charged to the following phase.");
    }
  }
  private record SourceUpdate(long fid,Map<String,Object> attrs,Geometry geometry,boolean deleted) {}
  private record ComputedGroup(Geometry geometry,Map<String,Object> attrs) {}
  private SourceUpdate cascade(long fid,Map<String,Object> attrs,int previous,int zoom,org.locationtech.jts.geom.Envelope box,byte[] raw) throws Exception {
    Geometry shape=null;
    if(previous!=zoom) {
      if(previous!=zoom+1)throw new IllegalStateException("Land-cover cascade skipped a source zoom");
      shape=new WKBReader().read(raw);double threshold=LandcoverLayers.resolution(zoom-1);
      if(shape.getArea()<=threshold*threshold)return new SourceUpdate(fid,attrs,null,true);
      shape=LandcoverLayers.simplify(shape,LandcoverLayers.resolution(zoom));
      if(shape.isEmpty())return new SourceUpdate(fid,attrs,null,true);
      box=shape.getEnvelopeInternal();
    }
    attrs.put("_currentZoom",zoom);attrs.put("_cellx",(int)Math.floor((box.getMinX()+box.getMaxX())/200000));attrs.put("_celly",(int)Math.floor((box.getMinY()+box.getMaxY())/200000));
    return new SourceUpdate(fid,attrs,shape,false);
  }
  private void finishCell(List<Geometry> group, Map<String,Object> attrs, int[] count, boolean oversized, int zoom,
      LandcoverCellPartition partition, Map<String,Long> stats, NativeLandcoverUnion nativeUnion,OrderedWorkQueue<ComputedGroup> work) throws Exception {
    stats.merge("cellGroups",1L,Long::sum);
    if (!oversized) {
      long vertices = group.stream().mapToLong(Geometry::getNumPoints).sum();
      stats.merge("maximumCellInputVertices",vertices,Math::max);
      if (!group.isEmpty()) {
        var parts=List.copyOf(group);var attributes=new LinkedHashMap<>(attrs);String context="z"+zoom+" cell "+attrs.get("_cellx")+","+attrs.get("_celly")+" key "+attrs.get("_key");
        work.submit(Math.max(1,vertices),()->new ComputedGroup(union(parts,nativeUnion,context,true),attributes),result->storeCell(result.geometry,result.attrs,count));
      } return;
    }
    work.drain();
    var result = partition.union(zoom,string(attrs,"_key"),((Number)attrs.get("_cellx")).intValue(),((Number)attrs.get("_celly")).intValue(),shapes -> storeCell(union(shapes,null,"partitioned cell",true),attrs,count));
    stats.merge("partitionedCells",1L,Long::sum); stats.merge("partitionedCellComponents",(long)result.components(),Long::sum);
    stats.merge("partitionedCellVertices",result.vertices(),Long::sum); stats.merge("cellEnvelopeAdjacencyPairs",result.adjacencyPairs(),Long::sum);
    stats.merge("cellComponentIndexBytes",result.indexBytes(),Math::max);
    stats.merge("maximumCellInputVertices",result.vertices(),Math::max); stats.merge("maximumCellComponentVertices",result.maximumComponentVertices(),Math::max);
  }
  private Geometry union(List<Geometry> group,NativeLandcoverUnion nativeUnion,String context,boolean cell) throws Exception {
    // JTS's single-input fast path may return its input without applying GRID.
    // The existing JTS mode forces grid alignment; native mode preserves the actual GEOS output.
    if(nativeUnionEnabled && NativeGeometryWorkers.configuredWorkers()>1)return NativeGeometryWorkers.apply("union",group,context,maximumVertices);
    if(nativeUnion!=null)return nativeUnion.union(group,context);
    Geometry merged=parallelJts==null?UnaryUnionNG.union(group,GRID):parallelJts.submit(group,GRID).get();
    return cell?GeometryPrecisionReducer.reduce(merged,GRID):merged;
  }
  private void storeCell(Geometry merged,Map<String,Object> attributes,int[] count) throws Exception {
    var attrs = new LinkedHashMap<>(attributes); attrs.remove("_currentZoom"); attrs.remove("_joinTop"); attrs.remove("_minimumZoom");
    for (Polygon polygon : polygons(merged)) {
      if (count[0] >= maximumRecords) throw new IllegalStateException("Land-cover cell result record budget exceeded: " + maximumRecords);
      store.add(PARTS,++count[0],attrs,polygon);
    }
  }
  private Map<String,Object> reconcile(int zoom, int count, RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next, NativeLandcoverUnion nativeUnion,OrderedWorkQueue<ComputedGroup> work,JoinTiming timing) throws Exception {
    timing.phase("reconcileSetupAndSnapshot");
    var connection = store.connection(); var components = new IntComponents(count); for (int id=1;id<=count;id++) components.add(id);
    long[] pairs={0};
    Map<String,Object> snapshot=Map.of();
    String snapshotPath=System.getProperty("rbt.landcover_adjacency_snapshot_path");
    if(snapshotPath!=null && zoom==Integer.getInteger("rbt.landcover_adjacency_snapshot_zoom",13))
      snapshot=captureAdjacencySnapshot(store,java.nio.file.Path.of(snapshotPath));
    timing.phase("indexedAdjacencyAndDrain");
    var adjacencyDiagnostics=adjacency(store.path,connection,threads,adjacencySourceMode,false,(id,edges)->{
      for(int other:edges)components.union(id,other);pairs[0]+=edges.length;
    });
    timing.phase("componentGroupingEmissionAndDrains");
    long[] emitted = {0}; long clusters = 0;Map<String,Object> emissionWorkers;
    try(var emissions=new OrderedWorkQueue<List<Emission>>("landcover-project-area",threads,2L*maximumVertices)) {
    try (var sql = connection.createStatement()) { sql.execute("DROP TABLE IF EXISTS landcover_clusters"); sql.execute("CREATE TABLE landcover_clusters(cluster INTEGER,fid INTEGER PRIMARY KEY)"); }
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT fid,source_id,attrs,geom FROM features WHERE family='landcover_pass1' ORDER BY source_id");
         var insert = connection.prepareStatement("INSERT INTO landcover_clusters VALUES(?,?)")) {
      while (rows.next()) {
        int id = rows.getInt(2);
        if (components.size(id)==1) submitEmission(emissions,reader.read(rows.getBytes(4)),attributes(rows.getString(3)),zoom,profile,collectors,next,emitted);
        else { insert.setInt(1,components.root(id)); insert.setLong(2,rows.getLong(1)); insert.executeUpdate(); }
      }
    }
    connection.commit();
    try (var sql = connection.createStatement()) { sql.execute("CREATE INDEX landcover_cluster_roots ON landcover_clusters(cluster)"); }
    try (var sql = connection.createStatement(); var roots = sql.executeQuery("SELECT DISTINCT cluster FROM landcover_clusters ORDER BY cluster");
         var shapes = connection.prepareStatement("SELECT f.attrs,f.geom FROM landcover_clusters c JOIN features f USING(fid) WHERE c.cluster=? ORDER BY f.source_id")) {
      while (roots.next()) {
        shapes.setInt(1,roots.getInt(1)); var group = new ArrayList<Geometry>(); Map<String,Object> attrs = null; int vertices = 0;
        try (var rows = shapes.executeQuery()) {
          while (rows.next()) {
            Geometry shape = reader.read(rows.getBytes(2)); vertices = Math.addExact(vertices,shape.getNumPoints());
            if (vertices > maximumVertices) throw new IllegalStateException("Land-cover z"+zoom+" cross-cell cluster exceeds union vertex budget "+maximumVertices+"; partition/reconcile it");
            group.add(shape); if (attrs==null) attrs = attributes(rows.getString(1));
          }
        }
        var attributes=attrs;var parts=List.copyOf(group);
        String context="z"+zoom+" cross-cell root "+roots.getInt(1)+" key "+attrs.get("_key");
        work.submit(Math.max(1,vertices),()->new ComputedGroup(union(parts,nativeUnion,context,false),attributes),result->submitEmission(emissions,result.geometry,result.attrs,zoom,profile,collectors,next,emitted));clusters++;
      }
    }
    work.drain();
    emissions.drain();emissionWorkers=emissions.diagnostics();
    }
    try (var sql = connection.createStatement()) { sql.execute("DROP TABLE landcover_clusters"); }
    connection.commit();
    timing.phase("levelCleanupAndReport");
    return Map.of("crossCellAdjacencyPairs",pairs[0],"crossCellClusters",clusters,"outputPolygons",emitted[0],"componentIndexBytes",components.bytes(),"adjacencyWorkers",adjacencyDiagnostics.get("workers"),"adjacencyReaders",adjacencyDiagnostics.get("readers"),"adjacencyQualification",adjacencyDiagnostics.get("qualification"),"emissionWorkers",emissionWorkers,"adjacencySnapshot",snapshot);
  }
  /** Qualification-only fresh pass-1 snapshot; capture time is outside adjacency timing.
   * Enable with -Drbt.landcover_adjacency_snapshot_path=<owned fresh database> and optional
   * -Drbt.landcover_adjacency_snapshot_zoom=13. Copies committed exact features and their
   * matching conservative RTree together; no producer writes run during this operation.
   */
  public static Map<String,Object> captureAdjacencySnapshot(SpatialStore store,java.nio.file.Path destination) throws Exception {
    var source=store.path.toAbsolutePath().normalize();var target=destination.toAbsolutePath().normalize();
    if(target.equals(source))throw new IllegalArgumentException("Snapshot must differ from active spatial store");
    java.nio.file.Files.createDirectories(target.getParent());
    // Exclusive ownership, rather than SQLite silently opening an existing qualification DB.
    java.nio.file.Files.createFile(target);
    var connection=store.connection();long started=System.nanoTime();boolean attached=false;
    try {
      try(var attach=connection.prepareStatement("ATTACH DATABASE ? AS landcover_snapshot")) {
        attach.setString(1,target.toString());attach.execute();attached=true;
      }
      try(var sql=connection.createStatement()) {
        sql.execute("CREATE TABLE landcover_snapshot.features(fid INTEGER PRIMARY KEY,family TEXT NOT NULL,source_id INTEGER,attrs TEXT NOT NULL,geom BLOB NOT NULL,xmin REAL,xmax REAL,ymin REAL,ymax REAL)");
        sql.execute("INSERT INTO landcover_snapshot.features SELECT * FROM main.features WHERE family='landcover_pass1' ORDER BY fid");
        sql.execute("CREATE INDEX landcover_snapshot.features_family ON features(family)");
        sql.execute("CREATE VIRTUAL TABLE landcover_snapshot.bounds USING rtree(fid,xmin,xmax,ymin,ymax)");
        sql.execute("INSERT INTO landcover_snapshot.bounds SELECT b.* FROM main.bounds b JOIN main.features f ON f.fid=b.fid WHERE f.family='landcover_pass1' ORDER BY b.fid");
      }
      connection.commit();
    } catch(Exception error) {connection.rollback();throw error;}
    finally {if(attached)try(var sql=connection.createStatement()){sql.execute("DETACH DATABASE landcover_snapshot");}}
    return Map.of("path",target.toString(),"bytes",java.nio.file.Files.size(target),"captureSeconds",(System.nanoTime()-started)/1e9);
  }
  @FunctionalInterface public interface AdjacencyEdges { void accept(int id,int[] edges) throws Exception; }
  private record AdjacencyResult(int[] edges,long candidates,long sourceBytes,boolean prepared) {}
  /** Read-only bounded replay of an immutable pass-1 snapshot; commits are in source-id order. */
  public static Map<String,Object> replayAdjacency(java.nio.file.Path database,int threads,AdjacencySourceMode mode,
      AdjacencyEdges next) throws Exception {
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+database.toAbsolutePath().toUri()+"?mode=ro")) {
      try(var sql=connection.createStatement()) { sql.execute("PRAGMA query_only=ON");sql.execute("PRAGMA cache_size=-4096");sql.execute("PRAGMA mmap_size=0"); }
      return adjacency(database,connection,threads,java.util.Objects.requireNonNull(mode),true,next);
    }
  }
  private static Map<String,Object> adjacency(java.nio.file.Path database,java.sql.Connection connection,int threads,
      AdjacencySourceMode mode,boolean forceQualification,AdjacencyEdges next) throws Exception {
    boolean lazy=mode==AdjacencySourceMode.LAZY;
    boolean measured=forceQualification || lazy || Boolean.getBoolean("rbt.landcover_adjacency_qualification") || Boolean.getBoolean("rbt.landcover_join_qualification");
    // Lazy records retain scalars only. Reserve the same source WKB bytes as the eager queue,
    // plus a conservative 256 + 2*attrs.length scalar/string proxy. This prevents small lazy
    // records from admitting more concurrently resident large source geometries. Pending item
    // cap remains 2*threads, active source/prepared pairs <= threads; candidate geometry cache
    // remains <= 1M vertices/16,384 entries per worker, with one transient candidate as before.
    String columns=lazy?"fid,source_id,attrs,xmin,xmax,ymin,ymax,length(geom)":"fid,source_id,attrs,geom";
    long[] totals=measured?new long[9]:null;
    Map<String,Object> workers,readers;
    long started=measured?System.nanoTime():0;
    try(var inputs=new SpatialReadWorkers(database);var work=new OrderedWorkQueue<Object>("landcover-adjacency",threads,64L*1024*1024);
        var sql=connection.createStatement();var rows=sql.executeQuery("SELECT "+columns+" FROM features WHERE family='landcover_pass1' ORDER BY source_id")) {
      while(rows.next()) {
        long fid=rows.getLong(1);int id=rows.getInt(2);String attributes=rows.getString(3);
        var storedBox=lazy?new org.locationtech.jts.geom.Envelope(rows.getDouble(4),rows.getDouble(5),rows.getDouble(6),rows.getDouble(7)):null;
        byte[] bytes=lazy?null:rows.getBytes(4);long sourceLength=lazy?rows.getLong(8):bytes.length;
        long weight=Math.max(1,sourceLength+(lazy?256L+2L*attributes.length():0));
        work.submit(weight,()->{
          var input=inputs.get();var attrs=input.attrs(attributes);
          Geometry shape=lazy?null:input.wkb.read(bytes);
          var box=lazy?storedBox:shape.getEnvelopeInternal();
          var prepared=lazy?null:PreparedGeometryFactory.prepare(shape);
          long fetched=measured&&!lazy?bytes.length:0,candidateCount=0;
          // Independent prepared statements permit the source PK lookup while candidates are open.
          var neighbors=input.statement("SELECT f.source_id,f.geom,f.fid FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='landcover_pass1' AND f.source_id>? AND json_extract(f.attrs,'$._key')=? AND (json_extract(f.attrs,'$._cellx')!=? OR json_extract(f.attrs,'$._celly')!=?) AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?");
          neighbors.setInt(1,id);neighbors.setString(2,string(attrs,"_key"));neighbors.setObject(3,attrs.get("_cellx"));neighbors.setObject(4,attrs.get("_celly"));
          neighbors.setDouble(5,box.getMaxX());neighbors.setDouble(6,box.getMinX());neighbors.setDouble(7,box.getMaxY());neighbors.setDouble(8,box.getMinY());
          int[] edges=new int[16];int size=0;
          try(var candidates=neighbors.executeQuery()) {
            while(candidates.next()) {
              if(measured)candidateCount++;
              if(prepared==null) {
                var source=input.statement("SELECT geom FROM features WHERE fid=?");source.setLong(1,fid);
                try(var row=source.executeQuery()) {
                  if(!row.next())throw new IllegalStateException("Missing immutable land-cover source: "+fid);
                  byte[] raw=row.getBytes(1);if(measured)fetched=raw.length;shape=input.wkb.read(raw);
                }
                prepared=PreparedGeometryFactory.prepare(shape);
              }
              if(prepared.intersects(input.geometry(candidates,3,2))) {
                if(size==1_000_000)throw new IllegalStateException("Land-cover adjacency row exceeds one-million-edge budget");
                if(size==edges.length)edges=java.util.Arrays.copyOf(edges,Math.min(1_000_000,size*2));
                edges[size++]=candidates.getInt(1);
              }
            }
          }
          int[] result=java.util.Arrays.copyOf(edges,size);
          return measured?new AdjacencyResult(result,candidateCount,fetched,prepared!=null):result;
        },value->{
          if(!measured){next.accept(id,(int[])value);return;}
          var result=(AdjacencyResult)value;
          next.accept(id,result.edges);totals[0]++;totals[1]+=result.candidates;
          if(result.candidates==0)totals[2]++;else if(result.edges.length==0)totals[3]++;else totals[4]++;
          totals[5]+=result.sourceBytes;if(result.prepared)totals[6]++;
          totals[7]+=result.edges.length;totals[8]=Math.max(totals[8],result.candidates);
        });
      }
      work.drain();workers=work.diagnostics();readers=inputs.diagnostics();
    }
    if(!measured)return Map.of("workers",workers,"readers",readers,"qualification",Map.of("sourceMode","eager"));
    var qualification=new LinkedHashMap<String,Object>();
    qualification.put("sourceMode",mode.name().toLowerCase(java.util.Locale.ROOT));qualification.put("sourceRows",totals[0]);
    qualification.put("sqlCandidates",totals[1]);qualification.put("zeroCandidateRows",totals[2]);
    qualification.put("candidateRowsWithNoExactHit",totals[3]);qualification.put("candidateRowsWithExactHit",totals[4]);
    qualification.put("sourceWkbBytesFetched",totals[5]);qualification.put("preparedSources",totals[6]);
    qualification.put("exactHits",totals[7]);qualification.put("exactMisses",totals[1]-totals[7]);
    qualification.put("maximumCandidatesPerRow",totals[8]);qualification.put("joinWallSeconds",(System.nanoTime()-started)/1e9);
    qualification.put("queueWeightProxy",lazy?"source WKB length + 256 + 2*attribute characters":"source WKB length");
    return Map.of("workers",workers,"readers",readers,"qualification",qualification);
  }
  private static List<Polygon> polygons(Geometry geometry) {
    var result = new ArrayList<Polygon>(); appendPolygons(geometry,result); return result;
  }
  private static void appendPolygons(Geometry geometry, List<Polygon> next) {
    if (geometry.isEmpty()) return;
    if (geometry instanceof Polygon polygon) next.add(polygon);
    else for (int i=0;i<geometry.getNumGeometries();i++) { Geometry part = geometry.getGeometryN(i); if (part!=geometry) appendPolygons(part,next); }
  }
  static Geometry areal(Geometry geometry) { return geometry.getFactory().buildGeometry(polygons(geometry)); }
  @SuppressWarnings("unchecked") private Map<String,Object> attributes(String text) throws Exception { return json.readValue(text,Map.class); }
  private record Emission(Geometry world,Map<String,Object> attrs) {}
  private static void submitEmission(OrderedWorkQueue<List<Emission>> work,Geometry geometry,Map<String,Object> attributes,int zoom,RbtProfile profile,FeatureCollector.Factory collectors,Consumer<FeatureCollector.Feature> next,long[] emitted) throws Exception {
    work.submit(Math.max(1,geometry.getNumPoints()),()->prepareEmission(geometry,attributes,zoom),parts->{
      for(var part:parts){var source=SimpleFeature.fromWorldGeometry(part.world);var features=collectors.get(source);
        profile.emitGeometry("landcover_polygon",source,features,part.attrs,part.world);for(var feature:features)next.accept(feature);emitted[0]++;
      }
    });
  }
  private static List<Emission> prepareEmission(Geometry geometry, Map<String,Object> attributes, int zoom) {
    var result=new ArrayList<Emission>();
    for (Polygon polygon : polygons(geometry)) {
      Geometry world = TO_WORLD.transform(polygon); float area = (float)BuildingRules.groundArea(GeoUtils.worldToLatLonCoords(world)); if (area<=1) continue;
      var attrs = new LinkedHashMap<>(attributes); attrs.keySet().removeIf(key -> key.startsWith("_")); attrs.put("z_level",zoom); attrs.put("area",area);
      result.add(new Emission(world,attrs));
    }
    return result;
  }
}
