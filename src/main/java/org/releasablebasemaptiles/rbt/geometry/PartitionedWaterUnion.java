package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;

/** Fixed-grid spatial overlay followed by a coverage dissolve of the disjoint pieces. */
final class PartitionedWaterUnion {
  private static final int TARGET_VERTICES = 500_000;
  private static final double GRID = GeosKernel.WATER_GRID;
  private static final MemoryLayout[] TWO_POINTERS = {ADDRESS, ADDRESS};
  private final GeosKernel geos;
  private final MemorySegment context;
  private final int targetVertices;
  private final WaterPartitionSeams seams = new WaterPartitionSeams();
  private int leaves;

  PartitionedWaterUnion(GeosKernel geos, MemorySegment context) {
    this(geos, context, TARGET_VERTICES);
  }

  PartitionedWaterUnion(GeosKernel geos, MemorySegment context, int targetVertices) {
    this.geos = geos;
    this.context = context;
    this.targetVertices = targetVertices;
  }

  record Result(MemorySegment geometry, int leaves) {}
  private record Box(double west, double south, double east, double north) {
    Box union(Box other) {
      return new Box(Math.min(west, other.west), Math.min(south, other.south),
        Math.max(east, other.east), Math.max(north, other.north));
    }
  }
  private record Member(MemorySegment geometry, Box bounds, int vertices) {}

  /** Takes ownership of the reduced component and frees it before dissolving the pieces. */
  Result run(MemorySegment group) throws Exception {
    var pieces = new ArrayList<MemorySegment>();
    MemorySegment coverage = MemorySegment.NULL, dissolved = MemorySegment.NULL;
    try {
      try {
        var members = new ArrayList<Member>();
        for (int index = 0, count = count(group); index < count; index++) {
          var shape = child(group, index);
          if (!geos.flag("GEOSisEmpty_r", context, shape)) members.add(member(shape));
        }
        split(members, pieces);
      } finally { geos.destroy(context, group); }
      seams.node(geos,context,pieces);
      // Adjacent rectangles can meet at a T-junction. The robust overlay nodes
      // those edges if the fast coverage dissolve cannot form a valid polygon.
      double pieceArea = 0;
      for (var piece : pieces) pieceArea += area(piece);
      coverage = geos.collection(context, pieces);
      pieces.clear();
      try {
        dissolved = geos.pointer("GEOSCoverageUnion_r", TWO_POINTERS, context, coverage);
        if (qualified(dissolved, pieceArea)) {
          var result = dissolved;
          dissolved = MemorySegment.NULL;
          return new Result(result, leaves);
        }
      } catch (GeosKernel.OperationFailure failure) {
        System.err.println("Water coverage dissolve will retry with a noded overlay: " + failure.getMessage());
      }
      geos.destroy(context, dissolved);
      dissolved = MemorySegment.NULL;
      dissolved = geos.robustWaterUnion(context, coverage);
      if (!qualified(dissolved, pieceArea)) throw new IOException("Water partition dissolve changed coverage or produced invalid polygons");
      var result = dissolved;
      dissolved = MemorySegment.NULL;
      return new Result(result, leaves);
    } finally {
      geos.destroy(context, dissolved);
      geos.destroy(context, coverage);
      destroy(pieces);
    }
  }

  private void split(List<Member> members, List<MemorySegment> pieces) throws Exception {
    if (members.isEmpty()) return;
    long vertices = members.stream().mapToLong(Member::vertices).sum();
    if (vertices <= targetVertices || members.size() == 1) {
      var clones = new ArrayList<MemorySegment>();
      MemorySegment group = MemorySegment.NULL;
      try {
        for (var shape : members) clones.add(clone(shape.geometry));
        group = geos.collection(context, clones);
        clones.clear();
        pieces.add(geos.apply(context, group, "water"));
        leaves++;
        return;
      } catch (GeosKernel.OperationFailure failure) {
        if (!failure.recoverableFixedWaterUnion()) throw failure;
        // A dense local arrangement can exceed the budget even with fewer vertices.
      } finally {
        geos.destroy(context, group);
        destroy(clones);
      }
    }
    Box area = members.getFirst().bounds;
    for (int index = 1; index < members.size(); index++) area = area.union(members.get(index).bounds);
    boolean vertical = area.east-area.west >= area.north-area.south;
    double low = vertical ? area.west : area.south, high = vertical ? area.east : area.north;
    double cut = Math.rint((low+(high-low)*.5)/GRID)*GRID;
    if (!(cut > low && cut < high)) throw new IOException("Water overlay cannot subdivide beyond its fixed grid");
    seams.cut(vertical,cut);
    Box first = vertical ? new Box(area.west,area.south,cut,area.north) : new Box(area.west,area.south,area.east,cut);
    Box second = vertical ? new Box(cut,area.south,area.east,area.north) : new Box(area.west,cut,area.east,area.north);
    part(members, first, vertical, cut, true, pieces);
    part(members, second, vertical, cut, false, pieces);
  }

  private void part(List<Member> members, Box box, boolean vertical, double cut, boolean first,
      List<MemorySegment> pieces) throws Exception {
    var selected = new ArrayList<Member>();
    var owned = new ArrayList<MemorySegment>();
    MemorySegment rectangle = geos.pointer("GEOSGeom_createRectangle_r",
      new MemoryLayout[]{ADDRESS,JAVA_DOUBLE,JAVA_DOUBLE,JAVA_DOUBLE,JAVA_DOUBLE},
      context, box.west, box.south, box.east, box.north);
    try {
      for (var shape : members) {
        double low = vertical ? shape.bounds.west : shape.bounds.south;
        double high = vertical ? shape.bounds.east : shape.bounds.north;
        if (first ? low >= cut : high <= cut) continue;
        if (first ? high <= cut : low >= cut) selected.add(shape);
        else {
          var clipped = geos.pointer("GEOSIntersectionPrec_r", new MemoryLayout[]{ADDRESS,ADDRESS,ADDRESS,JAVA_DOUBLE},
            context, shape.geometry, rectangle, GRID);
          try { selectPolygons(clipped, selected, owned); }
          finally { geos.destroy(context, clipped); }
        }
      }
      split(selected, pieces);
    } finally {
      geos.destroy(context, rectangle);
      destroy(owned);
    }
  }

  private void selectPolygons(MemorySegment geometry, List<Member> selected, List<MemorySegment> owned) throws Exception {
    if (geos.flag("GEOSisEmpty_r", context, geometry)) return;
    int kind = geos.kind(context, geometry);
    if (kind == 3 || kind == 6) {
      var copy = clone(geometry);
      owned.add(copy);
      selected.add(member(copy));
    } else if (kind == 7) {
      for (int index=0, size=count(geometry); index<size; index++) selectPolygons(child(geometry,index),selected,owned);
    }
  }

  private Member member(MemorySegment shape) throws Exception {
    try (var arena = Arena.ofConfined()) {
      var west=arena.allocate(JAVA_DOUBLE); var south=arena.allocate(JAVA_DOUBLE);
      var east=arena.allocate(JAVA_DOUBLE); var north=arena.allocate(JAVA_DOUBLE);
      if ((int)geos.invoke("GEOSGeom_getExtent_r", JAVA_INT,
          new MemoryLayout[]{ADDRESS,ADDRESS,ADDRESS,ADDRESS,ADDRESS,ADDRESS}, context,shape,west,south,east,north)!=1)
        throw new IOException("Cannot locate water geometry for spatial subdivision");
      return new Member(shape,new Box(west.get(JAVA_DOUBLE,0),south.get(JAVA_DOUBLE,0),east.get(JAVA_DOUBLE,0),
          north.get(JAVA_DOUBLE,0)),geos.points(context,shape));
    }
  }

  private boolean qualified(MemorySegment result, double expected) throws Exception {
    int kind=geos.kind(context,result);
    return (kind==3 || kind==6) && geos.flag("GEOSisValid_r",context,result)
      && Math.abs(area(result)-expected)<=Math.max(GRID*GRID,expected*1e-9);
  }

  private double area(MemorySegment shape) throws Exception {
    try (var arena=Arena.ofConfined()) {
      var output=arena.allocate(JAVA_DOUBLE);
      if ((int)geos.invoke("GEOSArea_r",JAVA_INT,new MemoryLayout[]{ADDRESS,ADDRESS,ADDRESS},context,shape,output)!=1)
        throw new IOException("Cannot measure water coverage");
      return output.get(JAVA_DOUBLE,0);
    }
  }

  private int count(MemorySegment shape) throws Exception {
    return (int)geos.invoke("GEOSGetNumGeometries_r",JAVA_INT,TWO_POINTERS,context,shape);
  }
  private MemorySegment child(MemorySegment shape,int index) throws Exception {
    return geos.pointer("GEOSGetGeometryN_r",new MemoryLayout[]{ADDRESS,ADDRESS,JAVA_INT},context,shape,index);
  }
  private MemorySegment clone(MemorySegment shape) throws Exception {
    return geos.pointer("GEOSGeom_clone_r",TWO_POINTERS,context,shape);
  }
  private void destroy(List<MemorySegment> shapes) throws Exception {
    for (var shape : shapes) geos.destroy(context,shape);
  }
}
