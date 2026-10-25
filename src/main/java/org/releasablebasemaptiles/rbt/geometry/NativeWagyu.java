package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.RbtPrecision;
import java.util.List;
import org.locationtech.jts.geom.*;

/** Explicit original military cleanup, sharing the process-wide native budget. */
public final class NativeWagyu {
  private NativeWagyu() {}
  public static boolean enabled(String layer) {
    return "wagyu".equals(System.getProperty("rbt.military_cleaner","jts")) &&
      "military".equals(System.getProperty("rbt.tiny_polygon_reduction","off")) &&
      layer.equals("us_military_installations_polygon");
  }
  /** Pixel coordinates are rounded once to integer output units before native cleanup. */
  public static Geometry clean(Geometry geometry,int zoom,String context,int maximumVertices) throws Exception {
    if(!TippecanoePolygonGrid.enabled("us_military_installations_polygon"))throw new IllegalStateException("Original cleanup requires Tippecanoe grid");
    int factor=16<<RbtPrecision.outputScale(zoom);
    Geometry input=geometry.copy();
    input.apply(new CoordinateSequenceFilter() {
      public void filter(CoordinateSequence sequence,int index) {
        for(int axis=0;axis<2;axis++) {
          double value=sequence.getOrdinate(index,axis)*factor;
          if(!Double.isFinite(value)||Math.abs(value)>(1<<25))throw new IllegalArgumentException("Wagyu grid coordinate exceeds bounds");
          sequence.setOrdinate(index,axis,value<0?Math.ceil(value-.5):Math.floor(value+.5));
        }
      }
      public boolean isDone(){return false;}
      public boolean isGeometryChanged(){return true;}
    });
    Geometry output=NativeGeometryWorkers.apply("wagyu-clean",List.of(input),context,Math.min(maximumVertices,2_000_000));
    return org.locationtech.jts.geom.util.AffineTransformation.scaleInstance(1d/factor,1d/factor).transform(output);
  }
}
