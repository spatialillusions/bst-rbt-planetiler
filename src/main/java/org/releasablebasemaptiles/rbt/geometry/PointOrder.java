package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.geo.TileCoord;
import java.util.List;

/** Tippecanoe's default quadkey/Morton point sequence affects MapLibre collision placement. */
public final class PointOrder {
  private PointOrder() {}
  private record Indexed(VectorTile.Feature feature,long key,String tie) {}
  private static long spread(long value) {
    value&=0xffffffffL;
    value=(value|(value<<16))&0x0000ffff0000ffffL;
    value=(value|(value<<8))&0x00ff00ff00ff00ffL;
    value=(value|(value<<4))&0x0f0f0f0f0f0f0f0fL;
    value=(value|(value<<2))&0x3333333333333333L;
    return (value|(value<<1))&0x5555555555555555L;
  }
  public static long quadkey(long x,long y) { return (spread(x)<<1)|spread(y); }
  private static int unzigzag(int value) { return (value>>>1)^-(value&1); }
  public static List<VectorTile.Feature> sort(List<VectorTile.Feature> features,TileCoord tile) {
    if(!features.isEmpty()&&TippecanoePointGrid.enabled(features.getFirst().layer())) {
      for(var feature:features)if(feature.geometry().geomType()!=GeometryType.POINT)throw new IllegalArgumentException("Native point ordering requires point geometry");
      return LineOrder.sort(features).stream().map(feature->feature.copyWithIdAndGeometry(0,feature.geometry())).toList();
    }
    var indexed=new java.util.ArrayList<Indexed>(features.size());
    for(var feature:features) {
      var geometry=feature.geometry();
      if(geometry.isEmpty())continue;
      int[] commands=geometry.commands();
      if(geometry.geomType()!=GeometryType.POINT || (commands[0]&7)!=1 || (commands[0]>>>3)<1 || commands.length!=1+2*(commands[0]>>>3)) throw new IllegalArgumentException("Point ordering requires a point MoveTo sequence");
      double extent=4096L<<geometry.scale(),worldPerTile=Math.scalb(1,32-tile.z());
      long x=Math.round((tile.x()+unzigzag(commands[1])/extent)*worldPerTile)&0xffffffffL;
      long y=Math.round((tile.y()+unzigzag(commands[2])/extent)*worldPerTile)&0xffffffffL;
      // At z0 the renderer packs antimeridian copies of one source point into a
      // MultiPoint. These copies have the same unsigned world coordinate and
      // must retain the source point's key, rather than their unwrapped center.
      int localX=0,localY=0,minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,maxX=Integer.MIN_VALUE,maxY=Integer.MIN_VALUE;
      boolean wrappedCopies=true;
      for(int i=1;i<commands.length;i+=2) {
        localX+=unzigzag(commands[i]);localY+=unzigzag(commands[i+1]);
        minX=Math.min(minX,localX);maxX=Math.max(maxX,localX);minY=Math.min(minY,localY);maxY=Math.max(maxY,localY);
        wrappedCopies&=x==(Math.round((tile.x()+localX/extent)*worldPerTile)&0xffffffffL) && y==(Math.round((tile.y()+localY/extent)*worldPerTile)&0xffffffffL);
      }
      if(!wrappedCopies) {
        // Tippecanoe uses the bounding-box center for a genuine MultiPoint.
        x=Math.round((tile.x()+(minX/2d+maxX/2d)/extent)*worldPerTile)&0xffffffffL;
        y=Math.round((tile.y()+(minY/2d+maxY/2d)/extent)*worldPerTile)&0xffffffffL;
      }
      // Exact coincident rows have no defined SQL final tie-break; make our tie stable.
      String tie=new java.util.TreeMap<>(feature.tags()).toString();
      indexed.add(new Indexed(feature,quadkey(x,y),tie));
    }
    indexed.sort((a,b)-> { int spatial=Long.compareUnsigned(a.key,b.key);return spatial==0?a.tie.compareTo(b.tie):spatial; });
    return indexed.stream().map(Indexed::feature).toList();
  }
}
