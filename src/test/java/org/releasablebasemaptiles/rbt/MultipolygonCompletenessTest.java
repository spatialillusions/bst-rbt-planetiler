package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.io.WKTReader;
import com.onthegomap.planetiler.geo.GeometryException;
import com.onthegomap.planetiler.reader.osm.OsmMultipolygon;

class MultipolygonCompletenessTest {
  private CoordinateSequence ring(String wkt) throws Exception {
    return ((org.locationtech.jts.geom.LineString)new WKTReader().read(wkt)).getCoordinateSequence();
  }
  @Test void retainedSmallIslandsReportAnOpenMainRingWithoutChangingUpstreamGeometry() throws Exception {
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(java.util.Map.of());
    var closed=ring("LINESTRING(0.1 0.1,0.11 0.1,0.11 0.11,0.1 0.11,0.1 0.1)");
    for(var open:List.of(ring("LINESTRING(0.2 0.2,0.5 0.2,0.5 0.5,0.2 0.5)"),ring("LINESTRING(0.2 0.2,0.5 0.5)"),ring("LINESTRING(0.2 0.2,0.200000000001 0.2)"))) {
      assertEquals(0.0001,OsmMultipolygon.build(List.of(closed,open)).getArea(),1e-12);
      var diagnostic=com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot().getFirst();
      assertEquals(1,diagnostic.get("unclosedRings"));assertEquals(1,diagnostic.get("closedRings"));assertEquals(false,diagnostic.get("reviewed"));
      var allOpen=assertThrows(GeometryException.class,()->OsmMultipolygon.build(List.of(open)));
      assertTrue(allOpen.getMessage().contains("no rings to process after fixing"));
    }
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(java.util.Map.of(0L,"1 unclosed rings discarded while retaining 1 closed rings"));
    OsmMultipolygon.build(List.of(closed,ring("LINESTRING(0.2 0.2,0.5 0.5)")));
    assertEquals(true,com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot().getFirst().get("reviewed"));
    com.onthegomap.planetiler.RbtMultipolygonAudit.configure(java.util.Map.of());
    assertEquals(0.0001,OsmMultipolygon.build(List.of(closed)).getArea(),1e-12);
  }
}
