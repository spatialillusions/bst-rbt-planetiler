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
        assertSeamDissolve(kernel,context,reader,writer);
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

  @Test void waterOutputBudgetRejectionKeepsTheVerifiedWorkerUsable() throws Exception {
    String configuration = System.getProperty("rbt.test.gdalConfiguration");
    String root = System.getProperty("rbt.test.nativeWaterRoot");
    Assumptions.assumeTrue(configuration != null && root != null && System.getProperty("os.name").startsWith("Windows"));
    var settings = java.util.Map.of("rbt.geodesic_config", configuration, "rbt.geometry_worker_backend", "java",
      "rbt.profile.sha256", "a".repeat(64));
    var prior = new java.util.HashMap<String,String>();
    settings.forEach((key,value) -> prior.put(key,System.setProperty(key,value)));
    try {
      var reader = new WKTReader();
      var horizontal = reader.read("POLYGON((-3 -1,3 -1,3 1,-3 1,-3 -1))");
      var vertical = reader.read("POLYGON((-1 -3,1 -3,1 3,-1 3,-1 -3))");
      var worker = new NativeWaterUnion(java.nio.file.Path.of(root).resolve("vertex-budget"),10);
      try (worker) {
        assertThrows(NativeWaterUnion.VertexBudgetExceeded.class,() -> worker.union(List.of(horizontal,vertical),12));
        assertTrue(worker.union(List.of(vertical),12).equalsTopo(vertical));
      }
      assertEquals(2L,worker.diagnostics().get("calls"));
      assertEquals(1L,worker.diagnostics().get("vertexBudgetRejections"));
      assertEquals(false,worker.diagnostics().get("failed"));
    } finally {
      prior.forEach((key,value) -> {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key,value);
      });
    }
  }

  private static void assertSeamDissolve(GeosKernel kernel, MemorySegment context, WKTReader reader, WKBWriter writer)
      throws Exception {
    var parts = new java.util.ArrayList<MemorySegment>();
    MemorySegment coverage = MemorySegment.NULL, dissolved = MemorySegment.NULL;
    try {
      parts.add(kernel.read(context,writer.write(reader.read("POLYGON((0 0,1 0,1 4,0 4,0 0))"))));
      parts.add(kernel.read(context,writer.write(reader.read("POLYGON((1 1,2 1,2 2,1 2,1 1))"))));
      var seams = new WaterPartitionSeams();
      seams.cut(true,1);
      seams.node(kernel,context,parts);
      coverage=kernel.collection(context,parts);
      parts.clear();
      dissolved=kernel.pointer("GEOSCoverageUnion_r",new java.lang.foreign.MemoryLayout[]{
        java.lang.foreign.ValueLayout.ADDRESS,java.lang.foreign.ValueLayout.ADDRESS},context,coverage);
      var result=new WKBReader().read(kernel.write(context,dissolved,1024));
      assertTrue(result.isValid());
      assertEquals(5,result.getArea());
      assertEquals(1,result.getNumGeometries());
    } finally {
      kernel.destroy(context,dissolved);
      kernel.destroy(context,coverage);
      for (var part : parts) kernel.destroy(context,part);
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
