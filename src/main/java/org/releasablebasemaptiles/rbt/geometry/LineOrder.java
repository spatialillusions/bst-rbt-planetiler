package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.VectorTile;
import java.util.List;
import org.locationtech.jts.geom.Geometry;

/** Original uncut-line index used by Tippecanoe serial.cpp (extra-detail keeps geometry_scale=0). */
public final class LineOrder {
  private LineOrder() {}
  public static long fromWorldGeometry(Geometry geometry) {
    var coordinates=geometry.getCoordinates();
    if(coordinates.length==0)return 0;
    long sum=0;
    for(var coordinate:coordinates)sum+=Math.round(coordinate.x*0x1.0p32)+Math.round(coordinate.y*0x1.0p32);
    int selected=(int)Long.remainderUnsigned(sum,coordinates.length);
    var coordinate=coordinates[selected];
    return PointOrder.quadkey(Math.round(coordinate.x*0x1.0p32),Math.round(coordinate.y*0x1.0p32));
  }
  public static List<VectorTile.Feature> sort(List<VectorTile.Feature> features) {
    var result=new java.util.ArrayList<>(features);
    result.sort((a,b)->{int key=Long.compareUnsigned(a.id(),b.id());return key!=0?key:new java.util.TreeMap<>(a.tags()).toString().compareTo(new java.util.TreeMap<>(b.tags()).toString());});
    return result;
  }
}
