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
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.io.WKBReader;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;

/** 012_port: multipart rank, 95% area-fraction containment, and duplicate tie-break. */
public final class DeferredPorts {
  private final SpatialStore store;
  private final int threads;
  public DeferredPorts(SpatialStore store) { this(store,1); }
  public DeferredPorts(SpatialStore store,int threads) { this.store=store;this.threads=threads; }
  public void add(SourceFeature source, Map<String,Object> attrs) {
    try { addParts(OsmMappings.imposmId(source), GeometryFixer.fix(GeoUtils.worldToLatLonCoords(source.polygon())), attrs); }
    catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read source port polygon", e); }
  }
  private void addParts(long id, Geometry shape, Map<String,Object> attrs) {
    if (shape.isEmpty()) return;
    if (shape instanceof Polygon) {
      var part = new LinkedHashMap<>(attrs);
      part.put("area_part", (float) (GeoUtils.latLonToWorldCoords(shape).getArea() * OsmMappings.EARTH_CIRCUMFERENCE * OsmMappings.EARTH_CIRCUMFERENCE));
      store.add("port", id, part, shape);
    } else for (int i = 0; i < shape.getNumGeometries(); i++) { Geometry child = shape.getGeometryN(i); if (child != shape) addParts(id, child, attrs); }
  }
  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    var connection = store.connection();
    try (var sql = connection.createStatement()) {
      sql.execute("CREATE TABLE port_ranked AS SELECT fid,ROW_NUMBER() OVER(ORDER BY source_id,json_extract(attrs,'$.area') DESC,fid) AS ordinal,RANK() OVER(PARTITION BY source_id ORDER BY json_extract(attrs,'$.area_part') DESC) AS part_rank FROM features WHERE family='port'");
      sql.execute("CREATE UNIQUE INDEX port_ranked_id ON port_ranked(fid)");
    }
    connection.commit();long[] counts={0,0};Map<String,Object> workers,readers;
    try(var inputs=new SpatialReadWorkers(store.path);var work=new OrderedWorkQueue<Port>("port-predicates",threads,64L*1024*1024);
        var sql=connection.createStatement();var rows=sql.executeQuery("SELECT f.fid,f.source_id,f.attrs,f.geom,r.ordinal,r.part_rank FROM features f JOIN port_ranked r USING(fid) ORDER BY r.ordinal")) {
      while (rows.next()) {
        long fid=rows.getLong(1),id=rows.getLong(2),ordinal=rows.getLong(5),rank=rows.getLong(6);String attributes=rows.getString(3);byte[] bytes=rows.getBytes(4);
        work.submit(Math.max(1,bytes.length),()->{
        var input=inputs.get();Geometry shape=input.wkb.read(bytes);var box=shape.getEnvelopeInternal();var attrs=input.attrs(attributes);
        double areaPart = ((Number) attrs.get("area_part")).doubleValue();
        var candidates=input.statement("SELECT f.fid,f.geom,json_extract(f.attrs,'$.area_part'),r.ordinal FROM bounds b CROSS JOIN features f ON f.fid=b.fid JOIN port_ranked r ON r.fid=f.fid WHERE f.family='port' AND f.fid!=? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?");
        candidates.setLong(1,fid); candidates.setDouble(2, box.getMaxX()); candidates.setDouble(3, box.getMinX()); candidates.setDouble(4, box.getMaxY()); candidates.setDouble(5, box.getMinY());
        boolean hidden = false;
        try (var possible = candidates.executeQuery()) {
          while (possible.next()) {
            double otherArea = possible.getDouble(3);
            if (otherArea > areaPart || otherArea == areaPart && possible.getLong(4) < ordinal) {
              // Upstream uses planar degree area for this fraction, projected area for the size ordering.
              if (shape.intersection(input.geometry(possible,1,2)).getArea() >= 0.95 * shape.getArea()) { hidden = true; break; }
            }
          }
        }
        return new Port(id,rank,attrs,shape,hidden);
        },result->{
        var attrs=result.attrs;boolean hidden=result.hidden;
        attrs.put("contained", hidden ? 1 : 0);
        var source = SimpleFeature.fromLatLonGeometry(result.geometry,result.id); var features = collectors.get(source);
        profile.emit("port_polygon", source, features, attrs);
        if (!hidden) attrs.remove("contained");
        if (result.rank == 1) attrs.put("rank", 1); else attrs.remove("rank");
        profile.emit("port_label", source, features, attrs);
        for (var feature : features) next.accept(feature);
        counts[0]++;if(hidden)counts[1]++;
        });
      }
      work.drain();workers=work.diagnostics();readers=inputs.diagnostics();
    }
    return Map.of("parts",counts[0],"containedParts",counts[1],"workers",workers,"readers",readers);
  }
  private record Port(long id,long rank,Map<String,Object> attrs,Geometry geometry,boolean hidden) {}
}
