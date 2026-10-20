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
  public DeferredRivers(SpatialStore store, int maximumVertices) { this.store = store; this.maximumVertices = maximumVertices; }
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
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT attrs,geom FROM features WHERE family='river_member' ORDER BY json_extract(attrs,'$.relation_id'),json_extract(attrs,'$.name'),source_id,fid")) {
      while (rows.next()) {
        @SuppressWarnings("unchecked") var attrs = (Map<String,Object>) json.readValue(rows.getString(1),Map.class);
        long relation = ((Number)attrs.get("relation_id")).longValue(); String name = string(attrs,"name");
        if (!pieces.isEmpty() && (relation != current || !java.util.Objects.equals(name,currentName))) {
          emit(current,currentName,pieces,intermittent,profile,collectors,next); groups++; pieces.clear(); vertices = 0; intermittent = true;
        }
        var geometry = reader.read(rows.getBytes(2)); vertices += geometry.getNumPoints();
        if (vertices > maximumVertices) throw new IllegalArgumentException("River relation " + relation + " exceeds union vertex budget " + maximumVertices + "; partition/reconcile it before a planet run");
        pieces.add(geometry); current = relation; currentName = name; intermittent &= bool(attrs,"intermittent"); members++;
      }
    }
    if (!pieces.isEmpty()) { emit(current,currentName,pieces,intermittent,profile,collectors,next); groups++; }
    return Map.of("memberRows",members,"relationGroups",groups,"maximumUnionVertices",maximumVertices);
  }
  private static void emit(long id, String name, ArrayList<Geometry> pieces, boolean intermittent, RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) {
    var geometry = UnaryUnionOp.union(pieces); if (geometry.isEmpty()) return;
    // SQL casts the full relation length to float32 before applying its zoom thresholds.
    float length = (float) (GeoUtils.latLonToWorldCoords(geometry).getLength()*OsmMappings.EARTH_CIRCUMFERENCE);
    var attrs = new LinkedHashMap<String,Object>(); put(attrs,"name",name); put(attrs,"intermittent",intermittent?true:null);
    attrs.put("subclass","river"); attrs.put("z_level",minimumZoom(length));
    var source = SimpleFeature.fromLatLonGeometry(geometry,id); var features = collectors.get(source);
    profile.emit("water_line",source,features,attrs); for (var feature : features) next.accept(feature);
  }
}
