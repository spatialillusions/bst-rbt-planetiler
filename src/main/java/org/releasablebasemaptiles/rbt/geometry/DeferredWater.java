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
    this.store = store; this.maximumRecords = maximumRecords; this.maximumClusterVertices = maximumClusterVertices;
    this.unionThreads = unionThreads;
    this.connectivityThreads = connectivityThreads;
  }
  public void add(long id, Geometry geometry, int zoom) { store.add("water", id, Map.of("subclass", "water", "z_level", zoom), geometry); }
  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    var connection = store.connection();
    int waterRecords;
    try (var sql = connection.createStatement(); var result = sql.executeQuery("SELECT count(*) FROM features WHERE family='water'")) {
      long count = result.getLong(1);
      if (count > maximumRecords || count >= Integer.MAX_VALUE) throw new IllegalStateException("Water connectivity index exceeds configured record budget: " + count);
      waterRecords = (int) count;
    }
    // Shared store FIDs also count roads, forests and other dependency families.
    // Keep their 64-bit identity on disk and allocate heap only for water rows.
    try(var sql=connection.createStatement()) {
      sql.execute("CREATE TABLE water_component_ids(fid INTEGER PRIMARY KEY,cid INTEGER NOT NULL UNIQUE)");
      sql.execute("INSERT INTO water_component_ids SELECT fid,row_number() OVER(ORDER BY fid) FROM features WHERE family='water'");
    }
    var components = new IntComponents(waterRecords);
    for(int id=1;id<=waterRecords;id++)components.add(id);
    var reader = new WKBReader(); var precision = new PrecisionModel(1_000_000);
    // Make the completed source/compact-ID tables visible to read-only workers.
    connection.commit();
    var connectivity = PerformanceTrace.measure("water-connectivity",()->ParallelWaterConnectivity.compute(store.path, waterRecords, components, connectivityThreads));
    long adjacencyPairs = (long) connectivity.get("adjacencyPairs");
    try (var sql = connection.createStatement()) {
      sql.execute("CREATE TABLE water_clusters(cluster INTEGER, fid INTEGER PRIMARY KEY)");
    }
    var json = new ObjectMapper(); long members = 0;long sourceEmissionStart=System.nanoTime();PerformanceTrace.event("water-source-emission","start",0);
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT f.fid,f.source_id,f.attrs,f.geom,d.cid FROM features f JOIN water_component_ids d USING(fid) ORDER BY f.fid");
         var clusterInsert = connection.prepareStatement("INSERT INTO water_clusters(cluster,fid) VALUES(?,?)")) {
      while (rows.next()) {
        int id = rows.getInt(5); boolean touching = components.size(id) > 1;
        @SuppressWarnings("unchecked") Map<String,Object> attrs = json.readValue(rows.getString(3), Map.class);
        attrs.put("capped", touching);
        emitParts(reader.read(rows.getBytes(4)), rows.getLong(2), attrs, profile, collectors, next);
        if (touching) { clusterInsert.setInt(1, components.root(id)); clusterInsert.setLong(2, rows.getLong(1)); clusterInsert.executeUpdate(); members++; }
      }
    }
    PerformanceTrace.event("water-source-emission","complete",(System.nanoTime()-sourceEmissionStart)/1e9);
    connection.commit();
    try (var sql = connection.createStatement()) { sql.execute("CREATE INDEX water_clusters_root ON water_clusters(cluster)"); }
    long unionStart=System.nanoTime();PerformanceTrace.event("water-unions","start",0);
    long clusters = 0, queuedVertices = 0, peakBufferedVertices = 0;
    int peakQueuedClusters = 0;
    record Pending(long root, int vertices, java.util.concurrent.ForkJoinTask<Geometry> result) {}
    var pending = new ArrayDeque<Pending>();
    Map<String,Object> unionDiagnostics;
    boolean wholeOversized = "geos-oversized".equals(System.getProperty("rbt.water_union", "jts"));
    var nativeWater = wholeOversized ? new NativeWaterUnion(java.nio.file.Path.of(System.getProperty("rbt.geometry_repair_directory", "test-output/geometry-repairs")).resolve("water"), maximumClusterVertices) : null;
    try (nativeWater;
         var unions = new ParallelWaterUnion(unionThreads);
         var sql = connection.createStatement(); var roots = sql.executeQuery("SELECT DISTINCT cluster FROM water_clusters ORDER BY cluster");
         var shapes = connection.prepareStatement("SELECT f.geom FROM water_clusters c JOIN features f USING(fid) WHERE c.cluster=? ORDER BY fid")) {
      boolean succeeded = false;
      try {
      while (roots.next()) {
        shapes.setInt(1, roots.getInt(1)); var parts = new ArrayList<Geometry>(); int vertices = 0;
        try (var rows = shapes.executeQuery()) {
          while (rows.next()) {
            Geometry geometry = reader.read(rows.getBytes(1));
            if (!wholeOversized) geometry = GeometryPrecisionReducer.reduce(geometry, precision);
            vertices = Math.addExact(vertices, geometry.getNumPoints());
            if (vertices > maximumClusterVertices) throw new IllegalStateException("Water cluster exceeds configured vertex budget; partition before union: " + roots.getInt(1));
            parts.add(geometry);
          }
        }
        if (wholeOversized && vertices > NativeWaterUnion.THRESHOLD) {
          peakBufferedVertices = Math.max(peakBufferedVertices, queuedVertices + vertices);
          // Drain JTS work before the separately capped whole-component operation.
          while (!pending.isEmpty()) {
            var first = pending.removeFirst();
            emitParts(first.result.get(), first.root, Map.of("subclass", "water", "z_level", 12, "capped", false), profile, collectors, next);
            queuedVertices -= first.vertices; clusters++;
          }
          peakBufferedVertices = Math.max(peakBufferedVertices, vertices);
          emitParts(nativeWater.union(parts, roots.getLong(1)), roots.getLong(1), Map.of("subclass", "water", "z_level", 12, "capped", false), profile, collectors, next);
          clusters++; continue;
        }
        if (wholeOversized) {
          var reduced = new ArrayList<Geometry>(parts.size());
          for (var geometry : parts) reduced.add(GeometryPrecisionReducer.reduce(geometry, precision));
          parts = reduced; vertices = 0;
          for (var geometry : parts) vertices = Math.addExact(vertices, geometry.getNumPoints());
          if (vertices > maximumClusterVertices) throw new IllegalStateException("Reduced water cluster exceeds vertex budget");
        }
        // At most one queued vertex budget plus one component being read.
        // Keep SQLite, collectors and downstream emission on this thread.
        peakBufferedVertices = Math.max(peakBufferedVertices, queuedVertices + vertices);
        while (!pending.isEmpty() && (pending.size() >= unionThreads || queuedVertices + vertices > maximumClusterVertices)) {
          var first = pending.removeFirst();
          emitParts(first.result.get(), first.root, Map.of("subclass", "water", "z_level", 12, "capped", false), profile, collectors, next);
          queuedVertices -= first.vertices; clusters++;
        }
        pending.addLast(new Pending(roots.getLong(1), vertices, unions.submit(parts, precision)));
        queuedVertices += vertices; peakQueuedClusters = Math.max(peakQueuedClusters, pending.size());
      }
      while (!pending.isEmpty()) {
        var first = pending.removeFirst();
        emitParts(first.result.get(), first.root, Map.of("subclass", "water", "z_level", 12, "capped", false), profile, collectors, next); clusters++;
      }
      unionDiagnostics = new java.util.LinkedHashMap<>(unions.diagnostics());
      succeeded = true;
      } finally { if (!succeeded) unions.cancel(); }
    }
    if (nativeWater != null) unionDiagnostics.put("oversizedNative", nativeWater.diagnostics());
    PerformanceTrace.event("water-unions","complete",(System.nanoTime()-unionStart)/1e9);
    var result = new java.util.LinkedHashMap<String,Object>(Map.of("adjacencyPairs", adjacencyPairs, "touchingMembers", members, "clusters", clusters, "componentRecords",waterRecords,"componentIndexBytes", components.bytes(), "database", store.path.toString(),
      "union", unionDiagnostics, "connectivity", connectivity, "peakQueuedClusters", peakQueuedClusters, "peakBufferedInputVertices", peakBufferedVertices));
    result.put("effectiveConnectivityThreads", connectivityThreads);
    result.put("effectiveUnionThreads", unionThreads);
    return result;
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
