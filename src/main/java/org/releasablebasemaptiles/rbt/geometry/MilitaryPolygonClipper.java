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

import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.geo.TileCoord;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.ArrayList;
import java.util.List;
import org.locationtech.jts.geom.*;

/** Original rectangle clipping for the opt-in military renderer.
 * Ring origin affects Douglas–Peucker's retained vertices. Preserve the original
 * top/right/bottom/left traversal at every ancestor zoom before simplification,
 * including integer-rounded parent intersections and buffer corners.
 * One immutable prepared source is owned by one feature/zoom renderer invocation;
 * source/tile workers run independently, without a global cache or lock.
 */
public final class MilitaryPolygonClipper {
  private static final int MAXIMUM_SOURCE_VERTICES=2_000_000,MAXIMUM_CLIPPED_VERTICES=4_000_000;
  private static final System.Logger LOGGER=System.getLogger(MilitaryPolygonClipper.class.getName());
  private static final java.util.concurrent.atomic.AtomicLong FALLBACKS=new java.util.concurrent.atomic.AtomicLong();

  static final class VertexBudgetExceeded extends IllegalArgumentException {
    VertexBudgetExceeded(String stage,long observed,int maximum) {
      super("Military "+stage+" has "+observed+" vertices, above its limit of "+maximum);
    }
  }
  private record Ring(long[] x,long[] y,long minX,long maxX,long minY,long maxY) {}
  private record Part(Ring shell,List<Ring> holes) {}
  private record Point(double x,double y) {}
  private final List<Part> parts;
  private final int zoom, maximumClippedVertices;
  private final long extent;

  public static boolean enabled(String layer) {
    return layer.equals("us_military_installations_polygon") &&
      "military".equals(System.getProperty("rbt.tiny_polygon_reduction","off")) && TippecanoePolygonGrid.enabled(layer);
  }
  /** SimpleFeature sorts world multipolygons by area. Keep the original source
   * part order for the reducer's shared accumulator and native ring traversal. */
  public static MilitaryPolygonClipper fromSource(SourceFeature source,int zoom) {
    return new MilitaryPolygonClipper(originalGeometry(source),zoom);
  }
  public static MilitaryPolygonClipper fromSourceOrNull(SourceFeature source,int zoom) {
    return fromGeometryOrNull(originalGeometry(source),zoom,MAXIMUM_SOURCE_VERTICES,MAXIMUM_CLIPPED_VERTICES);
  }
  static MilitaryPolygonClipper fromGeometryOrNull(Geometry world,int zoom,int sourceLimit,int clippedLimit) {
    try {
      return new MilitaryPolygonClipper(world,zoom,sourceLimit,clippedLimit);
    } catch (VertexBudgetExceeded size) {
      warn(size,zoom);
      return null;
    }
  }
  public static Geometry clipOrFallback(MilitaryPolygonClipper clipper,Geometry sliced,TileCoord tile,double buffer,String layer) {
    if (clipper != null) {
      try {
        return clipper.clip(tile,buffer);
      } catch (VertexBudgetExceeded size) {
        warn(size,tile.z());
      }
    }
    return CemeteryTinyPolygons.intermediateGeometry(sliced,tile.z(),layer);
  }
  private static void warn(VertexBudgetExceeded size,int zoom) {
    long ordinal=FALLBACKS.incrementAndGet();
    if (ordinal <= 10 || Long.bitCount(ordinal) == 1) {
      LOGGER.log(System.Logger.Level.WARNING,size.getMessage()+" at z"+zoom
        +", using the already-sliced tile geometry (fallback "+ordinal+")");
    }
  }
  public static boolean skipGridImport(String layer,Geometry geometry) {
    return enabled(layer) && geometry.getNumPoints()>MAXIMUM_SOURCE_VERTICES;
  }
  public static long orderingId(Geometry world,boolean hilbert) {
    if (world.getNumPoints()<=MAXIMUM_SOURCE_VERTICES) return TippecanoePolygonImport.orderingId(world,hilbert);
    // Oversized sources skip the native import traversal. Give them a stable
    // spatial key without allocating an additional prepared source.
    var center=world.getEnvelopeInternal().centre();
    if (center==null) return 0;
    long x=round(center.x*0x1.0p32),y=round(center.y*0x1.0p32);
    return hilbert ? TippecanoePolygonImport.hilbert(x,y) : PointOrder.quadkey(x,y);
  }
  public static Geometry originalGeometry(SourceFeature source) {
    try{return GeoUtils.latLonToWorldCoords(source.latLonGeometry());}
    catch(com.onthegomap.planetiler.geo.GeometryException error){throw new IllegalStateException("Cannot recover original military source part order",error);}
  }
  public MilitaryPolygonClipper(Geometry world,int zoom) {
    this(world,zoom,MAXIMUM_SOURCE_VERTICES,MAXIMUM_CLIPPED_VERTICES);
  }
  MilitaryPolygonClipper(Geometry world,int zoom,int sourceLimit,int clippedLimit) {
    if(zoom<9||zoom>13||!(world instanceof Polygonal)||sourceLimit<1||sourceLimit>MAXIMUM_SOURCE_VERTICES||clippedLimit<1)
      throw new IllegalArgumentException("Military raw clipping requires bounded polygonal source geometry at z9-13");
    int count=world.getNumPoints();
    if(count>sourceLimit) throw new VertexBudgetExceeded("source",count,sourceLimit);
    this.zoom=zoom;this.extent=1L<<(32-zoom);this.maximumClippedVertices=clippedLimit;
    var prepared=TippecanoePolygonImport.prepare(world,0x1.0p32);var values=new ArrayList<Part>();
    for(int i=0;i<prepared.getNumGeometries();i++) {
      var polygon=(Polygon)prepared.getGeometryN(i);if(polygon.isEmpty())continue;
      var holes=new ArrayList<Ring>();for(int h=0;h<polygon.getNumInteriorRing();h++)holes.add(ring(polygon.getInteriorRingN(h)));
      values.add(new Part(ring(polygon.getExteriorRing()),List.copyOf(holes)));
    }
    this.parts=List.copyOf(values);
  }
  private static long round(double value){return (long)(value<0?Math.ceil(value-.5):Math.floor(value+.5));}
  private static Ring ring(LineString line) {
    var coordinates=line.getCoordinateSequence();int n=coordinates.size();long[] x=new long[n],y=new long[n];
    long minX=Long.MAX_VALUE,maxX=Long.MIN_VALUE,minY=Long.MAX_VALUE,maxY=Long.MIN_VALUE;
    for(int i=0;i<n;i++) {
      x[i]=round(coordinates.getX(i)*0x1.0p32);y[i]=round(coordinates.getY(i)*0x1.0p32);
      minX=Math.min(minX,x[i]);maxX=Math.max(maxX,x[i]);minY=Math.min(minY,y[i]);maxY=Math.max(maxY,y[i]);
    }
    return new Ring(x,y,minX,maxX,minY,maxY);
  }
  private static boolean inside(Point point,int edge,long low,long high) {
    return switch(edge){case 0->point.y>low;case 1->point.x<high;case 2->point.y<high;default->point.x>low;};
  }
  private static Point intersect(Point a,Point b,int edge,long low,long high) {
    return switch(edge) {
      case 0->new Point(a.x+(b.x-a.x)*(low-a.y)/(b.y-a.y),low);
      case 1->new Point(high,a.y+(b.y-a.y)*(high-a.x)/(b.x-a.x));
      case 2->new Point(a.x+(b.x-a.x)*(high-a.y)/(b.y-a.y),high);
      default->new Point(low,a.y+(b.y-a.y)*(low-a.x)/(b.x-a.x));
    };
  }
  private LinearRing clipRing(Ring ring,long originX,long originY,long low,long high) {
    if(ring.maxX<=originX+low||ring.minX>=originX+high||ring.maxY<=originY+low||ring.minY>=originY+high)return null;
    var points=new ArrayList<Point>(ring.x.length);
    for(int i=0;i<ring.x.length;i++)points.add(new Point(ring.x[i],ring.y[i]));
    long targetX=originX/extent,targetY=originY/extent;
    // Original next_feature() clips before rewriting geometry for descendants.
    // A direct clip has equivalent coverage but can rotate rings or calculate
    // different intersections; either difference can change the later DP result.
    for(int level=0;level<=zoom&&!points.isEmpty();level++) {
      long parentExtent=1L<<(32-level),parentX=parentExtent*(targetX>>(zoom-level)),parentY=parentExtent*(targetY>>(zoom-level));
      long parentBuffer=parentExtent*(-low)/extent,parentLow=-parentBuffer,parentHigh=parentExtent+parentBuffer;
      var local=new ArrayList<Point>(points.size());for(var point:points)local.add(new Point(point.x-parentX,point.y-parentY));points=local;
      for(int edge=0;edge<4&&!points.isEmpty();edge++) {
        var input=points;points=new ArrayList<>();var previous=input.getLast();
        for(var point:input) {
          boolean before=inside(previous,edge,parentLow,parentHigh),after=inside(point,edge,parentLow,parentHigh);
          if(before!=after)points.add(intersect(previous,point,edge,parentLow,parentHigh));
          if(after)points.add(point);
          checkClippedVertices("clipped ring",points.size());
          previous=point;
        }
      }
      if(!points.isEmpty()&&!points.getFirst().equals(points.getLast()))points.add(points.getFirst());
      checkClippedVertices("clipped ring",points.size());
      var global=new ArrayList<Point>(points.size());
      for(var point:points) {
        var rounded=new Point(round(point.x)+parentX,round(point.y)+parentY);
        if(global.isEmpty()||!global.getLast().equals(rounded))global.add(rounded);
      }
      points=global;
    }
    var local=new ArrayList<Point>(points.size());for(var point:points)local.add(new Point(point.x-originX,point.y-originY));points=local;
    if(points.isEmpty())return null;
    if(!points.getFirst().equals(points.getLast()))points.add(points.getFirst());
    checkClippedVertices("clipped ring",points.size());
    // Fewer than four closed-ring coordinates have zero area, so the original
    // reducer contributes nothing and leaves its accumulator unchanged.
    if(points.size()<4)return null;
    var coordinates=new Coordinate[points.size()];double factor=extent/256d;
    for(int i=0;i<coordinates.length;i++)coordinates[i]=new Coordinate(round(points.get(i).x)/factor,round(points.get(i).y)/factor);
    return GeoUtils.JTS_FACTORY.createLinearRing(coordinates);
  }
  private void checkClippedVertices(String stage,long count) {
    if(count>maximumClippedVertices) throw new VertexBudgetExceeded(stage,count,maximumClippedVertices);
  }
  public Geometry clip(TileCoord tile,double bufferPixels) {
    if(tile.z()!=zoom||!Double.isFinite(bufferPixels)||bufferPixels<0||bufferPixels>128||bufferPixels!=Math.rint(bufferPixels))
      throw new IllegalArgumentException("Military clip tile/whole-pixel buffer differs from prepared source");
    long originX=extent*tile.x(),originY=extent*tile.y(),buffer=(long)(bufferPixels*extent/256d);
    var result=new ArrayList<Polygon>();long vertices=0;
    for(var part:parts) {
      var shell=clipRing(part.shell,originX,originY,-buffer,extent+buffer);if(shell==null)continue;
      vertices+=shell.getNumPoints();
      checkClippedVertices("clipped feature",vertices);
      var holes=new ArrayList<LinearRing>();
      for(var ring:part.holes) {
        var hole=clipRing(ring,originX,originY,-buffer,extent+buffer);
        if(hole!=null) {
          vertices+=hole.getNumPoints();
          checkClippedVertices("clipped feature",vertices);
          holes.add(hole);
        }
      }
      result.add(GeoUtils.JTS_FACTORY.createPolygon(shell,holes.toArray(LinearRing[]::new)));
    }
    return GeoUtils.JTS_FACTORY.createMultiPolygon(result.toArray(Polygon[]::new));
  }
}
