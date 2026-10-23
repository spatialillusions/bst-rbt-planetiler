package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayList;
import org.locationtech.jts.geom.*;

/** Two-dimensional Visvalingam-Whyatt effective-area ranking with bounded indexed storage.
 * Independent Java implementation; original PostGIS query results are the test oracle.
 * Polygon shells retain three vertex slots plus closure; collapsed holes are omitted.
 */
public final class EffectiveAreaSimplifier {
  private EffectiveAreaSimplifier() {}
  public static Geometry simplify(Geometry input,double areaTolerance) {
    if(!Double.isFinite(areaTolerance)||areaTolerance<0||areaTolerance>=Float.MAX_VALUE)throw new IllegalArgumentException("Expected finite nonnegative effective-area tolerance below float maximum");
    if(input.getNumPoints()>2_000_000)throw new IllegalArgumentException("Effective-area input exceeds two-million-coordinate budget");
    for(var coordinate:input.getCoordinates())if(!Double.isFinite(coordinate.x)||!Double.isFinite(coordinate.y)||!Double.isNaN(coordinate.getZ()))throw new IllegalArgumentException("Effective-area pilot requires finite 2D coordinates");
    return transform(input,areaTolerance);
  }
  private static Geometry transform(Geometry input,double tolerance) {
    var factory=input.getFactory();Geometry result;
    if(input.isEmpty()||input instanceof Puntal)return input.copy();
    if(input instanceof Polygon polygon) {
      var shell=factory.createLinearRing(sequence(polygon.getExteriorRing().getCoordinateSequence(),4,tolerance));
      var holes=new ArrayList<LinearRing>();
      for(int i=0;i<polygon.getNumInteriorRing();i++) {
        var coordinates=sequence(polygon.getInteriorRingN(i).getCoordinateSequence(),2,tolerance);
        if(coordinates.length>=4)holes.add(factory.createLinearRing(coordinates));
      }
      result=factory.createPolygon(shell,holes.toArray(LinearRing[]::new));
    } else if(input instanceof LineString line)result=factory.createLineString(sequence(line.getCoordinateSequence(),2,tolerance));
    else if(input instanceof MultiPolygon) {
      var parts=new Polygon[input.getNumGeometries()];for(int i=0;i<parts.length;i++)parts[i]=(Polygon)transform(input.getGeometryN(i),tolerance);
      result=factory.createMultiPolygon(parts);
    } else if(input instanceof MultiLineString) {
      var parts=new LineString[input.getNumGeometries()];for(int i=0;i<parts.length;i++)parts[i]=(LineString)transform(input.getGeometryN(i),tolerance);
      result=factory.createMultiLineString(parts);
    } else if(input instanceof GeometryCollection) {
      var parts=new Geometry[input.getNumGeometries()];for(int i=0;i<parts.length;i++)parts[i]=transform(input.getGeometryN(i),tolerance);
      result=factory.createGeometryCollection(parts);
    } else throw new IllegalArgumentException("Unsupported effective-area geometry "+input.getGeometryType());
    result.setSRID(input.getSRID());return result;
  }
  private static Coordinate[] sequence(CoordinateSequence source,int minimum,double tolerance) {
    if(source.size()<=minimum)return CoordinateArrays.copyDeep(source.toCoordinateArray());
    var queue=new Ranking(source);int remaining=source.size();
    while(remaining>minimum && queue.priority[queue.heap[0]]<tolerance) {
      int vertex=queue.poll(),left=queue.previous[vertex],right=queue.next[vertex];double effective=queue.priority[vertex];
      queue.removed[vertex]=true;queue.next[left]=right;queue.previous[right]=left;remaining--;
      if(left>0)queue.refresh(left,effective);
      if(right<source.size()-1)queue.refresh(right,effective);
    }
    var result=new Coordinate[remaining];int index=0;
    for(int i=0;i<source.size();i++)if(!queue.removed[i])result[index++]=source.getCoordinateCopy(i);
    return result;
  }
  private static final class Ranking {
    final CoordinateSequence source;
    final int[] previous,next,heap,position;
    final double[] priority;
    final boolean[] removed;
    int size;
    Ranking(CoordinateSequence source) {
      this.source=source;size=source.size();previous=new int[size];next=new int[size];heap=new int[size];position=new int[size];priority=new double[size];removed=new boolean[size];
      for(int i=0;i<size;i++){previous[i]=Math.max(0,i-1);next[i]=Math.min(size-1,i+1);heap[i]=i;}
      priority[0]=priority[size-1]=Float.MAX_VALUE;
      for(int i=1;i<size-1;i++)priority[i]=triangle(i);
      // Stable initial sorting gives explicit original-index order for equal priorities.
      int[] temporary=new int[size];
      for(int width=1;width<size;width*=2) {
        for(int start=0;start<size;start+=2*width) {
          int middle=Math.min(start+width,size),end=Math.min(start+2*width,size),a=start,b=middle;
          for(int out=start;out<end;out++)temporary[out]=b>=end||a<middle&&priority[heap[a]]<=priority[heap[b]]?heap[a++]:heap[b++];
        }
        System.arraycopy(temporary,0,heap,0,size);
      }
      for(int i=0;i<size;i++)position[heap[i]]=i;
    }
    double triangle(int index) {
      int a=previous[index],c=next[index];
      double value=Math.abs(.5*((source.getX(a)-source.getX(index))*(source.getY(c)-source.getY(index))-(source.getY(a)-source.getY(index))*(source.getX(c)-source.getX(index))));
      if(!Double.isFinite(value)||value>=Float.MAX_VALUE)throw new IllegalArgumentException("Effective-area triangle exceeds the supported finite area range");
      return value;
    }
    void swap(int a,int b) {int value=heap[a];heap[a]=heap[b];heap[b]=value;position[heap[a]]=a;position[heap[b]]=b;}
    void bubbleUp(int index) {while(index>0){int parent=(index-1)/2;if(!(priority[heap[index]]<priority[heap[parent]]))break;swap(index,parent);index=parent;}}
    void sink(int index) {while(index*2+1<size){int child=index*2+1;if(child+1<size&&priority[heap[child+1]]<priority[heap[child]])child++;if(!(priority[heap[child]]<priority[heap[index]]))break;swap(index,child);index=child;}}
    int poll() {int result=heap[0];int last=heap[--size];if(size>0){heap[0]=last;position[last]=0;sink(0);}return result;}
    void refresh(int vertex,double floor) {
      priority[vertex]=Math.max(triangle(vertex),floor);int index=position[vertex];
      if(index>0&&priority[vertex]<priority[heap[(index-1)/2]])bubbleUp(index);else sink(index);
    }
  }
}
