package org.releasablebasemaptiles.rbt;

import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmSourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;

public final class RbtGeometry {
  private RbtGeometry() {}
  /** SQL computes point-on-surface in EPSG:4326, before projection to the tile. */
  public static Geometry pointOnSurface(SourceFeature source) {
    try {
      Geometry shape = source.canBePolygon() ? GeoUtils.worldToLatLonCoords(source.polygon()) : source.latLonGeometry();
      if ("imposm".equals(System.getProperty("rbt.point_placement", "planetiler")) &&
          RbtNodeCoordinates.enabled() && source instanceof OsmSourceFeature<?> osm &&
          (osm.originalElement().type() == OsmElement.Type.WAY || osm.originalElement().type() == OsmElement.Type.RELATION)) {
        shape = recoverNodeCoordinates(shape);
      }
      return GeoUtils.latLonToWorldCoords(shape.getInteriorPoint());
    } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot calculate RBT point on surface", e); }
  }

  static Geometry recoverNodeCoordinates(Geometry shape) {
    Geometry copy = shape.copy();
    copy.apply(new CoordinateSequenceFilter() {
      public void filter(CoordinateSequence sequence, int index) {
        sequence.setOrdinate(index, 0, RbtNodeCoordinates.recoverDecodedCoordinate(sequence.getX(index)));
        sequence.setOrdinate(index, 1, RbtNodeCoordinates.recoverDecodedCoordinate(sequence.getY(index)));
      }
      public boolean isDone() { return false; }
      public boolean isGeometryChanged() { return true; }
    });
    return copy;
  }
}
