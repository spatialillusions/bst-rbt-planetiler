package org.releasablebasemaptiles.rbt.geometry;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.geom.prep.PreparedGeometry;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.precision.GeometryPrecisionReducer;

/** Read-only RTree readers; caller-owned graph uses minimum-ID roots independent of completion order. */
public final class ParallelWaterConnectivity {
  private ParallelWaterConnectivity() {}

  public static Map<String,Object> compute(Path database, int records, IntComponents components, int threads) throws Exception {
    return compute(database, records, components, threads, 512, 1_000_000);
  }

  public static Map<String,Object> compute(Path database, int records, IntComponents components,
      int threads, int batchRecords, int maximumBatchPairs) throws Exception {
    return compute(database, records, components, threads, batchRecords, maximumBatchPairs, false, false);
  }

  /** Qualification only: compare eager JDBC materialization with lazy reads under identical budgets. */
  public static Map<String,Object> computeForQualification(Path database, int records, IntComponents components,
      int threads, int batchRecords, int maximumBatchPairs, boolean eagerWkb) throws Exception {
    return compute(database, records, components, threads, batchRecords, maximumBatchPairs, true, eagerWkb);
  }

  private static Map<String,Object> compute(Path database, int records, IntComponents components,
      int threads, int batchRecords, int maximumBatchPairs, boolean qualification, boolean eagerWkb) throws Exception {
    if (threads < 1 || threads > 64 || records < 0 || batchRecords < 1 ||
        maximumBatchPairs < 1 || maximumBatchPairs > 1_000_000)
      throw new IllegalArgumentException("Invalid water connectivity worker/batch budget");
    var workers = new ConcurrentLinkedQueue<Worker>();
    var local = ThreadLocal.withInitial(() -> {
      try {
        // Preserve the serial cache's ability to retain an individual large lake.
        // Splitting one cache among workers caused repeated expensive snapping.
        var worker = new Worker(database, 1_000_000, maximumBatchPairs, qualification, eagerWkb);
        workers.add(worker); return worker;
      } catch (Exception error) { throw new IllegalStateException("Cannot open read-only water reader", error); }
    });
    var pending = new HashSet<Future<int[]>>();
    long pairs = 0; int peakBufferedPairs = 0;
    try (var executor = Executors.newFixedThreadPool(threads, runnable -> {
      var thread = new Thread(runnable, "rbt-water-connectivity"); thread.setDaemon(true); return thread;
    })) {
      var completion = new ExecutorCompletionService<int[]>(executor);
      boolean succeeded = false;
      try {
        // Long bounds prevent integer overflow at the maximum supported record count.
        for (long first = 1; first <= records; first += batchRecords) {
          if (pending.size() >= threads) {
            var completed = completion.take(); pending.remove(completed);
            int[] edges = completed.get();
            peakBufferedPairs = Math.max(peakBufferedPairs, edges.length / 2);
            for (int i=0; i<edges.length; i+=2) components.union(edges[i], edges[i+1]);
            pairs += edges.length / 2;
          }
          int low = (int) first, high = (int) Math.min(records, first + batchRecords - 1);
          pending.add(completion.submit(() -> local.get().read(low, high)));
        }
        while (!pending.isEmpty()) {
          var completed = completion.take(); pending.remove(completed);
          int[] edges = completed.get();
          peakBufferedPairs = Math.max(peakBufferedPairs, edges.length / 2);
          for (int i=0; i<edges.length; i+=2) components.union(edges[i], edges[i+1]);
          pairs += edges.length / 2;
        }
        succeeded = true;
      } finally {
        if (!succeeded) {
          for (var future : pending) future.cancel(true);
          executor.shutdownNow();
        }
      }
    } finally {
      Exception failure = null;
      for (var worker : workers) try { worker.close(); }
      catch (Exception error) { if (failure == null) failure = error; else failure.addSuppressed(error); }
      if (failure != null) throw failure;
    }
    long hits = 0, misses = 0, decodedVertices = 0, wkbMaterializations = 0, wkbBytes = 0;
    for (var worker : workers) { hits += worker.hits; misses += worker.misses; decodedVertices += worker.decodedVertices;
      wkbMaterializations += worker.wkbMaterializations; wkbBytes += worker.wkbBytes; }
    var geometryCache = new java.util.LinkedHashMap<String,Object>();
    geometryCache.put("hits", hits); geometryCache.put("misses", misses); geometryCache.put("decodedVertices", decodedVertices);
    if (qualification) {
      geometryCache.put("wkbMaterializations", wkbMaterializations); geometryCache.put("wkbBytes", wkbBytes);
      geometryCache.put("eagerWkb", eagerWkb);
    }
    return Map.of("adjacencyPairs", pairs, "threads", threads, "batchRecords", batchRecords,
      "maximumBatchPairs", maximumBatchPairs, "peakBatchPairs", peakBufferedPairs,
      "maximumPendingBatches", threads, "totalGeometryCacheVertexBudget", (long) threads * 1_000_000,
      "sqliteCacheKiBPerWorker", 8192, "geometryCache", geometryCache);
  }

  private static final class Worker implements AutoCloseable {
    private static final String SOURCE_SQL = "SELECT f.fid,d.cid,f.geom FROM water_component_ids d JOIN features f USING(fid) WHERE d.cid BETWEEN ? AND ? ORDER BY f.fid";
    private static final String NEIGHBOR_SQL = "SELECT d.cid,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid JOIN water_component_ids d ON d.fid=f.fid WHERE f.family='water' AND f.fid>? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? ORDER BY f.fid";
    private final Connection connection;
    private final PreparedStatement source, neighbors;
    private final WKBReader reader = new WKBReader();
    private final PrecisionModel precision = new PrecisionModel(1_000_000);
    private final LinkedHashMap<Integer,Geometry> cache = new LinkedHashMap<>(128, .75f, true);
    private final int cacheVertices;
    private final int maximumBatchPairs;
    private int coordinates;
    private long hits, misses, decodedVertices, wkbMaterializations, wkbBytes;
    private final boolean qualification, eagerWkb;
    private Worker(Path database, int cacheVertices, int maximumBatchPairs, boolean qualification, boolean eagerWkb) throws Exception {
      this.qualification = qualification; this.eagerWkb = eagerWkb;
      this.cacheVertices = cacheVertices; this.maximumBatchPairs = maximumBatchPairs;
      // URI read-only mode prevents accidental source changes in replay and production.
      connection = DriverManager.getConnection("jdbc:sqlite:" + database.toAbsolutePath().toUri() + "?mode=ro");
      try {
        try (var sql = connection.createStatement()) {
          sql.execute("PRAGMA query_only=ON"); sql.execute("PRAGMA cache_size=-8192"); sql.execute("PRAGMA temp_store=FILE");
        }
        source = connection.prepareStatement(SOURCE_SQL);
        neighbors = connection.prepareStatement(NEIGHBOR_SQL);
      } catch (Exception error) {
        try { connection.close(); } catch (Exception cleanup) { error.addSuppressed(cleanup); }
        throw error;
      }
    }
    private byte[] materialize(ResultSet rows, int column) throws Exception {
      byte[] bytes = rows.getBytes(column);
      if (qualification) { wkbMaterializations++; wkbBytes += bytes.length; }
      return bytes;
    }
    private Geometry snapped(int id, ResultSet rows, int column) throws Exception {
      // Baseline is available only through the explicit qualification entry point.
      byte[] bytes = eagerWkb ? materialize(rows, column) : null;
      var result = cache.get(id);
      if (result != null) { hits++; return result; }
      misses++;
      result = GeometryPrecisionReducer.reduce(reader.read(bytes == null ? materialize(rows, column) : bytes), precision);
      decodedVertices += result.getNumPoints();
      int vertices = result.getNumPoints();
      // Uncacheable shapes cannot make room for themselves by evicting useful entries.
      if (result.isEmpty() || vertices > cacheVertices) return result;
      while (!cache.isEmpty() && coordinates + vertices > cacheVertices) {
        var iterator = cache.entrySet().iterator(); coordinates -= iterator.next().getValue().getNumPoints(); iterator.remove();
      }
      cache.put(id, result);
      coordinates += vertices;
      return result;
    }
    private int[] read(int first, int last) throws Exception {
      int[] edges = new int[Math.min(256, maximumBatchPairs * 2)]; int size = 0;
      source.setInt(1, first); source.setInt(2, last);
      try (var rows = source.executeQuery()) {
        while (rows.next()) {
          if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Water connectivity cancelled");
          long fid = rows.getLong(1); int id = rows.getInt(2);
          Geometry a = snapped(id, rows, 3);
          var box = a.getEnvelopeInternal();
          PreparedGeometry prepared = null;
          neighbors.setLong(1, fid); neighbors.setDouble(2, box.getMaxX()+.000001); neighbors.setDouble(3, box.getMinX()-.000001);
          neighbors.setDouble(4, box.getMaxY()+.000001); neighbors.setDouble(5, box.getMinY()-.000001);
          try (var candidates = neighbors.executeQuery()) {
            while (candidates.next()) {
              if (Thread.currentThread().isInterrupted()) throw new InterruptedException("Water connectivity cancelled");
              int other = candidates.getInt(1); Geometry b = snapped(other, candidates, 2);
              if (a.isEmpty() || b.isEmpty()) continue;
              if (prepared == null) prepared = PreparedGeometryFactory.prepare(a);
              if (prepared.intersects(b)) {
                if (size / 2 >= maximumBatchPairs) throw new IllegalStateException("Water adjacency batch exceeds bounded pair budget; reduce batch size before retrying");
                if (size + 2 > edges.length) edges = Arrays.copyOf(edges, Math.min(maximumBatchPairs * 2, edges.length * 2));
                edges[size++] = id; edges[size++] = other;
              }
            }
          }
        }
      }
      return Arrays.copyOf(edges, size);
    }

    @Override public void close() throws Exception {
      try (connection; source; neighbors) { }
    }
  }
}
