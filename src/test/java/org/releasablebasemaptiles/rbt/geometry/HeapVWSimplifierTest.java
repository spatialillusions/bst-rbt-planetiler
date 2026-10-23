package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.io.WKTReader;
import org.locationtech.jts.simplify.RbtHeapVW;
import org.locationtech.jts.simplify.VWSimplifier;

class HeapVWSimplifierTest {
  private static Geometry original(Geometry geometry,double tolerance) {
    var simplifier=new VWSimplifier(geometry);simplifier.setEnsureValid(false);simplifier.setDistanceTolerance(tolerance);return simplifier.getResultGeometry();
  }
  private static void same(Geometry geometry,double tolerance) {
    byte[] before=new WKBWriter(3).write(geometry);
    var expected=original(geometry,tolerance);var actual=RbtHeapVW.simplifyRaw(geometry,tolerance);
    assertArrayEquals(new WKBWriter(3).write(expected),new WKBWriter(3).write(actual),"raw geometry at "+tolerance);
    assertArrayEquals(new WKBWriter(3).write(GeometryFixer.fix(expected)),new WKBWriter(3).write(GeometryFixer.fix(actual)),"fixed geometry at "+tolerance);
    assertArrayEquals(before,new WKBWriter(3).write(geometry),"source must not mutate");
  }
  @Test void matchesPinnedJtsForSeededTiesCollinearDuplicatesAndFractionalAreas() {
    var random=new Random(0x5242545657L);var factory=new GeometryFactory();
    for(int k=0;k<1200;k++) {
      var coordinates=new Coordinate[2+random.nextInt(90)];
      for(int i=0;i<coordinates.length;i++)coordinates[i]=new Coordinate(random.nextInt(24)+(k%3==0?random.nextDouble():0),random.nextInt(24),i);
      same(factory.createLineString(coordinates),new double[]{0,.1,1,2,10,100}[k%6]);
    }
    same(factory.createLineString(new Coordinate[]{new Coordinate(0,0),new Coordinate(0,0),new Coordinate(0,0)}),1);
  }
  @Test void retainsOriginalRingCollapseHoleMultiGeometryAndPackedSequenceHandling() throws Exception {
    for(String wkt:new String[]{"POLYGON EMPTY","MULTIPOLYGON EMPTY","LINESTRING EMPTY","LINESTRING (0 0, 1 0, 2 0, 3 0)",
      "POLYGON ((0 0,1 0,2 0,2 2,1 2,0 2,0 0))",
      "POLYGON ((0 0,0 5,5 5,5 0,0 0),(1 1,2 1,2 2,1 2,1 1))",
      "MULTIPOLYGON (((0 0,2 0,2 2,0 2,0 0)),((10 10,11 10,11 11,10 11,10 10)))",
      "POLYGON ((0 0,2 2,0 2,2 0,0 0))","GEOMETRYCOLLECTION (LINESTRING (0 0, 1 0, 2 0),POLYGON ((0 0,2 0,2 2,0 2,0 0)))"}) {
      var geometry=new WKTReader().read(wkt);
      for(double tolerance:new double[]{0,Math.nextDown(1d),1,Math.nextUp(1d),2,100})same(geometry,tolerance);
      var factory=new GeometryFactory(new PrecisionModel(),4326,org.locationtech.jts.geom.impl.PackedCoordinateSequenceFactory.DOUBLE_FACTORY);
      same(factory.createGeometry(geometry),1);
    }
  }
  @Test void thresholdIsStrictAndCoordinatesAreIndependentCopies() {
    var points=new Coordinate[]{new Coordinate(0,0,5),new Coordinate(1,1,6),new Coordinate(2,0,7)};
    assertEquals(3,RbtHeapVW.simplifyLine(points,1).length);
    var simplified=RbtHeapVW.simplifyLine(points,Math.nextUp(1d));assertEquals(2,simplified.length);
    simplified[0].x=99;assertEquals(0,points[0].x);assertEquals(7,simplified[1].z);
    assertThrows(IllegalArgumentException.class,()->RbtHeapVW.simplifyLine(points,-1));
    assertThrows(IllegalArgumentException.class,()->RbtHeapVW.simplifyLine(points,Double.NaN));
    assertThrows(IllegalArgumentException.class,()->RbtHeapVW.simplifyLine(points,Double.POSITIVE_INFINITY));
    assertThrows(IllegalArgumentException.class,()->RbtHeapVW.simplifyLine(points,Double.MAX_VALUE));
    assertThrows(IllegalArgumentException.class,()->RbtHeapVW.simplifyLine(new Coordinate[RbtHeapVW.MAXIMUM_COORDINATES+1],1));
  }
  @Test void largeEqualAreaStreamRetainsEndpointsAndNonfiniteTriangleAreasAreNotSelected() {
    var coordinates=new Coordinate[100_000];for(int i=0;i<coordinates.length;i++)coordinates[i]=new Coordinate(i,0);
    assertArrayEquals(new Coordinate[]{coordinates[0],coordinates[coordinates.length-1]},RbtHeapVW.simplifyLine(coordinates,1));
    same(new GeometryFactory().createLineString(new Coordinate[]{new Coordinate(0,0),new Coordinate(1,Double.NaN),new Coordinate(2,0),new Coordinate(3,0)}),1);
  }
}
