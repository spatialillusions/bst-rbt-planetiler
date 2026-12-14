package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.string;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.LongAdder;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.layers.DamRules;

/** Conservative, disk-backed target envelopes. No road/water source is clipped here.
 * Water includes the SQL's 0.005-degree line-distance halo. Roads include the actual
 * 20-metre geography corridor of each line that needs inferred surface.
 */
public final class DamDependencyIndex implements AutoCloseable {
  private static final ObjectMapper JSON = new ObjectMapper();
  private final Path path;
  private final String sha256;
  private final Map<String,String> identity;
  private static final String DEPENDENCY_QUERY = "SELECT 1 FROM bounds b CROSS JOIN boxes q ON q.id=b.id WHERE q.family=? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? LIMIT 1";
  private static final class Queries implements AutoCloseable {
    final Connection connection;
    final PreparedStatement dependency, target;
    Queries(Connection connection) throws SQLException {
      this.connection=connection;
      dependency=connection.prepareStatement(DEPENDENCY_QUERY);
      target=connection.prepareStatement("SELECT 1 FROM targets WHERE kind=? AND source_id=? LIMIT 1");
    }
    @Override public void close() throws SQLException {
      try { try { dependency.close(); } finally { target.close(); } }
      finally { connection.close(); }
    }
  }
  private final ConcurrentLinkedQueue<Queries> connections = new ConcurrentLinkedQueue<>();
  private final ThreadLocal<Queries> local;
  private Queries openQueries() {
    Connection connection=null;
    try {
      connection = DriverManager.getConnection("jdbc:sqlite:" + path.toUri() + "?mode=ro");
      try (var sql = connection.createStatement()) { sql.execute("PRAGMA query_only=ON"); sql.execute("PRAGMA cache_size=-2048"); }
      var queries=new Queries(connection); connections.add(queries); return queries;
    } catch (Exception e) {
      if(connection!=null)try { connection.close(); } catch(SQLException closing) { e.addSuppressed(closing); }
      throw new IndexFailure("Cannot open read-only dam index",e);
    }
  }
  private final LongAdder kept = new LongAdder(), skipped = new LongAdder(), targets = new LongAdder(), prefiltered = new LongAdder();
  private final DamEnvelopePrefilter prefilter = new DamEnvelopePrefilter();

  private DamDependencyIndex(Path path, String sha256, Map<String,String> identity) {
    this.path=path; this.sha256=sha256; this.identity=Map.copyOf(identity);
    local=ThreadLocal.withInitial(this::openQueries);
  }

  public static DamDependencyIndex open(Path path, Map<String,String> expected) throws Exception {
    path=path.toAbsolutePath().normalize();
    var receipt=JSON.readTree(Path.of(path+".source.json").toFile());
    if(!receipt.path("status").asText().equals("complete") || !receipt.path("kind").asText().equals("dam-target-envelopes-v1") || receipt.path("bytes").asLong()!=Files.size(path))throw new IllegalArgumentException("Dam index receipt is incomplete");
    String sha=sha256(path);
    if(!sha.equals(receipt.path("sha256").asText()))throw new IllegalArgumentException("Dam index content changed");
    var result=new DamDependencyIndex(path,sha,expected);
    try {
      try(var sql=result.local.get().connection.createStatement();var rows=sql.executeQuery("PRAGMA quick_check")) {
        if(!rows.next() || !rows.getString(1).equals("ok"))throw new IllegalArgumentException("Dam index is corrupt");
      }
      try(var sql=result.local.get().connection.createStatement();var rows=sql.executeQuery("SELECT identity,status FROM state")) {
        if(!rows.next() || !rows.getString(1).equals(canonical(expected)) || !rows.getString(2).equals("complete") || rows.next())throw new IllegalArgumentException("Dam index belongs to different input, code, coordinates or mappings");
      }
      // Read the stored float RTree envelopes: their outward rounding is part of
      // the existing SQL candidate semantics and must survive the prefilter.
      try(var sql=result.local.get().connection.createStatement();var rows=sql.executeQuery("SELECT q.family,b.xmin,b.xmax,b.ymin,b.ymax FROM bounds b JOIN boxes q ON q.id=b.id")) {
        while(rows.next())result.prefilter.add(rows.getString(1),new Envelope(rows.getDouble(2),rows.getDouble(3),rows.getDouble(4),rows.getDouble(5)));
      }
      return result;
    } catch(Exception|Error e) { result.close(); throw e; }
  }

  /** Missing targets are fatal even if an incomplete preparer's receipt says complete. */
  public void verifyTarget(String kind, long id) {
    try {
      var sql=local.get().target;
      sql.setString(1,kind);sql.setLong(2,id);
      try(var rows=sql.executeQuery()) { if(!rows.next())throw new IndexFailure("Dam target absent from prepared context: "+kind+"/"+id,null); }
      targets.increment();
    } catch(java.sql.SQLException e) { throw new IndexFailure("Cannot verify dam context target",e); }
  }

  public boolean mightAffect(String family, Geometry geometry) {
    if(!family.equals("road") && !family.equals("water"))throw new IllegalArgumentException("Unknown dam dependency family: "+family);
    if(geometry.isEmpty())return false;
    Envelope box=geometry.getEnvelopeInternal();validate(box);
    if(!prefilter.mightAffect(family,box)){prefiltered.increment();skipped.increment();return false;}
    try {
      var sql=local.get().dependency;
      sql.setString(1,family);sql.setDouble(2,box.getMaxX());sql.setDouble(3,box.getMinX());sql.setDouble(4,box.getMaxY());sql.setDouble(5,box.getMinY());
      boolean value;try(var rows=sql.executeQuery()){value=rows.next();}
      if(value)kept.increment();else skipped.increment();return value;
    } catch(java.sql.SQLException e) { throw new IndexFailure("Cannot query dam dependency context",e); }
  }

  public Map<String,Object> diagnostics() { return Map.of("mode","prepared-target-envelopes-v1","path",path.toString(),"sha256",sha256,"verifiedTargets",targets.sum(),"retainedDependencies",kept.sum(),"skippedDependencies",skipped.sum(),"identity",identity,"prefilterSkippedDependencies",prefiltered.sum(),"sqliteDependencyQueries",kept.sum()+skipped.sum()-prefiltered.sum()); }
  public void verifyUnchanged() throws Exception { if(!sha256.equals(sha256(path)))throw new IllegalStateException("Dam dependency index changed during use"); }
  @Override public void close() throws Exception {
    SQLException failure=null;
    for(var connection:connections)try { connection.close(); } catch(SQLException e) {
      if(failure==null)failure=e; else failure.addSuppressed(e);
    }
    connections.clear();local.remove();
    if(failure!=null)throw failure;
  }
  /** An index failure must not be treated as an omittable individual OSM feature. */
  public static final class IndexFailure extends Error { IndexFailure(String message,Throwable cause){super(message,cause);} }

  private static String canonical(Map<String,String> identity) throws Exception { return JSON.writeValueAsString(new TreeMap<>(identity)); }
  public static String sha256(Path path) throws Exception {
    var hash=java.security.MessageDigest.getInstance("SHA-256");
    try(var input=Files.newInputStream(path)){byte[] buffer=new byte[1024*1024];int size;while((size=input.read(buffer))!=-1)hash.update(buffer,0,size);}
    return java.util.HexFormat.of().formatHex(hash.digest());
  }
  private static void validate(Envelope box) {
    if(box.isNull() || !Double.isFinite(box.getMinX()) || !Double.isFinite(box.getMaxX()) || !Double.isFinite(box.getMinY()) || !Double.isFinite(box.getMaxY()))throw new IllegalArgumentException("Nonfinite dam context envelope");
  }

  public static final class Builder implements AutoCloseable {
    private final Connection connection;
    private final long maximumTargets;
    private long targets,boxes,lastCommitted;
    private boolean complete;
    public Builder(Path path,Map<String,String> identity,long maximumTargets,long maximumBytes) throws Exception {
      if(maximumTargets<1 || maximumBytes<65536)throw new IllegalArgumentException("Invalid dam index budget");
      this.maximumTargets=maximumTargets;
      if(Files.exists(path) || Files.exists(Path.of(path+".source.json")))throw new IllegalArgumentException("Dam context output must be fresh: "+path);
      Files.createDirectories(path.toAbsolutePath().getParent());
      connection=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath());
      try(var sql=connection.createStatement()) {
        sql.execute("PRAGMA page_size=4096");sql.execute("PRAGMA max_page_count="+(maximumBytes/4096));sql.execute("PRAGMA journal_mode=DELETE");sql.execute("PRAGMA synchronous=FULL");sql.execute("PRAGMA cache_size=-16384");sql.execute("PRAGMA temp_store=FILE");
        sql.execute("CREATE TABLE state(identity TEXT NOT NULL,status TEXT NOT NULL)");
        sql.execute("CREATE TABLE targets(kind TEXT NOT NULL,source_id INTEGER NOT NULL,PRIMARY KEY(kind,source_id))");
        sql.execute("CREATE TABLE boxes(id INTEGER PRIMARY KEY,family TEXT NOT NULL)");
        sql.execute("CREATE VIRTUAL TABLE bounds USING rtree(id,xmin,xmax,ymin,ymax)");
      }
      try(var sql=connection.prepareStatement("INSERT INTO state VALUES(?,'building')")){sql.setString(1,canonical(identity));sql.executeUpdate();}
      connection.setAutoCommit(false);
    }
    /** Input must already have the same tag retention as the emitting profile. */
    public synchronized void add(SourceFeature source,OsmMappings mappings) {
      if(complete)throw new IllegalStateException("Dam context already completed");
      try {
        Map<String,Object> row;
        if((row=mappings.row("water_polygon",source))!=null && DamRules.TYPES.contains(string(row,"subclass"))) {
          Geometry geometry=GeometryFixer.fix(GeoUtils.worldToLatLonCoords(source.polygon()));
          target("polygon",source,geometry);
          if(DamRules.ownSurface(source.tags())==null)box("road",geometry.getEnvelopeInternal(),0);
        }
        if((row=mappings.row("waterway_linestring",source))!=null && DamRules.TYPES.contains(string(row,"subclass"))) {
          Geometry geometry=GeoUtils.worldToLatLonCoords(source.line());target("line",source,geometry);
          if(DamRules.ownSurface(source.tags())==null)box("road",GeographyBuffer.buffer(geometry,20).getEnvelopeInternal(),0);
        }
        if((row=mappings.row("water_point",source))!=null && DamRules.TYPES.contains(string(row,"subclass")))target("point",source,source.latLonGeometry());
        if(targets-lastCommitted>=10000){connection.commit();lastCommitted=targets;}
      } catch(Exception e) { throw new IllegalArgumentException("Cannot index dam target "+source.id(),e); }
    }
    private void target(String kind,SourceFeature source,Geometry geometry) throws Exception {
      if(geometry.isEmpty())return;
      if(++targets>maximumTargets)throw new IndexFailure("Dam target count exceeds prepared index budget",null);
      try(var sql=connection.prepareStatement("INSERT INTO targets VALUES(?,?)")){sql.setString(1,kind);sql.setLong(2,OsmMappings.imposmId(source));sql.executeUpdate();}
      box("water",geometry.getEnvelopeInternal(),0.005);
    }
    private void box(String family,Envelope original,double margin) throws Exception {
      if(original.isNull())return;
      var box=new Envelope(original);box.expandBy(margin);validate(box);
      long id=++boxes;
      try(var sql=connection.prepareStatement("INSERT INTO boxes VALUES(?,?)")){sql.setLong(1,id);sql.setString(2,family);sql.executeUpdate();}
      try(var sql=connection.prepareStatement("INSERT INTO bounds VALUES(?,?,?,?,?)")){sql.setLong(1,id);sql.setDouble(2,box.getMinX());sql.setDouble(3,box.getMaxX());sql.setDouble(4,box.getMinY());sql.setDouble(5,box.getMaxY());sql.executeUpdate();}
    }
    public synchronized Map<String,Object> complete() throws Exception {
      if(complete)throw new IllegalStateException("Dam context already completed");
      try(var sql=connection.createStatement()){sql.executeUpdate("UPDATE state SET status='complete'");}connection.commit();complete=true;
      return Map.of("targets",targets,"envelopes",boxes);
    }
    @Override public void close() throws Exception { if(!complete)connection.rollback();connection.close(); }
  }
}
