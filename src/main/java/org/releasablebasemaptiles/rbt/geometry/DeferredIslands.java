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
  private static final Map<Long,String> NAME_OVERRIDES = Map.of(468798441L, "Abu Musa", -2103185L, "Etorofu", -2409701L, "Kunashiri", -9687998L, "Habomai");
  public DeferredIslands(SpatialStore store) { this.store = store; }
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
    var connection = store.connection(); var reader = new WKBReader(); var json = new ObjectMapper();
    long emitted = 0, suppressed = 0;
    try (var sql = connection.createStatement(); var rows = sql.executeQuery("SELECT source_id,attrs,geom FROM features WHERE family='island_point' ORDER BY fid");
         var polygons = connection.prepareStatement("SELECT f.attrs,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='island_polygon' AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=?")) {
      while (rows.next()) {
        var point = reader.read(rows.getBytes(3)); var coordinate = point.getCoordinate();
        @SuppressWarnings("unchecked") Map<String,Object> attrs = json.readValue(rows.getString(2), Map.class);
        polygons.setDouble(1, coordinate.x + 0.1); polygons.setDouble(2, coordinate.x - 0.1); polygons.setDouble(3, coordinate.y + 0.1); polygons.setDouble(4, coordinate.y - 0.1);
        boolean duplicate = false;
        try (var candidates = polygons.executeQuery()) {
          while (candidates.next()) {
            @SuppressWarnings("unchecked") Map<String,Object> other = json.readValue(candidates.getString(1), Map.class);
            // Empty English strings compare equal in the original SQL as well.
            if ((attrs.get("local_fold").equals(other.get("local_fold")) || attrs.get("english_fold").equals(other.get("english_fold"))) && reader.read(candidates.getBytes(2)).distance(point) <= 0.1) { duplicate = true; break; }
          }
        }
        if (duplicate) { suppressed++; continue; }
        var source = SimpleFeature.fromLatLonGeometry(point, rows.getLong(1)); var features = collectors.get(source);
        profile.emit("place_labels", source, features, attrs); for (var feature : features) next.accept(feature); emitted++;
      }
    }
    return Map.of("emittedPointLabels", emitted, "suppressedDuplicatePoints", suppressed);
  }
}
