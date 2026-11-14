package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.util.ArrayList;
import org.junit.jupiter.api.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.*;

class EffectiveAreaSimplifierTest {
  private static JsonNode fixture() throws Exception {
    try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/landcover-native-effective-area.json.gz")))) {return new ObjectMapper().readTree(input);}
  }
  private static java.util.List<JsonNode> cases(JsonNode fixture) {
    var result=new ArrayList<JsonNode>();fixture.path("component").path("algorithmControls").forEach(result::add);
    for(var source:fixture.path("component").path("sources"))source.path("levels").forEach(result::add);
    return result;
  }
  private static Geometry geometry(JsonNode row,String name)throws Exception {return new WKBReader().read(WKBReader.hexToBytes(row.path(name).asText()));}
  @Test void allOriginalNativeAlgorithmAndRealCascadeResultsMatchExactly() throws Exception {
    int count=0;
    for(var row:cases(fixture())) {
      Geometry input=geometry(row,"inputEwkbHex3857"),before=input.copy();
      Geometry actual=EffectiveAreaSimplifier.simplify(input,row.path("areaTolerance").asDouble()),expected=geometry(row,"simplifiedEwkbHex3857");
      assertTrue(actual.norm().equalsExact(expected.norm()),"Native effective-area result differs: "+row.path("id")+" z"+row.path("zoom"));
      assertTrue(input.equalsExact(before));assertEquals(input.getSRID(),actual.getSRID());count++;
    }
    assertEquals(430,count);
  }
  @Test void originalMakeValidResultsPreserveGeometryThroughTheBoundedPersistentWorker() throws Exception {
    Assumptions.assumeTrue(Files.isRegularFile(Path.of(NativePolygonRepair.defaultPython())));
    LandcoverSourceRepair.reset();int calls=0;
    try {
      for(var row:cases(fixture())) {
        Geometry raw=geometry(row,"simplifiedEwkbHex3857"),expected=geometry(row,"madeValidEwkbHex3857");
        if(raw.isValid())continue;
        Geometry actual=LandcoverSourceRepair.makeValid(raw);
        boolean exact=actual.norm().equalsExact(expected.norm(),1e-7);
        // GEOS3.15 joins the collinear collapsed-line components emitted by older GEOS.
        boolean identicalLineCoverage=actual instanceof Lineal && expected instanceof Lineal && actual.equalsTopo(expected);
        assertTrue(exact || identicalLineCoverage,"Native MakeValid differs for "+row.path("id")+" z"+row.path("zoom"));
        assertEquals(raw.getSRID(),actual.getSRID());calls++;
      }
    } finally {LandcoverSourceRepair.close();}
    assertTrue(calls>0);assertEquals(calls,((Number)LandcoverSourceRepair.diagnostics().get("completedCalls")).intValue());
    var worker=(JsonNode)LandcoverSourceRepair.diagnostics().get("worker");assertEquals("complete",worker.path("status").asText());
    assertEquals(2L*1024*1024*1024,worker.path("processMemoryLimitBytes").asLong());
    assertFalse(ProcessHandle.of(worker.path("pid").asLong()).map(ProcessHandle::isAlive).orElse(false));
  }
  @Test void shortSequencesAreIndependentAndUnsupportedPrecisionIsRejected() throws Exception {
    var input=new WKTReader().read("POLYGON((0 0,1 0,0 1,0 0))");var output=EffectiveAreaSimplifier.simplify(input,100);
    output.getCoordinates()[0].x=50;assertEquals(0,input.getCoordinate().x);
    assertThrows(IllegalArgumentException.class,()->EffectiveAreaSimplifier.simplify(input,Double.NaN));
    assertThrows(IllegalArgumentException.class,()->EffectiveAreaSimplifier.simplify(new WKTReader().read("LINESTRING Z(0 0 1,1 1 2,2 0 3)"),1));
  }
}
