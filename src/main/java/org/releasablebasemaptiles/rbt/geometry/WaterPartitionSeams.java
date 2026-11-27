package org.releasablebasemaptiles.rbt.geometry;

import java.lang.foreign.MemorySegment;
import java.util.List;
import java.util.HashMap;
import java.util.NavigableSet;
import java.util.TreeSet;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.util.GeometryEditor;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

/** Inserts shared endpoints on artificial cut edges without moving the original coordinates. */
final class WaterPartitionSeams {
  private static final double SCALE = 1_000_000d;
  private final HashMap<Long,NavigableSet<Long>> vertical = new HashMap<>();
  private final HashMap<Long,NavigableSet<Long>> horizontal = new HashMap<>();

  void cut(boolean isVertical, double coordinate) {
    (isVertical ? vertical : horizontal).computeIfAbsent(grid(coordinate), ignored -> new TreeSet<>());
  }

  void node(GeosKernel geos, MemorySegment context, List<MemorySegment> pieces) throws Exception {
    var decoder = new WKBReader();
    var encoder = new WKBWriter();
    for (var piece : pieces) {
      decoder.read(geos.write(context,piece,256*1024*1024)).apply(new CoordinateSequenceFilter() {
        @Override public void filter(CoordinateSequence points, int index) {
          long x = grid(points.getX(index)), y = grid(points.getY(index));
          var onVertical = vertical.get(x);
          var onHorizontal = horizontal.get(y);
          if (onVertical != null) onVertical.add(y);
          if (onHorizontal != null) onHorizontal.add(x);
        }
        @Override public boolean isDone() { return false; }
        @Override public boolean isGeometryChanged() { return false; }
      });
    }
    for (int index=0; index<pieces.size(); index++) {
      var original = pieces.get(index);
      var geometry = decoder.read(geos.write(context,original,256*1024*1024));
      boolean[] changed = {false};
      var edited = new GeometryEditor(geometry.getFactory()).edit(geometry,new GeometryEditor.CoordinateSequenceOperation() {
        @Override public CoordinateSequence edit(CoordinateSequence points, Geometry owner) {
          var result = nodeRing(points, owner);
          changed[0] |= result != points;
          return result;
        }
      });
      if (!changed[0]) continue;
      var noded = geos.read(context,encoder.write(edited));
      pieces.set(index,noded);
      geos.destroy(context,original);
    }
  }

  private CoordinateSequence nodeRing(CoordinateSequence points, Geometry owner) {
    int inserted = 0;
    boolean normalize = false;
    for (int index=0; index<points.size(); index++) {
      double x=points.getX(index), y=points.getY(index);
      long xx=grid(x), yy=grid(y);
      if (vertical.containsKey(xx) || horizontal.containsKey(yy)) normalize |= x!=xx/SCALE || y!=yy/SCALE;
    }
    for (int index=1; index<points.size(); index++) {
      var additions = additions(points,index);
      if (additions != null) inserted = Math.addExact(inserted,additions.size());
    }
    if (inserted == 0 && !normalize) return points;
    var result=owner.getFactory().getCoordinateSequenceFactory().create(Math.addExact(points.size(),inserted),2);
    int cursor=0;
    for (int index=0; index<points.size(); index++) {
      if (index > 0) {
        var additions = additions(points,index);
        if (additions != null) {
          boolean isVertical = grid(points.getX(index-1)) == grid(points.getX(index));
          for (long coordinate : additions) {
            result.setOrdinate(cursor,0,(isVertical ? grid(points.getX(index)) : coordinate)/SCALE);
            result.setOrdinate(cursor++,1,(isVertical ? coordinate : grid(points.getY(index)))/SCALE);
          }
        }
      }
      double x=points.getX(index), y=points.getY(index);
      long xx=grid(x), yy=grid(y);
      boolean seam=vertical.containsKey(xx) || horizontal.containsKey(yy);
      result.setOrdinate(cursor,0,seam ? xx/SCALE : x);
      result.setOrdinate(cursor++,1,seam ? yy/SCALE : y);
    }
    return result;
  }

  private NavigableSet<Long> additions(CoordinateSequence points,int index) {
    double x = points.getX(index), y = points.getY(index);
    double previousX = points.getX(index-1), previousY = points.getY(index-1);
    // GEOS coordinates on the same grid line can differ by a few floating-point ULPs.
    if (grid(x) == grid(previousX)) return between(vertical.get(grid(x)),grid(previousY),grid(y));
    if (grid(y) == grid(previousY)) return between(horizontal.get(grid(y)),grid(previousX),grid(x));
    return null;
  }

  private static NavigableSet<Long> between(NavigableSet<Long> values,long start,long end) {
    if (values == null || start == end) return null;
    return start < end ? values.subSet(start,false,end,false) : values.subSet(end,false,start,false).descendingSet();
  }

  private static long grid(double coordinate) { return Math.round(coordinate*SCALE); }
}
