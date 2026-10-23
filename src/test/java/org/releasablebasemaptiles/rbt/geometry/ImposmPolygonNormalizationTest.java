package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.*;

class ImposmPolygonNormalizationTest {
  private static JsonNode fixture() throws Exception {
    try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/geos-polygon-normalization.json.gz")))){return new ObjectMapper().readTree(input);}
  }
  @Test void all101ActualGeosNormalizationResultsMatchOrderedCoordinates() throws Exception {
    int count=0;
    for(var row:fixture().path("cases")) {
      var input=new WKBReader().read(WKBReader.hexToBytes(row.path("inputWkbHex").asText()));var before=input.copy();input.setSRID(4326);
      var expected=new WKBReader().read(WKBReader.hexToBytes(row.path("normalizedWkbHex").asText()));
      var result=ImposmPolygonNormalization.normalize(input);
      assertTrue(result.equalsExact(expected),row.path("id").asText());assertTrue(input.equalsExact(before));assertEquals(4326,result.getSRID());count++;
    }
    assertEquals(101,count);
  }
  @Test void ImposmNormalizesEachPartWithoutReorderingTheMultipartCollection() throws Exception {
    var rows=fixture().path("cases");var wkb=new WKBReader();
    var left=(Polygon)wkb.read(WKBReader.hexToBytes(rows.get(1).path("inputWkbHex").asText()));
    var right=(Polygon)org.locationtech.jts.geom.util.AffineTransformation.translationInstance(2000,0).transform(wkb.read(WKBReader.hexToBytes(rows.get(2).path("inputWkbHex").asText())));
    var input=left.getFactory().createMultiPolygon(new Polygon[]{left,right});var actual=ImposmPolygonNormalization.normalize(input);
    assertTrue(actual.getGeometryN(0).equalsExact(wkb.read(WKBReader.hexToBytes(rows.get(1).path("normalizedWkbHex").asText()))));
    assertTrue(actual.getGeometryN(1).equalsExact(org.locationtech.jts.geom.util.AffineTransformation.translationInstance(2000,0).transform(wkb.read(WKBReader.hexToBytes(rows.get(2).path("normalizedWkbHex").asText())))));
  }
}
