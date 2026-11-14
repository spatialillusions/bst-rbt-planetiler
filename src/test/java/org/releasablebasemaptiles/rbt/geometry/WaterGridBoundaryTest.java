package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class WaterGridBoundaryTest {
  private static String hash(String wkt) throws Exception {
    return (String) WaterGridBoundary.fingerprint(new WKTReader().read(wkt)).get("exactGridBoundarySha256");
  }
  @Test void representationOnlyChangesMatch() throws Exception {
    assertEquals(hash("POLYGON ((0 0, 2 0, 2 2, 0 2, 0 0))"),
      hash("POLYGON ((2 2, 2 0, 1 0, 0 0, 0 2, 2 2))"));
  }
  @Test void oneGridUnitBoundaryChangeIsDetected() throws Exception {
    assertNotEquals(hash("POLYGON ((0 0, 2 0, 2 2, 0 2, 0 0))"),
      hash("POLYGON ((0 0, 2 0, 2 2.000001, 0 2, 0 0))"));
  }
  @Test void offGridCoordinateIsRejected() {
    assertThrows(IllegalStateException.class, () -> hash("POLYGON ((0 0, 2 0, 2 2.0000001, 0 2, 0 0))"));
  }
  @Test void polygonOrderDoesNotMatter() throws Exception {
    assertEquals(hash("MULTIPOLYGON (((0 0, 1 0, 1 1, 0 0)), ((4 4, 5 4, 5 5, 4 4)))"),
      hash("MULTIPOLYGON (((4 4, 5 4, 5 5, 4 4)), ((0 0, 1 0, 1 1, 0 0)))"));
  }
  @Test void shellAndHoleMembershipIsPreserved() throws Exception {
    assertNotEquals(hash("POLYGON ((0 0, 8 0, 8 8, 0 0), (2 1, 4 1, 4 2, 2 1))"),
      hash("MULTIPOLYGON (((0 0, 8 0, 8 8, 0 0)), ((2 1, 4 1, 4 2, 2 1)))"));
  }
  @Test void collinearExcursionsAreNotErased() throws Exception {
    assertNotEquals(hash("POLYGON ((0 0, 2 0, 2 2, 0 2, 0 0))"),
      hash("POLYGON ((0 0, 3 0, 2 0, 2 2, 0 2, 0 0))"));
  }
}
