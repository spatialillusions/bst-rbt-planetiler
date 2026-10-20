package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.geo.TileCoord;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.geometry.PointOrder;

class PointOrderTest {
  private static VectorTile.Feature point(int x,int y,String name) {
    return new VectorTile.Feature("heliport_point",0,new VectorTile.VectorGeometry(new int[]{9,(x<<1)^(x>>31),(y<<1)^(y>>31)},GeometryType.POINT,2),Map.of("name",name));
  }
  @Test void spatialOrderMatchesAllTwentySevenReferenceTokyoHeliports() {
    // Ordered coordinates independently decoded from the supplied RBT center tile.
    // Candidate coordinates/attributes match, but original SDK feature order does not.
    int[][] coordinates={{338,807},{2329,601},{10576,7877},{11038,7694},{11683,6808},{12078,6748},{11474,7262},{12112,7492},{12071,7772},{12951,8148},{13931,7574},{15993,6620},{16157,6395},{10889,8392},{10404,9443},{11318,8548},{11754,8488},{10694,12839},{11094,12509},{12492,9929},{13510,10228},{13954,9714},{16280,10160},{15542,10742},{15732,11192},{16444,7033},{16403,10976}};
    var expected=new java.util.ArrayList<VectorTile.Feature>();
    for(int i=0;i<coordinates.length;i++)expected.add(point(coordinates[i][0],coordinates[i][1],Integer.toString(i)));
    assertEquals(expected,PointOrder.sort(expected.reversed(),TileCoord.ofXYZ(7274,3225,13)));
  }
  @Test void unsignedWorldOrderWrapAndCoincidentTiesAreExplicit() {
    assertEquals(0,PointOrder.quadkey(0,0));assertEquals(-1L,PointOrder.quadkey(0xffffffffL,0xffffffffL));
    var inside=point(1,1,"inside");var wrapped=point(-1,1,"wrapped");
    assertEquals(List.of(inside,wrapped),PointOrder.sort(List.of(wrapped,inside),TileCoord.ofXYZ(0,0,1)));
    var a=point(10,10,"A");var b=point(10,10,"B");
    assertEquals(List.of(a,b),PointOrder.sort(List.of(b,a),TileCoord.ofXYZ(0,0,1)));
  }
  @Test void antimeridianCopiesRetainSourceKeyAndGeometry() {
    // First copy is one whole world east of the second, matching the SDK's z0 output.
    var wrapped=new VectorTile.Feature("adm0_label",0,new VectorTile.VectorGeometry(new int[]{17,2*16424,2*2046,32767,0},GeometryType.POINT,2),Map.of("name","wrapped"));
    var sameSource=point(40,2046,"wrapped");var other=point(8000,2046,"other");
    assertEquals(List.of(sameSource,other),PointOrder.sort(List.of(other,sameSource),TileCoord.ofXYZ(0,0,0)));
    assertEquals(List.of(wrapped,other),PointOrder.sort(List.of(other,wrapped),TileCoord.ofXYZ(0,0,0)));
    assertEquals(5,wrapped.geometry().commands().length);
  }
}
