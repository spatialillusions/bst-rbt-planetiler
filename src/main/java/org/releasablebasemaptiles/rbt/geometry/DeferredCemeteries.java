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
  private final int threads;
  public DeferredCemeteries(SpatialStore store) { this(store,1); }
  public DeferredCemeteries(SpatialStore store,int threads) { this.store=store;this.threads=threads; }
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
    var connection = store.connection();long[] counts={0,0};Map<String,Object> workers,readers;
    try(var inputs=new SpatialReadWorkers(store.path);var work=new OrderedWorkQueue<Cemetery>("cemetery-predicates",threads,64L*1024*1024);
        var sql=connection.createStatement();var rows=sql.executeQuery("SELECT fid,source_id,attrs,geom,RANK() OVER(PARTITION BY json_extract(attrs,'$.name') ORDER BY json_extract(attrs,'$._rank_area') DESC) AS name_rank FROM features WHERE family='cemetery' ORDER BY fid")) {
      while (rows.next()) {
        long fid=rows.getLong(1),id=rows.getLong(2),rank=rows.getLong(5);String attributes=rows.getString(3);byte[] bytes=rows.getBytes(4);
        work.submit(Math.max(1,bytes.length),()->{
        var input=inputs.get();Geometry shape=input.wkb.read(bytes);var box=shape.getEnvelopeInternal();
        var candidates=input.statement("SELECT f.fid,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='cemetery' AND f.fid!=? AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?");
        candidates.setLong(1,fid); candidates.setDouble(2, box.getMinX()); candidates.setDouble(3, box.getMaxX()); candidates.setDouble(4, box.getMinY()); candidates.setDouble(5, box.getMaxY());
        boolean hidden = false;
        try (var possible = candidates.executeQuery()) {
          while (possible.next()) if (PreparedGeometryFactory.prepare(input.geometry(possible,1,2)).containsProperly(shape)) { hidden = true; break; }
        }
        return new Cemetery(id,rank,input.attrs(attributes),shape,hidden);
        },result->{
        if(result.hidden){counts[1]++;return;}var attrs=result.attrs;
        attrs.remove("_rank_area");
        attrs.put("rank",result.rank); attrs.put("contained", 0);
        var source = SimpleFeature.fromLatLonGeometry(result.geometry,result.id); var features = collectors.get(source);
        profile.emit("cemetery_polygon", source, features, attrs); profile.emit("cemetery_label", source, features, attrs);
        for (var feature : features) next.accept(feature);
        counts[0]++;
        });
      }
      work.drain();workers=work.diagnostics();readers=inputs.diagnostics();
    }
    return Map.of("includedParts",counts[0],"properlyContainedParts",counts[1],"workers",workers,"readers",readers);
  }
  private record Cemetery(long id,long rank,Map<String,Object> attrs,Geometry geometry,boolean hidden) {}
}
