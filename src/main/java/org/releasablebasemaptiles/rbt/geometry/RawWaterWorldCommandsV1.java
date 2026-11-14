/*
 * Adapted from felt/tippecanoe projection.cpp, serial.cpp, flatgeobuf.cpp and
 * clip.cpp at 4f2621186acfec33b63ddf636f665623c0fef2dd.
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
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.PolygonPart;

/** Default-off, one-feature original projection/wrap/import candidate.
 * No filesystem, native process, reference geometry, source IDs or renderer hook.
 * Math/libm parity and every actual complete-source sequence must be independently
 * verified before these candidate records can admit a production family stage.
 */
public final class RawWaterWorldCommandsV1 {
  public static final String ENABLE_PROPERTY="rbt.raw_water_world_commands_v1";
  private static final long WORLD=1L<<32;
  private RawWaterWorldCommandsV1() {}

  public record Configuration(int geometryScale,boolean detectWrap,boolean useSourceWinding,
                              boolean reverseSourceWinding,int maximumSourceCoordinates,
                              int maximumCommands,String originalCommandSha256,String originalSourceSha256) {
    public Configuration {
      // This stage implements the original extra-detail world32 branch only.
      // A different command must supply another qualified version, not be coerced.
      if(geometryScale!=0||maximumSourceCoordinates<4||maximumSourceCoordinates>2_000_000||
          maximumCommands<4||maximumCommands>2_200_000)throw new IllegalArgumentException("Finite original extra-detail world32 configuration required");
      sha(originalCommandSha256);sha(originalSourceSha256);
    }
  }
  public record Bounds(long minX,long minY,long maxX,long maxY) {
    public Bounds {if(minX>maxX||minY>maxY)throw new IllegalArgumentException("Nonempty actual pre-import world bbox required");}
  }
  public record Wrapped(List<Command> commands,Bounds originalSerializerBounds,long adjustedEdges) {
    public Wrapped {commands=List.copyOf(commands);Objects.requireNonNull(originalSerializerBounds);if(adjustedEdges<0)throw new IllegalArgumentException("Exact wrap count required");}
  }
  public record Prepared(List<Command> projected,List<Command> wrapped,List<Command> imported,
                         Bounds originalSerializerBounds,long sourceCoordinates,long wrapAdjustedEdges,
                         long unsignedHilbertIndex) {
    public Prepared {
      projected=List.copyOf(projected);wrapped=List.copyOf(wrapped);imported=List.copyOf(imported);
      Objects.requireNonNull(originalSerializerBounds);
      if(sourceCoordinates<4||wrapAdjustedEdges<0)throw new IllegalArgumentException("Whole source counters required");
    }
    public boolean serialized() {return !imported.isEmpty();}
  }
  /** Read provenance and native serializer sequence are distinct. Neither is a public feature ID. */
  public record AssignedSequence(long rawReadSequence,long queueNumber,int segment,long serializerSequence,boolean emitted) {}
  public record OrderEntry(long unsignedHilbertIndex,long serializerSequence,long rawReadSequence) {
    public OrderEntry {if(serializerSequence<0||rawReadSequence<0)throw new IllegalArgumentException("Explicit nonnegative source/serializer provenance required");}
  }
  public static final Comparator<OrderEntry> ORIGINAL_INDEX_ORDER=(a,b)-> {
    int value=Long.compareUnsigned(a.unsignedHilbertIndex,b.unsignedHilbertIndex);
    return value!=0?value:Long.compare(a.serializerSequence,b.serializerSequence);
  };
  private static void sha(String value) {if(value==null||!value.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Actual bound original source/command SHA required");}
  private static void enabled() {if(!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalStateException("Complete world-command stage is default-off");}
  private static void bounded(List<Command> commands,int maximum) {
    Objects.requireNonNull(commands);if(commands.isEmpty()||commands.size()>maximum)throw new IllegalArgumentException("Whole nonempty bounded raw command feature required");
  }
  /** Exact nearest half away for the represented binary64 value. Adding 0.5 first
   * can incorrectly round nextDown(0.5), and is deliberately avoided. */
  public static long signedRound(double value) {
    enabled();if(!Double.isFinite(value)||Math.abs(value)>=0x1.0p52)throw new IllegalArgumentException("Finite exact bounded projection result required");
    double absolute=Math.abs(value);long integer=(long)absolute;
    if(absolute-integer>=0.5)integer++;
    return value<0?-integer:integer;
  }
  public static Command project(long longitudeBits,long latitudeBits,int operation) {
    enabled();if(operation!=1&&operation!=2)throw new IllegalArgumentException("Original projected move/line operation required");
    double lon=Double.longBitsToDouble(longitudeBits),lat=Double.longBitsToDouble(latitudeBits);
    if(!Double.isFinite(lon)||!Double.isFinite(lat))throw new IllegalArgumentException("Original qualified source requires finite binary64 input");
    lon=Math.max(-360,Math.min(360,lon));lat=Math.max(-89.9,Math.min(89.9,lat));
    double radians=lat*Math.PI/180;
    long x=signedRound(WORLD*((lon+180)/360));
    long y=signedRound(WORLD*(1-(Math.log(Math.tan(radians)+1/Math.cos(radians))/Math.PI))/2);
    return new Command(operation,x,y,0);
  }
  /** Preserve the original cross-ring has_prev state; a move resets offset/prev,
   * while only a line sets has_prev. Exactly one-world jumps are intentional. */
  public static Wrapped wrap(List<Command> projected,Configuration configuration) {
    enabled();Objects.requireNonNull(configuration);bounded(projected,configuration.maximumCommands);
    var out=new ArrayList<Command>(projected.size());long offset=0,previous=0,adjusted=0;
    long minX=Long.MAX_VALUE,minY=Long.MAX_VALUE,maxX=Long.MIN_VALUE,maxY=Long.MIN_VALUE;boolean hasPrevious=false,hasPoint=false;
    for(var command:projected) {
      long x=command.x(),y=command.y();
      if(command.operation()==1||command.operation()==2) {
        if(configuration.detectWrap) {
          if(command.operation()==2) {
            x=Math.addExact(x,offset);
            if(hasPrevious) {
              long east=Math.subtractExact(x,previous),west=Math.subtractExact(previous,x);
              if(east>WORLD/2&&east!=WORLD){offset=Math.subtractExact(offset,WORLD);x=Math.subtractExact(x,WORLD);adjusted++;}
              else if(west>WORLD/2&&west!=WORLD){offset=Math.addExact(offset,WORLD);x=Math.addExact(x,WORLD);adjusted++;}
            }
            hasPrevious=true;previous=x;
          } else {offset=0;previous=x;}
        }
        // Native bbox is computed before the draw bitfield assignment. Refuse
        // an unqualified narrowing rather than invent an equivalent envelope.
        minX=Math.min(minX,x);maxX=Math.max(maxX,x);minY=Math.min(minY,y);maxY=Math.max(maxY,y);hasPoint=true;
      }
      out.add(new Command(command.operation(),x,y,command.necessary()));
    }
    if(!hasPoint)throw new IllegalArgumentException("Actual source feature has no projected positions");
    return new Wrapped(out,new Bounds(minX,minY,maxX,maxY),adjusted);
  }
  private static boolean less(Command a,Command b) {return a.y()<b.y()||a.y()==b.y()&&a.x()<b.x();}
  private static int farthest(List<Command> ring,long x,long y) {
    int chosen=0;long distance=0;
    for(int i=0;i+1<ring.size();i++) {
      long dx=(ring.get(i).x()-x)/16,dy=(ring.get(i).y()-y)/16;
      long value=Math.addExact(Math.multiplyExact(dx,dx),Math.multiplyExact(dy,dy));
      if(value>distance||value==distance&&less(ring.get(i),ring.get(chosen))){chosen=i;distance=value;}
    }
    return chosen;
  }
  public static List<Command> importPolygon(List<Command> geometry,Configuration configuration) {
    enabled();Objects.requireNonNull(configuration);bounded(geometry,configuration.maximumCommands);
    var out=new ArrayList<Command>(geometry.size());boolean outer=true;
    for(int start=0;start<geometry.size();) {
      var first=geometry.get(start);
      if(first.operation()==7){outer=true;start++;continue;}
      if(first.operation()!=1)throw new IllegalArgumentException("Actual original polygon ring must begin with move");
      int end=start+1;while(end<geometry.size()&&geometry.get(end).operation()==2)end++;
      var ring=new ArrayList<Command>(geometry.subList(start,end));var last=ring.getLast();
      if(first.x()!=last.x()||first.y()!=last.y())ring.add(first);
      while(ring.size()<4)ring.add(first);
      var areaInput=new ArrayList<TinyPolygonReducer.Command>(ring.size());
      for(int i=0;i<ring.size();i++)areaInput.add(new TinyPolygonReducer.Command(i==0?1:2,ring.get(i).x(),ring.get(i).y()));
      boolean reverse=configuration.useSourceWinding||!configuration.reverseSourceWinding&&((TinyPolygonReducer.signedArea(areaInput,0,ring.size())>0)!=outer);
      if(reverse)java.util.Collections.reverse(ring);
      long sumX=0,sumY=0;for(int i=0;i+1<ring.size();i++){sumX=Math.addExact(sumX,ring.get(i).x());sumY=Math.addExact(sumY,ring.get(i).y());}
      int count=ring.size()-1;int extreme=farthest(ring,sumX/count,sumY/count);
      int origin=farthest(ring,ring.get(extreme).x(),ring.get(extreme).y());
      if((long)out.size()+ring.size()>configuration.maximumCommands)throw new IllegalArgumentException("Whole imported command budget exceeded");
      for(int i=0;i<ring.size();i++){var point=ring.get((i+origin)%count);out.add(new Command(i==0?1:2,point.x(),point.y(),0));}
      outer=false;start=end;
    }
    return List.copyOf(out);
  }
  public static long orderingIndex(List<Command> imported) {
    enabled();if(imported.isEmpty())return 0;long total=0;
    for(var command:imported)total+=command.x()+command.y(); // Original unsigned size_t modular sum.
    var point=imported.get((int)Long.remainderUnsigned(total,imported.size()));
    return TippecanoePolygonImport.hilbert(point.x()&0xffffffffL,point.y()&0xffffffffL);
  }
  /** The caller retains the original source row/properties/part provenance.
   * This method owns at most one projected/wrapped/imported feature. */
  public static Prepared prepare(List<PolygonPart> parts,Configuration configuration) {
    enabled();Objects.requireNonNull(configuration);Objects.requireNonNull(parts);
    if(parts.isEmpty())throw new IllegalArgumentException("Whole promoted original polygon parts required");
    long count=0;for(var part:parts)for(var ring:part.rings())count=Math.addExact(count,ring.positions().size());
    if(count>configuration.maximumSourceCoordinates||(long)parts.size()+count>configuration.maximumCommands)throw new IllegalArgumentException("Whole feature source/command admission exceeded");
    var projected=new ArrayList<Command>((int)count+parts.size());
    for(var part:parts) {
      for(var ring:part.rings())for(int i=0;i<ring.positions().size();i++){var point=ring.positions().get(i);projected.add(project(point.longitudeBits(),point.latitudeBits(),i==0?1:2));}
      projected.add(new Command(7,0,0,0));
    }
    var wrapped=wrap(projected,configuration);var imported=importPolygon(wrapped.commands,configuration);
    return new Prepared(projected,wrapped.commands,imported,wrapped.originalSerializerBounds,count,wrapped.adjustedEdges,orderingIndex(imported));
  }
  /** Only queue emission outcomes are retained, never their geometries. Actual
   * source parsing/acceptance must establish each outcome before assignment. */
  public static final class QueueSequences {
    private final int cpus,capacity;private final long expected;private long read,queue,base;private boolean finished;
    public QueueSequences(int cpus,long expectedFeatures,long initialLayerSequence) {
      enabled();if(cpus<1||cpus>1024||expectedFeatures<1||initialLayerSequence<0)throw new IllegalArgumentException("Actual bounded original CPU/source/counter binding required");
      this.cpus=cpus;capacity=Math.addExact(Math.multiplyExact(cpus,500),1);expected=expectedFeatures;base=initialLayerSequence;
    }
    public int nextQueueSize() {enabled();return (int)Math.min(capacity,expected-read);}
    public List<AssignedSequence> assign(boolean[] emitted) {
      enabled();Objects.requireNonNull(emitted);if(finished||read==expected||emitted.length!=nextQueueSize())throw new IllegalArgumentException("Exactly one complete original queue required");
      int count=emitted.length;var output=new ArrayList<AssignedSequence>(count);long nextBase=base;
      for(int segment=0;segment<cpus;segment++) {
        int start=(int)((long)count*segment/cpus),end=(int)((long)count*(segment+1)/cpus);long sequence=Math.addExact(base,start);
        for(int i=start;i<end;i++){output.add(new AssignedSequence(read+i,queue,segment,sequence,emitted[i]));if(emitted[i])sequence=Math.addExact(sequence,1);}
        if(segment==cpus-1)nextBase=sequence;
      }
      base=nextBase;read=Math.addExact(read,count);queue++;return List.copyOf(output);
    }
    public long finish() {enabled();if(finished||read!=expected)throw new IllegalStateException("Every original queue must finish exactly once");finished=true;return base;}
  }
}
