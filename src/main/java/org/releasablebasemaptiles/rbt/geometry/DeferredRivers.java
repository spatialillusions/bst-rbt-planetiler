package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmRelationInfo;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.operation.union.UnaryUnionOp;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;

/** 005b's whole-relation union and BOOL_AND intermittent state for zooms 6-9. */
public final class DeferredRivers {
  public record River(long id, String name) implements OsmRelationInfo {}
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
    var pieces = new ArrayList<Geometry>(); long current = Long.MIN_VALUE, members = 0, groups = 0; String currentName = null; int vertices = 0; boolean intermittent = true;
    Map<String,Object> workers;
    try (var work=new OrderedWorkQueue<Result>("river-relations",threads,maximumVertices);
         var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT attrs,geom FROM features WHERE family='river_member' ORDER BY json_extract(attrs,'$.relation_id'),json_extract(attrs,'$.name'),source_id,fid")) {
      while (rows.next()) {
        @SuppressWarnings("unchecked") var attrs = (Map<String,Object>) json.readValue(rows.getString(1),Map.class);
        long relation = ((Number)attrs.get("relation_id")).longValue(); String name = string(attrs,"name");
        if (!pieces.isEmpty() && (relation != current || !java.util.Objects.equals(name,currentName))) {
          submit(work,current,currentName,pieces,intermittent,vertices,profile,collectors,next); groups++; pieces.clear(); vertices = 0; intermittent = true;
        }
        var geometry = reader.read(rows.getBytes(2)); vertices = Math.addExact(vertices,geometry.getNumPoints());
        if (vertices > maximumVertices) throw new IllegalArgumentException("River relation " + relation + " exceeds union vertex budget " + maximumVertices + "; partition/reconcile it before a planet run");
        pieces.add(geometry); current = relation; currentName = name; intermittent &= bool(attrs,"intermittent"); members++;
      }
      if (!pieces.isEmpty()) { submit(work,current,currentName,pieces,intermittent,vertices,profile,collectors,next); groups++; }
      work.drain();workers=work.diagnostics();
    }
    return Map.of("memberRows",members,"relationGroups",groups,"maximumUnionVertices",maximumVertices,"workers",workers);
  }
  private record Result(long id,String name,boolean intermittent,Geometry geometry,int zoom) {}
  private static void submit(OrderedWorkQueue<Result> work,long id,String name,ArrayList<Geometry> pieces,boolean intermittent,int vertices,RbtProfile profile,FeatureCollector.Factory collectors,Consumer<FeatureCollector.Feature> next) throws Exception {
    var parts=java.util.List.copyOf(pieces);
    work.submit(Math.max(1,vertices),()->{
      var geometry=UnaryUnionOp.union(parts);
      float length=(float)(GeoUtils.latLonToWorldCoords(geometry).getLength()*OsmMappings.EARTH_CIRCUMFERENCE);
      return new Result(id,name,intermittent,geometry,minimumZoom(length));
    },result->emit(result,profile,collectors,next));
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
