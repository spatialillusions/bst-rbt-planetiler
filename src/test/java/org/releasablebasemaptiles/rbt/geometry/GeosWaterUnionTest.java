package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.lang.foreign.MemorySegment;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.io.WKTReader;

class GeosWaterUnionTest {
  @Test void recoveryKeepsTheWaterGridAndDoesNotFillAnUncoveredHole() throws Exception {
    String configuration = System.getProperty("rbt.test.gdalConfiguration");
    Assumptions.assumeTrue(configuration != null);
    String prior = System.setProperty("rbt.geodesic_config", configuration);
    try {
      var kernel = new GeosKernel();
      var context = kernel.context();
      MemorySegment group = MemorySegment.NULL, fixed = MemorySegment.NULL, recovered = MemorySegment.NULL;
      try {
        var reader = new WKTReader();
        var writer = new WKBWriter();
        var first = reader.read("POLYGON((0 0, 4 0, 4 4, 0 4, 0 0),(1 1, 1 2, 2 2, 2 1, 1 1))");
        var second = reader.read("POLYGON((3 1, 6 1, 6 3, 3 3, 3 1))");
        group = kernel.collection(context, List.of(kernel.read(context, writer.write(first)),
          kernel.read(context, writer.write(second))));
        fixed = kernel.apply(context, group, "water");
        var copy = kernel.pointer("GEOSGeom_clone_r", new java.lang.foreign.MemoryLayout[]{
          java.lang.foreign.ValueLayout.ADDRESS, java.lang.foreign.ValueLayout.ADDRESS}, context, group);
        var partitioned = new PartitionedWaterUnion(kernel, context, 10).run(copy);
        recovered = partitioned.geometry();
        assertTrue(partitioned.leaves() > 1);
        var result = new WKBReader().read(kernel.write(context, recovered, 1024));
        var baseline = new WKBReader().read(kernel.write(context, fixed, 1024));
        assertInstanceOf(Polygonal.class, result);
        assertTrue(result.isValid());
        assertTrue(result.equalsTopo(baseline));
        assertEquals(19, result.getArea());
        var parse = assertThrows(IOException.class, () -> kernel.read(context, new byte[]{0}));
        assertTrue(parse.getMessage().contains("ParseException"), parse::getMessage);
      } finally {
        kernel.destroy(context, recovered);
        kernel.destroy(context, fixed);
        kernel.destroy(context, group);
        kernel.finish(context);
      }
    } finally {
      if (prior == null) System.clearProperty("rbt.geodesic_config");
      else System.setProperty("rbt.geodesic_config", prior);
    }
  }

  @Test void onlyRecognizedNativeOverlayErrorsAllowWaterRecovery() {
    assertTrue(new GeosKernel.OperationFailure("GEOSUnaryUnionPrec_r", "TopologyException: bad node").recoverableFixedWaterUnion());
    assertTrue(new GeosKernel.OperationFailure("GEOSUnaryUnionPrec_r", "bad allocation").recoverableFixedWaterUnion());
    assertFalse(new GeosKernel.OperationFailure("GEOSUnaryUnionPrec_r", null).recoverableFixedWaterUnion());
    assertFalse(new GeosKernel.OperationFailure("GEOSUnaryUnionPrec_r", "Unknown error").recoverableFixedWaterUnion());
    assertFalse(new GeosKernel.OperationFailure("GEOSGeom_setPrecision_r", "TopologyException: bad node").recoverableFixedWaterUnion());
  }
}
