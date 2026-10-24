/*
 * Adapted from JTS CascadedPolygonUnion, Copyright (c) 2016 Vivid Solutions.
 * All rights reserved. Available under the Eclipse Public License 2.0
 * (https://www.eclipse.org/legal/epl-2.0/) and Eclipse Distribution License 1.0
 * (https://www.eclipse.org/org/documents/edl-v10.php).
 * Scheduling changes copyright (c) 2026 Releasable Basemap Tiles contributors.
 */
package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.RecursiveTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.util.PolygonExtracter;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;

/**
 * Fixed-size executor for water components. Preserves the pinned JTS STRtree
 * (capacity four), operand order, singleton copies and binary reduction tree.
 * Only independent branches are scheduled concurrently; no spatial repartition
 * or extra union is introduced. Non-polygonal inputs retain the SDK path.
 * SQLite reads and feature emission belong exclusively to the caller.
 */
public final class ParallelWaterUnion implements AutoCloseable {
  private final int threads;
  private final int minimumTaskVertices;
  private final ForkJoinPool pool;
  private final AtomicInteger active = new AtomicInteger();
  private final AtomicInteger peak = new AtomicInteger();
  private final LongAdder overlays = new LongAdder();
  private final LongAdder forks = new LongAdder();
  private volatile boolean cancelled;

  public ParallelWaterUnion(int threads) { this(threads, 4096); }

  public ParallelWaterUnion(int threads, int minimumTaskVertices) {
    if (threads < 1 || threads > 64 || minimumTaskVertices < 1)
      throw new IllegalArgumentException("Water union requires 1..64 threads and a positive task threshold");
    this.threads = threads;
    this.minimumTaskVertices = minimumTaskVertices;
    // No blocking I/O in workers, so no compensating/spare workers are needed.
    pool = new ForkJoinPool(threads, ForkJoinPool.defaultForkJoinWorkerThreadFactory,
      null, false, threads, threads, 1, ignored -> true, 60, java.util.concurrent.TimeUnit.SECONDS);
  }

  /** Caller must bound the number and total vertices of outstanding components. */
  public ForkJoinTask<Geometry> submit(List<Geometry> parts, PrecisionModel precision) {
    if (cancelled) throw new CancellationException("Water union cancelled");
    return pool.submit(() -> union(parts, precision));
  }

  private Geometry union(List<Geometry> parts, PrecisionModel precision) {
    if (threads == 1 || parts.stream().anyMatch(g -> !(g instanceof Polygonal)))
      return UnaryUnionNG.union(parts, precision);
    var polygons = new ArrayList<Geometry>();
    for (var part : parts) PolygonExtracter.getPolygons(part, polygons);
    polygons.removeIf(Geometry::isEmpty);
    if (polygons.isEmpty()) return UnaryUnionNG.union(parts, precision);
    var index = new STRtree(4);
    for (var polygon : polygons) index.insert(polygon.getEnvelopeInternal(), polygon);
    return new UnionTask(tree(index.itemsTree()), precision, threads).compute();
  }

  private record Node(Geometry geometry, Node left, Node right, long vertices, long operations) {}

  private static Node tree(List<?> items) {
    var nodes = new ArrayList<Node>(items.size());
    for (var item : items) {
      if (item instanceof List<?> list) nodes.add(tree(list));
      else {
        var geometry = (Geometry) item;
        nodes.add(new Node(geometry, null, null, geometry.getNumPoints(), 0));
      }
    }
    return binary(nodes, 0, nodes.size());
  }

  private static Node binary(List<Node> nodes, int start, int end) {
    if (end - start == 1) {
      var child = nodes.get(start);
      // JTS unionSafe(g, null) makes a copy, including at STRtree levels.
      return new Node(null, child, null, child.vertices, child.operations);
    }
    int mid = (start + end) / 2;
    var left = end - start == 2 ? nodes.get(start) : binary(nodes, start, mid);
    var right = end - start == 2 ? nodes.get(start + 1) : binary(nodes, mid, end);
    return new Node(null, left, right, left.vertices + right.vertices,
      left.operations + right.operations + 1);
  }

  private final class UnionTask extends RecursiveTask<Geometry> {
    private final Node node;
    private final PrecisionModel precision;
    private final int budget;
    private UnionTask(Node node, PrecisionModel precision, int budget) {
      this.node = node; this.precision = precision; this.budget = budget;
    }
    @Override protected Geometry compute() {
      if (cancelled) throw new CancellationException("Water union cancelled");
      if (node.geometry != null) return node.geometry;
      if (node.right == null) return new UnionTask(node.left, precision, budget).compute().copy();
      Geometry left;
      Geometry right;
      if (budget > 1 && node.vertices >= minimumTaskVertices &&
          node.left.operations > 0 && node.right.operations > 0) {
        int leftBudget = Math.max(1, Math.min(budget - 1,
          (int) (budget * (double) node.left.vertices / node.vertices)));
        var task = new UnionTask(node.left, precision, leftBudget);
        forks.increment(); task.fork();
        try { right = new UnionTask(node.right, precision, budget - leftBudget).compute(); }
        catch (RuntimeException | Error error) { cancelled = true; task.quietlyJoin(); throw error; }
        left = task.join();
      } else {
        left = new UnionTask(node.left, precision, budget).compute();
        right = new UnionTask(node.right, precision, budget).compute();
      }
      int running = active.incrementAndGet(); peak.accumulateAndGet(running, Math::max);
      try {
        overlays.increment();
        Geometry result = OverlayNG.overlay(left, right, OverlayNG.UNION, precision);
        if (result instanceof Polygonal) return result;
        var polygons = PolygonExtracter.getPolygons(result);
        if (polygons.size() == 1) return (Geometry) polygons.getFirst();
        return result.getFactory().createMultiPolygon(GeometryFactory.toPolygonArray(polygons));
      } finally { active.decrementAndGet(); }
    }
  }

  public Map<String, Object> diagnostics() {
    return Map.of("threads", threads, "minimumTaskVertices", minimumTaskVertices,
      "parallelForks", forks.sum(), "overlayOperations", overlays.sum(), "peakConcurrentOverlays", peak.get());
  }

  /** Abort between overlays; an already executing JTS overlay must finish. */
  public void cancel() { cancelled = true; }
  @Override public void close() { pool.close(); }
}
