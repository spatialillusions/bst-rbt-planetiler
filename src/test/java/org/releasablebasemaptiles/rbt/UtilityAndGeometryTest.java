package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.UtilityRules;

class UtilityAndGeometryTest {
  @Test void utilityHeightAndShoreFollowTheirDifferentSourceRules() {
    assertEquals("12.5", UtilityRules.height(" 12,5 M "));
    assertNull(UtilityRules.height("40 ft")); assertNull(UtilityRules.height("-3"));
    var point = UtilityRules.attributes(Map.of("subclass", "generator", "generator_source", "wind"), Map.of(), false, true);
    assertEquals("on", point.get("shore"));
    var building = UtilityRules.attributes(Map.of("man_made", "tower", "height", "12.5 m"), Map.of("generator:source", "wind", "mast:type", "communication"), true, false);
    assertFalse(building.containsKey("shore")); assertEquals("wind", building.get("generator_source")); assertEquals("communication", building.get("mast_type"));
    assertNull(UtilityRules.attributes(Map.of("subclass", "lock_gate"), Map.of(), false, false));
  }
  @Test void pointOnSurfaceIsComputedBeforeMercatorProjection() throws Exception {
    var source = SimpleFeature.fromLatLonGeometry(new WKTReader().read("POLYGON((0 30,1 30,1 60,0 60,0 30))"));
    var point = GeoUtils.worldToLatLonCoords(RbtGeometry.pointOnSurface(source)).getCoordinate();
    assertEquals(0.5, point.x, 1e-10); assertEquals(45, point.y, 1e-10);
    var stock = GeoUtils.worldToLatLonCoords(source.pointOnSurface()).getCoordinate();
    assertTrue(Math.abs(stock.y - point.y) > 1);
  }
}
