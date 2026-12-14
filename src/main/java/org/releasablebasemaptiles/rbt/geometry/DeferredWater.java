package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.releasablebasemaptiles.rbt.RbtProfile;

/** Pre-tiling water connectivity/union, following the pinned SQL's z12 cap policy. */
public final class DeferredWater {
  private static final System.Logger LOGGER = System.getLogger(DeferredWater.class.getName());
  private static final Map<String,Object> UNION_ATTRIBUTES = Map.of("subclass", "water", "z_level", 12, "capped", false);
  private static final double GRID = 0.000001;
  private final SpatialStore store;
  private final int maximumRecords;
  private final int maximumClusterVertices;
  private final int unionThreads;
  private final int connectivityThreads;
  public DeferredWater(SpatialStore store, int maximumRecords, int maximumClusterVertices) {
    this(store, maximumRecords, maximumClusterVertices, 1);
  }
  public DeferredWater(SpatialStore store, int maximumRecords, int maximumClusterVertices, int unionThreads) {
    this(store, maximumRecords, maximumClusterVertices, unionThreads, unionThreads);
  }
  public DeferredWater(SpatialStore store, int maximumRecords, int maximumClusterVertices, int unionThreads, int connectivityThreads) {
    if (connectivityThreads < 1 || connectivityThreads > 64) throw new IllegalArgumentException("Water connectivity threads must be 1..64");
    if (unionThreads < 1 || unionThreads > 64) throw new IllegalArgumentException("Water union threads must be 1..64");
    if (maximumClusterVertices < 1) throw new IllegalArgumentException("Water vertex budget must be positive");
    this.store = store; this.maximumRecords = maximumRecords; this.maximumClusterVertices = maximumClusterVertices;
    this.unionThreads = unionThreads;
    this.connectivityThreads = connectivityThreads;
  }
  public void add(long id, Geometry geometry, int zoom) { store.add("water", id, Map.of("subclass", "water", "z_level", zoom), geometry); }
  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    return PerformanceTrace.measureJoin("water", progress -> finish(profile, collectors, next, progress));
  }
  private Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors,
      Consumer<FeatureCollector.Feature> next, PerformanceTrace.JoinProgress progress) throws Exception {
    var connection = store.connection();
    int waterRecords;
    try (var sql = connection.createStatement(); var result = sql.executeQuery("SELECT count(*) FROM features WHERE family='water'")) {
      long count = result.getLong(1);
      if (count > maximumRecords || count >= Integer.MAX_VALUE) throw new IllegalStateException("Water connectivity index exceeds configured record budget: " + count);
      waterRecords = (int) count;
    }
    progress.phase("component-index", 0, waterRecords);
    // Shared store FIDs also count roads, forests and other dependency families.
    // Keep their 64-bit identity on disk and allocate heap only for water rows.
    try(var sql=connection.createStatement()) {
      sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER NOT NULL UNIQUE)");
      sql.execute("INSERT INTO water_component_ids SELECT fid,row_number() OVER(ORDER BY fid) FROM features WHERE family='water'");
    }
    var components = new IntComponents(waterRecords);
    for(int id=1;id<=waterRecords;id++)components.add(id);
    var reader = new WKBReader();
    var recovery = new Recovery();
    // Make the completed source/compact-ID tables visible to read-only workers.
    connection.commit();
    progress.processed(waterRecords);
    progress.phase("connectivity", 0, waterRecords);
    var connectivity = PerformanceTrace.measure("water-connectivity",()->ParallelWaterConnectivity.compute(store.path, waterRecords, components, connectivityThreads));
    progress.processed(waterRecords);
    progress.phase("source-emission", 0, waterRecords);
    long adjacencyPairs = (long) connectivity.get("adjacencyPairs");
    try (var sql = connection.createStatement()) {
      sql.execute("CREATE TABLE water_clusters(cluster INTEGER, fid INTEGER PRIMARY KEY)");
    }
    var json = new ObjectMapper(); long members = 0;long sourceEmissionStart=System.nanoTime();PerformanceTrace.event("water-source-emission","start",0);
    // The compact table covers all and only water rows, and its primary key is the source FID.
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT f.fid,f.source_id,f.attrs,f.geom,d.cid FROM water_component_ids d CROSS JOIN features f ON f.fid=d.fid ORDER BY d.fid");
         var clusterInsert = connection.prepareStatement("INSERT INTO water_clusters(cluster,fid) VALUES(?,?)")) {
      while (rows.next()) {
        int id = rows.getInt(5); boolean touching = components.size(id) > 1;
        @SuppressWarnings("unchecked") Map<String,Object> attrs = json.readValue(rows.getString(3), Map.class);
        attrs.put("capped", touching);
        long sourceId = rows.getLong(2);
        var geometry = reader.read(rows.getBytes(4));
        if (geometry.getNumPoints() > maximumClusterVertices) {
          recovery.sources++;
          warn("source", sourceId, geometry.getNumPoints(), "emitting bounded polygon pieces");
        }
        emitBounded(geometry, sourceId, attrs, profile, collectors, next, recovery);
        if (touching) { clusterInsert.setInt(1, components.root(id)); clusterInsert.setLong(2, rows.getLong(1)); clusterInsert.executeUpdate(); members++; }
      }
    }
    PerformanceTrace.event("water-source-emission","complete",(System.nanoTime()-sourceEmissionStart)/1e9);
    progress.processed(waterRecords);
    progress.phase("cluster-index");
    connection.commit();
    try (var sql = connection.createStatement()) { sql.execute("CREATE INDEX water_clusters_root ON water_clusters(cluster)"); }
    long unionStart=System.nanoTime();PerformanceTrace.event("water-unions","start",0);
    progress.phase("cluster-merge-and-emission");
    long clusters = 0;
    Map<String,Object> unionDiagnostics;
    boolean wholeOversized = "geos-oversized".equals(System.getProperty("rbt.water_union", "jts"));
    var nativeWater = wholeOversized ? new NativeWaterUnion(java.nio.file.Path.of(System.getProperty(
      "rbt.geometry_repair_directory", "test-output/geometry-repairs")).resolve("water"), maximumClusterVertices) : null;
    Merge merge;
    try (nativeWater;
         var unions = new ParallelWaterUnion(unionThreads);
         var sql = connection.createStatement(); var roots = sql.executeQuery("SELECT DISTINCT cluster FROM water_clusters ORDER BY cluster");
         var shapes = connection.prepareStatement("SELECT f.geom FROM water_clusters c JOIN features f USING(fid) WHERE c.cluster=? ORDER BY fid")) {
      merge = new Merge(unions, nativeWater, recovery, profile, collectors, next, progress);
      boolean succeeded = false;
      try {
        while (roots.next()) {
          merge.start(roots.getLong(1));
          shapes.setLong(1, merge.root);
          try (var rows = shapes.executeQuery()) {
            while (rows.next()) merge.add(reader.read(rows.getBytes(1)));
          }
          merge.complete();
          clusters++;
          if ((clusters & 255) == 0) progress.processed(clusters);
        }
        merge.drain();
        unionDiagnostics = new java.util.LinkedHashMap<>(unions.diagnostics());
        succeeded = true;
      } finally { if (!succeeded) unions.cancel(); }
    }
    if (nativeWater != null) unionDiagnostics.put("oversizedNative", nativeWater.diagnostics());
    progress.processed(clusters);
    PerformanceTrace.event("water-unions","complete",(System.nanoTime()-unionStart)/1e9);
    var result = new java.util.LinkedHashMap<String,Object>(Map.of("adjacencyPairs", adjacencyPairs, "touchingMembers", members, "clusters", clusters, "componentRecords",waterRecords,"componentIndexBytes", components.bytes(), "database", store.path.toString(),
      "union", unionDiagnostics, "connectivity", connectivity, "peakQueuedClusters", merge.peakQueuedClusters, "peakBufferedInputVertices", merge.peakBufferedVertices));
    result.put("effectiveConnectivityThreads", connectivityThreads);
    result.put("effectiveUnionThreads", unionThreads);
    result.put("vertexBudgetRecovery", recovery.diagnostics(maximumClusterVertices));
    return result;
  }

  private void warn(String scope, long id, long vertices, String action) {
    LOGGER.log(System.Logger.Level.WARNING, "Water {0} {1} exceeded the {2}-vertex budget ({3} vertices), {4}",
      scope, Long.toString(id), maximumClusterVertices, vertices, action);
  }

  private static final class Recovery {
    long sources, components, batches, oversizedOutputs, simplifiedInputs, droppedPieces;

    void record(OversizedGeometry.Result result) {
      simplifiedInputs += result.simplified();
      droppedPieces += result.dropped();
    }

    Map<String,Object> diagnostics(int limit) {
      return Map.of("maximumVertices",limit,"oversizedSources",sources,"oversizedComponents",components,
        "recoveryUnionBatches",batches,"oversizedUnionOutputs",oversizedOutputs,
        "simplifiedGeometries",simplifiedInputs,"droppedPieces",droppedPieces);
    }
  }

  private record Pending(long root, int vertices, java.util.concurrent.ForkJoinTask<Geometry> result) {}

  private final class Merge {
    private final ParallelWaterUnion unions;
    private final NativeWaterUnion nativeWater;
    private final Recovery recovery;
    private final RbtProfile profile;
    private final FeatureCollector.Factory collectors;
    private final Consumer<FeatureCollector.Feature> next;
    private final PerformanceTrace.JoinProgress progress;
    private final PrecisionModel precision = new PrecisionModel(1_000_000);
    private final int pieceLimit = Math.max(4, maximumClusterVertices);
    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private ArrayList<Geometry> parts;
    private long root, queuedVertices, peakBufferedVertices;
    private int vertices, peakQueuedClusters;
    private boolean partitioned, nativeEligible;

    Merge(ParallelWaterUnion unions, NativeWaterUnion nativeWater, Recovery recovery, RbtProfile profile,
        FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next,
        PerformanceTrace.JoinProgress progress) {
      this.unions = unions; this.nativeWater = nativeWater; this.recovery = recovery;
      this.profile = profile; this.collectors = collectors; this.next = next;
      this.progress = progress;
    }

    void start(long id) {
      root = id;
      parts = new ArrayList<>();
      vertices = 0;
      partitioned = false;
      nativeEligible = nativeWater != null;
    }

    void add(Geometry geometry) throws Exception {
      int rawVertices = geometry.getNumPoints();
      if (nativeWater == null && rawVertices <= pieceLimit)
        geometry = GeometryPrecisionReducer.reduce(geometry, precision);
      int memberLimit = nativeWater == null ? pieceLimit : Math.min(NativeWaterUnion.THRESHOLD, pieceLimit);
      if (geometry.getNumPoints() > memberLimit) {
        partition((long) vertices + geometry.getNumPoints(), memberLimit);
        recovery.record(OversizedGeometry.split(geometry, memberLimit, GRID, piece -> {
          try {
            addPiece(nativeWater == null ? GeometryPrecisionReducer.reduce(piece, precision) : piece);
          } catch (Exception failure) {
            throw new IllegalStateException("Cannot process bounded water cluster " + root, failure);
          }
        }));
      } else {
        addPiece(geometry);
      }
    }

    private void addPiece(Geometry geometry) throws Exception {
      int count = geometry.getNumPoints();
      if (count == 0) return;
      if ((long) vertices + count > maximumClusterVertices) {
        partition((long) vertices + count, maximumClusterVertices);
        flushBatch();
      }
      if (count > pieceLimit) {
        emitBounded(geometry, root, UNION_ATTRIBUTES, profile, collectors, next, recovery);
        return;
      }
      parts.add(geometry);
      vertices += count;
      peakBufferedVertices = Math.max(peakBufferedVertices, queuedVertices + vertices);
    }

    private void partition(long observed, int limit) throws Exception {
      if (partitioned) return;
      partitioned = true;
      recovery.components++;
      LOGGER.log(System.Logger.Level.WARNING, "Water cluster " + root + " exceeded a " + limit
        + "-vertex input budget (" + observed + " vertices observed), dissolving bounded batches");
      drain();
    }

    void complete() throws Exception {
      if (parts.isEmpty()) return;
      if (partitioned || nativeWater != null && vertices > NativeWaterUnion.THRESHOLD) {
        drain();
        flushBatch();
        return;
      }
      if (nativeWater != null) {
        nativeEligible = false;
        var original = parts;
        parts = new ArrayList<>();
        vertices = 0;
        for (var geometry : original) addPiece(GeometryPrecisionReducer.reduce(geometry, precision));
        if (partitioned) {
          flushBatch();
          return;
        }
      }
      if (parts.isEmpty()) return;
      while (!pending.isEmpty() && (pending.size() >= unionThreads || queuedVertices + vertices > maximumClusterVertices))
        emitNext();
      pending.addLast(new Pending(root, vertices, unions.submit(parts, precision)));
      queuedVertices += vertices;
      peakQueuedClusters = Math.max(peakQueuedClusters, pending.size());
    }

    private void flushBatch() throws Exception {
      if (parts.isEmpty()) return;
      boolean nativeBatch = nativeEligible && vertices <= maximumClusterVertices;
      if (partitioned) recovery.batches++;
      if (nativeBatch) nativeBatch(parts);
      else emitUnion(unions.submit(parts, precision).get(), root);
      parts = new ArrayList<>();
      vertices = 0;
    }

    private void nativeBatch(List<Geometry> batch) throws Exception {
      try {
        Geometry geometry;
        if (progress.enabled()) progress.activity("native-cluster/" + root);
        try { geometry = nativeWater.union(batch, root); }
        finally {
          progress.nativeCall();
          progress.activity(null);
        }
        emitUnion(geometry, root);
      } catch (NativeWaterUnion.VertexBudgetExceeded budget) {
        recovery.oversizedOutputs++;
        if (!partitioned) {
          recovery.components++;
          partitioned = true;
        }
        LOGGER.log(System.Logger.Level.WARNING, "Water cluster " + root + ": " + budget.getMessage()
          + ", retrying with bounded pieces");
        if (batch.size() == 1) {
          var geometry = batch.getFirst();
          if (geometry.getNumPoints() == 4) {
            emitUnion(GeometryPrecisionReducer.reduce(geometry, precision), root);
          } else {
            int retryLimit = Math.max(4, geometry.getNumPoints() / 2);
            recovery.record(OversizedGeometry.split(geometry, retryLimit, GRID, piece -> {
              try {
                recovery.batches++;
                nativeBatch(List.of(piece));
              } catch (Exception failure) {
                throw new IllegalStateException("Cannot retry bounded water cluster " + root, failure);
              }
            }));
          }
        } else {
          int split = batch.size() / 2;
          recovery.batches += 2;
          nativeBatch(batch.subList(0, split));
          nativeBatch(batch.subList(split, batch.size()));
        }
      }
    }

    private void emitUnion(Geometry geometry, long id) {
      if (geometry.getNumPoints() > maximumClusterVertices) {
        warn("union output", id, geometry.getNumPoints(), "emitting bounded polygon pieces");
        recovery.oversizedOutputs++;
      }
      emitBounded(geometry, id, UNION_ATTRIBUTES, profile, collectors, next, recovery);
    }

    private void emitNext() throws Exception {
      var first = pending.removeFirst();
      emitUnion(first.result.get(), first.root);
      queuedVertices -= first.vertices;
    }

    void drain() throws Exception {
      while (!pending.isEmpty()) emitNext();
    }
  }

  private void emitBounded(Geometry geometry, long id, Map<String,Object> attrs, RbtProfile profile,
      FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next, Recovery recovery) {
    if (geometry.getNumPoints() <= Math.max(4, maximumClusterVertices)) {
      emitParts(geometry, id, attrs, profile, collectors, next);
    } else {
      recovery.record(OversizedGeometry.split(geometry, Math.max(4, maximumClusterVertices), GRID,
        piece -> emitParts(piece, id, attrs, profile, collectors, next)));
    }
  }

  private static void emitParts(Geometry geometry, long id, Map<String,Object> attrs, RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) {
    if (geometry.isEmpty()) return;
    if (geometry instanceof Polygon) {
      var source = SimpleFeature.fromLatLonGeometry(geometry, id); var features = collectors.get(source);
      profile.emit("water_polygon", source, features, attrs);
      for (var feature : features) next.accept(feature);
    } else for (int i = 0; i < geometry.getNumGeometries(); i++) {
      Geometry part = geometry.getGeometryN(i); if (part != geometry) emitParts(part, id, attrs, profile, collectors, next);
    }
  }
}
