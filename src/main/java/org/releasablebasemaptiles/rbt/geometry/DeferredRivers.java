package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmRelationInfo;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;

/** 005b's whole-relation union and BOOL_AND intermittent state for zooms 6-9. */
public final class DeferredRivers {
  public record River(long id, String name) implements OsmRelationInfo {}
  private static final System.Logger LOGGER = System.getLogger(DeferredRivers.class.getName());
  private final SpatialStore store;
  private final int maximumVertices;
  private final int threads;
  public DeferredRivers(SpatialStore store, int maximumVertices) { this(store,maximumVertices,1); }
  public DeferredRivers(SpatialStore store, int maximumVertices,int threads) { this.store = store; this.maximumVertices = maximumVertices;this.threads=threads; }
  public void process(SourceFeature source, OsmMappings mappings) {
    if (!source.canBeLine()) return;
    var memberships = source.relationInfo(River.class);
    if (memberships.isEmpty()) return;
    try {
      var geometry = GeoUtils.worldToLatLonCoords(source.line());
      if (!(geometry instanceof LineString line) || line.isClosed()) return;
      var water = mappings.row("waterway_linestring",source);
      boolean intermittent = water != null && bool(water,"is_intermittent");
      for (var member : memberships) if (member.role().isEmpty() || member.role().equals("main_stream")) {
        var attrs = new LinkedHashMap<String,Object>(); attrs.put("relation_id",member.relation().id());
        put(attrs,"name",member.relation().name()); attrs.put("intermittent",intermittent);
        store.add("river_member",source.id(),attrs,geometry);
      }
    } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read river relation member",e); }
  }
  public static int minimumZoom(double projectedLength) {
    return projectedLength >= 500000 ? 6 : projectedLength >= 400000 ? 7 : projectedLength >= 300000 ? 8 : 9;
  }
  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    var connection = store.connection(); var reader = new WKBReader(); var json = new ObjectMapper();
    var pieces = new ArrayList<Geometry>();
    long current = Long.MIN_VALUE, members = 0, groups = 0;
    String currentName = null;
    int vertices = 0;
    boolean intermittent = true;
    var stats = new RecoveryStats();
    if (maximumVertices < 1) throw new IllegalArgumentException("River vertex budget must be positive");
    Map<String,Object> workers;
    try (var work=new OrderedWorkQueue<Result>("river-relations",threads,maximumVertices);
         var recovery = new Recovery(connection, stats);
         var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT attrs,geom FROM features WHERE family='river_member' ORDER BY json_extract(attrs,'$.relation_id'),json_extract(attrs,'$.name'),source_id,fid")) {
      while (rows.next()) {
        @SuppressWarnings("unchecked") var attrs = (Map<String,Object>) json.readValue(rows.getString(1),Map.class);
        long relation = ((Number)attrs.get("relation_id")).longValue(); String name = string(attrs,"name");
        if ((!pieces.isEmpty() || recovery.active()) && (relation != current || !java.util.Objects.equals(name,currentName))) {
          if (recovery.active()) {
            recovery.emit(current,currentName,intermittent,profile,collectors,next);
          } else {
            submit(work,current,currentName,pieces,intermittent,vertices,profile,collectors,next,stats);
          }
          groups++; pieces.clear(); vertices = 0; intermittent = true;
        }
        var geometry = reader.read(rows.getBytes(2));
        if (!recovery.active() && (long) vertices + geometry.getNumPoints() > maximumVertices) {
          work.drain();
          warn(relation, (long) vertices + geometry.getNumPoints(), "dissolving bounded batches");
          recovery.start(pieces, vertices);
          stats.oversizedRelations++;
          pieces.clear();
        }
        if (geometry.getNumPoints() > maximumVertices) stats.oversizedMembers++;
        if (recovery.active()) recovery.add(geometry);
        else { pieces.add(geometry); vertices += geometry.getNumPoints(); }
        current = relation; currentName = name; intermittent &= bool(attrs,"intermittent"); members++;
      }
      if (recovery.active()) {
        recovery.emit(current,currentName,intermittent,profile,collectors,next); groups++;
      } else if (!pieces.isEmpty()) {
        submit(work,current,currentName,pieces,intermittent,vertices,profile,collectors,next,stats); groups++;
      }
      work.drain();workers=work.diagnostics();
    }
    return Map.of("memberRows",members,"relationGroups",groups,"maximumUnionVertices",maximumVertices,"workers",workers,
      "vertexBudgetRecovery",Map.of("oversizedRelations",stats.oversizedRelations,"oversizedMembers",stats.oversizedMembers,
        "oversizedUnionOutputs",stats.oversizedOutputs,"recoveryUnionBatches",stats.batches));
  }

  private void warn(long id, long observed, String action) {
    LOGGER.log(System.Logger.Level.WARNING, "River relation {0} exceeded the {1}-vertex budget ({2} vertices), {3}",
      Long.toString(id), maximumVertices, observed, action);
  }

  private static final class RecoveryStats {
    long oversizedRelations, oversizedMembers, oversizedOutputs, batches;
  }

  private record Result(long id,String name,boolean intermittent,Geometry geometry,int zoom) {}

  private void submit(OrderedWorkQueue<Result> work,long id,String name,ArrayList<Geometry> pieces,boolean intermittent,
      int vertices,RbtProfile profile,FeatureCollector.Factory collectors,Consumer<FeatureCollector.Feature> next,
      RecoveryStats stats) throws Exception {
    var parts=java.util.List.copyOf(pieces);
    work.submit(Math.max(1,vertices),()->{
      var geometry=UnaryUnionOp.union(parts);
      return new Result(id,name,intermittent,geometry,minimumZoom((float) projectedLength(geometry)));
    },result -> {
      if (result.geometry.getNumPoints() > maximumVertices) {
        warn(id,result.geometry.getNumPoints(),"emitting bounded line pieces");
        stats.oversizedOutputs++;
      }
      emitBounded(result,profile,collectors,next);
    });
  }

  private static double projectedLength(Geometry geometry) {
    return GeoUtils.latLonToWorldCoords(geometry).getLength()*OsmMappings.EARTH_CIRCUMFERENCE;
  }

  private void emitBounded(Result result,RbtProfile profile,FeatureCollector.Factory collectors,Consumer<FeatureCollector.Feature> next) {
    int limit = Math.max(2, maximumVertices);
    if (result.geometry.getNumPoints() <= limit) emit(result,profile,collectors,next);
    else OversizedGeometry.split(result.geometry,limit,0,piece ->
      emit(new Result(result.id,result.name,result.intermittent,piece,result.zoom),profile,collectors,next));
  }

  /**
   * Only oversized relations use a SQLite temporary table. Keep the final zoom
   * and intermittent state relation-wide without accumulating unlimited output in memory.
   */
  private final class Recovery implements AutoCloseable {
    private final Connection connection;
    private final RecoveryStats stats;
    private final ArrayList<Geometry> batch = new ArrayList<>();
    private final int limit = Math.max(2, maximumVertices);
    private final WKBWriter writer = new WKBWriter();
    private PreparedStatement insert;
    private int points;
    private boolean active;
    private double length;

    Recovery(Connection connection, RecoveryStats stats) { this.connection = connection; this.stats = stats; }
    boolean active() { return active; }

    void start(ArrayList<Geometry> pieces, int vertices) throws Exception {
      if (insert == null) {
        try (var sql = connection.createStatement()) {
          sql.execute("CREATE TEMP TABLE river_recovery (geom BLOB NOT NULL)");
        }
        insert = connection.prepareStatement("INSERT INTO river_recovery VALUES (?)");
      }
      batch.addAll(pieces);
      points = vertices;
      length = 0;
      active = true;
    }

    void add(Geometry geometry) throws Exception {
      if (geometry.getNumPoints() <= limit) addPiece(geometry);
      else OversizedGeometry.split(geometry,limit,0,piece -> {
        try {
          addPiece(piece);
        } catch (Exception failure) {
          throw new IllegalStateException("Cannot spool bounded river relation union",failure);
        }
      });
    }

    private void addPiece(Geometry piece) throws Exception {
      int count = piece.getNumPoints();
      if (count == 0) return;
      if ((long) points + count > limit) flush();
      batch.add(piece);
      points += count;
    }

    private void flush() throws Exception {
      if (batch.isEmpty()) return;
      var geometry = UnaryUnionOp.union(batch);
      length += projectedLength(geometry);
      if (geometry.getNumPoints() > maximumVertices) stats.oversizedOutputs++;
      if (geometry.getNumPoints() <= limit) write(geometry);
      else OversizedGeometry.split(geometry,limit,0,piece -> {
        try {
          write(piece);
        } catch (java.sql.SQLException failure) {
          throw new IllegalStateException("Cannot spool bounded river relation union output",failure);
        }
      });
      batch.clear();
      points = 0;
      stats.batches++;
    }

    private void write(Geometry geometry) throws java.sql.SQLException {
      insert.setBytes(1,writer.write(geometry));
      insert.executeUpdate();
    }

    void emit(long id,String name,boolean intermittent,RbtProfile profile,FeatureCollector.Factory collectors,
        Consumer<FeatureCollector.Feature> next) throws Exception {
      flush();
      int zoom = minimumZoom((float) length);
      var reader = new WKBReader();
      try (var sql = connection.createStatement()) {
        try (var rows = sql.executeQuery("SELECT geom FROM river_recovery ORDER BY rowid")) {
          while (rows.next()) emitBounded(new Result(id,name,intermittent,reader.read(rows.getBytes(1)),zoom),
            profile,collectors,next);
        }
        sql.execute("DELETE FROM river_recovery");
      }
      active = false;
    }

    @Override public void close() throws Exception {
      if (insert == null) return;
      insert.close();
      try (var sql = connection.createStatement()) { sql.execute("DROP TABLE river_recovery"); }
    }
  }

  private static void emit(Result result,RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) {
    var geometry=result.geometry;if(geometry.isEmpty())return;
    // SQL casts the full relation length to float32 before applying its zoom thresholds.
    var attrs = new LinkedHashMap<String,Object>(); put(attrs,"name",result.name); put(attrs,"intermittent",result.intermittent?true:null);
    attrs.put("subclass","river"); attrs.put("z_level",result.zoom);
    var source = SimpleFeature.fromLatLonGeometry(geometry,result.id); var features = collectors.get(source);
    profile.emit("water_line",source,features,attrs); for (var feature : features) next.accept(feature);
  }
}
