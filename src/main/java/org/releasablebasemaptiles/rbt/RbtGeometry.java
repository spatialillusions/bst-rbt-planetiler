package org.releasablebasemaptiles.rbt;

import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SourceFeature;
import org.locationtech.jts.geom.Geometry;

public final class RbtGeometry {
  private RbtGeometry() {}
  /** SQL computes point-on-surface in EPSG:4326, before projection to the tile. */
  public static Geometry pointOnSurface(SourceFeature source) {
    try {
      Geometry shape = source.canBePolygon() ? GeoUtils.worldToLatLonCoords(source.polygon()) : source.latLonGeometry();
      return GeoUtils.latLonToWorldCoords(shape.getInteriorPoint());
    } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot calculate RBT point on surface", e); }
  }
}
