package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKBWriter;

/** Disk-backed source geometries; a 64 MiB SQLite page cache and conservative RTree bounds. */
public final class SpatialStore implements AutoCloseable {
  private final Connection connection;
  private final PreparedStatement insert;
  private final ObjectMapper json = new ObjectMapper();
  private final WKBWriter writer = new WKBWriter();
  private int pending;
  public final Path path;
  public SpatialStore(Path path) throws Exception {
    this.path = path;
    Files.createDirectories(path.toAbsolutePath().getParent());
    if (Files.exists(path)) throw new IllegalArgumentException("Join store must be fresh: " + path);
    connection = DriverManager.getConnection("jdbc:sqlite:" + path);
    try (var sql = connection.createStatement()) {
      sql.execute("PRAGMA journal_mode=OFF"); sql.execute("PRAGMA synchronous=OFF"); sql.execute("PRAGMA cache_size=-65536"); sql.execute("PRAGMA temp_store=FILE");
      sql.execute("CREATE TABLE features(fid INTEGER PRIMARY KEY, family TEXT NOT NULL, source_id INTEGER, attrs TEXT NOT NULL, geom BLOB NOT NULL, xmin REAL, xmax REAL, ymin REAL, ymax REAL)");
      sql.execute("CREATE INDEX features_family ON features(family)");
      sql.execute("CREATE VIRTUAL TABLE bounds USING rtree(fid,xmin,xmax,ymin,ymax)");
      sql.execute("CREATE TRIGGER features_bounds AFTER INSERT ON features BEGIN INSERT INTO bounds VALUES(new.fid,new.xmin,new.xmax,new.ymin,new.ymax); END");
    }
    connection.setAutoCommit(false);
    insert = connection.prepareStatement("INSERT INTO features(family,source_id,attrs,geom,xmin,xmax,ymin,ymax) VALUES(?,?,?,?,?,?,?,?)");
  }
  public synchronized void add(String family, long id, Map<String,Object> attrs, Geometry latLonGeometry) {
    if (latLonGeometry.isEmpty()) return;
    try {
      var envelope = latLonGeometry.getEnvelopeInternal();
      insert.setString(1, family); insert.setLong(2, id); insert.setString(3, json.writeValueAsString(attrs)); insert.setBytes(4, writer.write(latLonGeometry));
      insert.setDouble(5, envelope.getMinX()); insert.setDouble(6, envelope.getMaxX()); insert.setDouble(7, envelope.getMinY()); insert.setDouble(8, envelope.getMaxY()); insert.executeUpdate();
      if (++pending >= 10000) flush();
    } catch (Exception e) { throw new IllegalStateException("Cannot spool " + family + "/" + id, e); }
  }
  public synchronized void flush() throws SQLException { connection.commit(); pending = 0; }
  /** Only the source's finish hook may read, after its writer workers have joined. */
  public Connection connection() throws SQLException { flush(); return connection; }
  @Override public void close() throws Exception { flush(); insert.close(); connection.close(); }
}
