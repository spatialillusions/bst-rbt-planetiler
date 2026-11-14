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

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import org.locationtech.jts.geom.*;

/** Default-off raw-command candidate; it is not connected to a renderer.
 * Clipping follows clip_to_tile/quick_check/simple_clip_poly/remove_noop at
 * Tippecanoe 4f2621186acfec33b63ddf636f665623c0fef2dd. Bounds must come from
 * the same decoder command values, before any clipping or other transformation.
 */
public final class NativeWaterCommandsV1 {
  private NativeWaterCommandsV1() {}
  public record Command(int operation,long x,long y,int necessary) {
    public Command {
      if((operation!=1&&operation!=2&&operation!=7)||x<-(1L<<39)||x>=(1L<<39)||y<-(1L<<39)||y>=(1L<<39)||necessary<0||necessary>1)throw new IllegalArgumentException("Exact signed40 native command and boolean necessary required");
    }
  }
  public record ClipResult(List<Command> commands,boolean clippedAway,int originalQuickCheck,int wrapCopies) {}
  private static void bounded(List<Command> commands) {
    if(commands.size()>2_000_000)throw new IllegalArgumentException("Finite raw-command budget exceeded");
  }
  private static long[] bbox(List<Command> commands) {
    long[] box={Long.MAX_VALUE,Long.MAX_VALUE,Long.MIN_VALUE,Long.MIN_VALUE};
    for(var c:commands)if(c.operation==1||c.operation==2){box[0]=Math.min(box[0],c.x);box[1]=Math.min(box[1],c.y);box[2]=Math.max(box[2],c.x);box[3]=Math.max(box[3],c.y);}
    return box;
  }
  private static int quick(long[] box,long extent,long buffer) {
    if(box[0]>0&&box[1]>0&&box[2]<extent&&box[3]<extent)return 1;
    long low=-buffer,high=extent+buffer;
    if(box[0]>low&&box[1]>low&&box[2]<high&&box[3]<high)return 3;
    if(box[0]>high||box[1]>high||box[2]<low||box[3]<low)return 0;
    return 2;
  }
  private static long narrow40(long x){return(x<<24)>>24;}
  private static long round(double value) {
    if(!Double.isFinite(value)||Math.abs(value)>=0x1.0p52)throw new IllegalArgumentException("Finite exact-range clipping coordinate required");
    return narrow40((long)(value<0?Math.ceil(value-.5):Math.floor(value+.5)));
  }
  private static boolean inside(double[] p,int edge,long low,long high) {
    return switch(edge){case 0->p[1]>low;case 1->p[0]<high;case 2->p[1]<high;default->p[0]>low;};
  }
  private static double[] intersection(double[] a,double[] b,int edge,long low,long high) {
    return switch(edge){
      case 0->new double[]{a[0]+(b[0]-a[0])*(low-a[1])/(b[1]-a[1]),low};
      case 1->new double[]{high,a[1]+(b[1]-a[1])*(high-a[0])/(b[0]-a[0])};
      case 2->new double[]{a[0]+(b[0]-a[0])*(high-a[1])/(b[1]-a[1]),high};
      default->new double[]{low,a[1]+(b[1]-a[1])*(low-a[0])/(b[0]-a[0])};
    };
  }
  private static boolean equal(double[] a,double[] b){return a[0]==b[0]&&a[1]==b[1];}
  private static List<Command> polygonClip(List<Command> commands,long low,long high) {
    var output=new ArrayList<Command>();
    for(int start=0;start<commands.size();) {
      if(commands.get(start).operation!=1)throw new IllegalArgumentException("Actual simple_clip_poly expects Move/Line rings");
      int end=start+1;while(end<commands.size()&&commands.get(end).operation==2)end++;
      var points=new ArrayList<double[]>();for(int i=start;i<end;i++){var c=commands.get(i);points.add(new double[]{c.x,c.y});}
      for(int edge=0;edge<4&&!points.isEmpty();edge++){
        var input=points;points=new ArrayList<>();var previous=input.getLast();
        for(var current:input){boolean a=inside(previous,edge,low,high),b=inside(current,edge,low,high);if(a!=b)points.add(intersection(previous,current,edge,low,high));if(b)points.add(current);previous=current;}
        if(points.size()>4_000_000)throw new IllegalArgumentException("Finite clipped point budget exceeded");
      }
      if(!points.isEmpty()&&!equal(points.getFirst(),points.getLast()))points.add(points.getFirst());
      if(points.size()>=3)for(int i=0;i<points.size();i++)output.add(new Command(i==0?1:2,round(points.get(i)[0]),round(points.get(i)[1]),0));
      if(output.size()>4_000_000)throw new IllegalArgumentException("Finite clipped command budget exceeded");start=end;
    }
    return output;
  }
  private static List<Command> removeNoop(List<Command> commands) {
    var first=new ArrayList<Command>();long x=0,y=0;
    for(var c:commands){if(c.operation==2&&c.x==x&&c.y==y)continue;first.add(c);if(c.operation!=7){x=c.x;y=c.y;}}
    var out=new ArrayList<Command>();
    for(int i=0;i<first.size();i++){var c=first.get(i);if(c.operation==1){if(i+1==first.size()||first.get(i+1).operation==1)continue;if(first.get(i+1).operation==7){i++;continue;}}out.add(c);}
    return List.copyOf(out);
  }
  /** Original CLI defaults only: no prevent-duplication/clipping/shared-node flags. */
  public static ClipResult clipToTile(List<Command> input,int zoom,int bufferPixels) {
    bounded(input);if(zoom<0||zoom>13||bufferPixels!=5)throw new IllegalArgumentException("Captured original z0-13/buffer5 contract required");
    long extent=1L<<(32-zoom),buffer=bufferPixels*extent/256;long[] box=bbox(input);int original=quick(box,extent,buffer),q=original,copies=0;List<Command> commands=input;
    if(zoom==0&&(box[0]<=buffer||box[2]>=extent-buffer)){
      var wrapped=new ArrayList<>(input);int count=input.size();
      if(box[0]<=buffer){copies++;for(int i=0;i<count;i++){var c=input.get(i);wrapped.add(new Command(c.operation,narrow40(c.x+extent),c.y,0));}}
      if(box[2]>=extent-buffer){copies++;for(int i=0;i<count;i++){var c=input.get(i);wrapped.add(new Command(c.operation,narrow40(c.x-extent),c.y,0));}}
      commands=wrapped;q=-1;
    }
    // An outside bbox returns true while leaving the raw vector unchanged.
    if(q==0)return new ClipResult(List.copyOf(commands),true,original,copies);
    if(q!=1)commands=removeNoop(polygonClip(commands,-buffer,extent+buffer));
    return new ClipResult(List.copyOf(commands),false,original,copies);
  }
  private static BigInteger area(List<Command> ring){var value=BigInteger.ZERO;for(int i=0;i+1<ring.size();i++){var a=ring.get(i);var b=ring.get(i+1);value=value.add(BigInteger.valueOf(a.x).multiply(BigInteger.valueOf(b.y))).subtract(BigInteger.valueOf(a.y).multiply(BigInteger.valueOf(b.x)));}return value;}
  private static LinearRing ring(List<Command> commands,double factor,GeometryFactory factory){var coordinates=new Coordinate[commands.size()];for(int i=0;i<coordinates.length;i++)coordinates[i]=new Coordinate(commands.get(i).x/factor,commands.get(i).y/factor);return factory.createLinearRing(coordinates);}
  private static Geometry geometry(List<Command> commands,double factor){
    var factory=new GeometryFactory();var parts=new ArrayList<Polygon>();LinearRing shell=null;var holes=new ArrayList<LinearRing>();
    for(int start=0;start<commands.size();){if(commands.get(start).operation!=1)throw new IllegalArgumentException("Raw simplify ring must start MoveTo");int end=start+1;while(end<commands.size()&&commands.get(end).operation==2)end++;var points=commands.subList(start,end);
      if(points.size()<4||points.getFirst().x!=points.getLast().x||points.getFirst().y!=points.getLast().y)throw new IllegalArgumentException("Closed raw simplify ring required");
      var line=ring(points,factor,factory);if(area(points).signum()>=0){if(shell!=null)parts.add(factory.createPolygon(shell,holes.toArray(LinearRing[]::new)));shell=line;holes.clear();}else{if(shell==null)throw new IllegalArgumentException("Raw hole lacks preceding exterior");holes.add(line);}start=end;
    }
    if(shell!=null)parts.add(factory.createPolygon(shell,holes.toArray(LinearRing[]::new)));return factory.createMultiPolygon(parts.toArray(Polygon[]::new));
  }
  private static void appendRing(LineString ring,double factor,List<Command> commands){int i=0;for(var c:ring.getCoordinates()){double x=c.x*factor,y=c.y*factor;if(!Double.isFinite(x)||!Double.isFinite(y)||x!=Math.rint(x)||y!=Math.rint(y))throw new IllegalArgumentException("Existing simplifier did not return exact raw integer coordinates");commands.add(new Command(i++==0?1:2,(long)x,(long)y,1));}}
  private static void append(Geometry geometry,double factor,List<Command> commands){if(geometry.isEmpty())return;if(geometry instanceof Polygon polygon){appendRing(polygon.getExteriorRing(),factor,commands);for(int i=0;i<polygon.getNumInteriorRing();i++)appendRing(polygon.getInteriorRingN(i),factor,commands);}else if(geometry instanceof MultiPolygon){for(int i=0;i<geometry.getNumGeometries();i++)append(geometry.getGeometryN(i),factor,commands);}else throw new IllegalArgumentException("Existing simplifier returned non-polygonal geometry");}
  /** New raw metadata API. The native simplify_lines output retains only commands
   * marked necessary: every emitted command therefore has necessary=1. */
  public static List<Command> simplify(List<Command> input,int zoom,int detail){
    bounded(input);if(zoom<0||zoom>13||detail!=12&&zoom!=13)throw new IllegalArgumentException("Captured original line detail/maxzoom contract required");if(zoom==13)return List.copyOf(input);
    double factor=Math.scalb(1d,24-zoom),tolerance=Math.scalb(1d,8-detail);var result=new ArrayList<Command>();append(TippecanoePolygonSimplifier.simplify(geometry(input,factor),zoom,tolerance),factor,result);return List.copyOf(result);
  }
}
