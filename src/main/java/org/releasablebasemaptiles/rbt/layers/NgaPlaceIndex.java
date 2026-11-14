package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.releasablebasemaptiles.rbt.TabularReader;

/** Bounded-page-cache equivalent of PlaceLayers' regional NGA name lookup. */
public final class NgaPlaceIndex implements AutoCloseable {
  public static final String VERSION = "2-abt-2.2.0-bgn";
  private final Path path;
  private final ConcurrentLinkedQueue<Reader> readers = new ConcurrentLinkedQueue<>();
  private volatile boolean closed;
  private final ThreadLocal<Reader> local;
  private NgaPlaceIndex(Path path) {
    this.path=path;
    local=ThreadLocal.withInitial(() -> {
      if (closed) throw new IllegalStateException("NGA index is closed");
      try { var reader = new Reader(this.path); readers.add(reader); return reader; }
      catch (Exception e) { throw new IllegalStateException("Cannot open NGA index reader",e); }
    });
  }
  private static Connection readOnly(Path path) throws Exception {
    var properties=new java.util.Properties();properties.setProperty("open_mode","1");
    var connection=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath(),properties);
    try (var sql=connection.createStatement()) { sql.execute("PRAGMA query_only=ON");sql.execute("PRAGMA cache_size=-4096"); }
    return connection;
  }
  public static NgaPlaceIndex open(Path path,String expectedSourceSha256) throws Exception {
    if (!Files.isRegularFile(path)) throw new IllegalArgumentException("Prepare the NGA place index first: "+path);
    try (var connection=readOnly(path);var query=connection.createStatement();var rows=query.executeQuery("SELECT key,value FROM metadata")) {
      var metadata=new java.util.HashMap<String,String>();while(rows.next())metadata.put(rows.getString(1),rows.getString(2));
      if (!VERSION.equals(metadata.get("version")) || !expectedSourceSha256.equals(metadata.get("sourceSha256")) || !"complete".equals(metadata.get("status"))) throw new IllegalArgumentException("NGA place index does not match the frozen source/version");
    }
    return new NgaPlaceIndex(path);
  }
  private static final class Reader implements AutoCloseable {
    final Connection connection;final PreparedStatement variants,preferred;
    Reader(Path path) throws Exception {
      connection=readOnly(path);
      variants=connection.prepareStatement("SELECT ufi,lon,lat,ordinal FROM variants WHERE name=? AND lon BETWEEN ? AND ? AND lat BETWEEN ? AND ?");
      preferred=connection.prepareStatement("SELECT ufi,designation,display,nt,ordinal,lon,lat,bgn_name FROM preferred WHERE ufi=?");
    }
    @Override public void close() throws Exception { connection.close(); }
  }
  public PlaceLayers.Nga match(String nativeName,String english,double lon,double lat) {
    if (closed) throw new IllegalStateException("NGA index is closed");
    var reader=local.get();String ufi=null;double nearest=Double.POSITIVE_INFINITY;int ordinal=Integer.MAX_VALUE;
    try {
      for (String name : java.util.stream.Stream.of(PlaceLayers.fold(nativeName),PlaceLayers.fold(english)).distinct().toList()) {
        var query=reader.variants;query.setString(1,name);query.setDouble(2,lon-0.5);query.setDouble(3,lon+0.5);query.setDouble(4,lat-0.5);query.setDouble(5,lat+0.5);
        try (var rows=query.executeQuery()) {
          while(rows.next()) {
            double distance=Math.hypot(lon-rows.getDouble(2),lat-rows.getDouble(3));int candidateOrdinal=rows.getInt(4);
            if (distance<=0.5 && (distance<nearest || distance==nearest && candidateOrdinal<ordinal)) { ufi=rows.getString(1);nearest=distance;ordinal=candidateOrdinal; }
          }
        }
      }
      if (ufi==null) return null;
      reader.preferred.setString(1,ufi);
      try (var rows=reader.preferred.executeQuery()) {
        if (!rows.next()) return null;
        int display=rows.getInt(3);Integer nullableDisplay=rows.wasNull()?null:display;
        return new PlaceLayers.Nga(rows.getString(1),rows.getString(2),nullableDisplay,rows.getString(4),rows.getInt(5),rows.getDouble(6),rows.getDouble(7),rows.getString(8));
      }
    } catch (Exception e) { throw new IllegalStateException("NGA place index lookup failed",e); }
  }
  /** Destination must be a fresh staging file; publication and provenance belong to the caller. */
  public static long build(Path source,Path destination,String sourceSha256) throws Exception {
    if (Files.exists(destination)) throw new IllegalArgumentException("Refusing to replace an NGA index: "+destination);
    try (var connection=DriverManager.getConnection("jdbc:sqlite:"+destination.toAbsolutePath());var sql=connection.createStatement()) {
      sql.execute("PRAGMA journal_mode=OFF");sql.execute("PRAGMA synchronous=OFF");sql.execute("PRAGMA temp_store=FILE");sql.execute("PRAGMA cache_size=-65536");
      sql.execute("CREATE TABLE variants(name TEXT NOT NULL,lon REAL NOT NULL,lat REAL NOT NULL,ordinal INTEGER NOT NULL,ufi TEXT NOT NULL)");
      sql.execute("CREATE TABLE preferred(ufi TEXT PRIMARY KEY,designation TEXT NOT NULL,display INTEGER,nt TEXT NOT NULL,ordinal INTEGER NOT NULL,lon REAL NOT NULL,lat REAL NOT NULL,preference INTEGER NOT NULL,bgn_name TEXT) WITHOUT ROWID");
      sql.execute("CREATE TABLE metadata(key TEXT PRIMARY KEY,value TEXT NOT NULL) WITHOUT ROWID");
      connection.setAutoCommit(false);
      try (var variant=connection.prepareStatement("INSERT INTO variants VALUES(?,?,?,?,?)");var preferred=connection.prepareStatement("INSERT INTO preferred VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(ufi) DO UPDATE SET designation=excluded.designation,display=excluded.display,nt=excluded.nt,ordinal=excluded.ordinal,lon=excluded.lon,lat=excluded.lat,preference=excluded.preference,bgn_name=excluded.bgn_name WHERE excluded.preference<preferred.preference")) {
        int[] ordinal={0};
        long count=TabularReader.read(source,'\t',PlaceLayers.NGA_COLUMNS,row -> {
          if (ordinal[0]==Integer.MAX_VALUE) throw new IllegalArgumentException("NGA ordinal exceeds integer range");
          var entry=PlaceLayers.parseNga(row,ordinal[0]++);
          if (!Double.isFinite(entry.lon()) || !Double.isFinite(entry.lat()) || Math.abs(entry.lon())>180 || Math.abs(entry.lat())>90) throw new IllegalArgumentException("Invalid NGA place coordinate at row "+ordinal[0]);
          try {
            if (nonempty(string(row,"term_dt_f"))==null) {
              variant.setString(1,PlaceLayers.fold(string(row,"full_nm_nd")));variant.setDouble(2,entry.lon());variant.setDouble(3,entry.lat());variant.setInt(4,entry.ordinal());variant.setString(5,entry.ufi());variant.addBatch();
            }
            if ("1".equals(string(row,"name_rank")) && java.util.Set.of("C","N").contains(entry.nameType())) {
              preferred.setString(1,entry.ufi());preferred.setString(2,entry.designation());preferred.setObject(3,entry.display());preferred.setString(4,entry.nameType());preferred.setInt(5,entry.ordinal());preferred.setDouble(6,entry.lon());preferred.setDouble(7,entry.lat());preferred.setInt(8,PlaceLayers.preference(entry));preferred.setString(9,entry.conventionalName());preferred.addBatch();
            }
            if (ordinal[0]%10000==0) { variant.executeBatch();preferred.executeBatch();connection.commit(); }
            if (ordinal[0]%250000==0) System.out.println("NGA index rows: "+ordinal[0]);
          } catch (java.sql.SQLException e) { throw new IllegalStateException("NGA index insert failed",e); }
        },true);
        variant.executeBatch();preferred.executeBatch();connection.commit();
        System.out.println("NGA index: building covering name index");
        sql.execute("CREATE INDEX variants_name ON variants(name,lon,lat,ordinal,ufi)");sql.execute("ANALYZE");
        try (var metadata=connection.prepareStatement("INSERT INTO metadata VALUES(?,?)")) {
          for (var entry : Map.of("version",VERSION,"sourceSha256",sourceSha256,"sourceRows",Long.toString(count),"status","complete","javaVersion",System.getProperty("java.version")).entrySet()) { metadata.setString(1,entry.getKey());metadata.setString(2,entry.getValue());metadata.executeUpdate(); }
        }
        connection.commit();return count;
      }
    }
  }
  @Override public void close() throws Exception {
    closed=true;Exception failure=null;
    for (var reader:readers) try { reader.close(); } catch(Exception e) { if(failure==null)failure=e;else failure.addSuppressed(e); }
    readers.clear();local.remove();if(failure!=null)throw failure;
  }
}
