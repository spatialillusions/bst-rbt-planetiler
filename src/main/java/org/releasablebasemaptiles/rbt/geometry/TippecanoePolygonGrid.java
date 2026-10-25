package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.RbtPrecision;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;

/** Optional original world32 import and signed tile rounding for polygon rendering. */
public final class TippecanoePolygonGrid {
  private TippecanoePolygonGrid() {}
  public static boolean enabled() { return "tippecanoe".equals(System.getProperty("rbt.polygon_grid","planetiler")); }
  public static boolean enabled(String layer) {
    return enabled()||"us_military_installations_polygon".equals(layer)&&"tippecanoe".equals(System.getProperty("rbt.military_grid","planetiler"));
  }
  private static double round(double value) {
    if (!Double.isFinite(value) || Math.abs(value)>0x1.0p52) throw new IllegalArgumentException("Polygon grid coordinate is nonfinite or exceeds exact integer precision");
    double rounded=value<0 ? Math.ceil(value-.5) : Math.floor(value+.5);
    return rounded==0 ? 0 : rounded;
  }
  private static Geometry snap(Geometry input,double factor) {
    Geometry output=input.copy();
    output.apply(new CoordinateSequenceFilter() {
      @Override public void filter(CoordinateSequence sequence,int index) {
        sequence.setOrdinate(index,0,round(sequence.getX(index)*factor)/factor);
        sequence.setOrdinate(index,1,round(sequence.getY(index)*factor)/factor);
      }
      @Override public boolean isDone() { return false; }
      @Override public boolean isGeometryChanged() { return true; }
    });
    return output;
  }
  /** Input is in global tile units, immediately after scaling by 2^zoom. */
  public static Geometry sourceGeometry(Geometry input,int zoom) {
    if (zoom<0 || zoom>24) throw new IllegalArgumentException("Unsupported polygon grid zoom");
    double factor=Math.scalb(1d,32-zoom);
    return input instanceof org.locationtech.jts.geom.Polygonal ? TippecanoePolygonImport.prepare(input,factor) : snap(input,factor);
  }
  /** Input is clipped tile-local pixels; quantize signed half ties before JTS repair. */
  public static Geometry tileGeometry(Geometry input,int zoom) {
    // Native clipping computes integer world32 intersections before final grid rounding.
    Geometry intersections=snap(input,Math.scalb(1d,24-zoom));
    return TippecanoePolygonSimplifier.cleanGrid(snap(intersections,16<<RbtPrecision.outputScale(zoom)));
  }
}
