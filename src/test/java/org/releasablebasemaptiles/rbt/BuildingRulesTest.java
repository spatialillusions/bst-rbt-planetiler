package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.BuildingRules;

class BuildingRulesTest {
  @Test void exactSelectionExcludesBoundingBoxOnlyOverlapsAndKeepsTouches() throws Exception {
    var shape=new WKTReader().read("POLYGON((0 0,3 0,3 1,1 1,1 3,0 3,0 0))");
    var source=SimpleFeature.create(shape,Map.of("area",10),"overture","",1);
    var outside=GeoUtils.JTS_FACTORY.toGeometry(new org.locationtech.jts.geom.Envelope(2,2.5,2,2.5));
    assertTrue(shape.getEnvelopeInternal().intersects(outside.getEnvelopeInternal()));
    assertNull(BuildingRules.attributes(source,outside));
    var touching=GeoUtils.JTS_FACTORY.toGeometry(new org.locationtech.jts.geom.Envelope(3,4,0,1));
    assertNotNull(BuildingRules.attributes(source,touching));
  }
  @Test void computesEllipsoidalAreaAndSubtractsHoles() throws Exception {
    // WGS84 geodesic 1-degree equatorial square, independently tabulated GeographicLib reference value.
    var polygon = new WKTReader().read("POLYGON ((0 0,1 0,1 1,0 1,0 0))");
    assertEquals(12308778361.469452, BuildingRules.groundArea(polygon), 0.01);
    var holed = new WKTReader().read("POLYGON ((0 0,1 0,1 1,0 1,0 0),(0.1 0.1,0.1 0.2,0.2 0.2,0.2 0.1,0.1 0.1))");
    assertTrue(BuildingRules.groundArea(holed) < BuildingRules.groundArea(polygon));
  }

  @Test void usesPreparedSpheroidAreaAndKeepsSourceAttributes() {
    var point = GeoUtils.JTS_FACTORY.createPoint(new org.locationtech.jts.geom.Coordinate(18, 59));
    var feature = SimpleFeature.create(point, Map.of("area", 6400.2, "class", "residential", "subtype", "house", "has_parts", false, "height", 8.7), "overture", "", 1);
    var attrs = BuildingRules.attributes(feature);
    assertEquals(6400.2, attrs.get("area")); assertEquals(false, attrs.get("has_parts")); assertEquals(8.7, attrs.get("height"));
    assertNull(BuildingRules.attributes(SimpleFeature.create(point, Map.of("area", 0.999), "overture", "", 2)));
  }
}
