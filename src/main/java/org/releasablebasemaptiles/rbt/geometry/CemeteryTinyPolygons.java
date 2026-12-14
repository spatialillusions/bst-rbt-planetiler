package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.stats.Stats;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.simplify.DouglasPeuckerSimplifier;

/** Shared experimental renderer, originally cemetery-only; broader clipping/order parity remains open. */
public final class CemeteryTinyPolygons {
  private CemeteryTinyPolygons() {}
  private static final LongAdder INPUTS=new LongAdder(), REDUCED=new LongAdder(), DROPPED=new LongAdder(), OUTPUTS=new LongAdder(), EMPTY_COMMANDS=new LongAdder();
  public static boolean enabled(String layer,int zoom) {
    String mode=System.getProperty("rbt.tiny_polygon_reduction","off");
    return mode.equals("military") && layer.equals("us_military_installations_polygon") && zoom>=9 && zoom<=13 ||
      zoom<13 && (mode.equals("cemeteries") && layer.equals("cemetery_polygon") && zoom>=9 ||
      mode.equals("landcover") && layer.equals("landcover_polygon") && zoom>=4);
  }
  public static boolean usesImportOrder(String layer) {
    return TippecanoePolygonGrid.enabled(layer) && (layer.equals("landcover_polygon") ||
      layer.equals("us_military_installations_polygon") && "military".equals(System.getProperty("rbt.tiny_polygon_reduction","off")));
  }
  public static void reset() { INPUTS.reset(); REDUCED.reset(); DROPPED.reset(); OUTPUTS.reset(); EMPTY_COMMANDS.reset(); }
  public static Map<String,Long> diagnostics() { return Map.of("inputTileFeatures",INPUTS.sum(),"featuresWithReducedRings",REDUCED.sum(),"droppedTileFeatures",DROPPED.sum(),"outputTileFeatures",OUTPUTS.sum(),"emptyCommandTileFeatures",EMPTY_COMMANDS.sum()); }
  public static int scale(int zoom) {
    if (zoom<4 || zoom>13) throw new IllegalArgumentException("Raw polygon precision is supported only at z4–13");
    return 32-zoom-12;
  }
  private static long round(double value) { return (long)(value<0?Math.ceil(value-.5):Math.floor(value+.5)); }
  private static boolean counterClockwise(LineString ring,boolean originalGrid) {
    // A clipped self-intersecting ring can have a different highest-vertex
    // orientation from its signed area. The native reducer uses signed area;
    // disagreeing here can turn an exterior into an orphan hole and drop it.
    return originalGrid ?
      org.locationtech.jts.algorithm.Area.ofRingSigned(ring.getCoordinateSequence()) < 0 :
      Orientation.isCCW(ring.getCoordinateSequence());
  }
  static Geometry orient(Geometry geometry,boolean originalGrid) {
    if (geometry instanceof Polygon polygon) {
      var shell=(LinearRing)polygon.getExteriorRing(); if (!counterClockwise(shell,originalGrid)) shell=(LinearRing)shell.reverse();
      var holes=new LinearRing[polygon.getNumInteriorRing()];
      for(int i=0;i<holes.length;i++) { holes[i]=(LinearRing)polygon.getInteriorRingN(i); if(counterClockwise(holes[i],originalGrid))holes[i]=(LinearRing)holes[i].reverse(); }
      return geometry.getFactory().createPolygon(shell,holes);
    }
    if (geometry instanceof MultiPolygon) {
      var parts=new Polygon[geometry.getNumGeometries()]; for(int i=0;i<parts.length;i++)parts[i]=(Polygon)orient(geometry.getGeometryN(i),originalGrid);
      return geometry.getFactory().createMultiPolygon(parts);
    }
    throw new IllegalArgumentException("Raw cemetery input must be polygonal");
  }
  private static Geometry snappedCopy(Geometry geometry,double factor,boolean originalGrid) {
    Geometry copy=orient(geometry,originalGrid).copy();
    copy.apply(new CoordinateSequenceFilter() {
      @Override public void filter(CoordinateSequence sequence,int index) { sequence.setOrdinate(index,0,round(sequence.getX(index)*factor)/factor);sequence.setOrdinate(index,1,round(sequence.getY(index)*factor)/factor); }
      @Override public boolean isDone(){return false;}
      @Override public boolean isGeometryChanged(){return true;}
    });return copy;
  }
  /** Called in global tile units before slicing, preserving integer world32 vertices. */
  public static Geometry sourceGeometry(Geometry geometry,int zoom) { return sourceGeometry(geometry,zoom,null); }
  public static Geometry sourceGeometry(Geometry geometry,int zoom,String layer) { return snappedCopy(geometry,1L<<(32-zoom),TippecanoePolygonGrid.enabled(layer)); }
  /** Called on clipped geometry in local 256-pixel tile units, before encoding. */
  public static Geometry intermediateGeometry(Geometry geometry,int zoom) { return intermediateGeometry(geometry,zoom,null); }
  public static Geometry intermediateGeometry(Geometry geometry,int zoom,String layer) { return snappedCopy(geometry,(1L<<(32-zoom))/256d,TippecanoePolygonGrid.enabled(layer)); }
  public static long orderingId(Geometry world,String layer,int zoom,long fallback) {
    boolean nativeOrder=usesImportOrder(layer);
    // Native uncut import keys are assigned once by the profile, before clipping.
    if(nativeOrder)return fallback;
    if(!enabled(layer,zoom)&&!nativeOrder)return fallback;
    // Candidate order uses the oriented, uncut feature's arbitrary-vertex index.
    // Input tie order and Tippecanoe's full serializer behavior need a CLI oracle.
    var coordinates=orient(world,TippecanoePolygonGrid.enabled(layer)).getCoordinates(); if(coordinates.length==0)return 0;
    long total=0;for(var coordinate:coordinates)total+=round(coordinate.x*0x1.0p32)+round(coordinate.y*0x1.0p32);
    var point=coordinates[(int)Long.remainderUnsigned(total,coordinates.length)];
    long x=round(point.x*0x1.0p32),y=round(point.y*0x1.0p32);
    return PointOrder.quadkey(x,y);
  }
  public static VectorTile.VectorGeometry fill(double buffer,String layer,int zoom) {
    var geometry=VectorTile.encodeFill(buffer);return enabled(layer,zoom)?geometry.rescale(scale(zoom)):geometry;
  }
  private static void appendRing(LineString ring,double factor,List<TinyPolygonReducer.Command> output) {
    var coordinates=ring.getCoordinateSequence();
    for(int i=0;i<coordinates.size();i++)output.add(new TinyPolygonReducer.Command(i==0?1:2,round(coordinates.getX(i)*factor),round(coordinates.getY(i)*factor)));
  }
  private static void append(Geometry geometry,double factor,List<TinyPolygonReducer.Command> output) {
    if(geometry instanceof Polygon polygon) {
      appendRing(polygon.getExteriorRing(),factor,output);for(int i=0;i<polygon.getNumInteriorRing();i++)appendRing(polygon.getInteriorRingN(i),factor,output);
    } else if(geometry instanceof MultiPolygon)for(int i=0;i<geometry.getNumGeometries();i++)append(geometry.getGeometryN(i),factor,output);
    else throw new IllegalArgumentException("Decoded raw cemetery geometry is not polygonal");
  }
  private static Geometry geometry(List<TinyPolygonReducer.Command> commands,double factor) {
    var factory=GeoUtils.JTS_FACTORY;var polygons=new ArrayList<Polygon>(); LinearRing shell=null;var holes=new ArrayList<LinearRing>();
    for(int start=0;start<commands.size();) {
      int end=start+1;while(end<commands.size() && commands.get(end).operation()==2)end++;
      double area=TinyPolygonReducer.signedArea(commands,start,end);
      if(area!=0) {
        var coordinates=new Coordinate[end-start];for(int i=start;i<end;i++)coordinates[i-start]=new Coordinate(commands.get(i).x()/factor,commands.get(i).y()/factor);
        if(coordinates.length<4 || !coordinates[0].equals2D(coordinates[coordinates.length-1]))throw new IllegalArgumentException("Reduced cemetery ring is not closed");
        var ring=factory.createLinearRing(coordinates);
        if(area>0) { if(shell!=null)polygons.add(factory.createPolygon(shell,holes.toArray(LinearRing[]::new)));shell=ring;holes.clear(); }
        else { if(shell==null)throw new IllegalArgumentException("Reduced cemetery hole has no exterior");holes.add(ring); }
      }
      start=end;
    }
    if(shell!=null)polygons.add(factory.createPolygon(shell,holes.toArray(LinearRing[]::new)));
    return factory.createMultiPolygon(polygons.toArray(Polygon[]::new));
  }
  public static List<VectorTile.Feature> process(List<VectorTile.Feature> features,int zoom,Stats stats,int maximumVertices,double tolerance) throws Exception {
    var ordered=new ArrayList<>(features);ordered.sort((a,b)->Long.compareUnsigned(a.id(),b.id()));
    // --extra-detail affects final encoding, not the original line-detail
    // simplification/tiny-polygon threshold (tile.cpp keeps line_detail=12).
    var reducer=new TinyPolygonReducer(zoom,12,2,0);var output=new ArrayList<VectorTile.Feature>();double factor=(1L<<(32-zoom))/256d;
    for(var feature:ordered) {
      INPUTS.increment();if(feature.geometry().scale()!=scale(zoom))throw new IllegalArgumentException("Raw cemetery precision was lost before tile processing");
      // The renderer can quantize a nonempty clipped source to no commands.
      // SDK decoding then returns EMPTY_GEOMETRY (a GeometryCollection), not a
      // polygon. The original reducer's verified empty-feature case emits
      // nothing without touching its accumulator. Check the command stream
      // itself; an arbitrary non-polygonal decode remains an error below.
      if(feature.geometry().commands().length==0){EMPTY_COMMANDS.increment();DROPPED.increment();continue;}
      boolean originalGrid=TippecanoePolygonGrid.enabled(feature.layer());
      Geometry raw=originalGrid?feature.geometry().decodeSignedArea():feature.geometry().decode();
      boolean oversized = raw.getNumPoints() > maximumVertices;
      if (oversized || raw.getNumPoints() > TinyPolygonReducer.MAXIMUM_COMMANDS) {
        TilePolygonRecovery.warn(feature, zoom, raw.getNumPoints(), Math.min(maximumVertices,
          TinyPolygonReducer.MAXIMUM_COMMANDS), stats, "tiny_cemetery");
      }
      int before = output.size();
      if (raw.getNumPoints() <= TinyPolygonReducer.MAXIMUM_COMMANDS) {
        reduce(raw, feature, reducer, zoom, stats, maximumVertices, tolerance, factor, originalGrid, oversized, output);
      } else {
        var parts = new ArrayList<Geometry>();
        var partition = OversizedGeometry.split(raw, TinyPolygonReducer.MAXIMUM_COMMANDS, 0,
          piece -> parts.add(orient(piece, originalGrid)));
        if (partition.dropped() > 0) stats.dataError("tiny_cemetery_oversized_collapsed");
        for (var part : parts) {
          reduce(part, feature, reducer, zoom, stats, maximumVertices, tolerance, factor, originalGrid, true, output);
        }
      }
      int emitted = output.size() - before;
      if (emitted == 0) DROPPED.increment();
      else OUTPUTS.add(emitted);
    }
    return output;
  }

  private static void reduce(Geometry raw, VectorTile.Feature feature, TinyPolygonReducer reducer, int zoom,
      Stats stats, int maximum, double tolerance, double factor, boolean originalGrid, boolean warned,
      List<VectorTile.Feature> output) throws Exception {
    var commands=new ArrayList<TinyPolygonReducer.Command>();append(raw,factor,commands);var reduced=reducer.reduce(commands);
    if(reduced.reducedAway())REDUCED.increment();
    if(reduced.commands().isEmpty())return;
    Geometry result=geometry(reduced.commands(),factor);
    if(reduced.stillNeedsSimplification())result=originalGrid?TippecanoePolygonSimplifier.simplify(result,zoom,tolerance):DouglasPeuckerSimplifier.simplify(result,tolerance);
    long id = usesImportOrder(feature.layer()) ? feature.id() : 0;
    boolean wagyu = NativeWagyu.enabled(feature.layer());
    int repairMaximum = wagyu ? Math.min(maximum, 2_000_000) : maximum;
    if (result.getNumPoints() > repairMaximum) {
      if (!warned) TilePolygonRecovery.warn(feature, zoom, result.getNumPoints(), repairMaximum, stats, "tiny_cemetery");
      if (originalGrid && !wagyu) result=TippecanoePolygonGrid.tileGeometry(result,zoom);
      output.addAll(TilePolygonRecovery.recover(result, feature, id, zoom, repairMaximum, stats, "tiny_cemetery"));
      return;
    }
    if(wagyu) {
      try { result=NativeWagyu.clean(result,zoom,"military-per-feature-z"+zoom,maximum); }
      catch (NativeLandcoverUnion.OutputBudgetExceeded excess) {
        if (!warned) TilePolygonRecovery.warn(feature, zoom, stats, "tiny_cemetery", excess.getMessage());
        output.addAll(TilePolygonRecovery.recover(result, feature, id, zoom, repairMaximum, stats, "tiny_cemetery"));
        return;
      }
    }
    else {
      if(originalGrid)result=TippecanoePolygonGrid.tileGeometry(result,zoom);
      result=GeoUtils.snapAndFixPolygon(result,new PrecisionModel(16<<RbtPrecision.outputScale(zoom)),stats,"tiny_cemetery");
    }
    if(result.isEmpty())return;
    if(!(result instanceof Polygonal)||!result.isValid())throw new IllegalArgumentException("Reduced cemetery output violates area requirements");
    if (result.getNumPoints() > maximum) {
      if (!warned) TilePolygonRecovery.warn(feature, zoom, result.getNumPoints(), maximum, stats, "tiny_cemetery");
      output.addAll(TilePolygonRecovery.recover(result, feature, id, zoom, maximum, stats, "tiny_cemetery"));
      return;
    }
    var encoded=VectorTile.encodeGeometry(orient(result,originalGrid),RbtPrecision.outputScale(zoom));
    if(!encoded.isEmpty())output.add(feature.copyWithIdAndGeometry(id,encoded));
  }
}
