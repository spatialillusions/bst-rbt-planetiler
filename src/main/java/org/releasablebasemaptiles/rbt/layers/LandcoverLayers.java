package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.simplify.VWSimplifier;
import org.releasablebasemaptiles.rbt.OsmMappings;

/** 009_land_cover preprocessing/cascade, with eligible unions deferred to bounded source joins. */
public final class LandcoverLayers {
  private LandcoverLayers() {}
  private static final Set<String> COAST = Set.of("bare_rock", "beach", "dune", "dune_system", "glacier", "sand", "scree", "shoal");
  private static final Set<String> WET = Set.of("bog", "fen", "mangrove", "marsh", "reedbed", "salt_flat", "saltmarsh", "string_bog", "swamp", "tidalflat", "unknown_wetland", "wet_meadow");
  private static final Set<String> FOREST = Set.of("wood", "forest");
  private static final Set<String> SMALL = Set.of("fell", "flowerbed", "grass", "grassland", "heath", "meadow", "reef", "scrub", "tundra", "village_green", "allotments", "farm", "farmland", "orchard", "paddy", "rice", "plant_nursery", "vineyard");
  private static final double CIRC=OsmMappings.EARTH_CIRCUMFERENCE;
  private static final org.locationtech.jts.geom.util.AffineTransformation TO_METRES=new org.locationtech.jts.geom.util.AffineTransformation(CIRC,0,-CIRC/2,0,-CIRC,CIRC/2);
  private static final org.locationtech.jts.geom.util.AffineTransformation TO_WORLD=new org.locationtech.jts.geom.util.AffineTransformation(1/CIRC,0,.5,0,-1/CIRC,.5);
  @FunctionalInterface public interface GeometryEmitter {
    void emit(String layer, SourceFeature source, FeatureCollector features, Map<String, Object> attrs, Geometry worldGeometry);
  }
  public static Map<String, Object> attributes(Map<String, Object> row, double area) {
    String subtype = string(row, "subclass");
    if ("wetland".equals(subtype)) {
      String wetland = string(row, "wetland");
      subtype = "saltern".equals(wetland) ? "salt_flat" : wetland != null && WET.contains(wetland) ? wetland : "unknown_wetland";
    }
    if (!(COAST.contains(subtype) || WET.contains(subtype) || FOREST.contains(subtype) || SMALL.contains(subtype))) return null;
    if (!Set.of("reef", "shoal", "flowerbed").contains(subtype) && area <= resolution(13) * resolution(13)) return null;
    var result = new LinkedHashMap<String, Object>(); result.put("subclass", subtype);
    String leafType = string(row, "leaf_type"), normalized = null;
    for (String[] rule : new String[][]{{"broad", "broadleaved"}, {"con", "coniferous"}, {"dec", "deciduous"}, {"leaf", "leafless"}, {"mix", "mixed"}, {"needle", "needleleaved"}}) {
      if (leafType != null && leafType.startsWith(rule[0])) { normalized = rule[1]; break; }
    }
    put(result, "leaf_type", normalized);
    String cycle = string(row, "leaf_cycle");
    if (cycle != null && Set.of("deciduous", "semi_deciduous").contains(cycle)) cycle = "deciduous";
    else if (cycle != null && Set.of("evergreen", "semi_evergreen").contains(cycle)) cycle = "evergreen";
    else cycle = cycle != null && cycle.startsWith("m") ? "mixed" : null;
    if (cycle == null && normalized != null) cycle = switch (normalized) {
      case "coniferous", "needleleaved" -> "evergreen";
      case "deciduous", "broadleaved", "leafless" -> "deciduous";
      case "mixed" -> "mixed";
      default -> null;
    };
    put(result, "leaf_cycle", cycle); put(result, "intermittent", bool(row, "is_intermittent") || bool(row, "is_seasonal") ? true : null);
    return result;
  }
  public static double resolution(int zoom) { return OsmMappings.EARTH_CIRCUMFERENCE / (256 * (1 << zoom)); }
  public static boolean eligibleAt(String type, int zoom) {
    return zoom >= 10 || COAST.contains(type) || zoom >= 6 && WET.contains(type) || zoom >= 7 && FOREST.contains(type);
  }
  /** PostGIS simplifies first, then calls MakeValid; avoid JTS's implicit buffer(0) repair. */
  public static Geometry simplify(Geometry geometry, double distanceTolerance) {
    if("postgis".equals(System.getProperty("rbt.landcover_simplifier","jts")))
      return org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.makeValid(org.releasablebasemaptiles.rbt.geometry.EffectiveAreaSimplifier.simplify(geometry,distanceTolerance*distanceTolerance));
    if ("heap".equals(System.getProperty("rbt.landcover_simplifier","jts")))
      return GeometryFixer.fix(org.locationtech.jts.simplify.RbtHeapVW.simplifyRaw(geometry,distanceTolerance));
    var simplifier = new VWSimplifier(geometry); simplifier.setDistanceTolerance(distanceTolerance); simplifier.setEnsureValid(false);
    return GeometryFixer.fix(simplifier.getResultGeometry());
  }
  public static void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, GeometryEmitter emit) {
    process(source,features,mappings,enabled,emit,null);
  }
  public static void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, GeometryEmitter emit, org.releasablebasemaptiles.rbt.geometry.DeferredLandcover deferred) {
    if (!enabled.contains("landcover_polygon") && !enabled.contains("landcover_label")) return;
    var row = mappings.row("landcover_polygon", source);
    if (row == null) return;
    double originalArea = OsmMappings.projectedArea(source);
    var attrs = attributes(row, originalArea);
    if (attrs == null) return;
    String label = name(Map.of("name", trimmed(string(row, "name")) == null ? "" : trimmed(string(row, "name")), "name_en", trimmed(string(row, "name_en")) == null ? "" : trimmed(string(row, "name_en"))));
    if (label != null && enabled.contains("landcover_label")) {
      var labelAttrs = new LinkedHashMap<>(attrs); labelAttrs.put("name", label); labelAttrs.put("area", (float) originalArea);
      int minzoom = 12;
      for (int z = 4; z <= 11; z++) if ((float) originalArea >= resolution(z) * resolution(z)) { minzoom = z; break; }
      labelAttrs.put("z_level", minzoom); emit.emit("landcover_label", source, features, labelAttrs, null);
    }
    if (!enabled.contains("landcover_polygon")) return;
    try {
      Geometry original = source.polygon(); boolean metric="postgis".equals(System.getProperty("rbt.landcover_simplifier","jts"));
      Geometry projected=metric ? TO_METRES.transform(original) : null;
      // Imposm normalizes closed-way polygons too, before SQL sees them.
      if(metric && source instanceof com.onthegomap.planetiler.reader.osm.OsmSourceFeature<?> osm && osm.originalElement().type()==com.onthegomap.planetiler.reader.osm.OsmElement.Type.WAY)
        projected=org.releasablebasemaptiles.rbt.geometry.ImposmPolygonNormalization.normalize(projected);
      Geometry shape = metric ? org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.makeValid(projected) : GeometryFixer.fix(original);
      String type = string(attrs,"subclass");
      int joinTop = deferred == null ? -1 : FOREST.contains(type) ? (original.getNumPoints() < 300 ? 13 : 9) : COAST.contains(type) || WET.contains(type) ? 7 : -1;
      for (int z = 13; z >= 4; z--) {
        if (z == joinTop) {
          // Keep one current cascade geometry, not ten simultaneous copies.
          if(metric)deferred.addMetres(OsmMappings.imposmId(source),shape,attrs,z==13?13:z+1,joinTop,COAST.contains(type)?4:WET.contains(type)?6:7);
          else deferred.add(OsmMappings.imposmId(source),shape,attrs,z==13?13:z+1,joinTop,COAST.contains(type)?4:WET.contains(type)?6:7);
          return;
        }
        if (z < 13) {
          double projectedArea = metric ? shape.getArea() : shape.getArea() * OsmMappings.EARTH_CIRCUMFERENCE * OsmMappings.EARTH_CIRCUMFERENCE;
          if (projectedArea <= resolution(z - 1) * resolution(z - 1)) break;
          shape = simplify(shape, metric ? resolution(z) : resolution(z) / OsmMappings.EARTH_CIRCUMFERENCE);
        }
        if (!eligibleAt(string(attrs, "subclass"), z)) continue;
        emitParts(metric ? TO_WORLD.transform(shape) : shape, source, features, attrs, z, emit);
      }
    } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read land-cover geometry", e); }
  }
  private static void emitParts(Geometry shape, SourceFeature source, FeatureCollector features, Map<String, Object> attrs, int zoom, GeometryEmitter emit) {
    if (shape.isEmpty()) return;
    if (shape instanceof Polygon) {
      double groundArea = (float) BuildingRules.groundArea(GeoUtils.worldToLatLonCoords(shape));
      if (groundArea <= 1) return;
      var leveled = new LinkedHashMap<>(attrs); leveled.put("z_level", zoom); leveled.put("area", groundArea);
      emit.emit("landcover_polygon", source, features, leveled, shape);
    } else for (int i = 0; i < shape.getNumGeometries(); i++) {
      Geometry part = shape.getGeometryN(i);
      if (part != shape) emitParts(part, source, features, attrs, zoom, emit);
    }
  }
}
