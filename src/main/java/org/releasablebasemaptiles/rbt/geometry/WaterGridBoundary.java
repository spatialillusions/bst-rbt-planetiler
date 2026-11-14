package org.releasablebasemaptiles.rbt.geometry;

/** Exact original degree-grid boundary identity, independent of ring/component order. */
import java.nio.file.*;import java.util.*;import java.security.*;import java.nio.*;import com.fasterxml.jackson.databind.*;import org.locationtech.jts.geom.*;import org.locationtech.jts.io.*;
public final class WaterGridBoundary {
 private WaterGridBoundary() {}
 static final double SCALE=1_000_000;long raw,kept,holes;double maxUlps;
 long grid(double v){if(!Double.isFinite(v))throw new IllegalStateException("Nonfinite coordinate");long n=Math.round(v*SCALE);double target=n/SCALE;double e=Math.abs(v-target);double u=Math.ulp(v);if(e>8*u)throw new IllegalStateException("Off original1e-6 grid: "+v+" residual "+e);maxUlps=Math.max(maxUlps,e/u);return n;}
 static boolean between(long ax,long ay,long bx,long by,long cx,long cy){long cross=Math.subtractExact(Math.multiplyExact(bx-ax,cy-ay),Math.multiplyExact(by-ay,cx-ax));return cross==0&&bx>=Math.min(ax,cx)&&bx<=Math.max(ax,cx)&&by>=Math.min(ay,cy)&&by<=Math.max(ay,cy);}
 static int cmp(long ax,long ay,long bx,long by){int c=Long.compare(ax,bx);return c==0?Long.compare(ay,by):c;}
 String ring(LineString ring)throws Exception{
  var c=ring.getCoordinateSequence();int n=c.size();raw+=n;long[] x=new long[n],y=new long[n];int end=0;
  for(int i=0;i<n;i++){long a=grid(c.getX(i)),b=grid(c.getY(i));if(Math.abs(a)>180_000_000||Math.abs(b)>90_000_000)throw new IllegalStateException("Geographic bounds differ");if(end>0&&a==x[end-1]&&b==y[end-1])continue;while(end>=2&&between(x[end-2],y[end-2],x[end-1],y[end-1],a,b))end--;x[end]=a;y[end++]=b;}
  if(end>1&&x[0]==x[end-1]&&y[0]==y[end-1])end--;int start=0;boolean changed=true;
  while(changed&&end-start>3){changed=false;if(between(x[end-2],y[end-2],x[end-1],y[end-1],x[start],y[start])){end--;changed=true;}if(end-start>3&&between(x[end-1],y[end-1],x[start],y[start],x[start+1],y[start+1])){start++;changed=true;}}
  int len=end-start;if(len<3)throw new IllegalStateException("Degenerate ring after representation-only normalization");kept+=len+1;int min=start;for(int i=start+1;i<end;i++)if(cmp(x[i],y[i],x[min],y[min])<0)min=i;
  int dir=1;for(int k=1;k<len;k++){int a=start+Math.floorMod(min-start+k,len),b=start+Math.floorMod(min-start-k,len);int d=cmp(x[a],y[a],x[b],y[b]);if(d!=0){dir=d<0?1:-1;break;}}
  var hash=MessageDigest.getInstance("SHA-256");var buf=ByteBuffer.allocate(16);for(int i=0;i<len;i++){int j=start+Math.floorMod(min-start+dir*i,len);buf.clear();buf.putLong(x[j]).putLong(y[j]);hash.update(buf.array());}return HexFormat.of().formatHex(hash.digest());
 }
 void polys(Geometry g,List<String> hashes)throws Exception{
  if(g.isEmpty())return;if(g instanceof Polygon p){String shell=ring(p.getExteriorRing());var inner=new ArrayList<String>();for(int i=0;i<p.getNumInteriorRing();i++)inner.add(ring(p.getInteriorRingN(i)));Collections.sort(inner);holes+=inner.size();var h=MessageDigest.getInstance("SHA-256");h.update(shell.getBytes(java.nio.charset.StandardCharsets.US_ASCII));for(String v:inner)h.update(v.getBytes(java.nio.charset.StandardCharsets.US_ASCII));hashes.add(inner.size()+":"+HexFormat.of().formatHex(h.digest()));}
  else if(g instanceof GeometryCollection){for(int i=0;i<g.getNumGeometries();i++)polys(g.getGeometryN(i),hashes);}else throw new IllegalStateException("Nonpolygon original union output");
 }
 public static Map<String,Object> fingerprint(Geometry g)throws Exception {
  var state=new WaterGridBoundary();var list=new ArrayList<String>();state.polys(g,list);Collections.sort(list);
  var hash=MessageDigest.getInstance("SHA-256");for(String v:list){hash.update(v.getBytes(java.nio.charset.StandardCharsets.US_ASCII));hash.update((byte)0);}
  return Map.of("polygons",list.size(),"holes",state.holes,"rawVertices",state.raw,"retainedVertices",state.kept,"maximumGridRoundtripUlps",state.maxUlps,"exactGridBoundarySha256",HexFormat.of().formatHex(hash.digest()));
 }
}
