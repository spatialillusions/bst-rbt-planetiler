package org.locationtech.jts.operation.overlayng;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.CoordinateXY;
import org.locationtech.jts.geom.CoordinateXYM;

@ResourceLock(Resources.SYSTEM_PROPERTIES)
class OverlayGraphNodeLookupTest {
  private String previous;

  @BeforeEach void enableExperimentalFix() {
    previous = System.getProperty("rbt.experimental_normalized_graph_keys");
    System.setProperty("rbt.experimental_normalized_graph_keys", "true");
  }

  @AfterEach void restoreMode() {
    if (previous == null) System.clearProperty("rbt.experimental_normalized_graph_keys");
    else System.setProperty("rbt.experimental_normalized_graph_keys", previous);
  }
  // All 24 points have the same Coordinate hash, without overriding equals,
  // hashCode or compareTo. They reproduce the mixed-class tree-bin failure.
  private static Coordinate point(int index, boolean xy) {
    double x = 164 + index * .0625;
    double y = 56.3125 - index * .578125;
    return xy ? new CoordinateXY(x, y) : new Coordinate(x, y);
  }

  private static void verifyMixedGraph() {
    var graph = new OverlayGraph();
    var originals = new ArrayList<OverlayEdge>();
    int hash = point(0, false).hashCode();
    for (int i = 0; i < 24; i++) {
      var origin = point(i, i % 2 == 0);
      assertEquals(hash, origin.hashCode(), "Fixture must force real collisions");
      originals.add(graph.addEdge(new Coordinate[] {
        origin, new Coordinate(1000 + i, 1000 + i)
      }, new OverlayLabel()));
    }
    for (int i = 0; i < 24; i++) {
      var original = originals.get(i);
      assertSame(original, graph.getNodeEdge(point(i, false)), "Coordinate lookup " + i);
      assertSame(original, graph.getNodeEdge(point(i, true)), "CoordinateXY lookup " + i);
      graph.addEdge(new Coordinate[] {
        point(i, i % 2 != 0), new Coordinate(2000 + i, 1000 + i)
      }, new OverlayLabel());
      assertEquals(2, original.degree(), "Equal origins must share one star " + i);
      assertEquals(2, original.oNextOE().degree());
      assertSame(original, original.oNextOE().oNextOE());
    }
    assertEquals(72, graph.getNodeEdges().size(), "24 origins and 48 distinct destinations");
    assertEquals(96, graph.getEdges().size(), "48 original symmetric edge pairs");
  }

  @Test void mixedCoordinateClassesRetainEveryNodeAndLink() {
    // Multiple allocations expose the original identity-dependent tree shape.
    for (int iteration = 0; iteration < 64; iteration++) verifyMixedGraph();
  }

  @Test void lookupUsesXYWithoutChangingOriginalCoordinates() {
    var graph = new OverlayGraph();
    var origin = new Coordinate(12.5, 34.5, 123.75);
    var destination = new Coordinate(19.5, 32.5, -7.25);
    var coordinates = new Coordinate[] {origin, destination};
    var edge = graph.addEdge(coordinates, new OverlayLabel());
    assertSame(edge, graph.getNodeEdge(new CoordinateXYM(12.5, 34.5, 999)));
    assertSame(edge, graph.getNodeEdge(new Coordinate(12.5, 34.5, -123)));
    assertSame(coordinates, edge.getCoordinates());
    assertSame(origin, edge.orig());
    assertEquals(123.75, origin.getZ());
    assertEquals(-7.25, destination.getZ());
    assertNull(graph.getNodeEdge(new CoordinateXY(12.5, 34.5625)));
  }

  @Test void independentGraphsRemainCorrectAcrossWorkers() throws Exception {
    try (var pool = Executors.newFixedThreadPool(8)) {
      var tasks = new ArrayList<Callable<Void>>();
      for (int i = 0; i < 64; i++) tasks.add(() -> { verifyMixedGraph(); return null; });
      var results = pool.invokeAll(tasks, 30, TimeUnit.SECONDS);
      for (var result : results) assertDoesNotThrow(() -> result.get());
    }
  }

  @Test void scopedRepairIsThreadLocalAndClearedOnFailure() throws Exception {
    System.setProperty("rbt.experimental_normalized_graph_keys", "false");
    try (var pool = Executors.newSingleThreadExecutor()) {
      assertFalse(OverlayGraphMode.usesUniformKeys());
      assertThrows(IllegalStateException.class, () -> OverlayGraphMode.withUniformKeys(() -> {
        assertTrue(OverlayGraphMode.usesUniformKeys());
        assertTrue(OverlayGraphMode.withUniformKeys(OverlayGraphMode::usesUniformKeys));
        verifyMixedGraph();
        try {
          assertFalse(pool.submit(OverlayGraphMode::usesUniformKeys).get(5, TimeUnit.SECONDS));
        } catch (Exception error) {
          throw new AssertionError(error);
        }
        throw new IllegalStateException("test failure");
      }));
      assertFalse(OverlayGraphMode.usesUniformKeys());
    }
  }
}
