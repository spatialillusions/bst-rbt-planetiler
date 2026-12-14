package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.NativeGeodesicArea;

class NativeGeodesicAreaTest {
  @Test void pinnedNativeCalculationMatchesEveryDuckdbNearHalfCaseAndIsConcurrent() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows") && Files.isRegularFile(Path.of(System.getProperty("rbt.geodesic_config","dist/native/native-geodesic-windows.json"))),"Optional native area requires the pinned Windows GIS environment");
    com.fasterxml.jackson.databind.JsonNode fixture;
    try(var stream=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/overture-near-half-areas.json.gz")))) {fixture=new ObjectMapper().readTree(stream);}
    try(var calculator=new NativeGeodesicArea();var workers=Executors.newFixedThreadPool(6)) {
      var tasks=new java.util.ArrayList<java.util.concurrent.Callable<Boolean>>();
      for(var row:fixture.path("rows"))for(int repetition=0;repetition<6;repetition++)tasks.add(()->{
        var geometry=new WKTReader().read(row.path("wkt").asText());
        double actual=calculator.area(geometry);
        assertEquals(row.path("duckdbArea").asDouble(),actual,0d);
        assertEquals(row.path("referenceArea").asLong(),Math.round(actual));
        return true;
      });
      for(var result:workers.invokeAll(tasks))assertTrue(result.get());
      assertEquals(12308778361.469452,calculator.area(new WKTReader().read("POLYGON((0 0,1 0,1 1,0 1,0 0))")),0.01);
      assertEquals(0,calculator.area(new WKTReader().read("POINT(0 0)")));
      assertThrows(IllegalArgumentException.class,()->calculator.area(new WKTReader().read("POLYGON((0 91,1 91,1 92,0 91))")));
      calculator.verifyUnchanged();assertEquals("proj",calculator.provenance().get("mode"));

      var area = new WKTReader().read("POLYGON((0 0,1 0,1 1,0 1,0 0))");
      var factory = area.getFactory();
      // A packed coordinate sequence crosses the native limit without the cost of
      // millions of individual Coordinate objects or geodesic evaluations.
      var sequence = new org.locationtech.jts.geom.impl.PackedCoordinateSequence.Double(2_000_000, 2, 0);
      var oversized = factory.createGeometryCollection(new org.locationtech.jts.geom.Geometry[] {
        area, factory.createLineString(sequence)
      });
      assertEquals(org.releasablebasemaptiles.rbt.layers.BuildingRules.groundArea(area), calculator.area(oversized));
      assertEquals(1L, calculator.provenance().get("oversizedJavaFallbacks"));
    }
  }
}
