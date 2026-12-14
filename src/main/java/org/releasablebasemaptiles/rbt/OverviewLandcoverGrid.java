package org.releasablebasemaptiles.rbt;

import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeometryException;
import com.onthegomap.planetiler.geo.TileCoord;
import java.awt.geom.Area;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.operation.polygonize.Polygonizer;

/** Rebuild the opaque overview fills on a shared cell-center lattice. */
final class OverviewLandcoverGrid {
  static final String LAYER = "landcover_small_polygon";
  static final String POLICY = "8,8,4,4,4";
  private static final GeometryFactory GEOMETRY = new GeometryFactory();
  private static final int BUFFER_MVT = 64;

  private OverviewLandcoverGrid() {}

  static List<VectorTile.Feature> apply(TileCoord tile, List<VectorTile.Feature> features) {
    if (tile.z() > 4 || features.isEmpty()) return features;
    int step = tile.z() <= 1 ? 8 : 4;
    int halo = BUFFER_MVT / step;
    int core = 4096 / step;
    int side = core + 2 * halo;
    double cell = step / 16d;
    byte[][] cells = new byte[side][side];
    Map<Map<String, Object>, Byte> categories = new LinkedHashMap<>();
    int firstRow = tile.y() == 0 ? halo : 0;
    int lastRow = tile.y() == (1 << tile.z()) - 1 ? side - halo : side;
    try {
      for (VectorTile.Feature feature : features) {
        var properties = feature.tags();
        if (!(properties.get("subclass") instanceof String) || !(properties.get("z_level") instanceof Number)
          || properties.size() != 2) throw new IllegalArgumentException("Unexpected overview landcover fields");
        if (!categories.containsKey(properties) && categories.size() == 255)
          throw new IllegalArgumentException("Too many overview landcover categories");
        byte category = categories.computeIfAbsent(properties, ignored -> (byte) (categories.size() + 1));
        Geometry geometry = feature.geometry().decode();
        for (int i = 0; i < geometry.getNumGeometries(); i++) {
          if (!(geometry.getGeometryN(i) instanceof Polygon polygon))
            throw new IllegalArgumentException("Expected overview landcover polygon");
          paint(cells, polygon, category, halo, cell, firstRow, lastRow);
        }
      }
    } catch (GeometryException e) {
      throw new IllegalArgumentException("Cannot decode overview landcover", e);
    }

    Map<Byte, Path2D.Double> rectangles = new LinkedHashMap<>();
    for (int y = 0; y < side; y++) {
      for (int from = 0; from < side;) {
        byte category = cells[y][from];
        int to = from + 1;
        while (to < side && cells[y][to] == category) to++;
        if (category != 0) {
          var path = rectangles.computeIfAbsent(category, ignored -> new Path2D.Double());
          double x1 = (from - halo) * cell;
          double x2 = (to - halo) * cell;
          double y1 = (y - halo) * cell;
          double y2 = y1 + cell;
          path.moveTo(x1, y1);
          path.lineTo(x2, y1);
          path.lineTo(x2, y2);
          path.lineTo(x1, y2);
          path.closePath();
        }
        from = to;
      }
    }
    List<VectorTile.Feature> result = new ArrayList<>();
    for (var entry : categories.entrySet()) {
      var path = rectangles.get(entry.getValue());
      if (path == null) continue;
      for (Polygon polygon : polygons(path, cell)) {
        Coordinate point = polygon.getInteriorPoint().getCoordinate();
        int x = (int) Math.floor(point.x / cell + halo);
        int y = (int) Math.floor(point.y / cell + halo);
        if (cells[y][x] == entry.getValue())
          result.add(new VectorTile.Feature(LAYER, 0, VectorTile.encodeGeometry(polygon.norm().reverse()), entry.getKey()));
      }
    }
    return result;
  }

  private static void paint(byte[][] cells, Polygon polygon, byte category, int halo, double cell,
      int firstRow, int lastRow) {
    var edges = new ArrayList<Coordinate[]>();
    edges.add(polygon.getExteriorRing().getCoordinates());
    for (int i = 0; i < polygon.getNumInteriorRing(); i++) edges.add(polygon.getInteriorRingN(i).getCoordinates());
    var bounds = polygon.getEnvelopeInternal();
    int first = Math.max(firstRow, cellIndex(bounds.getMinY(), halo, cell));
    int last = Math.min(lastRow, 1 + (int) Math.floor(bounds.getMaxY() / cell + halo));
    // Collect crossings by affected row. Edges outside the halo never allocate entries.
    List<List<Double>> crossings = new ArrayList<>(Math.max(0, last-first));
    for (int row = first; row < last; row++) crossings.add(new ArrayList<>());
    for (Coordinate[] ring : edges) {
      boolean reverse = Orientation.isCCW(ring);
      for (int i = 1; i < ring.length; i++) {
        Coordinate a = ring[i-1], b = ring[i];
        if (a.y == b.y) {
          double at = a.y / cell + halo;
          int row = (int) Math.floor(at);
          if (at == row + .5 && row >= first && row < last && (reverse ? a.x < b.x : a.x > b.x))
            fill(cells[row], Math.min(a.x, b.x) / cell + halo, Math.max(a.x, b.x) / cell + halo, category);
          continue;
        }
        if (a.y > b.y) { Coordinate swap = a; a = b; b = swap; }
        int from = Math.max(first, cellIndex(Math.min(a.y, b.y), halo, cell));
        int to = Math.min(last, cellIndex(Math.max(a.y, b.y), halo, cell));
        for (int row = from; row < to; row++) {
          double x1 = a.x / cell + halo, x2 = b.x / cell + halo;
          double y1 = a.y / cell + halo, y2 = b.y / cell + halo;
          crossings.get(row-first).add((row + .5 - y1) * (x2-x1) / (y2-y1) + x1);
        }
      }
    }
    for (int y = first; y < last; y++) {
      var row = crossings.get(y-first);
      Collections.sort(row);
      if ((row.size() & 1) != 0) throw new IllegalArgumentException("Unpaired landcover scanline crossing");
      for (int i = 0; i < row.size(); i += 2) fill(cells[y], row.get(i), row.get(i+1), category);
    }
  }

  private static void fill(byte[] row, double left, double right, byte category) {
    int from = Math.max(0, (int) Math.floor(left + .5));
    int to = Math.min(row.length, (int) Math.floor(right + .5));
    if (from < to) java.util.Arrays.fill(row, from, to, category);
  }

  private static int cellIndex(double value, int halo, double cell) {
    return (int) Math.ceil(value / cell + halo - .5);
  }

  private static List<Polygon> polygons(Path2D.Double path, double cell) {
    var polygonizer = new Polygonizer();
    var coordinates = new ArrayList<Coordinate>();
    var lines = new ArrayList<Geometry>();
    double[] point = new double[6];
    for (PathIterator iterator = new Area(path).getPathIterator(null); !iterator.isDone(); iterator.next()) {
      switch (iterator.currentSegment(point)) {
        case PathIterator.SEG_MOVETO, PathIterator.SEG_LINETO -> coordinates.add(new Coordinate(point[0], point[1]));
        case PathIterator.SEG_CLOSE -> {
          coordinates.add(coordinates.getFirst());
          lines.add(GEOMETRY.createLineString(coordinates.toArray(Coordinate[]::new)));
          coordinates.clear();
        }
        default -> throw new IllegalStateException("Nonlinear landcover grid boundary");
      }
    }
    // A diagonal cell contact can occur twice in an Area path. Node those
    // contacts on the existing lattice before collecting polygon rings.
    polygonizer.add(UnaryUnionNG.union(lines, GEOMETRY, new PrecisionModel(1 / cell)));
    var result = new ArrayList<Polygon>();
    for (Object polygon : polygonizer.getPolygons()) result.add((Polygon) polygon);
    if (!polygonizer.getInvalidRingLines().isEmpty())
      throw new IllegalArgumentException("Invalid overview landcover grid boundary");
    return result;
  }
}
