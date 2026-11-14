package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;
import org.releasablebasemaptiles.rbt.layers.BuildingRules;

/** 026_places island area ranks, explicit naming rules, and nearby polygon/node deduplication. */
public final class DeferredIslands {
  private final SpatialStore store;
  private final int threads;
  private static final Map<Long,String> NAME_OVERRIDES = Map.of(468798441L, "Abu Musa", -2103185L, "Etorofu", -2409701L, "Kunashiri", -9687998L, "Habomai");
  public DeferredIslands(SpatialStore store) { this(store,1); }
  public DeferredIslands(SpatialStore store,int threads) { this.store=store;this.threads=threads; }
  public static int rank(double area) {
    if (area >= 1e12) return 1; if (area >= 1e11) return 2; if (area >= 8e9) return 3;
    if (area >= 1e9) return 4; if (area >= 1e8) return 5; if (area >= 1e7) return 6; return 7;
  }
  public static String polygonName(long id, String local, String english) {
    String selected = NAME_OVERRIDES.getOrDefault(id, nonempty(english));
    return selected == null ? nonempty(local) : selected;
  }
  private static Map<String,Object> attrs(Map<String,Object> row) {
    var attrs = new LinkedHashMap<String,Object>();
    attrs.put("local_fold", string(row, "name").toLowerCase(Locale.ROOT));
    attrs.put("english_fold", string(row, "name_en").toLowerCase(Locale.ROOT));
    put(attrs, "name", name(row)); attrs.put("class", "island"); return attrs;
  }
  public void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, RbtProfile profile) {
    boolean needPointContext=profile.visibleAtAnyOutputZoom("place_labels",Map.of("rank",7));
    var row = mappings.row("island_polygon", source);
    try {
      if (row != null && nonempty(string(row, "name")) != null) {
        var original = GeoUtils.worldToLatLonCoords(source.polygon()); var attrs = attrs(row);
        long id = OsmMappings.imposmId(source); attrs.put("name", polygonName(id, string(row, "name"), string(row, "name_en")));
        attrs.put("rank", rank(BuildingRules.groundArea(original)));
        boolean visible=profile.visibleAtAnyOutputZoom("place_labels",attrs);
        if(needPointContext || visible) {
          var valid = GeometryFixer.fix(original);if(needPointContext)store.add("island_polygon", id, attrs, valid);
          if(visible) {
            var labelSource = SimpleFeature.fromLatLonGeometry(valid, id);
            profile.emitGeometry("place_labels", labelSource, features, attrs, org.releasablebasemaptiles.rbt.RbtGeometry.pointOnSurface(labelSource));
          }
        }
      }
      row = needPointContext ? mappings.row("island_point", source) : null;
      if (row != null && nonempty(string(row, "name")) != null) {
        var attrs = attrs(row); attrs.put("rank", 7); store.add("island_point", source.id(), attrs, source.latLonGeometry());
      }
    } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read source island geometry", e); }
  }
  public Map<String,Object> finish(RbtProfile profile, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    var connection=store.connection();long[] counts={0,0};Map<String,Object> workers,readers;
    try(var inputs=new SpatialReadWorkers(store.path);var work=new OrderedWorkQueue<Island>("island-predicates",threads,64L*1024*1024);
        var sql=connection.createStatement();var rows=sql.executeQuery("SELECT source_id,attrs,geom FROM features WHERE family='island_point' ORDER BY fid")) {
      while (rows.next()) {
        long id=rows.getLong(1);String attributes=rows.getString(2);byte[] bytes=rows.getBytes(3);
        work.submit(Math.max(1,bytes.length),()->{
        var input=inputs.get();var point=input.wkb.read(bytes);var coordinate=point.getCoordinate();var attrs=input.attrs(attributes);
        var polygons=input.statement("SELECT f.attrs,f.fid,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='island_polygon' AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?");
        polygons.setDouble(1, coordinate.x + 0.1); polygons.setDouble(2, coordinate.x - 0.1); polygons.setDouble(3, coordinate.y + 0.1); polygons.setDouble(4, coordinate.y - 0.1);
        boolean duplicate = false;
        try (var candidates = polygons.executeQuery()) {
          while (candidates.next()) {
            var other=input.attrs(candidates.getString(1));
            // ABT2.2 NULLIF(name_en, empty): two missing English names do not match.
            if ((attrs.get("local_fold").equals(other.get("local_fold")) || (!attrs.get("english_fold").equals("") && attrs.get("english_fold").equals(other.get("english_fold")))) && input.geometry(candidates,2,3).distance(point) <= 0.1) { duplicate = true; break; }
          }
        }
        return new Island(id,attrs,point,duplicate);
        },result->{
        if(result.duplicate){counts[1]++;return;}
        var source=SimpleFeature.fromLatLonGeometry(result.geometry,result.id);var features=collectors.get(source);
        profile.emit("place_labels",source,features,result.attrs);for(var feature:features)next.accept(feature);counts[0]++;
        });
      }
      work.drain();workers=work.diagnostics();readers=inputs.diagnostics();
    }
    return Map.of("emittedPointLabels",counts[0],"suppressedDuplicatePoints",counts[1],"workers",workers,"readers",readers);
  }
  private record Island(long id,Map<String,Object> attrs,org.locationtech.jts.geom.Geometry geometry,boolean duplicate) {}
}
