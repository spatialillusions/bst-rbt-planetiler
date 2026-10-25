package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.TileCoord;
import java.util.*;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Point;

/** Opt-in original military point eligibility and numeric carriers. */
public final class NativeMilitaryLabels {
  private NativeMilitaryLabels() {}
  private static final String X="__rbt_military_world32_x",Y="__rbt_military_world32_y",ORDER="__rbt_military_source_order";
  public static boolean enabled(String layer) {
    return layer.equals("us_military_installations_label")&&"tippecanoe".equals(System.getProperty("rbt.military_labels","planetiler"));
  }
  /** The source SQL casts area to real; original MVT chooses lossless int/float. */
  public static Number area(Object input) {
    if(!(input instanceof Number number))throw new IllegalArgumentException("Military area must be numeric");
    float precise=number.floatValue();double value=precise;
    if(!Double.isFinite(value)||value<0||value>=0x1.0p63)throw new IllegalArgumentException("Military area exceeds finite nonnegative range");
    if(value==Math.rint(value))return Long.valueOf((long)value);
    return Float.valueOf(precise);
  }
  public static Map<String,Object> metadata(Geometry world) {
    return metadata(world,0);
  }
  public static Map<String,Object> metadata(Geometry world,long sourceOrder) {
    if(!TippecanoePointGrid.enabled("us_military_installations_label")||!(world instanceof Point)||world.isEmpty())throw new IllegalArgumentException("Original military labels require a nonempty point and Tippecanoe grid");
    if(sourceOrder<0)throw new IllegalArgumentException("Military source order must be nonnegative");
    var coordinate=TippecanoePointGrid.sourceGeometry(world,0).getCoordinate();
    return Map.of(X,Math.round(coordinate.x*0x1.0p32),Y,Math.round(coordinate.y*0x1.0p32),ORDER,sourceOrder);
  }
  private static long coordinate(Map<String,Object> tags,String key) {
    Object value=tags.get(key);
    if(!(value instanceof Long result))throw new IllegalArgumentException("Missing original military point coordinate: "+key);
    return result;
  }
  /** Check original world32 eligibility before final tile-grid rounding; strip all transport metadata. */
  public static List<VectorTile.Feature> filter(List<VectorTile.Feature> features,TileCoord tile) {
    return process(features,tile,false);
  }
  public static List<VectorTile.Feature> sortAndFilter(List<VectorTile.Feature> features,TileCoord tile) {
    return process(features,tile,true);
  }
  private record Eligible(VectorTile.Feature feature,long sourceOrder) {}
  private static List<VectorTile.Feature> process(List<VectorTile.Feature> features,TileCoord tile,boolean sort) {
    if(tile.z()<0||tile.z()>24)throw new IllegalArgumentException("Unsupported military point zoom");
    long width=1L<<(32-tile.z()),buffer=5*width/256;
    var output=new ArrayList<Eligible>();
    for(var feature:features) {
      if(!enabled(feature.layer()))throw new IllegalArgumentException("Original point filter received another layer");
      long x=coordinate(feature.tags(),X)-tile.x()*width,y=coordinate(feature.tags(),Y)-tile.y()*width;
      // Original z0 clipping duplicates antimeridian points by one world. At
      // this family's z9-13 range only one copy can be eligible in a tile.
      long world=1L<<32;
      boolean insideX=x>=-buffer&&x<=width+buffer||x+world>=-buffer&&x+world<=width+buffer||x-world>=-buffer&&x-world<=width+buffer;
      if(!insideX||y < -buffer||y > width+buffer)continue;
      long sourceOrder=coordinate(feature.tags(),ORDER);
      var tags=new LinkedHashMap<>(feature.tags());tags.remove(X);tags.remove(Y);tags.remove(ORDER);
      // FeatureGroup's MessagePack decoder widens float32 attributes to Double.
      // Restore the original SQL-real carrier at the final tile boundary.
      if(tags.containsKey("area"))tags.put("area",area(tags.get("area")));
      output.add(new Eligible(new VectorTile.Feature(feature.layer(),feature.id(),feature.geometry(),tags,feature.group()),sourceOrder));
    }
    if(sort)output.sort((a,b)->{int spatial=Long.compareUnsigned(a.feature.id(),b.feature.id());return spatial!=0?spatial:Long.compare(a.sourceOrder,b.sourceOrder);});
    return output.stream().map(row->sort?row.feature.copyWithIdAndGeometry(0,row.feature.geometry()):row.feature).toList();
  }
}
