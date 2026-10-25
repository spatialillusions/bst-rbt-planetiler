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

/** Optional integer import winding/ring origin and Hilbert key, adapted from
 * the BSD-licensed Tippecanoe clip.cpp, serial.cpp and projection.cpp at
 * 4f2621186acfec33b63ddf636f665623c0fef2dd. The retained license precedes this class.
 */
public final class TippecanoePolygonImport {
  private TippecanoePolygonImport() {}
  private static long integer(double value) {
    if(!Double.isFinite(value)||Math.abs(value)>0x1.0p33)throw new IllegalArgumentException("Polygon import exceeds finite world32 coordinate range");
    return (long)(value<0?Math.ceil(value-.5):Math.floor(value+.5));
  }
  private static boolean less(long[] x,long[] y,int a,int b){return y[a]<y[b]||y[a]==y[b]&&x[a]<x[b];}
  private static int farthest(long[] x,long[] y,long originX,long originY) {
    int selected=0;long maximum=0;
    for(int i=0;i<x.length-1;i++) {
      long dx=(x[i]-originX)/16,dy=(y[i]-originY)/16;
      long distance=Math.addExact(Math.multiplyExact(dx,dx),Math.multiplyExact(dy,dy));
      if(distance>maximum||distance==maximum&&less(x,y,i,selected)){maximum=distance;selected=i;}
    }
    return selected;
  }
  private static LinearRing ring(LineString input,double factor,boolean outer) {
    int count=input.getNumPoints();long[] x=new long[count],y=new long[count];
    var areaCommands=new ArrayList<TinyPolygonReducer.Command>(count);
    for(int i=0;i<count;i++) {
      var coordinate=input.getCoordinateN(i);x[i]=integer(coordinate.x*factor);y[i]=integer(coordinate.y*factor);
      areaCommands.add(new TinyPolygonReducer.Command(i==0?1:2,x[i],y[i]));
    }
    if((TinyPolygonReducer.signedArea(areaCommands,0,count)>0)!=outer) {
      for(int i=0;i<count/2;i++){long temporary=x[i];x[i]=x[count-1-i];x[count-1-i]=temporary;temporary=y[i];y[i]=y[count-1-i];y[count-1-i]=temporary;}
    }
    long totalX=0,totalY=0;for(int i=0;i<count-1;i++){totalX+=x[i];totalY+=y[i];}
    int extreme=farthest(x,y,totalX/(count-1),totalY/(count-1));
    int start=farthest(x,y,x[extreme],y[extreme]);
    var coordinates=new Coordinate[count];
    for(int i=0;i<count;i++){int index=(i+start)%(count-1);coordinates[i]=new Coordinate(x[index]/factor,y[index]/factor);}
    return input.getFactory().createLinearRing(coordinates);
  }
  /** Coordinates are in world or global tile units; factor maps them to world32 integers. */
  public static Geometry prepare(Geometry input,double factor) {
    if(!Double.isFinite(factor)||factor<=0)throw new IllegalArgumentException("Polygon import requires a finite positive scale");
    if(input.getNumPoints()>2_000_000)throw new IllegalArgumentException("Polygon import exceeds coordinate budget");
    if(input.isEmpty())return input.copy();
    var factory=input.getFactory();Geometry result;
    if(input instanceof Polygon polygon) {
      var shell=ring(polygon.getExteriorRing(),factor,true);var holes=new LinearRing[polygon.getNumInteriorRing()];
      for(int i=0;i<holes.length;i++)holes[i]=ring(polygon.getInteriorRingN(i),factor,false);
      result=factory.createPolygon(shell,holes);
    } else if(input instanceof MultiPolygon) {
      var parts=new Polygon[input.getNumGeometries()];for(int i=0;i<parts.length;i++)parts[i]=(Polygon)prepare(input.getGeometryN(i),factor);
      result=factory.createMultiPolygon(parts);
    } else return input.copy();
    result.setSRID(input.getSRID());return result;
  }
  public static long hilbert(long x,long y) {
    x&=0xffffffffL;y&=0xffffffffL;long index=0;
    for(long step=1L<<31;step>0;step>>=1) {
      long rx=(x&step)==0?0:1,ry=(y&step)==0?0:1;index+=step*step*((3*rx)^ry);
      if(ry==0){if(rx==1){x=(step-1-x)&0xffffffffL;y=(step-1-y)&0xffffffffL;}long temporary=x;x=y;y=temporary;}
    }
    return index;
  }
  /** Original extra-detail=14 import uses geometry_scale=0, including ring closure in its hash. */
  public static long orderingId(Geometry world) {
    return orderingId(world,true);
  }
  /** Preserve each export's selected index: land cover uses --hilbert, military uses the default quadkey. */
  public static long orderingId(Geometry world,boolean hilbertOrder) {
    var coordinates=prepare(world,0x1.0p32).getCoordinates();if(coordinates.length==0)return 0;
    long total=0;for(var coordinate:coordinates)total+=integer(coordinate.x*0x1.0p32)+integer(coordinate.y*0x1.0p32);
    var point=coordinates[(int)Long.remainderUnsigned(total,coordinates.length)];
    long x=integer(point.x*0x1.0p32),y=integer(point.y*0x1.0p32);
    return hilbertOrder?hilbert(x,y):PointOrder.quadkey(x,y);
  }
}
