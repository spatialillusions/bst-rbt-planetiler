package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.releasablebasemaptiles.rbt.RbtProfile;

/** Pre-tiling water connectivity/union, following the pinned SQL's z12 cap policy. */
public final class DeferredWater {
  private final SpatialStore store;
  private final int maximumRecords;
  private final int maximumClusterVertices;
  public DeferredWater(SpatialStore store, int maximumRecords, int maximumClusterVertices) {
    this.store = store; this.maximumRecords = maximumRecords; this.maximumClusterVertices = maximumClusterVertices;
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
    long adjacencyPairs = 0;
    var reader = new WKBReader(); var precision = new PrecisionModel(1_000_000);
    // Bounded geometry cache: at most one million coordinates (~tens of MiB), not the planet's shapes.
    var cache = new LinkedHashMap<Integer,Geometry>(128, 0.75f, true);
    int[] cachedCoordinates = {0};
    // CROSS JOIN keeps the spatial RTree first. A normal JOIN made SQLite scan
    // every water row for each source polygon (observed in EXPLAIN QUERY PLAN).
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT f.fid,d.cid,f.geom FROM features f JOIN water_component_ids d USING(fid) ORDER BY f.fid");
         var neighbors = connection.prepareStatement("SELECT d.cid,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid JOIN water_component_ids d ON d.fid=f.fid WHERE f.family='water' AND f.fid>? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? ORDER BY f.fid")) {
      while (rows.next()) {
        long fid=rows.getLong(1);int id = rows.getInt(2);
        Geometry a = snapped(id, rows.getBytes(3), reader, precision, cache, cachedCoordinates);
        var box = a.getEnvelopeInternal(); var prepared = PreparedGeometryFactory.prepare(a);
        neighbors.setLong(1, fid); neighbors.setDouble(2, box.getMaxX()+0.000001); neighbors.setDouble(3, box.getMinX()-0.000001); neighbors.setDouble(4, box.getMaxY()+0.000001); neighbors.setDouble(5, box.getMinY()-0.000001);
        try (var candidates = neighbors.executeQuery()) {
          while (candidates.next()) {
            int other = candidates.getInt(1);
            Geometry b = snapped(other, candidates.getBytes(2), reader, precision, cache, cachedCoordinates);
            if (!a.isEmpty() && !b.isEmpty() && prepared.intersects(b)) { components.union(id, other); adjacencyPairs++; }
          }
        }
      }
    }
    cache.clear();
    try (var sql = connection.createStatement()) {
      sql.execute("CREATE TABLE water_clusters(cluster INTEGER, fid INTEGER PRIMARY KEY)");
    }
    var json = new ObjectMapper(); long members = 0;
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
    connection.commit();
    try (var sql = connection.createStatement()) { sql.execute("CREATE INDEX water_clusters_root ON water_clusters(cluster)"); }
    long clusters = 0;
    try (var sql = connection.createStatement(); var roots = sql.executeQuery("SELECT DISTINCT cluster FROM water_clusters ORDER BY cluster");
         var shapes = connection.prepareStatement("SELECT f.geom FROM water_clusters c JOIN features f USING(fid) WHERE c.cluster=? ORDER BY fid")) {
      while (roots.next()) {
        shapes.setInt(1, roots.getInt(1)); var parts = new ArrayList<Geometry>(); int vertices = 0;
        try (var rows = shapes.executeQuery()) {
          while (rows.next()) {
            Geometry geometry = GeometryPrecisionReducer.reduce(reader.read(rows.getBytes(1)), precision);
            vertices = Math.addExact(vertices, geometry.getNumPoints());
            if (vertices > maximumClusterVertices) throw new IllegalStateException("Water cluster exceeds configured vertex budget; partition before union: " + roots.getInt(1));
            parts.add(geometry);
          }
        }
        Geometry merged = UnaryUnionNG.union(parts, precision);
        emitParts(merged, roots.getLong(1), Map.of("subclass", "water", "z_level", 12, "capped", false), profile, collectors, next); clusters++;
      }
    }
    return Map.of("adjacencyPairs", adjacencyPairs, "touchingMembers", members, "clusters", clusters, "componentRecords",waterRecords,"componentIndexBytes", components.bytes(), "database", store.path.toString());
  }
  private static Geometry snapped(int id, byte[] bytes, WKBReader reader, PrecisionModel precision, LinkedHashMap<Integer,Geometry> cache, int[] coordinates) throws Exception {
    Geometry result = cache.get(id);
    if (result != null) return result;
    result = GeometryPrecisionReducer.reduce(reader.read(bytes), precision);
    while (!cache.isEmpty() && coordinates[0] + result.getNumPoints() > 1_000_000) {
      var first = cache.entrySet().iterator(); coordinates[0] -= first.next().getValue().getNumPoints(); first.remove();
    }
    if (result.getNumPoints() <= 1_000_000) { cache.put(id, result); coordinates[0] += result.getNumPoints(); }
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
