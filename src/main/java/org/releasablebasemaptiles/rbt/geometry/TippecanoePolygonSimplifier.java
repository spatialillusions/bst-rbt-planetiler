/*
 * Adapted from felt/tippecanoe clip.cpp at 4f2621186acfec33b63ddf636f665623c0fef2dd.
 * Copyright (c) 2022, Protomaps LLC
 * Copyright (c) 2014, Mapbox Inc. All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without modification,
 * are permitted provided that the following conditions are met:
 * - Redistributions of source code must retain the above copyright notice,
 *   this list of conditions and the following disclaimer.
 * - Redistributions in binary form must reproduce the above copyright notice,
 *   this list of conditions and the following disclaimer in the documentation
 *   and/or other materials provided with the distribution.
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL
 * DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR
 * SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER
 * CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY,
 * OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE
 * OF THIS SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayList;
import org.locationtech.jts.geom.*;

/** Optional integer-world polygon simplification with protected tile crossings.
 * Adapted from the BSD-licensed Tippecanoe clip.cpp/geometry.cpp at
 * 4f2621186acfec33b63ddf636f665623c0fef2dd; see the retained copyright below.
 */
public final class TippecanoePolygonSimplifier {
  private TippecanoePolygonSimplifier() {}
  private record Vertex(long x,long y,boolean necessary) {}
  public static Geometry simplify(Geometry geometry,int zoom,double tolerance) {
    if(zoom<4||zoom>12||!Double.isFinite(tolerance)||tolerance<0)throw new IllegalArgumentException("Unsupported polygon simplification zoom/tolerance");
    if(geometry.getNumPoints()>2_000_000)throw new IllegalArgumentException("Polygon simplification exceeds coordinate budget");
    double factor=Math.scalb(1d,24-zoom);long extent=1L<<(32-zoom);
    return transform(geometry,ring->simplifyRing(ring,factor,extent,tolerance*factor));
  }
  @FunctionalInterface private interface RingTransform { Coordinate[] apply(Coordinate[] ring); }
  private static Geometry transform(Geometry input,RingTransform operation) {
    var factory=input.getFactory();Geometry output;
    if(input.isEmpty())return input.copy();
    if(input instanceof Polygon polygon) {
      var shell=factory.createLinearRing(operation.apply(polygon.getExteriorRing().getCoordinates()));
      var holes=new LinearRing[polygon.getNumInteriorRing()];
      for(int i=0;i<holes.length;i++)holes[i]=factory.createLinearRing(operation.apply(polygon.getInteriorRingN(i).getCoordinates()));
      output=factory.createPolygon(shell,holes);
    } else if(input instanceof MultiPolygon) {
      var polygons=new Polygon[input.getNumGeometries()];for(int i=0;i<polygons.length;i++)polygons[i]=(Polygon)transform(input.getGeometryN(i),operation);
      output=factory.createMultiPolygon(polygons);
    } else return input.copy();
    output.setSRID(input.getSRID());return output;
  }
  private static long round(double value) {
    if(!Double.isFinite(value)||Math.abs(value)>1L<<29)throw new IllegalArgumentException("Clipped polygon coordinate exceeds bounded world32 range");
    return (long)(value<0?Math.ceil(value-.5):Math.floor(value+.5));
  }
  private static int code(long x,long y,long extent) {return (x<0?1:x>extent?2:0)|(y<0?4:y>extent?8:0);}
  private static void crossings(Vertex a,Vertex b,long extent,ArrayList<Vertex> points) {
    long x0=a.x,y0=a.y,x1=b.x,y1=b.y;int first=code(x0,y0,extent),last=code(x1,y1,extent);boolean changed=false;
    while(true) {
      if((first|last)==0) {
        if(changed) {
          if(x0!=a.x||y0!=a.y)points.add(new Vertex(x0,y0,true));
          if(x1!=b.x||y1!=b.y)points.add(new Vertex(x1,y1,true));
        }
        return;
      }
      if((first&last)!=0)return;
      int outside=first!=0?first:last;long x,y;
      // Integer division deliberately truncates toward zero, as in the native clipper.
      if((outside&8)!=0){x=x0+(x1-x0)*(extent-y0)/(y1-y0);y=extent;}
      else if((outside&4)!=0){x=x0+(x1-x0)*(-y0)/(y1-y0);y=0;}
      else if((outside&2)!=0){y=y0+(y1-y0)*(extent-x0)/(x1-x0);x=extent;}
      else {y=y0+(y1-y0)*(-x0)/(x1-x0);x=0;}
      if(outside==first){x0=x;y0=y;first=code(x,y,extent);}else{x1=x;y1=y;last=code(x,y,extent);}changed=true;
    }
  }
  private static boolean less(Vertex a,Vertex b) {return a.y<b.y||a.y==b.y&&a.x<b.x;}
  private static double distance(Vertex point,Vertex a,Vertex b) {
    long dx=b.x-a.x,dy=b.y-a.y;
    double denominator=((dx/4)*(dx/8)+(dy/4)*(dy/8))*32d;
    double u=denominator==0?0:(((point.x-a.x)/4)*(dx/8)+((point.y-a.y)/4)*(dy/8))*32d/denominator;
    u=Math.max(0,Math.min(1,u));double x=a.x+u*dx-point.x,y=a.y+u*dy-point.y;
    return Math.floor(Math.sqrt(x*x+y*y)*16+.5)/16;
  }
  private static Coordinate[] simplifyRing(Coordinate[] input,double factor,long extent,double tolerance) {
    var points=new ArrayList<Vertex>();Vertex previous=null;
    for(var coordinate:input) {
      var point=new Vertex(round(coordinate.x*factor),round(coordinate.y*factor),false);
      if(previous!=null)crossings(previous,point,extent,points);
      points.add(point);previous=point;
    }
    if(points.size()>4_000_000)throw new IllegalArgumentException("Protected polygon exceeds coordinate budget");
    boolean[] keep=new boolean[points.size()];keep[0]=keep[keep.length-1]=true;
    // Primitive stack bounds memory even for pathological rings; each interval is split at most once.
    int[] stack=new int[points.size()*2];int top=0,previousIndex=0,kept=2;
    for(int i=1;i<points.size();i++)if(points.get(i).necessary||i==points.size()-1) {
      keep[i]=true;stack[top++]=previousIndex;stack[top++]=i;previousIndex=i;
    }
    while(top>0) {
      int end=stack[--top],start=stack[--top],farthest=-1;double maximum=-1;boolean forward=less(points.get(start),points.get(end));
      Vertex a=points.get(forward?start:end),b=points.get(forward?end:start);
      for(int i=start+1;i<end;i++) {
        double value=distance(points.get(i),a,b);
        if((value>tolerance||kept<4)&&(value>maximum||value==maximum&&less(points.get(i),points.get(farthest)))){maximum=value;farthest=i;}
      }
      if(farthest>=0) {
        keep[farthest]=true;kept++;
        if(forward) {
          if(farthest-start>1){stack[top++]=start;stack[top++]=farthest;}
          if(end-farthest>1){stack[top++]=farthest;stack[top++]=end;}
        } else {
          if(end-farthest>1){stack[top++]=farthest;stack[top++]=end;}
          if(farthest-start>1){stack[top++]=start;stack[top++]=farthest;}
        }
      }
    }
    var result=new ArrayList<Coordinate>();for(int i=0;i<keep.length;i++)if(keep[i])result.add(new Coordinate(points.get(i).x/factor,points.get(i).y/factor));
    return result.toArray(Coordinate[]::new);
  }
  /** Remove only exact between-neighbour collinear points on the already rounded tile grid. */
  public static Geometry cleanGrid(Geometry geometry) {
    return transform(geometry,ring->{
      var points=new ArrayList<Coordinate>();for(int i=0;i<ring.length-1;i++)if(points.isEmpty()||!points.getLast().equals2D(ring[i]))points.add(ring[i].copy());
      if(points.size()<3)return ring;
      int size=points.size(),remaining=size;int[] previous=new int[size],next=new int[size];boolean[] removed=new boolean[size],queued=new boolean[size];
      var queue=new java.util.ArrayDeque<Integer>();
      for(int i=0;i<size;i++){previous[i]=(i+size-1)%size;next[i]=(i+1)%size;queue.add(i);queued[i]=true;}
      while(!queue.isEmpty()&&remaining>3) {
        int index=queue.remove();queued[index]=false;if(removed[index])continue;
        int left=previous[index],right=next[index];var a=points.get(left);var b=points.get(index);var c=points.get(right);
        if((b.x-a.x)*(c.y-b.y)==(b.y-a.y)*(c.x-b.x)&&(b.x-a.x)*(c.x-b.x)+(b.y-a.y)*(c.y-b.y)>=0) {
          removed[index]=true;remaining--;next[left]=right;previous[right]=left;
          if(!queued[left]){queue.add(left);queued[left]=true;}if(!queued[right]){queue.add(right);queued[right]=true;}
        }
      }
      var result=new Coordinate[remaining+1];int output=0;
      for(int i=0;i<size;i++)if(!removed[i])result[output++]=points.get(i);
      result[output]=result[0].copy();return result;
    });
  }
}
