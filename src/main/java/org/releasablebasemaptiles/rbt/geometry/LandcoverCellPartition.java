package org.releasablebasemaptiles.rbt.geometry;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKBReader;

/** Experimental disk-backed envelope components for an oversized whole-geometry cell union.
 * Whole geometries retain coordinates until union; disjoint expanded-envelope groups use the same kernel.
 * Union grouping can change rounding and topology: explicit opt-in is required pending oracle acceptance.
 */
final class LandcoverCellPartition implements AutoCloseable {
  private static final double MARGIN = 0.002; // Two 1 mm grid steps, including both inputs' rounding.
  private final Connection connection;
  private final int maximumRecords, maximumVertices;
  record Result(int components, long vertices, long maximumComponentVertices, long adjacencyPairs, long indexBytes) {}
  @FunctionalInterface interface Union { void accept(List<Geometry> shapes) throws Exception; }
  @FunctionalInterface interface RecoveryFactory { ComponentRecovery start(int component) throws Exception; }
  interface ComponentRecovery {
    void add(Geometry shape) throws Exception;
    void finish() throws Exception;
  }

  LandcoverCellPartition(Connection connection, int maximumRecords, int maximumVertices) throws Exception {
    this.connection = connection; this.maximumRecords = maximumRecords; this.maximumVertices = maximumVertices;
    try (var sql = connection.createStatement()) {
      // Ordinary tables stay in the guarded join database, rather than the OS temp directory.
      sql.execute("CREATE TABLE landcover_cell_members(fid INTEGER PRIMARY KEY,cid INTEGER UNIQUE)");
      sql.execute("CREATE TABLE landcover_cell_roots(fid INTEGER PRIMARY KEY,root INTEGER)");
      sql.execute("CREATE INDEX landcover_cell_root_index ON landcover_cell_roots(root)");
    }
  }

  Result union(int zoom, String key, int x, int y, Union union, RecoveryFactory recover) throws Exception {
    String context = "Land-cover z"+zoom+" cell "+x+","+y+" key "+key;
    try (var sql = connection.createStatement()) {
      sql.executeUpdate("DELETE FROM landcover_cell_roots"); sql.executeUpdate("DELETE FROM landcover_cell_members");
    }
    int count = 0;
    try (var query = connection.prepareStatement("SELECT fid "+DeferredLandcover.CELL_MEMBERS);
         var insert = connection.prepareStatement("INSERT INTO landcover_cell_members VALUES(?,?)")) {
      DeferredLandcover.bindCell(query,zoom,key,x,y);
      try (var rows = query.executeQuery()) {
        while (rows.next()) {
          if (count >= maximumRecords) throw new IllegalStateException(context+" exceeds component record budget "+maximumRecords);
          insert.setLong(1,rows.getLong(1)); insert.setInt(2,++count); insert.executeUpdate();
        }
      }
    }
    var components = new IntComponents(count); for (int id=1;id<=count;id++) components.add(id);
    long pairs = 0;
    try (var sql = connection.createStatement();
         var rows = sql.executeQuery("SELECT m.cid,f.xmin,f.xmax,f.ymin,f.ymax FROM landcover_cell_members m JOIN features f USING(fid) ORDER BY m.cid");
         var neighbors = connection.prepareStatement("SELECT m.cid FROM bounds b CROSS JOIN landcover_cell_members m ON m.fid=b.fid WHERE m.cid>? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?")) {
      while (rows.next()) {
        int id = rows.getInt(1); neighbors.setInt(1,id);
        neighbors.setDouble(2,rows.getDouble(3)+MARGIN); neighbors.setDouble(3,rows.getDouble(2)-MARGIN);
        neighbors.setDouble(4,rows.getDouble(5)+MARGIN); neighbors.setDouble(5,rows.getDouble(4)-MARGIN);
        try (var candidates = neighbors.executeQuery()) {
          while (candidates.next()) { components.union(id,candidates.getInt(1)); pairs++; }
        }
      }
    }
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT fid,cid FROM landcover_cell_members ORDER BY cid");
         var insert = connection.prepareStatement("INSERT INTO landcover_cell_roots VALUES(?,?)")) {
      while (rows.next()) { insert.setLong(1,rows.getLong(1)); insert.setInt(2,components.root(rows.getInt(2))); insert.executeUpdate(); }
    }
    int groups = 0; long totalVertices = 0, maximumComponentVertices = 0; var reader = new WKBReader();
    try (var sql = connection.createStatement(); var roots = sql.executeQuery("SELECT DISTINCT root FROM landcover_cell_roots ORDER BY root");
         var query = connection.prepareStatement("SELECT f.geom FROM landcover_cell_roots r JOIN features f USING(fid) WHERE r.root=? ORDER BY f.source_id,f.fid")) {
      while (roots.next()) {
        int root = roots.getInt(1); query.setInt(1,root); var shapes = new ArrayList<Geometry>(); long vertices = 0;
        ComponentRecovery bounded=null;
        try (var rows = query.executeQuery()) {
          while (rows.next()) {
            Geometry shape = DeferredLandcover.areal(reader.read(rows.getBytes(1)));
            if (shape.isEmpty()) continue;
            vertices += shape.getNumPoints();
            if (bounded==null && vertices>maximumVertices) {
              bounded=recover.start(root);
              for (var prefix : shapes) bounded.add(prefix);
              shapes.clear();
            }
            if (bounded==null) shapes.add(shape);
            else bounded.add(shape);
          }
        }
        if (bounded!=null) bounded.finish();
        else if (!shapes.isEmpty()) union.accept(shapes);
        if (vertices>0) { groups++; totalVertices += vertices; maximumComponentVertices = Math.max(maximumComponentVertices,vertices); }
      }
    }
    return new Result(groups,totalVertices,maximumComponentVertices,pairs,components.bytes());
  }

  @Override public void close() throws Exception {
    try (var sql = connection.createStatement()) {
      sql.execute("DROP TABLE landcover_cell_roots"); sql.execute("DROP TABLE landcover_cell_members");
    }
  }
}
