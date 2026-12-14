package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.LinkedHashMap;
import java.util.Map;
import net.sf.geographiclib.Geodesic;
import net.sf.geographiclib.PolygonArea;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;

public final class BuildingRules {
  private BuildingRules() {}
  private static final Geodesic WGS84_SPHERE = new Geodesic(6371008.77141506, 0);

  public static Map<String, Object> attributes(SourceFeature source) {
    return attributes(source,null);
  }
  public static Map<String, Object> attributes(SourceFeature source,Geometry selectionBounds) {
    return attributes(source,selectionBounds,BuildingRules::groundArea);
  }
  public static Map<String, Object> attributes(SourceFeature source,Geometry selectionBounds,java.util.function.ToDoubleFunction<Geometry> calculator) {
    Map<String, Object> tags = source.tags();
    Object prepared = tags.get("area");
    double area;
    try {
      if(selectionBounds!=null && !selectionBounds.intersects(source.latLonGeometry()))return null;
      area = prepared instanceof Number number ? number.doubleValue() : calculator.applyAsDouble(source.latLonGeometry());
    }
    catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read building footprint", e); }
    if (!Double.isFinite(area) || area < 1) return null;
    Map<String, Object> result = new LinkedHashMap<>();
    result.put("area", area);
    put(result, "class", tags.get("class")); put(result, "subtype", tags.get("subtype"));
    put(result, "has_parts", tags.get("has_parts")); put(result, "height", tags.get("height"));
    return result;
  }

  public static double groundArea(Geometry geometry) {
    return area(geometry, Geodesic.WGS84);
  }
  /** PostGIS geography area with use_spheroid=false uses the WGS84 mean-radius sphere. */
  public static double sphericalArea(Geometry geometry) {
    return area(geometry, WGS84_SPHERE);
  }
  private static double area(Geometry geometry, Geodesic geodesic) {
    if (geometry instanceof Polygon polygon) {
      double result = ringArea(polygon.getExteriorRing(), geodesic);
      for (int i = 0; i < polygon.getNumInteriorRing(); i++) result -= ringArea(polygon.getInteriorRingN(i), geodesic);
      return Math.max(0, result);
    }
    double result = 0;
    for (int i = 0; i < geometry.getNumGeometries(); i++) {
      Geometry part = geometry.getGeometryN(i);
      if (part == geometry) return 0;
      result += area(part, geodesic);
    }
    return result;
  }

  private static double ringArea(LineString ring, Geodesic geodesic) {
    PolygonArea area = new PolygonArea(geodesic, false);
    var coordinates = ring.getCoordinateSequence();
    for (int i = 0; i < coordinates.size(); i++) area.AddPoint(coordinates.getY(i), coordinates.getX(i));
    return Math.abs(area.Compute(false, true).area);
  }
}
