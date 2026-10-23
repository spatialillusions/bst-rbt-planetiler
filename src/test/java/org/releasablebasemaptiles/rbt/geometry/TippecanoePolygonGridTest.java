package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;

class TippecanoePolygonGridTest {
  private static final GeometryFactory FACTORY=new GeometryFactory();
  @Test void clippedIntersectionUsesIntegerWorld32BeforeFinalGrid() {
    var input=FACTORY.createPoint(new Coordinate(15.6/2048,-15.6/2048));
    var output=TippecanoePolygonGrid.tileGeometry(input,13);
    assertEquals(1d/64,output.getCoordinate().x);assertEquals(-1d/64,output.getCoordinate().y);
    assertEquals(15.6/2048,input.getCoordinate().x);
  }
  @Test void world32RoundingPrecedesSignedTileRoundingAndPreservesCallerGeometry() {
    // At z13 one extent-16384 unit is 32 world32 units. Integer world rounding
    // turns +/-15.6 into +/-16, producing an exact half for the final grid.
    double factor=Math.scalb(1d,32-13);
    var input=FACTORY.createLineString(new Coordinate[]{new Coordinate(15.6/factor,-15.6/factor),new Coordinate(15.4/factor,-15.4/factor)});
    var source=TippecanoePolygonGrid.sourceGeometry(input,13);
    assertEquals(16/factor,source.getCoordinate().x);assertEquals(-16/factor,source.getCoordinate().y);
    assertEquals(15.6/factor,input.getCoordinate().x);assertNotSame(input,source);
    var pixels=org.locationtech.jts.geom.util.AffineTransformation.scaleInstance(256,256).transform(source);
    var tile=TippecanoePolygonGrid.tileGeometry(pixels,13);
    assertEquals(1d/64,tile.getCoordinates()[0].x);assertEquals(-1d/64,tile.getCoordinates()[0].y);
    assertEquals(0,tile.getCoordinates()[1].x);assertEquals(0,tile.getCoordinates()[1].y);
    assertEquals(.5/64,pixels.getCoordinates()[0].x);
  }
  @Test void invalidCoordinatesAndZoomCannotSilentlyEnterTheGrid() {
    assertThrows(IllegalArgumentException.class,()->TippecanoePolygonGrid.sourceGeometry(FACTORY.createPoint(new Coordinate(Double.NaN,0)),13));
    assertThrows(IllegalArgumentException.class,()->TippecanoePolygonGrid.sourceGeometry(FACTORY.createPoint(new Coordinate(0,0)),25));
  }
}
