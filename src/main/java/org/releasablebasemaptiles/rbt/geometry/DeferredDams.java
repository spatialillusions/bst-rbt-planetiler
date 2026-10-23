package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.sql.Connection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.linearref.LengthIndexedLine;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;
import org.releasablebasemaptiles.rbt.layers.DamRules;

/** 022_dam.sql's surface inference, area-echo removal and three label branches.
 * Source dependencies stay on disk. Regional default retains all dependencies; an optional
 * complete target index retains conservative neighborhoods without clipping source geometry.
 * Global target preparation and resource acceptance remain required before planet operation.
 */
public final class DeferredDams {
  private final SpatialStore store;
  private final AtomicLong records = new AtomicLong();
  private long maximumRecords = 5_000_000;
  private DamDependencyIndex dependencyIndex;
  private final ObjectMapper json = new ObjectMapper();
  private final WKBReader reader = new WKBReader();
  private Connection connection;
  private record Row(long id, Map<String,Object> attrs, Geometry geometry) {}
  @FunctionalInterface private interface Action { void accept(Row row) throws Exception; }
  public DeferredDams(SpatialStore store) { this.store = store; }
  public void setMaximumRecords(long value) { if (value < 1) throw new IllegalArgumentException("Dam record budget must be positive"); maximumRecords = value; }
  public void setDependencyIndex(DamDependencyIndex value) { if(records.get()!=0)throw new IllegalStateException("Set dam context before processing");dependencyIndex=value; }
  private void verifyTarget(String kind,SourceFeature source,Geometry geometry) { if(dependencyIndex!=null && !geometry.isEmpty())dependencyIndex.verifyTarget(kind,OsmMappings.imposmId(source)); }
  private void dependency(String family,long id,Map<String,Object> attrs,Geometry geometry) { if(dependencyIndex==null || dependencyIndex.mightAffect(family.equals("dam_road")?"road":"water",geometry))add(family,id,attrs,geometry); }
  public void process(SourceFeature source, OsmMappings mappings) {
    Map<String,Object> row;
    try {
      if ((row = mappings.row("water_polygon",source)) != null) {
        var geometry = GeometryFixer.fix(GeoUtils.worldToLatLonCoords(source.polygon()));
        if (DamRules.TYPES.contains(string(row,"subclass"))) {
          verifyTarget("polygon",source,geometry);
          var attrs = common(row,source.tags()); attrs.put("area",(float) OsmMappings.projectedArea(source));
          add("dam_polygon_raw",OsmMappings.imposmId(source),attrs,geometry);
        } else dependency("dam_water_polygon",OsmMappings.imposmId(source),Map.of(),geometry);
      }
      if ((row = mappings.row("waterway_linestring",source)) != null) {
        var geometry = GeoUtils.worldToLatLonCoords(source.line());
        if (DamRules.TYPES.contains(string(row,"subclass"))) {
          verifyTarget("line",source,geometry);
          var attrs = common(row,source.tags()); attrs.put("length",geometry.getLength());
          add("dam_line_raw",OsmMappings.imposmId(source),attrs,geometry);
        } else dependency("dam_water_line",OsmMappings.imposmId(source),Map.of(),geometry);
      }
      if ((row = mappings.row("water_point",source)) != null && DamRules.TYPES.contains(string(row,"subclass"))) {
        verifyTarget("point",source,source.latLonGeometry());
        var attrs = new LinkedHashMap<String,Object>(); attrs.put("named",nonempty(string(row,"name")) != null);
        put(attrs,"surface",DamRules.pointSurface(string(source.tags(),"surface")));
        add("dam_point_raw",OsmMappings.imposmId(source),attrs,source.latLonGeometry());
      }
      if ((row = mappings.row("highway_linestring",source)) != null) {
        String bucket = DamRules.roadSurface(string(row,"surface"));
        if (bucket != null) dependency("dam_road",OsmMappings.imposmId(source),Map.of("surface",bucket),GeoUtils.worldToLatLonCoords(source.line()));
      }
    } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read dam dependency geometry",e); }
  }
  private static LinkedHashMap<String,Object> common(Map<String,Object> row, Map<String,Object> tags) {
    var attrs = new LinkedHashMap<String,Object>(); put(attrs,"name",name(row)); put(attrs,"surface",DamRules.ownSurface(tags)); return attrs;
  }
  private void add(String family, long id, Map<String,Object> attrs, Geometry geometry) {
    if (records.incrementAndGet() > maximumRecords) throw new DependencyBudgetExceeded("Dam dependency record budget exceeded: " + maximumRecords + "; prepare selective dam neighbourhood inputs before a planet run");
    store.add(family,id,attrs,geometry);
  }
  /** Fatal resource limit: must escape the engine's per-feature Exception recovery. */
  public static final class DependencyBudgetExceeded extends Error { public DependencyBudgetExceeded(String message) { super(message); } }

  public Map<String,Object> finish(RbtProfile profile, Set<String> enabled, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    connection = store.connection(); long[] counts = new long[5];
    each("dam_polygon_raw",row -> {
      inferSurface(row,row.geometry(),row.geometry().getLength() * 0.25);
      store.add("dam_polygon",row.id(),row.attrs(),row.geometry());
      emit("dam_polygon",row,row.geometry(),profile,collectors,next); counts[0]++;
    });
    each("dam_line_raw",row -> {
      double[] coincidence = {0};
      nearby("dam_polygon",row.geometry(),0,other -> { coincidence[0] += intersectionLength(row.geometry(),other.geometry()); return false; });
      double length = row.geometry().getLength();
      if (length > 0 && coincidence[0] / length > 0.6) { counts[2]++; return; }
      if (!row.attrs().containsKey("surface")) inferSurface(row,GeographyBuffer.buffer(row.geometry(),20),length * 0.5);
      store.add("dam_line",row.id(),row.attrs(),row.geometry());
      emit("dam_line",row,row.geometry(),profile,collectors,next); counts[1]++;
    });
    if (enabled.contains("dam_label")) {
      each("dam_point_raw",row -> {
        if (!bool(row.attrs(),"named")) return;
        var attrs = label(row.attrs(),waterIntersects(row.geometry()),any("dam_polygon",row.geometry(),0) || any("dam_line",row.geometry(),0));
        store.add("dam_point_label",row.id(),attrs,row.geometry());
        emit("dam_label",new Row(row.id(),attrs,row.geometry()),row.geometry(),profile,collectors,next); counts[3]++;
      });
      each("dam_polygon",row -> {
        if (!row.attrs().containsKey("name") || any("dam_point_raw",row.geometry(),0)) return;
        var point = row.geometry().getInteriorPoint(); var attrs = label(row.attrs(),waterIntersects(row.geometry()),true);
        store.add("dam_polygon_label",row.id(),attrs,point);
        emit("dam_label",new Row(row.id(),attrs,point),point,profile,collectors,next); counts[3]++;
      });
      each("dam_line",row -> {
        if (!row.attrs().containsKey("name") || any("dam_point_label",row.geometry(),0)) return;
        var point = row.geometry().getFactory().createPoint(new LengthIndexedLine(row.geometry()).extractPoint(row.geometry().getLength() * 0.5));
        if (any("dam_polygon_label",point,0.0001)) { counts[4]++; return; }
        emit("dam_label",new Row(row.id(),label(row.attrs(),waterIntersects(row.geometry()),true),point),point,profile,collectors,next); counts[3]++;
      });
    }
    return Map.of("dependencyRecords",records.get(),"dependencyRecordBudget",maximumRecords,"polygonRows",counts[0],"lineRows",counts[1],"suppressedAreaEchoes",counts[2],"labelRows",counts[3],"suppressedNearbyCurveLabels",counts[4],"dependencySelection",dependencyIndex==null?Map.of("mode","all-dependencies-regional"):dependencyIndex.diagnostics());
  }
  private void inferSurface(Row row, Geometry corridor, double minimumLength) throws Exception {
    if (row.attrs().containsKey("surface")) return;
    double[] lengths = new double[2];
    nearby("dam_road",corridor,0,road -> { lengths["hard".equals(string(road.attrs(),"surface"))?0:1] += intersectionLength(corridor,road.geometry()); return false; });
    // SQL leaves equal aggregate ordering unspecified; use hard first as a reproducible tie choice.
    int winner = lengths[0] >= lengths[1] ? 0 : 1;
    if (lengths[winner] > 0 && lengths[winner] >= minimumLength) row.attrs().put("surface",winner == 0 ? "hard" : "loose");
  }
  private static double intersectionLength(Geometry a, Geometry b) {
    return a.intersects(b) ? OverlayNGRobust.overlay(a,b,OverlayNG.INTERSECTION).getLength() : 0;
  }
  private boolean waterIntersects(Geometry geometry) throws Exception { return any("dam_water_polygon",geometry,0) || any("dam_water_line",geometry,0.005); }
  private boolean any(String family, Geometry geometry, double distance) throws Exception { return nearby(family,geometry,distance,row -> true); }
  private boolean nearby(String family, Geometry geometry, double distance, Predicate<Row> action) throws Exception {
    var box = geometry.getEnvelopeInternal(); box.expandBy(distance);
    try (var query = connection.prepareStatement("SELECT f.source_id,f.attrs,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family=? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?")) {
      query.setString(1,family); query.setDouble(2,box.getMaxX()); query.setDouble(3,box.getMinX()); query.setDouble(4,box.getMaxY()); query.setDouble(5,box.getMinY());
      try (var rows = query.executeQuery()) {
        while (rows.next()) {
          Geometry other = reader.read(rows.getBytes(3));
          if ((distance == 0 ? geometry.intersects(other) : geometry.isWithinDistance(other,distance)) && action.test(new Row(rows.getLong(1),attributes(rows.getString(2)),other))) return true;
        }
      }
    }
    return false;
  }
  private void each(String family, Action action) throws Exception {
    try (var query = connection.prepareStatement("SELECT source_id,attrs,geom FROM features WHERE family=? ORDER BY source_id,fid")) {
      query.setString(1,family);
      try (var rows = query.executeQuery()) { while (rows.next()) action.accept(new Row(rows.getLong(1),attributes(rows.getString(2)),reader.read(rows.getBytes(3)))); }
    }
    connection.commit();
  }
  @SuppressWarnings("unchecked") private Map<String,Object> attributes(String text) throws Exception { return json.readValue(text,Map.class); }
  private static Map<String,Object> label(Map<String,Object> original, boolean water, boolean dam) {
    var attrs = new LinkedHashMap<String,Object>(); put(attrs,"surface",original.get("surface"));
    attrs.put("water_intersect",water?"Y":"N"); attrs.put("dam_srf_crv_intersect",dam?"Y":"N"); return attrs;
  }
  private static void emit(String layer, Row row, Geometry geometry, RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) {
    var source = SimpleFeature.fromLatLonGeometry(geometry,row.id()); var features = collectors.get(source);
    profile.emit(layer,source,features,row.attrs()); for (var feature : features) next.accept(feature);
  }
}
