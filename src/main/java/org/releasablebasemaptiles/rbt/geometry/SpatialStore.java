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
  private final PreparedStatement updateAttributes;
  private final PreparedStatement updateGeometry;
  private final PreparedStatement deleteFeature;
  private final PreparedStatement deleteFamily;
  private final ObjectMapper json = exactNumbers();
  private static ObjectMapper exactNumbers() {
    // Float.toString's shortest decimal round-trips only when decoded as Float.
    // Generic JSON readers use Double; write the exact promoted value instead.
    var module=new com.fasterxml.jackson.databind.module.SimpleModule();
    module.addSerializer(Float.class,new com.fasterxml.jackson.databind.JsonSerializer<Float>() {
      @Override public void serialize(Float value,com.fasterxml.jackson.core.JsonGenerator generator,com.fasterxml.jackson.databind.SerializerProvider provider) throws java.io.IOException { generator.writeNumber(value.doubleValue()); }
    });
    return new ObjectMapper().registerModule(module);
  }
  private final WKBWriter writer = new WKBWriter();
  private int pending;
  private boolean indexed;
  public final Path path;
  public SpatialStore(Path path) throws Exception {
    this.path = path;
    Files.createDirectories(path.toAbsolutePath().getParent());
    if (Files.exists(path)) throw new IllegalArgumentException("Join store must be fresh: " + path);
    connection = DriverManager.getConnection("jdbc:sqlite:" + path);
    try (var sql = connection.createStatement()) {
      sql.execute("PRAGMA journal_mode=OFF"); sql.execute("PRAGMA synchronous=OFF"); sql.execute("PRAGMA cache_size=-65536"); sql.execute("PRAGMA temp_store=FILE");
      sql.execute("CREATE TABLE features(fid INTEGER PRIMARY KEY, family TEXT NOT NULL, source_id INTEGER, attrs TEXT NOT NULL, geom BLOB NOT NULL, xmin REAL, xmax REAL, ymin REAL, ymax REAL)");
      sql.execute("CREATE VIRTUAL TABLE bounds USING rtree(fid,xmin,xmax,ymin,ymax)");
    }
    connection.setAutoCommit(false);
    insert = connection.prepareStatement("INSERT INTO features(family,source_id,attrs,geom,xmin,xmax,ymin,ymax) VALUES(?,?,?,?,?,?,?,?)");
    updateAttributes = connection.prepareStatement("UPDATE features SET attrs=? WHERE fid=?");
    updateGeometry = connection.prepareStatement("UPDATE features SET attrs=?,geom=?,xmin=?,xmax=?,ymin=?,ymax=? WHERE fid=?");
    deleteFeature = connection.prepareStatement("DELETE FROM features WHERE fid=?");
    deleteFamily = connection.prepareStatement("DELETE FROM features WHERE family=?");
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
  /** Source ingestion is append-only; build indexes once after its workers have joined. */
  private synchronized void index() throws SQLException {
    if (indexed) return;
    try (var sql = connection.createStatement()) {
      sql.execute("CREATE INDEX features_family ON features(family)");
      // Explicit fid order preserves the insertion order and SQLite's outward RTree rounding.
      sql.execute("INSERT INTO bounds SELECT fid,xmin,xmax,ymin,ymax FROM features ORDER BY fid");
      sql.execute("CREATE TRIGGER features_bounds AFTER INSERT ON features BEGIN INSERT INTO bounds VALUES(new.fid,new.xmin,new.xmax,new.ymin,new.ymax); END");
      sql.execute("CREATE TRIGGER features_bounds_update AFTER UPDATE OF xmin,xmax,ymin,ymax ON features BEGIN UPDATE bounds SET xmin=new.xmin,xmax=new.xmax,ymin=new.ymin,ymax=new.ymax WHERE fid=new.fid; END");
      sql.execute("CREATE TRIGGER features_bounds_delete AFTER DELETE ON features BEGIN DELETE FROM bounds WHERE fid=old.fid; END");
    }
    flush(); indexed = true;
  }
  /** Finish-stage cascade update; keeps the spatial index synchronized with the stored geometry. */
  public synchronized void update(long fid, Map<String,Object> attrs, Geometry geometry) throws Exception {
    var box = geometry.getEnvelopeInternal();
    try {
      updateGeometry.setString(1,json.writeValueAsString(attrs)); updateGeometry.setBytes(2,writer.write(geometry));
      updateGeometry.setDouble(3,box.getMinX()); updateGeometry.setDouble(4,box.getMaxX());
      updateGeometry.setDouble(5,box.getMinY()); updateGeometry.setDouble(6,box.getMaxY());
      updateGeometry.setLong(7,fid); updateGeometry.executeUpdate();
    } finally {
      // A prepared statement otherwise holds the last geometry bytes until its next update.
      updateGeometry.clearParameters();
    }
    if (++pending >= 10000) flush();
  }
  /** Change grouping attributes while preserving the original WKB and spatial index. */
  public synchronized void updateAttributes(long fid, Map<String,Object> attrs) throws Exception {
    updateAttributes.setString(1,json.writeValueAsString(attrs)); updateAttributes.setLong(2,fid);
    if (updateAttributes.executeUpdate()!=1) throw new IllegalArgumentException("Missing spatial feature: " + fid);
    if (++pending >= 10000) flush();
  }
  public synchronized void delete(long fid) throws SQLException {
    deleteFeature.setLong(1,fid);
    deleteFeature.executeUpdate();
  }
  public synchronized void deleteFamily(String family) throws SQLException {
    deleteFamily.setString(1,family);
    deleteFamily.executeUpdate();
    flush();
  }
  /** Only the source's finish hook may read, after its writer workers have joined. */
  public Connection connection() throws SQLException { index(); flush(); return connection; }
  @Override public void close() throws Exception {
    try (connection; insert; updateAttributes; updateGeometry; deleteFeature; deleteFamily) {
      index();
      flush();
    }
  }
}
