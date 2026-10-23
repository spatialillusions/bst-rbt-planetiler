package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.TileCoord;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.*;

class TippecanoePointGridTest {
  private static final GeometryFactory FACTORY=new GeometryFactory();
  @Test void signedHalfTiesUseWorld32BeforeTheFinalPointGrid() {
    var point=FACTORY.createPoint(new Coordinate(15.6/2048,-15.6/2048));
    var snapped=TippecanoePointGrid.tileGeometry(point,13);
    assertEquals(1d/64,snapped.getCoordinate().x);assertEquals(-1d/64,snapped.getCoordinate().y);
    assertEquals(15.6/2048,point.getCoordinate().x);
    assertThrows(IllegalArgumentException.class,()->TippecanoePointGrid.sourceGeometry(FACTORY.createPoint(new Coordinate(Double.NaN,0)),13));
  }
  @Test void originalPointBboxCenterUsesIntegerDivisionBeforeUnsignedMasking() {
    var point=FACTORY.createPoint(new Coordinate(101/0x1.0p32,201/0x1.0p32));
    assertEquals(PointOrder.quadkey(100,200),TippecanoePointGrid.orderingId(point));
    var multi=FACTORY.createMultiPointFromCoords(new Coordinate[]{point.getCoordinate(),new Coordinate(103/0x1.0p32,203/0x1.0p32)});
    assertEquals(PointOrder.quadkey(101,201),TippecanoePointGrid.orderingId(multi));
    assertEquals(101/0x1.0p32,point.getCoordinate().x);
  }
  @Test void distinctUncutKeysSurviveCoincidentTileCoordinatesAndAreStrippedBeforeOutput() {
    String before=System.getProperty("rbt.point_grid");
    try {
      System.setProperty("rbt.point_grid","tippecanoe");
      var geometry=VectorTile.encodeGeometry(FACTORY.createPoint(new Coordinate(0,0)));
      var first=new VectorTile.Feature("landcover_label",PointOrder.quadkey(100,200),geometry,Map.of("name","Z"));
      var second=new VectorTile.Feature("landcover_label",PointOrder.quadkey(102,200),geometry,Map.of("name","A"));
      var sorted=PointOrder.sort(List.of(second,first),TileCoord.ofXYZ(0,0,0));
      assertEquals(List.of("Z","A"),sorted.stream().map(feature->feature.tags().get("name")).toList());
      assertTrue(sorted.stream().allMatch(feature->feature.id()==0));
    } finally {if(before==null)System.clearProperty("rbt.point_grid");else System.setProperty("rbt.point_grid",before);}
  }
}
