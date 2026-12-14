package org.releasablebasemaptiles.rbt;

import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.TileCoord;
import java.util.*;
import java.util.function.Consumer;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.operation.overlayng.OverlayNG;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;
import org.locationtech.jts.index.strtree.STRtree;

/** Optional bounded portrayal in the final integer grid, after strict partition.
 * No new vertex is invented. Shared class vertices and complete buffers stay locked. */
final class GebcoTilePortrayal {
  private GebcoTilePortrayal() {}
  private static final GeometryFactory FACTORY=new GeometryFactory();
  private static final int UNITS=16,EXTENT=4096,BUFFER=80,TRIGGER=5700,EPSILON=4;
  record Point(long x,long y) { Coordinate coordinate() {return new Coordinate(x/(double)UNITS,y/(double)UNITS);} }
  record Edge(int ring,int position,int start,int end,boolean novel,Point a,Point b,LineString geometry) {}
  static List<VectorTile.Feature> apply(TileCoord tile,List<VectorTile.Feature> input,Consumer<Map<String,Object>> report) {
    if(tile.z()==0)return periodicCore(input,report);
    if(tile.z()<5||tile.z()>8)return input;
    var blocked=new HashSet<Point>();
    try {
      var cached=new IdentityHashMap<VectorTile.Feature,Geometry>();boolean candidate=false;
      for(var feature:input)if(((Number)feature.tags().get("depth")).intValue()==200) {
        var geometry=feature.geometry().decode();cached.put(feature,geometry);var parts=new ArrayList<Geometry>();polygons(geometry,parts);
        for(var part:parts)if(((Polygon)part).getExteriorRing().getNumPoints()-1>=TRIGGER)candidate=true;
      }
      if(!candidate)return input;
      for(var feature:input)if(((Number)feature.tags().get("depth")).intValue()!=200)
        for(var c:feature.geometry().decode().getCoordinates())blocked.add(point(c));
      var output=new ArrayList<VectorTile.Feature>();int modified=0;double omitted=0;
      for(var feature:input) {
        if(((Number)feature.tags().get("depth")).intValue()!=200) {output.add(feature);continue;}
        var before=cached.get(feature);int modifiedBefore=modified;var parts=new ArrayList<Geometry>();polygons(before,parts);var afterParts=new ArrayList<Geometry>();
        for(var part:parts) {
          var polygon=(Polygon)part;
          if(polygon.getExteriorRing().getNumPoints()-1<TRIGGER) {afterParts.add(polygon);continue;}
          var reduced=reduce(polygon,blocked);
          if(!reduced.equalsExact(polygon))modified++;
          afterParts.add(reduced);
        }
        if(modified==modifiedBefore) {output.add(feature);continue;}
        if(afterParts.isEmpty())continue;
        var after=union(afterParts);
        if(!after.isValid()||overlay(after,before,OverlayNG.DIFFERENCE).getArea()!=0)
          throw new IllegalArgumentException("GEBCO inward portrayal escaped original class");
        var frame=FACTORY.toGeometry(new Envelope(-5,261,-5,261));var inside=FACTORY.toGeometry(new Envelope(5,251,5,251));
        var collar=overlay(frame,inside,OverlayNG.DIFFERENCE);
        if(overlay(polygonal(overlay(after,collar,OverlayNG.INTERSECTION)),polygonal(overlay(before,collar,OverlayNG.INTERSECTION)),OverlayNG.SYMDIFFERENCE).getArea()!=0)
          throw new IllegalArgumentException("GEBCO inward portrayal changed protected buffer");
        omitted+=overlay(before,after,OverlayNG.DIFFERENCE).getArea()*UNITS*UNITS;
        integer(after);var encoded=VectorTile.encodeGeometry(after.norm().reverse());var decoded=encoded.decode();integer(decoded);
        if(overlay(after,decoded,OverlayNG.SYMDIFFERENCE).getArea()!=0)throw new IllegalArgumentException("GEBCO inward encoding changed certified geometry");
        output.add(feature.copyWithIdAndGeometry(0,encoded));
      }
      if(modified==0)return input;
      var decoded=new ArrayList<Geometry>();for(var feature:output) {var g=feature.geometry().decode();integer(g);decoded.add(g);}
      if(!GebcoBathymetryMain.exactSharedBoundaryCertificate(decoded,union(decoded),UNITS))
        throw new IllegalArgumentException("GEBCO inward portrayal invalid shared ownership");
      report.accept(Map.of("method","integer-inward-support-ears","modifiedShells",modified,"omittedSupportMvtArea",omitted,
        "addedSupportMvtArea",0,"protectedClassBufferXorMvtArea",0,"configuredMaximumOriginalArcDistanceMvt",EPSILON,"triggerRingVertices",TRIGGER));
      return output;
    } catch(com.onthegomap.planetiler.geo.GeometryException e) {throw new IllegalArgumentException("GEBCO portrayal decode failed",e);}
  }
  private static Point point(Coordinate c) {
    if(c.x*UNITS!=Math.rint(c.x*UNITS)||c.y*UNITS!=Math.rint(c.y*UNITS))throw new IllegalArgumentException("GEBCO portrayal requires integer vertices");
    return new Point(Math.round(c.x*UNITS),Math.round(c.y*UNITS));
  }
  private static void integer(Geometry geometry) {for(var c:geometry.getCoordinates())point(c);}
  private static long cross(Point a,Point b,Point c) {return (b.x-a.x)*(c.y-a.y)-(b.y-a.y)*(c.x-a.x);}
  private static boolean unlocked(Point p,Set<Point> blocked) {return !blocked.contains(p)&&p.x>81&&p.x<4015&&p.y>81&&p.y<4015;}
  private static List<Point> ring(LinearRing ring,boolean ccw) {
    var c=ring.getCoordinates();if(Orientation.isCCW(c)!=ccw) {c=c.clone();org.locationtech.jts.geom.CoordinateArrays.reverse(c);}
    var result=new ArrayList<Point>();for(int i=0;i<c.length-1;i++)result.add(point(c[i]));return result;
  }
  private static LinearRing geometry(List<Point> points,List<Integer> ids) {
    var c=new Coordinate[ids.size()+1];for(int i=0;i<ids.size();i++)c[i]=points.get(ids.get(i)).coordinate();c[c.length-1]=c[0].copy();return FACTORY.createLinearRing(c);
  }
  private static List<Integer> between(int a,int c,int size) {
    var result=new ArrayList<Integer>();for(int i=(a+1)%size;i!=c;i=(i+1)%size)result.add(i);return result;
  }
  static Polygon reduce(Polygon polygon,Set<Point> blocked) {
    var original=ring(polygon.getExteriorRing(),true);var ids=new ArrayList<Integer>();for(int i=0;i<original.size();i++)ids.add(i);
    var all=new HashSet<Point>();for(var coordinate:polygon.getCoordinates())all.add(point(coordinate));
    var tree=new STRtree();for(var p:all)tree.insert(new Envelope(p.x,p.x,p.y,p.y),p);tree.build();
    for(int lap=0;lap<14;lap++) {
      int n=ids.size();var remove=new boolean[n];int count=0;
      for(int i=0;i<n;i++) {
        int previous=(i+n-1)%n,next=(i+1)%n;if(remove[previous]||remove[next])continue;
        var a=original.get(ids.get(previous));var b=original.get(ids.get(i));var c=original.get(ids.get(next));
        if(!unlocked(a,blocked)||!unlocked(b,blocked)||!unlocked(c,blocked)||cross(a,b,c)<0)continue;
        long dx=c.x-a.x,dy=c.y-a.y,length=dx*dx+dy*dy;if(length==0)continue;
        var skipped=between(ids.get(previous),ids.get(next),original.size());boolean eligible=true;var own=new HashSet<Point>();own.add(a);own.add(c);
        for(int index:skipped) {
          var p=original.get(index);own.add(p);long dot=(p.x-a.x)*dx+(p.y-a.y)*dy,turn=(p.x-a.x)*dy-(p.y-a.y)*dx;
          if(dot<0||dot>length||turn*turn>(long)EPSILON*EPSILON*length) {eligible=false;break;}
        }
        if(!eligible)continue;
        var envelope=new Envelope(Math.min(a.x,Math.min(b.x,c.x)),Math.max(a.x,Math.max(b.x,c.x)),Math.min(a.y,Math.min(b.y,c.y)),Math.max(a.y,Math.max(b.y,c.y)));
        for(Object value:tree.query(envelope)) {
          var p=(Point)value;
          if(cross(a,b,p)>=0&&cross(b,c,p)>=0&&cross(c,a,p)>=0&&!own.contains(p)) {eligible=false;break;}
        }
        if(eligible&&count<n-3) {remove[i]=true;count++;}
      }
      if(count==0)break;
      var retained=new ArrayList<Integer>();for(int i=0;i<n;i++)if(!remove[i])retained.add(ids.get(i));ids=retained;
    }
    if(ids.size()==original.size()||ids.size()<3||new HashSet<>(ids.stream().map(original::get).toList()).size()<3)return polygon;
    var holes=new LinearRing[polygon.getNumInteriorRing()];for(int i=0;i<holes.length;i++)holes[i]=polygon.getInteriorRingN(i);
    var prepared=org.locationtech.jts.geom.prep.PreparedGeometryFactory.prepare(polygon);
    var originalEdges=new STRtree();
    for(int r=-1;r<polygon.getNumInteriorRing();r++) {
      var c=(r<0?polygon.getExteriorRing():polygon.getInteriorRingN(r)).getCoordinates();
      for(int i=1;i<c.length;i++) {var line=FACTORY.createLineString(new Coordinate[]{c[i-1],c[i]});originalEdges.insert(line.getEnvelopeInternal(),line);}
    }
    originalEdges.build();var intersector=new org.locationtech.jts.algorithm.RobustLineIntersector();
    for(int attempt=0;attempt<8;attempt++) {
      var proposed=FACTORY.createPolygon(geometry(original,ids),holes);
      if(proposed.isValid()&&overlay(proposed,polygon,OverlayNG.DIFFERENCE).getArea()==0)return proposed;
      var edges=new ArrayList<Edge>();
      for(int j=0;j<ids.size();j++) {
        int start=ids.get(j),end=ids.get((j+1)%ids.size());var a=original.get(start);var b=original.get(end);
        edges.add(new Edge(0,j,start,end,(end-start+original.size())%original.size()>1,a,b,FACTORY.createLineString(new Coordinate[]{a.coordinate(),b.coordinate()})));
      }
      for(int h=0;h<holes.length;h++) {
        var values=ring(holes[h],false);
        for(int j=0;j<values.size();j++) {var a=values.get(j);var b=values.get((j+1)%values.size());edges.add(new Edge(h+1,j,j,(j+1)%values.size(),false,a,b,FACTORY.createLineString(new Coordinate[]{a.coordinate(),b.coordinate()})));}
      }
      var index=new STRtree();for(var edge:edges)index.insert(edge.geometry.getEnvelopeInternal(),edge);index.build();var restore=new HashSet<Integer>();
      for(var edge:edges)if(edge.novel) {
        var chord=edge.geometry.getCoordinates();
        var midpoint=FACTORY.createPoint(new Coordinate((chord[0].x+chord[1].x)*.5,(chord[0].y+chord[1].y)*.5));
        if(!prepared.covers(midpoint))restore.add(edge.position);
        for(Object value:originalEdges.query(edge.geometry.getEnvelopeInternal())) {
          var c=((LineString)value).getCoordinates();intersector.computeIntersection(chord[0],chord[1],c[0],c[1]);
          if(intersector.hasIntersection()&&intersector.getIntersectionNum()==1&&!intersector.getIntersection(0).equals2D(chord[0])&&!intersector.getIntersection(0).equals2D(chord[1]))restore.add(edge.position);
        }
        for(Object value:index.query(edge.geometry.getEnvelopeInternal())) {
          var other=(Edge)value;if(edge==other)continue;
          var c=other.geometry.getCoordinates();intersector.computeIntersection(chord[0],chord[1],c[0],c[1]);if(!intersector.hasIntersection())continue;
          boolean common=edge.a.equals(other.a)||edge.a.equals(other.b)||edge.b.equals(other.a)||edge.b.equals(other.b);
          if(common&&intersector.getIntersectionNum()==1)continue;
          restore.add(edge.position);if(other.novel)restore.add(other.position);
        }
      }
      if(restore.isEmpty())return polygon;
      var rebuilt=new ArrayList<Integer>();
      for(int i=0;i<ids.size();i++) {rebuilt.add(ids.get(i));if(restore.contains(i))rebuilt.addAll(between(ids.get(i),ids.get((i+1)%ids.size()),original.size()));}
      ids=rebuilt;
    }
    return polygon;
  }
  static List<VectorTile.Feature> periodicCore(List<VectorTile.Feature> input,Consumer<Map<String,Object>> report) {
    var output=new ArrayList<VectorTile.Feature>();var geometries=new ArrayList<Geometry>();double changed=0;
    var core=FACTORY.toGeometry(new Envelope(0,256,0,256));var left=FACTORY.toGeometry(new Envelope(0,5,0,256));var right=FACTORY.toGeometry(new Envelope(251,256,0,256));
    try {
      for(var feature:input) {
        var original=feature.geometry().decode();var owned=polygonal(overlay(original,core,OverlayNG.INTERSECTION));
        var west=AffineTransformation.translationInstance(-256,0).transform(polygonal(overlay(owned,right,OverlayNG.INTERSECTION)));
        var east=AffineTransformation.translationInstance(256,0).transform(polygonal(overlay(owned,left,OverlayNG.INTERSECTION)));
        var result=union(List.of(west,owned,east));integer(result);
        if(!result.isValid()||overlay(owned,polygonal(overlay(result,core,OverlayNG.INTERSECTION)),OverlayNG.SYMDIFFERENCE).getArea()!=0)
          throw new IllegalArgumentException("GEBCO periodic core changed owned water");
        var strip=FACTORY.toGeometry(new Envelope(251,261,0,256));
        if(overlay(polygonal(overlay(result,strip,OverlayNG.INTERSECTION)),polygonal(overlay(AffineTransformation.translationInstance(256,0).transform(result),strip,OverlayNG.INTERSECTION)),OverlayNG.SYMDIFFERENCE).getArea()!=0)
          throw new IllegalArgumentException("GEBCO periodic strip mismatch");
        changed+=overlay(result,original,OverlayNG.SYMDIFFERENCE).getArea()*UNITS*UNITS;
        var encoded=VectorTile.encodeGeometry(result.norm().reverse());var decoded=encoded.decode();integer(decoded);if(overlay(result,decoded,OverlayNG.SYMDIFFERENCE).getArea()!=0)throw new IllegalArgumentException("GEBCO periodic encoding changed certified geometry");geometries.add(decoded);output.add(feature.copyWithIdAndGeometry(0,encoded));
      }
    }catch(com.onthegomap.planetiler.geo.GeometryException e) {throw new IllegalArgumentException("GEBCO periodic decode failed",e);}
    var noded=GebcoBathymetryMain.nodeSharedVertices(geometries,UNITS);
    try {
      for(int i=0;i<noded.size();i++) {
        var encoded=VectorTile.encodeGeometry(noded.get(i).norm().reverse());var decoded=encoded.decode();integer(decoded);
        if(overlay(geometries.get(i),decoded,OverlayNG.SYMDIFFERENCE).getArea()!=0)throw new IllegalArgumentException("GEBCO periodic shared noding changed geometry");
        output.set(i,output.get(i).copyWithIdAndGeometry(0,encoded));geometries.set(i,decoded);
      }
    }catch(com.onthegomap.planetiler.geo.GeometryException e) {throw new IllegalArgumentException("GEBCO periodic noding decode failed",e);}
    if(!GebcoBathymetryMain.exactSharedBoundaryCertificate(geometries,union(geometries),UNITS))throw new IllegalArgumentException("GEBCO periodic ownership invalid");
    report.accept(Map.of("method","z0-owned-core-periodic-copies","ownedCoreXorMvtArea",0,"fullPeriodicStripXorMvtArea",0,"changedBufferMvtArea",changed));
    return output;
  }
  private static void polygons(Geometry g,List<Geometry> output) {if(g instanceof Polygon&&!g.isEmpty())output.add(g);else if(g instanceof GeometryCollection)for(int i=0;i<g.getNumGeometries();i++)polygons(g.getGeometryN(i),output);}
  private static Geometry polygonal(Geometry g) {var parts=new ArrayList<Geometry>();polygons(g,parts);return union(parts);}
  private static Geometry union(List<Geometry> geometries) {var parts=geometries.stream().filter(g->!g.isEmpty()).toList();return parts.isEmpty()?FACTORY.createPolygon():UnaryUnionNG.union(parts,new PrecisionModel());}
  private static Geometry overlay(Geometry a,Geometry b,int operation) {return OverlayNG.overlay(a,b,operation,new PrecisionModel());}
}
