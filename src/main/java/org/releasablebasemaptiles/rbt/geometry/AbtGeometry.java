package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import java.io.IOException;
import java.lang.foreign.*;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.*;

/** ABT preparation operations retain their GEOS kernels and original operation order. */
public final class AbtGeometry {
  public static final double RADIUS = 6378137, LAT_LIMIT = 85.0511;
  public static final int[] DEPTHS = {200,1000,2000,3000,4000,5000,6000,7000,8000,9000,10000};
  private final GeosKernel kernel;
  private final int maximum;
  private final WKBReader reader = new WKBReader();
  private final WKBWriter writer = new WKBWriter(2, ByteOrderValues.LITTLE_ENDIAN);
  private final GeometryFactory factory = new GeometryFactory();

  public AbtGeometry(int maximum) throws Exception { this.maximum = maximum; kernel = new GeosKernel(true); }

  public Geometry checked(Geometry geometry) throws IOException {
    if (geometry.getNumPoints() > maximum) throw new IOException("Whole connected geometry exceeds vertex budget");
    return geometry;
  }

  public static List<Polygon> polygons(Geometry geometry) {
    var result = new ArrayList<Polygon>();
    collect(geometry, result); return result;
  }

  private static void collect(Geometry geometry, List<Polygon> result) {
    if (geometry == null || geometry.isEmpty()) return;
    if (geometry instanceof Polygon polygon) result.add(polygon);
    else if (geometry instanceof GeometryCollection) for (int i = 0; i < geometry.getNumGeometries(); i++) collect(geometry.getGeometryN(i), result);
  }

  public static Geometry project(Geometry source, boolean inverse) {
    Geometry result = source.copy();
    result.apply(new CoordinateSequenceFilter() {
      public void filter(CoordinateSequence coordinates, int index) {
        double x = coordinates.getX(index), y = coordinates.getY(index);
        double a = inverse ? Math.toDegrees(x / RADIUS) : RADIUS * Math.toRadians(x);
        double b = inverse ? Math.toDegrees(2 * Math.atan(Math.exp(y / RADIUS)) - Math.PI / 2)
          : RADIUS * Math.log(Math.tan(Math.PI / 4 + Math.toRadians(y) / 2));
        if (!Double.isFinite(a) || !Double.isFinite(b)) throw new IllegalArgumentException("Nonfinite projected geometry");
        coordinates.setOrdinate(index, 0, a); coordinates.setOrdinate(index, 1, b);
      }
      public boolean isDone() { return false; }
      public boolean isGeometryChanged() { return true; }
    });
    return result;
  }

  private interface Operation { MemorySegment apply(MemorySegment context, List<MemorySegment> inputs) throws Exception; }

  private Geometry operate(List<Geometry> input, Operation operation) throws Exception {
    MemorySegment ctx = kernel.context(), output = MemorySegment.NULL;
    var nativeInputs = new ArrayList<MemorySegment>();
    try {
      for (var geometry : input) nativeInputs.add(kernel.read(ctx, writer.write(geometry)));
      output = operation.apply(ctx, nativeInputs);
      return reader.read(kernel.write(ctx, output, Math.toIntExact(Math.min(Integer.MAX_VALUE, maximum * 64L))));
    } finally {
      kernel.destroy(ctx, output);
      for (var geometry : nativeInputs) kernel.destroy(ctx, geometry);
      kernel.finish(ctx);
    }
  }

  public Geometry makeValid(Geometry input) throws Exception {
    return operate(List.of(input), (ctx, values) -> kernel.apply(ctx, values.getFirst(), "make-valid"));
  }

  public Geometry union(List<Geometry> input) throws Exception {
    if (input.isEmpty()) return factory.createGeometryCollection();
    if (input.stream().mapToLong(Geometry::getNumPoints).sum() > maximum) throw new IOException("Native union input exceeds vertex budget");
    return checked(operate(input, (ctx, values) -> {
      MemorySegment group = kernel.collection(ctx, values); values.clear();
      try { return kernel.pointer("GEOSUnaryUnion_r", new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, group); }
      finally { kernel.destroy(ctx, group); }
    }));
  }

  public Geometry buffer(Geometry input, double distance, int segments) throws Exception {
    return operate(List.of(input), (ctx, values) -> kernel.pointer("GEOSBuffer_r", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_DOUBLE, JAVA_INT}, ctx, values.getFirst(), distance, segments));
  }

  public Geometry simplify(Geometry input, double tolerance) throws Exception {
    return operate(List.of(input), (ctx, values) -> kernel.pointer("GEOSTopologyPreserveSimplify_r", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_DOUBLE}, ctx, values.getFirst(), tolerance));
  }

  public Geometry difference(Geometry a, Geometry b) throws Exception { return binary("GEOSDifference_r", a, b); }
  public Geometry intersection(Geometry a, Geometry b) throws Exception { return binary("GEOSIntersection_r", a, b); }

  private Geometry binary(String name, Geometry a, Geometry b) throws Exception {
    return operate(List.of(a,b), (ctx, values) -> kernel.pointer(name, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS}, ctx, values.get(0), values.get(1)));
  }

  public Geometry pointOnSurface(Geometry input) throws Exception {
    return operate(List.of(input), (ctx, values) -> kernel.pointer("GEOSPointOnSurface_r", new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, values.getFirst()));
  }

  public boolean intersects(Geometry a, Geometry b) throws Exception {
    MemorySegment ctx = kernel.context(), left = MemorySegment.NULL, right = MemorySegment.NULL;
    try {
      left = kernel.read(ctx, writer.write(a)); right = kernel.read(ctx, writer.write(b));
      byte value = (byte) kernel.invoke("GEOSIntersects_r", JAVA_BYTE, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS}, ctx, left, right);
      if (value != 0 && value != 1) throw new IOException("Native intersection predicate failed");
      return value == 1;
    } finally { kernel.destroy(ctx, left); kernel.destroy(ctx, right); kernel.finish(ctx); }
  }

  private double scale(Geometry lonlat) throws Exception {
    return 1 / Math.cos(Math.toRadians(pointOnSurface(lonlat).getCoordinate().y));
  }

  public double area(Geometry geometry) throws Exception {
    MemorySegment ctx = kernel.context(), input = MemorySegment.NULL;
    try (var arena = Arena.ofConfined()) {
      input = kernel.read(ctx, writer.write(geometry));
      var area = arena.allocate(JAVA_DOUBLE);
      if ((int) kernel.invoke("GEOSArea_r", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS}, ctx, input, area) != 1) throw new IOException("Native area calculation failed");
      return area.get(JAVA_DOUBLE,0);
    } finally { kernel.destroy(ctx,input); kernel.finish(ctx); }
  }

  public Geometry urbanOpen(Geometry source, NativeGeodesicArea area) throws Exception {
    var bounds = source.getEnvelopeInternal();
    if (source.isEmpty() || Math.abs(bounds.getMinY()) >= 85 || Math.abs(bounds.getMaxY()) >= 85 || area.area(source) < 70686) return null;
    double k = scale(source);
    Geometry shape = checked(project(source, false));
    return checked(buffer(buffer(buffer(shape, -150 * k, 4), 150 * k, 4), 200 * k, 4));
  }

  public record MeasuredPolygon(Polygon polygon,double area) {}

  public List<Polygon> urbanComponent(List<Geometry> members) throws Exception {
    return measuredUrbanComponent(members).stream().map(MeasuredPolygon::polygon)
      .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
  }

  public List<MeasuredPolygon> measuredUrbanComponent(List<Geometry> members) throws Exception {
    Geometry dissolved = union(members);
    double k = scale(project(dissolved, true));
    var result = new ArrayList<MeasuredPolygon>();
    for (var part : polygons(buffer(dissolved, -200 * k, 4))) {
      if (area(part) / (k*k) < 13.72e6) continue;
      var holes = new ArrayList<LinearRing>();
      for (int i = 0; i < part.getNumInteriorRing(); i++) {
        var ring = (LinearRing) part.getInteriorRingN(i);
        if (area(factory.createPolygon(ring)) / (k*k) >= 13.72e6) holes.add(ring);
      }
      var filled = factory.createPolygon((LinearRing) part.getExteriorRing(), holes.toArray(LinearRing[]::new));
      Geometry smooth = simplify(buffer(buffer(buffer(filled,150*k,8),-300*k,8),150*k,8),50*k);
      for (var polygon : polygons(checked(smooth))) {
        double measured=area(polygon);
        if (measured/(k*k)>=13.72e6) result.add(new MeasuredPolygon(polygon,measured));
      }
    }
    return result;
  }

  public double screenArea(Geometry geometry) throws Exception {
    return area(project(intersection(geometry, factory.toGeometry(new Envelope(-180,180,-LAT_LIMIT,LAT_LIMIT))), false));
  }

  public List<Polygon> subdivide(Geometry geometry, int limit) throws Exception {
    var result = new ArrayList<Polygon>();
    var queue = new ArrayDeque<Polygon>(polygons(geometry));
    while (!queue.isEmpty()) {
      Polygon part = queue.removeFirst();
      if (part.getNumPoints() <= limit) { result.add(part); continue; }
      var e = part.getEnvelopeInternal();
      double middle = e.getWidth() >= e.getHeight() ? (e.getMinX()+e.getMaxX())/2 : (e.getMinY()+e.getMaxY())/2;
      var first = new Envelope(e); var second = new Envelope(e);
      if (e.getWidth() >= e.getHeight()) {
        first = new Envelope(e.getMinX(),middle,e.getMinY(),e.getMaxY()); second = new Envelope(middle,e.getMaxX(),e.getMinY(),e.getMaxY());
      } else {
        first = new Envelope(e.getMinX(),e.getMaxX(),e.getMinY(),middle); second = new Envelope(e.getMinX(),e.getMaxX(),middle,e.getMaxY());
      }
      var children = new ArrayList<Polygon>();
      for (var box : List.of(first,second)) {
        Geometry child = intersection(part, factory.toGeometry(box));
        if (child.equalsTopo(part)) throw new IOException("Bathymetry subdivision cannot make progress");
        children.addAll(polygons(child));
      }
      // Depth-first order matches the original recursive first-box then second-box traversal.
      for (int i = children.size()-1; i >= 0; i--) queue.addFirst(children.get(i));
    }
    return result;
  }
}
