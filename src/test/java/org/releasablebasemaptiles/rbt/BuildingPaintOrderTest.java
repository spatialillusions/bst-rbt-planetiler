package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class BuildingPaintOrderTest {
  VectorTile.Feature feature(String wkt,String subtype) throws Exception {return new VectorTile.Feature("building_polygon",0,VectorTile.encodeGeometry(new WKTReader().read(wkt),2),Map.of("subtype",subtype,"area",2000L));}
  @Test void reversedOverlappingDifferentPaintsAreReportedButDisjointOrIdenticalPaintsAreNot() throws Exception {
    var a=feature("POLYGON((0 0,10 0,10 10,0 10,0 0))","medical");
    var b=feature("POLYGON((5 5,15 5,15 15,5 15,5 5))","education");
    assertEquals(1L,CompareBuildingPaintOrder.inspect(List.of(a,b),List.of(b,a)).get("invertedDifferentPaintContacts"));
    var same=feature("POLYGON((5 5,15 5,15 15,5 15,5 5))","medical");
    assertEquals(0L,CompareBuildingPaintOrder.inspect(List.of(a,same),List.of(same,a)).get("invertedDifferentPaintContacts"));
    var far=feature("POLYGON((50 50,60 50,60 60,50 60,50 50))","education");
    assertEquals(0L,CompareBuildingPaintOrder.inspect(List.of(a,far),List.of(far,a)).get("invertedDifferentPaintContacts"));
  }
  @Test void paintInsideAPolygonHoleDoesNotCountAsContactAndSemanticChangesReject() throws Exception {
    var a=feature("POLYGON((0 0,20 0,20 20,0 20,0 0),(5 5,5 15,15 15,15 5,5 5))","medical");
    var b=feature("POLYGON((6 6,14 6,14 14,6 14,6 6))","education");
    assertEquals(0L,CompareBuildingPaintOrder.inspect(List.of(a,b),List.of(b,a)).get("invertedDifferentPaintContacts"));
    assertThrows(IllegalArgumentException.class,()->CompareBuildingPaintOrder.inspect(List.of(a),List.of(b)));
  }
}
