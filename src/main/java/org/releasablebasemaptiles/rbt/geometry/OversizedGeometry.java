package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayList;
import java.util.function.Consumer;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.geom.util.PolygonExtracter;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;
import org.locationtech.jts.triangulate.polygon.PolygonTriangulator;

/** Java-side recovery before bounded union calls or feature emission. */
public final class OversizedGeometry {
  private static final int MAXIMUM_SPLIT_DEPTH = 12;

  private OversizedGeometry() {}

  public record Result(long pieces, long dropped, long simplified, long partitioned, long outputVertices) {}

  /**
   * Emit pieces in stable input and spatial order. A positive tolerance permits one
   * topology-preserving simplification in the input CRS before spatial partitioning.
   * A zero tolerance keeps the input boundary wherever possible.
   */
  public static Result split(Geometry geometry, int maximumVertices, double tolerance, Consumer<Geometry> output) {
    return split(geometry, maximumVertices, tolerance, null, output);
  }

  // Keep interpolated cut vertices on the output grid shared by adjacent pieces.
  static Result splitOnTileGrid(Geometry geometry, int maximumVertices, PrecisionModel precision, Consumer<Geometry> output) {
    return split(geometry, maximumVertices, 0, precision, output);
  }

  private static Result split(Geometry geometry, int maximumVertices, double tolerance, PrecisionModel precision,
      Consumer<Geometry> output) {
    if (maximumVertices < 1 || !Double.isFinite(tolerance) || tolerance < 0) {
      throw new IllegalArgumentException("Invalid geometry split budget or tolerance");
    }
    var splitter = new Splitter(maximumVertices, tolerance, precision, output);
    splitter.split(geometry);
    return new Result(splitter.pieces, splitter.dropped, splitter.simplified, splitter.partitioned,
      splitter.outputVertices);
  }

  private static final class Splitter {
    private final int maximum;
    private final double tolerance;
    private final PrecisionModel precision;
    private final Consumer<Geometry> output;
    private long pieces, dropped, simplified, partitioned, outputVertices;

    Splitter(int maximum, double tolerance, PrecisionModel precision, Consumer<Geometry> output) {
      this.maximum = maximum;
      this.tolerance = tolerance;
      this.precision = precision;
      this.output = output;
    }

    private void emit(Geometry geometry) {
      output.accept(geometry);
      pieces++;
      outputVertices += geometry.getNumPoints();
    }

    private void split(Geometry geometry) {
      if (geometry.isEmpty()) return;
      if (geometry.getNumPoints() <= maximum) {
        emit(geometry);
      } else if (geometry instanceof GeometryCollection) {
        partitioned++;
        for (int i = 0; i < geometry.getNumGeometries(); i++) split(geometry.getGeometryN(i));
      } else if (geometry instanceof LineString line && maximum >= 2) {
        splitLine(line);
      } else if (geometry instanceof Polygon polygon && maximum >= 4) {
        var usable = polygon.isValid() ? polygon : GeometryFixer.fix(polygon);
        var polygons = PolygonExtracter.getPolygons(usable);
        if (polygons.isEmpty()) dropped++;
        for (Object part : polygons) {
          var shape = (Polygon) part;
          if (shape.isEmpty() || shape.getArea() == 0) {
            dropped++;
            continue;
          }
          if (tolerance > 0 && shape.getNumPoints() > maximum) {
            var reduced = (Polygon) TopologyPreservingSimplifier.simplify(shape, tolerance);
            if (!reduced.isEmpty() && reduced.getNumPoints() < shape.getNumPoints()) {
              simplified++;
              shape = reduced;
            }
          }
          partition(shape, 0);
        }
      } else {
        throw new IllegalArgumentException("Cannot split " + geometry.getGeometryType() + " within " + maximum + " vertices");
      }
    }

    private void splitLine(LineString line) {
      partitioned++;
      var source = line.getCoordinateSequence();
      var factory = line.getFactory();
      for (int start = 0; start < source.size() - 1;) {
        int size = Math.min(maximum, source.size() - start);
        CoordinateSequence part = factory.getCoordinateSequenceFactory().create(size, source.getDimension(), source.getMeasures());
        for (int i = 0; i < size; i++) {
          for (int dimension = 0; dimension < source.getDimension(); dimension++) {
            part.setOrdinate(i, dimension, source.getOrdinate(start + i, dimension));
          }
        }
        emit(factory.createLineString(part));
        start += size - 1;
      }
    }

    private void partition(Polygon polygon, int depth) {
      if (polygon.getNumPoints() <= maximum) {
        emit(polygon);
        return;
      }
      partitioned++;
      if (depth < MAXIMUM_SPLIT_DEPTH && maximum > 4) {
        var bounds = polygon.getEnvelopeInternal();
        boolean vertical = bounds.getWidth() >= bounds.getHeight();
        var children = cut(polygon, bounds, vertical);
        if (children.isEmpty()) children = cut(polygon, bounds, !vertical);
        if (!children.isEmpty()) {
          for (Polygon child : children) partition(child, depth + 1);
          return;
        }
      }
      // Spatial cuts can stop making progress (for example a five-vertex
      // rectangle under a four-vertex budget). Triangulation preserves holes
      // and bounds each emitted face without approximating the boundary.
      var faces = new PolygonTriangulator(polygon).getTriangles();
      if (faces.isEmpty()) throw new TopologyException("Oversized polygon triangulation produced no area");
      for (var face : faces) emit(face.toPolygon(polygon.getFactory()));
    }

    private ArrayList<Polygon> cut(Polygon polygon, Envelope bounds, boolean vertical) {
      var first = new Envelope(bounds);
      var second = new Envelope(bounds);
      if (vertical) {
        double middle = bounds.getMinX() + bounds.getWidth() / 2;
        if (precision != null) middle = precision.makePrecise(middle);
        first.init(bounds.getMinX(), middle, bounds.getMinY(), bounds.getMaxY());
        second.init(middle, bounds.getMaxX(), bounds.getMinY(), bounds.getMaxY());
      } else {
        double middle = bounds.getMinY() + bounds.getHeight() / 2;
        if (precision != null) middle = precision.makePrecise(middle);
        first.init(bounds.getMinX(), bounds.getMaxX(), bounds.getMinY(), middle);
        second.init(bounds.getMinX(), bounds.getMaxX(), middle, bounds.getMaxY());
      }
      var result = new ArrayList<Polygon>();
      if (first.getArea() == 0 || second.getArea() == 0) return result;
      var factory = polygon.getFactory();
      try {
        var left = intersect(polygon, factory.toGeometry(first));
        var right = intersect(polygon, factory.toGeometry(second));
        if (left.getArea() > 0 && right.getArea() > 0) {
          PolygonExtracter.getPolygons(left, result);
          PolygonExtracter.getPolygons(right, result);
          for (Polygon child : result) {
            if (child.getNumPoints() >= polygon.getNumPoints()) return new ArrayList<>();
          }
        }
      } catch (TopologyException e) {
        // The orthogonal cut or the triangulator can still preserve this area.
        result.clear();
      }
      return result;
    }

    private Geometry intersect(Polygon polygon, Geometry rectangle) {
      return precision == null
        ? OverlayNGRobust.overlay(polygon, rectangle, OverlayNG.INTERSECTION)
        : OverlayNG.overlay(polygon, rectangle, OverlayNG.INTERSECTION, precision);
    }
  }
}
