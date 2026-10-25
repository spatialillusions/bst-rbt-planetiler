package org.releasablebasemaptiles.rbt.geometry;

import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Puntal;

/** Optional original world32 point import/final rounding and uncut point index. */
public final class TippecanoePointGrid {
  private TippecanoePointGrid() {}
  public static boolean enabled(){return "tippecanoe".equals(System.getProperty("rbt.point_grid","planetiler"));}
  public static boolean enabled(String layer) {
    return enabled()||"us_military_installations_label".equals(layer)&&"tippecanoe".equals(System.getProperty("rbt.military_grid","planetiler"));
  }
  public static Geometry sourceGeometry(Geometry geometry,int zoom){return TippecanoePolygonGrid.sourceGeometry(geometry,zoom);}
  public static Geometry tileGeometry(Geometry geometry,int zoom){return TippecanoePolygonGrid.tileGeometry(geometry,zoom);}
  public static long orderingId(Geometry world) {
    if(!(world instanceof Puntal))throw new IllegalArgumentException("Point import index requires point geometry");
    var coordinates=sourceGeometry(world,0).getCoordinates();if(coordinates.length==0)return 0;
    long minX=Long.MAX_VALUE,minY=Long.MAX_VALUE,maxX=Long.MIN_VALUE,maxY=Long.MIN_VALUE;
    for(var coordinate:coordinates) {
      long x=Math.round(coordinate.x*0x1.0p32),y=Math.round(coordinate.y*0x1.0p32);
      minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);
    }
    // Original serial.cpp retains the old point bbox-center integer division,
    // which discards the lowest bit even for a single point.
    return PointOrder.quadkey((minX/2+maxX/2)&0xffffffffL,(minY/2+maxY/2)&0xffffffffL);
  }
}
