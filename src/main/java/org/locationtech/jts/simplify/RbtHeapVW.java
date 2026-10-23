package org.locationtech.jts.simplify;

import java.util.Arrays;
import org.locationtech.jts.geom.*;

/** Indexed minimum-area queue with the pinned JTS VW removal/tie policy.
 * This package location allows reuse of JTS's unchanged package-private geometry
 * transformer: ring collapse, component handling and coordinate factories stay
 * with the pinned library. This is a local adapter, not a JTS library upgrade.
 */
public final class RbtHeapVW {
  private RbtHeapVW() {}
  public static final int MAXIMUM_COORDINATES = 2_000_000;

  /** Same raw geometry stage as VWSimplifier with ensure-valid disabled. */
  public static Geometry simplifyRaw(Geometry input, double tolerance) {
    if (!Double.isFinite(tolerance*tolerance) || tolerance < 0) throw new IllegalArgumentException("Expected finite nonnegative VW tolerance and squared threshold");
    if (input.isEmpty()) return input.copy();
    return new VWSimplifier.VWTransformer(false,tolerance) {
      @Override protected CoordinateSequence transformCoordinates(CoordinateSequence coordinates, Geometry parent) {
        return factory.getCoordinateSequenceFactory().create(simplifyLine(coordinates.toCoordinateArray(),tolerance));
      }
    }.transform(input);
  }

  /** Preserve both endpoints, earliest surviving original index on equal areas,
   * strict area &lt; tolerance squared, ordinary Triangle.area arithmetic and
   * consecutive duplicate removal. No effective-area monotonicity is added.
   */
  public static Coordinate[] simplifyLine(Coordinate[] coordinates, double tolerance) {
    if (!Double.isFinite(tolerance*tolerance) || tolerance < 0) throw new IllegalArgumentException("Expected finite nonnegative VW tolerance and squared threshold");
    if (coordinates.length > MAXIMUM_COORDINATES) throw new IllegalArgumentException("VW sequence exceeds two-million-coordinate budget");
    if (coordinates.length == 0) return new Coordinate[0];
    var queue = new Queue(coordinates);
    double threshold=tolerance*tolerance;
    while (queue.size>0 && queue.area[queue.heap[0]]<threshold) queue.removeVertex(queue.heap[0]);
    var output = new CoordinateList();
    for (int index=0;index>=0;index=queue.next[index]) output.add(coordinates[index],false);
    var points=output.toCoordinateArray();
    if (points.length<2) return new Coordinate[]{points[0].copy(),points[0].copy()};
    return CoordinateArrays.copyDeep(points);
  }

  private static final class Queue {
    final Coordinate[] points;
    final int[] previous,next,heap,position;
    final double[] area;
    int size;
    Queue(Coordinate[] points) {
      this.points=points;int n=points.length;
      previous=new int[n];next=new int[n];heap=new int[n];position=new int[n];area=new double[n];
      Arrays.fill(position,-1);
      for(int i=0;i<n;i++){previous[i]=i-1;next[i]=i+1<n?i+1:-1;area[i]=Double.MAX_VALUE;}
      for(int i=1;i<n-1;i++){area[i]=compute(i);if(area[i]<Double.MAX_VALUE){heap[size]=i;position[i]=size++;}}
      for(int i=size/2-1;i>=0;i--)down(i);
    }
    double compute(int vertex) {
      return previous[vertex]<0 || next[vertex]<0 ? Double.MAX_VALUE : Math.abs(Triangle.area(points[previous[vertex]],points[vertex],points[next[vertex]]));
    }
    boolean before(int a,int b) { return area[a]<area[b] || area[a]==area[b] && a<b; }
    void swap(int a,int b) { int x=heap[a];heap[a]=heap[b];heap[b]=x;position[heap[a]]=a;position[heap[b]]=b; }
    int up(int index) {
      while(index>0){int parent=(index-1)/2;if(!before(heap[index],heap[parent]))break;swap(index,parent);index=parent;}
      return index;
    }
    void down(int index) {
      while(index*2+1<size){int child=index*2+1;if(child+1<size && before(heap[child+1],heap[child]))child++;if(!before(heap[child],heap[index]))break;swap(index,child);index=child;}
    }
    void removeQueue(int vertex) {
      int index=position[vertex];if(index<0)return;
      int replacement=heap[--size];position[vertex]=-1;
      if(index<size){heap[index]=replacement;position[replacement]=index;down(up(index));}
    }
    void update(int vertex) {
      if(vertex<0)return;area[vertex]=compute(vertex);
      if(!(area[vertex]<Double.MAX_VALUE)){removeQueue(vertex);return;}
      int index=position[vertex];
      if(index<0){index=size++;heap[index]=vertex;position[vertex]=index;}
      down(up(index));
    }
    void removeVertex(int vertex) {
      removeQueue(vertex);int a=previous[vertex],b=next[vertex];
      if(a>=0)next[a]=b;if(b>=0)previous[b]=a;
      update(a);update(b);
    }
  }
}
