package org.releasablebasemaptiles.rbt.sources;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Base64;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKTReader;

class AirportPointIntersectionTest {
  @TempDir Path temporary;
  @Test void realPlanetFailuresMatchOriginalGeosPointPredicate() throws Exception {
    try(var input=getClass().getResourceAsStream("/fixtures/planet-airport-point-20261030.json")) {
      assertNotNull(input);var cases=new ObjectMapper().readTree(input).path("cases");assertEquals(7,cases.size());
      for(var row:cases) {
        var polygon=new WKBReader().read(Base64.getDecoder().decode(row.path("wkbBase64").asText()));
        var point=polygon.getFactory().createPoint(new Coordinate(row.path("lon").asDouble(),row.path("lat").asDouble()));
        assertThrows(TopologyException.class,()->polygon.intersects(point),"source "+row.path("sourceId"));
        assertEquals(row.path("expectedGeosIntersects").asBoolean(),AirportData.intersectsPoint(polygon,point),"source "+row.path("sourceId"));
      }
    }
  }

  @Test void validPolygonRetainsInteriorBoundaryAndHoleBehavior() throws Exception {
    var polygon=new WKTReader().read("POLYGON ((0 0, 10 0, 10 10, 0 10, 0 0), (3 3, 7 3, 7 7, 3 7, 3 3))");
    var factory=polygon.getFactory();
    assertTrue(AirportData.intersectsPoint(polygon,factory.createPoint(new Coordinate(1,1))));
    assertTrue(AirportData.intersectsPoint(polygon,factory.createPoint(new Coordinate(0,5))));
    assertTrue(AirportData.intersectsPoint(polygon,factory.createPoint(new Coordinate(3,5))));
    assertFalse(AirportData.intersectsPoint(polygon,factory.createPoint(new Coordinate(5,5))));
    assertFalse(AirportData.intersectsPoint(polygon,factory.createPoint(new Coordinate(20,20))));
  }

  @Test void originalIcaoMatchSurvivesInvalidBoundaryAndOutsidePoint() throws Exception {
    var fixture=new ObjectMapper().readTree(getClass().getResourceAsStream("/fixtures/planet-airport-point-20261030.json"));
    var row=fixture.path("cases").findValuesAsText("sourceId");
    assertTrue(row.contains("-21167171"));
    var airportCase=fixture.path("cases").get(fixture.path("cases").size()-1);
    var polygon=new WKBReader().read(Base64.getDecoder().decode(airportCase.path("wkbBase64").asText()));
    Path csv=temporary.resolve("airports.csv");
    Files.writeString(csv,"id,ident,type,name,latitude_deg,longitude_deg,elevation_ft,gps_code,iata_code,local_code\n"+
      "215,SDXF,small_airport,Alto Paraiso Airport,-14.121000289916992,-47.53089904785156,4413,SDXF,,SDXF\n");
    var data=AirportData.load(csv,null);
    assertTrue(data.matches(polygon,null,null,null).isEmpty());
    assertEquals("215",data.matches(polygon,"SDXF",null,null).iterator().next().id());
  }

  @Test void failedRelationRepairMatchesSameInputOriginalImport() throws Exception {
    var fixture=new ObjectMapper().readTree(getClass().getResourceAsStream("/fixtures/planet-airport-point-20261030.json"));
    var row=fixture.path("cases").get(fixture.path("cases").size()-1);
    assertEquals("-21167171",row.path("sourceId").asText());
    var reader=new WKBReader();
    var raw=reader.read(Base64.getDecoder().decode(row.path("wkbBase64").asText()));
    var original=reader.read(getClass().getResourceAsStream("/fixtures/planet-airport-original-21167171.ewkb").readAllBytes());
    var repaired=org.releasablebasemaptiles.rbt.geometry.DeferredAirports.repairImportedRelation(raw);
    assertFalse(raw.isValid());assertTrue(repaired.isValid());assertEquals(79,repaired.getNumPoints());
    assertTrue(original.norm().equalsExact(repaired.norm(),1e-11));
    var point=repaired.getFactory().createPoint(new Coordinate(row.path("lon").asDouble(),row.path("lat").asDouble()));
    assertFalse(repaired.intersects(point));
    assertSame(repaired,org.releasablebasemaptiles.rbt.geometry.DeferredAirports.repairImportedRelation(repaired));
  }
}
