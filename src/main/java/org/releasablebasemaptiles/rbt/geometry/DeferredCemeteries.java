package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.io.WKBReader;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;

/** Exact per-name rank and proper-containment rules from 024_cemetery.sql. */
public final class DeferredCemeteries {
  private final SpatialStore store;
  public DeferredCemeteries(SpatialStore store) { this.store = store; }
  public void add(SourceFeature source, Map<String,Object> attrs) {
    try { addParts(source.id(), GeoUtils.worldToLatLonCoords(source.polygon()), attrs); }
    catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read source cemetery polygon", e); }
  }
  private void addParts(long id, Geometry geometry, Map<String,Object> attrs) {
    if (geometry.isEmpty()) return;
    if (geometry instanceof Polygon) {
      var part = new LinkedHashMap<>(attrs);
      double projectedArea=GeoUtils.latLonToWorldCoords(geometry).getArea() * OsmMappings.EARTH_CIRCUMFERENCE * OsmMappings.EARTH_CIRCUMFERENCE;
      part.put("area_part", (float) projectedArea);
      // SQL exports area_part::real but the RANK window independently orders
      // ST_Area(...) as double precision. Float32 ties must not affect rank.
      part.put("_rank_area", projectedArea);
      store.add("cemetery", id, part, geometry);
    } else for (int i = 0; i < geometry.getNumGeometries(); i++) {
      Geometry child = geometry.getGeometryN(i); if (child != geometry) addParts(id, child, attrs);
    }
  }
  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    var connection = store.connection(); var reader = new WKBReader(); var json = new ObjectMapper();
    long included = 0, contained = 0;
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT fid,source_id,attrs,geom,RANK() OVER(PARTITION BY json_extract(attrs,'$.name') ORDER BY json_extract(attrs,'$._rank_area') DESC) AS name_rank FROM features WHERE family='cemetery' ORDER BY fid");
         var candidates = connection.prepareStatement("SELECT f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='cemetery' AND f.fid!=? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?")) {
      while (rows.next()) {
        Geometry shape = reader.read(rows.getBytes(4)); var box = shape.getEnvelopeInternal();
        candidates.setLong(1, rows.getLong(1)); candidates.setDouble(2, box.getMinX()); candidates.setDouble(3, box.getMaxX()); candidates.setDouble(4, box.getMinY()); candidates.setDouble(5, box.getMaxY());
        boolean hidden = false;
        try (var possible = candidates.executeQuery()) {
          while (possible.next()) if (PreparedGeometryFactory.prepare(reader.read(possible.getBytes(1))).containsProperly(shape)) { hidden = true; break; }
        }
        if (hidden) { contained++; continue; }
        @SuppressWarnings("unchecked") Map<String,Object> attrs = json.readValue(rows.getString(3), Map.class);
        attrs.remove("_rank_area");
        attrs.put("rank", rows.getLong(5)); attrs.put("contained", 0);
        var source = SimpleFeature.fromLatLonGeometry(shape, rows.getLong(2)); var features = collectors.get(source);
        profile.emit("cemetery_polygon", source, features, attrs); profile.emit("cemetery_label", source, features, attrs);
        for (var feature : features) next.accept(feature);
        included++;
      }
    }
    return Map.of("includedParts", included, "properlyContainedParts", contained);
  }
}
