package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.WKBReader;

class PointPlacementTest {
  @Test void recoveredPolygonsMatchAllFiveIndependentOriginalPostgisPoints() throws Exception {
    var fixture = new ObjectMapper().readTree(Path.of("src/test/resources/fixtures/landcover-point-placement-source-points.json").toFile());
    var reader = new WKBReader();
    int differingBefore = 0, count = 0;
    for (var row : fixture.path("cases")) {
      var shape = reader.read(WKBReader.hexToBytes(row.path("javaGeographicWkbHex").asText()));
      var expected = reader.read(WKBReader.hexToBytes(row.path("originalPointEwkbHex").asText())).getCoordinate();
      var original = shape.copy();
      var before = shape.getInteriorPoint().getCoordinate();
      if (before.distance(expected) > 1e-8) differingBefore++;
      var actual = RbtGeometry.recoverNodeCoordinates(shape).getInteriorPoint().getCoordinate();
      assertEquals(expected.x, actual.x, 2e-13, row.path("name").asText());
      assertEquals(expected.y, actual.y, 2e-13, row.path("name").asText());
      assertTrue(shape.equalsExact(original), "Point placement must not mutate the source polygon");
      count++;
    }
    assertEquals(5, count);
    assertEquals(3, differingBefore, "Keep the three actual scanline regressions in this fixture");
  }

  @Test void roundTripsRecoverDecodedNodesInBothHemispheresAndNearMercatorLimits() {
    for (double lon : new double[]{-179.9, -120, -0.1, 0, 17.94, 120, 179.9}) {
      for (double lat : new double[]{-85, -60, -0.1, 0, 0.1, 59.2, 85}) {
        long encoded = RbtNodeCoordinates.encode(lon, lat);
        double x = RbtNodeCoordinates.longitude(encoded), y = RbtNodeCoordinates.latitude(encoded);
        var factory = new GeometryFactory();
        var world = GeoUtils.latLonToWorldCoords(factory.createPoint(new Coordinate(x,y)));
        var restored = RbtGeometry.recoverNodeCoordinates(GeoUtils.worldToLatLonCoords(world)).getCoordinate();
        assertEquals(x, restored.x, 0, "Decoded longitude must be recovered exactly");
        assertEquals(y, restored.y, 0, "Decoded latitude must be recovered exactly");
      }
    }
  }

  @Test void offLatticeRepairIntersectionsArePreservedRatherThanRequantized() {
    long encoded = RbtNodeCoordinates.encode(18, 59);
    double decoded = RbtNodeCoordinates.longitude(encoded);
    double intersection = decoded + 2e-8;
    assertEquals(intersection, RbtNodeCoordinates.recoverDecodedCoordinate(intersection), 0);
    assertEquals(decoded, RbtNodeCoordinates.recoverDecodedCoordinate(decoded + Math.ulp(180.0)), 0);
    assertEquals(181, RbtNodeCoordinates.recoverDecodedCoordinate(181), 0);
  }

  @Test void pointPlacementRejectsAnIncompatibleNodeCoordinateMode() {
    String previous = System.getProperty("rbt.node_coordinates");
    try {
      assertThrows(IllegalArgumentException.class, () -> RbtMain.main(new String[]{
        "--point-placement=imposm", "--node-coordinates=planetiler"}));
    } finally {
      if (previous == null) System.clearProperty("rbt.node_coordinates");
      else System.setProperty("rbt.node_coordinates", previous);
    }
  }
}
