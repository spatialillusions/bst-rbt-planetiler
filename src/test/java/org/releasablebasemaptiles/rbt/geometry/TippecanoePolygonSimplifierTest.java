package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.*;

class TippecanoePolygonSimplifierTest {
  @Test void all50OriginalZoom13LineDetailBoundaryAndDpResultsMatch() throws Exception {
    var factory=new GeometryFactory();int count=0;
    try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/tippecanoe-polygon-simplification-z13.json.gz")))) {
      var fixture=new ObjectMapper().readTree(input);
      for(var row:fixture.path("cases")) {
        assertEquals(13,row.path("zoom").asInt());assertEquals(1d/16,row.path("tolerancePixels").asDouble());
        double factor=row.path("factor").asDouble();var ring=new Coordinate[row.path("input").size()];
        for(int i=0;i<ring.length;i++)ring[i]=new Coordinate(row.path("input").get(i).get(0).asDouble()/factor,row.path("input").get(i).get(1).asDouble()/factor);
        var polygon=factory.createPolygon(ring);var before=polygon.copy();
        var actual=TippecanoePolygonSimplifier.simplify(polygon,13,1d/16).getCoordinates();var expected=row.path("expected");
        assertEquals(expected.size(),actual.length,row.path("id").asText());
        for(int i=0;i<actual.length;i++){assertEquals(expected.get(i).get(0).asDouble()/factor,actual[i].x);assertEquals(expected.get(i).get(1).asDouble()/factor,actual[i].y);}
        assertTrue(polygon.equalsExact(before));count++;
      }
    }
    assertEquals(50,count);
  }
  @Test void all450UnchangedOriginalBoundaryAndIntegerDpResultsMatch() throws Exception {
    var factory=new GeometryFactory();int count=0;
    try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/tippecanoe-polygon-simplification.json.gz")))) {
      var fixture=new ObjectMapper().readTree(input);
      for(var row:fixture.path("cases")) {
        double factor=row.path("factor").asDouble();var ring=new Coordinate[row.path("input").size()];
        for(int i=0;i<ring.length;i++)ring[i]=new Coordinate(row.path("input").get(i).get(0).asDouble()/factor,row.path("input").get(i).get(1).asDouble()/factor);
        var polygon=factory.createPolygon(ring);var before=polygon.copy();
        var actual=TippecanoePolygonSimplifier.simplify(polygon,row.path("zoom").asInt(),row.path("tolerancePixels").asDouble()).getCoordinates();
        var expected=row.path("expected");assertEquals(expected.size(),actual.length,row.path("id").asText());
        for(int i=0;i<actual.length;i++){assertEquals(expected.get(i).get(0).asDouble()/factor,actual[i].x);assertEquals(expected.get(i).get(1).asDouble()/factor,actual[i].y);}
        assertTrue(polygon.equalsExact(before));count++;
      }
    }
    assertEquals(450,count);
  }
  @Test void exactGridCleanupKeepsCornersAndCallerCoordinates() throws Exception {
    var polygon=new org.locationtech.jts.io.WKTReader().read("POLYGON((0 0,1 0,2 0,2 2,0 2,0 0))");
    var result=TippecanoePolygonSimplifier.cleanGrid(polygon);
    assertEquals(5,result.getNumPoints());assertEquals(6,polygon.getNumPoints());assertEquals(polygon.getArea(),result.getArea());assertTrue(result.isValid());
  }
}
