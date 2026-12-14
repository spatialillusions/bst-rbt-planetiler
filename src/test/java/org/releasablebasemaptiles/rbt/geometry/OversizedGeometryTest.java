package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKTReader;
import org.locationtech.jts.operation.union.UnaryUnionOp;

class OversizedGeometryTest {
  @Test void boundedSpatialCutsAndTrianglesRetainHoles() throws Exception {
    var shape = new WKTReader().read("POLYGON ((0 0,12 0,12 12,0 12,0 0), (3 3,3 9,9 9,9 3,3 3))");
    for (int maximum : new int[]{4, 8}) {
      var pieces = new ArrayList<Geometry>();
      var result = OversizedGeometry.split(shape, maximum, 0, pieces::add);
      assertTrue(pieces.size() > 1);
      assertTrue(pieces.stream().allMatch(g -> g.isValid() && g.getNumPoints() <= maximum));
      assertEquals(0, UnaryUnionOp.union(pieces).symDifference(shape).getArea(), 1e-10);
      assertEquals(shape.getArea(), pieces.stream().mapToDouble(Geometry::getArea).sum(), 1e-10);
      assertEquals(pieces.size(), result.pieces());
      assertEquals(0, result.dropped());
      assertTrue(result.partitioned() > 0);
    }
  }

  @Test void honorsToleranceAndAccountsForCollapsedInput() throws Exception {
    var reader = new WKTReader();
    var shape = reader.read("POLYGON ((0 0,1 .01,2 0,3 .01,4 0,4 4,0 4,0 0))");
    var parts = new ArrayList<Geometry>();
    var result = OversizedGeometry.split(shape, 5, 0.02, parts::add);
    assertEquals(1, result.simplified());
    assertEquals(1, result.pieces());
    assertEquals(5, result.outputVertices());
    assertTrue(parts.getFirst().isValid());
    var collapsed = reader.read("POLYGON ((0 0,1 0,2 0,3 0,4 0,0 0))");
    result = OversizedGeometry.split(collapsed, 5, 0, parts::add);
    assertEquals(1, result.dropped());
    assertEquals(0, result.pieces());
  }

  @Test void splitLinePreservesEverySegmentAndOrdinate() throws Exception {
    var shape = new WKTReader().read("LINESTRING ZM (0 0 1 11,1 1 2 12,2 0 3 13,3 1 4 14,4 0 5 15,5 1 6 16)");
    var pieces = new ArrayList<Geometry>();
    var result = OversizedGeometry.split(shape, 3, 0, pieces::add);
    assertEquals(3, result.pieces());
    assertEquals(shape.getLength(), pieces.stream().mapToDouble(Geometry::getLength).sum(), 1e-10);
    assertEquals(16, pieces.getLast().getCoordinates()[1].getM());
    assertTrue(pieces.stream().allMatch(g -> g.getNumPoints() <= 3));
  }
}
