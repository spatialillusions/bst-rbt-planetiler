package org.releasablebasemaptiles.rbt;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.util.GeometryEditor;

/** Canonical integer shared nodes before any tile-specific clipping. */
final class GebcoTileLattice {
  private GebcoTileLattice() {}
  private record Point(long x,long y) {}
  private record Crossing(double t,Point point) {}
  private static final long TILE=4096, BUFFER=80;
  private static final class WorldCoordinates extends GeometryEditor.CoordinateOperation {
    private final long units;
    private WorldCoordinates(long units) { this.units=units; }
    @Override public Coordinate[] edit(Coordinate[] coordinates,Geometry parent) {
      return nodeCoordinates(coordinates,units,parent instanceof LinearRing);
    }
  }

  static Geometry node(Geometry world,int zoom) {
    if(zoom<0||zoom>8)throw new IllegalArgumentException("GEBCO lattice zoom must be 0..8");
    long units=TILE<<zoom;
    return new GeometryEditor(world.getFactory()).edit(world,new WorldCoordinates(units));
  }

  private static Point snap(Coordinate coordinate,long units) {
    return new Point((long)Math.floor(coordinate.x*units+.5),(long)Math.floor(coordinate.y*units+.5));
  }
  private static void append(List<Point> output,Point point) {
    if(output.isEmpty()||!output.getLast().equals(point))output.add(point);
  }
  // Sign-normalized nearest-integer rounding, ties toward positive infinity.
  // Products fit in long for the bounded z0–8 geographic source domain.
  static long interpolate(long start,long delta,long offset,long divisor) {
    long numerator=Math.addExact(Math.multiplyExact(start,divisor),Math.multiplyExact(delta,offset));
    if(divisor<0) { numerator=-numerator; divisor=-divisor; }
    return Math.floorDiv(Math.addExact(Math.multiplyExact(2,numerator),divisor),Math.multiplyExact(2,divisor));
  }

  private static void crossings(Point a,Point b,boolean vertical,List<Crossing> output) {
    long start=vertical?a.x():a.y(),end=vertical?b.x():b.y(),delta=end-start;
    if(delta==0)return; // A segment on a plane already has canonical endpoints.
    long low=Math.min(start,end),high=Math.max(start,end);
    for(long k=Math.floorDiv(low,TILE)-1;k<=Math.floorDiv(high,TILE)+1;k++)
      for(long offset:new long[]{-BUFFER,0,BUFFER}) {
        long plane=k*TILE+offset;
        if(plane<=low||plane>=high)continue;
        long other=vertical?interpolate(a.y(),b.y()-a.y(),plane-start,delta):
          interpolate(a.x(),b.x()-a.x(),plane-start,delta);
        output.add(new Crossing((plane-start)/(double)delta,vertical?new Point(plane,other):new Point(other,plane)));
      }
  }

  static Coordinate[] nodeCoordinates(Coordinate[] coordinates,long units,boolean ring) {
    if(coordinates.length==0)return coordinates;
    var output=new ArrayList<Point>();
    Point previous=snap(coordinates[0],units);append(output,previous);
    for(int i=1;i<coordinates.length;i++) {
      Point next=snap(coordinates[i],units);
      var crossings=new ArrayList<Crossing>();
      crossings(previous,next,true,crossings);crossings(previous,next,false,crossings);
      crossings.sort(Comparator.comparingDouble(Crossing::t));
      for(var crossing:crossings)append(output,crossing.point());
      append(output,next);previous=next;
    }
    if(ring) {
      if(!output.getLast().equals(output.getFirst()))append(output,output.getFirst());
      if(output.stream().distinct().count()<3)return new Coordinate[0];
    }
    return output.stream().map(point->new Coordinate(point.x()/(double)units,point.y()/(double)units)).toArray(Coordinate[]::new);
  }
}
