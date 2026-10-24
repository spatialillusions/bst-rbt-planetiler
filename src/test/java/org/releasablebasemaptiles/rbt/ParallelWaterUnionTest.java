package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.io.WKTReader;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.releasablebasemaptiles.rbt.geometry.ParallelWaterUnion;

class ParallelWaterUnionTest {
  private final PrecisionModel precision = new PrecisionModel(1_000_000);

  private void compare(List<Geometry> input) throws Exception {
    byte[] expected = new WKBWriter().write(UnaryUnionNG.union(input, precision));
    for (int workers : new int[]{1, 2, 4, 8}) {
      try (var unions = new ParallelWaterUnion(workers, 1)) {
        assertArrayEquals(expected, new WKBWriter().write(unions.submit(input, precision).get()), "workers=" + workers);
        assertTrue((int) unions.diagnostics().get("peakConcurrentOverlays") <= workers);
      }
    }
  }

  @Test void preservesExactSdkReductionAcrossInputOrdersHolesAndMultipolygons() throws Exception {
    var random = new Random(218547);
    var factory = new GeometryFactory();
    var input = new ArrayList<Geometry>();
    for (int i = 0; i < 90; i++) {
      var point = factory.createPoint(new org.locationtech.jts.geom.Coordinate(random.nextDouble()*3, random.nextDouble()*3));
      var ring = point.buffer(.4, 6).difference(point.buffer(.08, 4));
      input.add(GeometryPrecisionReducer.reduce(ring, precision));
    }
    input.add(new WKTReader().read("MULTIPOLYGON(((8 8,9 8,9 9,8 9,8 8)),((10 10,11 10,11 11,10 11,10 10)))"));
    compare(input);
    java.util.Collections.reverse(input); compare(input);
    java.util.Collections.shuffle(input, random); compare(input);
  }

  @Test void singleConnectedComponentUsesMultipleWorkersWithoutChangingBytes() throws Exception {
    var input = new ArrayList<Geometry>(); var factory = new GeometryFactory();
    for (int y=0; y<16; y++) for (int x=0; x<16; x++)
      input.add(GeometryPrecisionReducer.reduce(factory.createPoint(new org.locationtech.jts.geom.Coordinate(x, y)).buffer(.72, 24), precision));
    var expected = new WKBWriter().write(UnaryUnionNG.union(input, precision));
    try (var unions = new ParallelWaterUnion(4, 1)) {
      assertArrayEquals(expected, new WKBWriter().write(unions.submit(input, precision).get()));
      assertTrue((int) unions.diagnostics().get("peakConcurrentOverlays") > 1, unions.diagnostics().toString());
      assertTrue((long) unions.diagnostics().get("parallelForks") > 0);
    }
  }

  @Test void preservesEmptySingletonCollapsedAndMixedDimensionSdkResults() throws Exception {
    var reader = new WKTReader();
    compare(List.of(reader.read("POLYGON EMPTY")));
    compare(List.of(reader.read("MULTIPOLYGON EMPTY"), reader.read("POLYGON((0 0,1 0,1 1,0 1,0 0))")));
    compare(List.of(reader.read("POINT(0 0)"), reader.read("LINESTRING(0 0,2 2)"), reader.read("POLYGON((0 0,1 0,1 1,0 1,0 0))")));
    assertThrows(IllegalArgumentException.class, () -> new ParallelWaterUnion(0));
    assertThrows(IllegalArgumentException.class, () -> new ParallelWaterUnion(65));
    try (var unions = new ParallelWaterUnion(4)) {
      unions.cancel();
      assertThrows(java.util.concurrent.CancellationException.class, () -> unions.submit(List.of(), precision));
    }
  }
}
