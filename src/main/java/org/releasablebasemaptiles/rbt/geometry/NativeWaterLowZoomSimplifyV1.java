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
import java.util.List;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;

/** Default-off missing z0..3 raw-command interface. The old JTS API accepts
 * z4..13 and a 2^29 raw-coordinate domain. It stays unchanged. This port follows
 * the original raw move/line stream, tile-crossing flags, backward/forward
 * traversal and retain4 logic without constructing or reclassifying polygons.
 * Actual full original-renderer parity remains required; source similarity is
 * not native/global/portable acceptance. */
public final class NativeWaterLowZoomSimplifyV1 {
  private NativeWaterLowZoomSimplifyV1() {}
  private static int code(long x,long y,long extent){return(x<0?1:x>extent?2:0)|(y<0?4:y>extent?8:0);}
  private static boolean less(Command a,Command b){return a.y()<b.y()||a.y()==b.y()&&a.x()<b.x();}
  private static void boundaries(Command a,Command b,long extent,ArrayList<Command> out){
    long x0=a.x(),y0=a.y(),x1=b.x(),y1=b.y();int first=code(x0,y0,extent),last=code(x1,y1,extent);boolean changed=false;
    for(int iterations=0;iterations<16;iterations++){
      if((first|last)==0){if(changed){if(x0!=a.x()||y0!=a.y())out.add(new Command(2,x0,y0,1));if(x1!=b.x()||y1!=b.y())out.add(new Command(2,x1,y1,1));}return;}
      if((first&last)!=0)return;int outside=first!=0?first:last;long x=x0,y=y0;
      // Deliberately retain the original signed long-long operation order and
      // truncating integer divisions. No floating intersection or snap.
      if((outside&8)!=0){x=x0+(x1-x0)*(extent-y0)/(y1-y0);y=extent;}
      else if((outside&4)!=0){x=x0+(x1-x0)*(-y0)/(y1-y0);y=0;}
      else if((outside&2)!=0){y=y0+(y1-y0)*(extent-x0)/(x1-x0);x=extent;}
      else{y=y0+(y1-y0)*(-x0)/(x1-x0);x=0;}
      if(outside==first){x0=x;y0=y;first=code(x,y,extent);}else{x1=x;y1=y;last=code(x,y,extent);}changed=true;
    }
    throw new IllegalArgumentException("Whole low-zoom original crossing failed finite convergence; no partial geometry accepted");
  }
  private static double distance(Command point,Command a,Command b){
    long dx=b.x()-a.x(),dy=b.y()-a.y();double denominator=((dx/4)*(dx/8)+(dy/4)*(dy/8))*32.0;
    double u=denominator==0?0:(((point.x()-a.x())/4)*(dx/8)+((point.y()-a.y())/4)*(dy/8))*32.0/denominator;
    if(u>=1)u=1;else if(u<=0)u=0;double x=a.x()+u*dx,y=a.y()+u*dy;double px=x-point.x(),py=y-point.y();return Math.floor(Math.sqrt(px*px+py*py)*16.0+.5)/16.0;
  }
  private static void dp(ArrayList<Command> geom,boolean[] keep,int start,int count,double tolerance){
    int[] stack=new int[Math.multiplyExact(count,2)];int top=0,previous=0,kept=2;
    for(int here=1;here<count;here++)if(keep[start+here]){stack[top++]=previous;stack[top++]=here;previous=here;}
    while(top!=0){int second=stack[--top],first=stack[--top];boolean forward=less(geom.get(start+first),geom.get(start+second));int farthest=forward?first:second;double maximum=-1;
      Command a=geom.get(start+(forward?first:second)),b=geom.get(start+(forward?second:first));
      for(int i=forward?first+1:second-1;forward?i<second:i>first;i+=forward?1:-1){double d=Math.abs(distance(geom.get(start+i),a,b));if((d>tolerance||kept<4)&&(d>maximum||d==maximum&&less(geom.get(start+i),geom.get(start+farthest)))){farthest=i;maximum=d;}}
      if(maximum>=0){keep[start+farthest]=true;kept++;
        if(forward){if(farthest-first>1){stack[top++]=first;stack[top++]=farthest;}if(second-farthest>1){stack[top++]=farthest;stack[top++]=second;}}
        else{if(second-farthest>1){stack[top++]=farthest;stack[top++]=second;}if(farthest-first>1){stack[top++]=first;stack[top++]=farthest;}}
      }
    }
  }
  public static List<Command> simplify(List<Command> input,int zoom,int detail){
    if(!Boolean.getBoolean("rbt.native_water_low_zoom_simplify_v1")||zoom<0||zoom>3||detail!=12||input.size()>2_000_000)throw new IllegalArgumentException("Default-off complete z0..3/detail12 whole raw simplification required");
    var marked=new ArrayList<Command>(input.size());for(Command c:input)marked.add(new Command(c.operation(),c.x(),c.y(),c.operation()==2?0:1));
    long extent=1L<<(32-zoom);var geom=new ArrayList<Command>();
    for(int i=0;i<marked.size();i++){Command c=marked.get(i);if(i>0&&c.operation()==2&&(marked.get(i-1).operation()==1||marked.get(i-1).operation()==2))boundaries(marked.get(i-1),c,extent,geom);geom.add(c);if(geom.size()>4_000_000)throw new IllegalArgumentException("Complete protected raw command budget exceeded");}
    boolean[] keep=new boolean[geom.size()];for(int i=0;i<keep.length;i++)keep[i]=geom.get(i).necessary()!=0;
    double tolerance=1L<<(32-detail-zoom);
    for(int i=0;i<geom.size();i++)if(geom.get(i).operation()==1){int end=i+1;while(end<geom.size()&&geom.get(end).operation()==2)end++;keep[i]=keep[end-1]=true;if(end-i>1)dp(geom,keep,i,end-i,tolerance);i=end-1;}
    var result=new ArrayList<Command>();for(int i=0;i<geom.size();i++)if(keep[i]){Command c=geom.get(i);result.add(new Command(c.operation(),c.x(),c.y(),1));}return List.copyOf(result);
  }
}
