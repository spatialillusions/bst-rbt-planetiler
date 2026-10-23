package org.releasablebasemaptiles.rbt.geometry;

import java.util.Arrays;
import java.util.Comparator;
import org.locationtech.jts.geom.*;

/** Import normalization in the source CRS, retaining Imposm's multipart order.
 * JTS supplies ring origins/winding; GEOS normalization additionally orders holes
 * by descending vertex count, then descending normalized XY coordinate sequence.
 */
public final class ImposmPolygonNormalization {
  private ImposmPolygonNormalization() {}
  private static final CoordinateSequenceComparator XY=new CoordinateSequenceComparator(2);
  private static final Comparator<LinearRing> HOLES=Comparator.<LinearRing>comparingInt(LineString::getNumPoints)
    .thenComparing((left,right)->XY.compare(left.getCoordinateSequence(),right.getCoordinateSequence())).reversed();
  public static Geometry normalize(Geometry input) {
    if(input instanceof Polygon polygon) {
      var copy=(Polygon)polygon.copy();copy.normalize();
      var holes=new LinearRing[copy.getNumInteriorRing()];for(int i=0;i<holes.length;i++)holes[i]=(LinearRing)copy.getInteriorRingN(i);
      Arrays.sort(holes,HOLES);
      var result=input.getFactory().createPolygon((LinearRing)copy.getExteriorRing(),holes);result.setSRID(input.getSRID());return result;
    }
    if(input instanceof MultiPolygon) {
      var parts=new Polygon[input.getNumGeometries()];for(int i=0;i<parts.length;i++)parts[i]=(Polygon)normalize(input.getGeometryN(i));
      var result=input.getFactory().createMultiPolygon(parts);result.setSRID(input.getSRID());return result;
    }
    throw new IllegalArgumentException("Imposm polygon normalization requires polygonal input");
  }
}
