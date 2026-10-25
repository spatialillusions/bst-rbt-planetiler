package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.*;

class TippecanoePolygonImportTest {
  private static final GeometryFactory FACTORY=new GeometryFactory();
  private static Geometry geometry(JsonNode polygons) {
    var parts=new ArrayList<Polygon>();
    for(var polygon:polygons) {
      var rings=new ArrayList<LinearRing>();
      for(var ring:polygon) {
        var points=new Coordinate[ring.size()];for(int i=0;i<points.length;i++)points[i]=new Coordinate(ring.get(i).get(0).asDouble()/0x1.0p32,ring.get(i).get(1).asDouble()/0x1.0p32);
        rings.add(FACTORY.createLinearRing(points));
      }
      parts.add(FACTORY.createPolygon(rings.getFirst(),rings.subList(1,rings.size()).toArray(LinearRing[]::new)));
    }
    return FACTORY.createMultiPolygon(parts.toArray(Polygon[]::new));
  }
  @Test void all203OriginalWindingRotationAndUnsignedHilbertKeysMatch() throws Exception {
    int count=0;
    try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/tippecanoe-polygon-import.json.gz")))) {
      var fixture=new ObjectMapper().readTree(input);
      for(var row:fixture.path("cases")) {
        var original=geometry(row.path("input"));original.setSRID(4326);var before=original.copy();
        var prepared=TippecanoePolygonImport.prepare(original,0x1.0p32);var actual=prepared.getCoordinates();var expected=row.path("expected").path("commands");
        assertEquals(expected.size(),actual.length,row.path("id").asText());
        for(int i=0;i<actual.length;i++){assertEquals(expected.get(i).get(1).asDouble(),actual[i].x*0x1.0p32);assertEquals(expected.get(i).get(2).asDouble(),actual[i].y*0x1.0p32);}
        assertEquals(row.path("expected").path("index").asText(),Long.toUnsignedString(TippecanoePolygonImport.orderingId(original)),row.path("id").asText());
        // Reuse the original captured winding/rotation/hash anchor, with the
        // separately native-qualified default quadkey instead of --hilbert.
        if(expected.isEmpty())assertEquals(0,TippecanoePolygonImport.orderingId(original,false),row.path("id").asText());
        else {
          long total=0;for(var command:expected)total+=command.get(1).asLong()+command.get(2).asLong();
          var anchor=expected.get((int)Long.remainderUnsigned(total,expected.size()));
          assertEquals(PointOrder.quadkey(anchor.get(1).asLong(),anchor.get(2).asLong()),TippecanoePolygonImport.orderingId(original,false),row.path("id").asText());
        }
        assertEquals(4326,prepared.getSRID());assertTrue(original.equalsExact(before));count++;
      }
    }
    assertEquals(203,count);
  }
  @Test void invalidRangeCannotOverflowIntegerDistanceOrSilentlyBecomeFinite() throws Exception {
    var geometry=new org.locationtech.jts.io.WKTReader().read("POLYGON((0 0,1 0,1 1,0 0))");
    assertThrows(IllegalArgumentException.class,()->TippecanoePolygonImport.prepare(geometry,Double.NaN));
    var huge=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(4,0).transform(geometry);
    assertThrows(IllegalArgumentException.class,()->TippecanoePolygonImport.orderingId(huge));
  }
}
