package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.Planetiler;
import com.onthegomap.planetiler.Profile;
import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;

/** Opt-in static-only candidate encoder; uses the installed pinned Planetiler SDK.
 * No OSM source, download, source retirement or production default is involved. */
public final class GebcoBathymetryMain {
  private GebcoBathymetryMain() {}
  static final Set<Integer> DEPTHS=Set.of(200,1000,2000,3000,4000,5000,6000,7000,8000,9000,10000);
  @FunctionalInterface private interface PartitionReporter { void accept(double missing,double excess,Map<String,Object> junctions); }
  private record Band(VectorTile.Feature prototype,Geometry geometry) {}
  private record GridPoint(long x,long y) {}
  private static final class SharedBoundaryCoordinates extends org.locationtech.jts.geom.util.GeometryEditor.CoordinateOperation {
    private final org.locationtech.jts.index.strtree.STRtree points;private final int units;
    SharedBoundaryCoordinates(org.locationtech.jts.index.strtree.STRtree points,int units) {this.points=points;this.units=units;}
    @Override public org.locationtech.jts.geom.Coordinate[] edit(org.locationtech.jts.geom.Coordinate[] coordinates,Geometry parent) {
      var result=new ArrayList<org.locationtech.jts.geom.Coordinate>();
      for(int i=0;i<coordinates.length;i++) {
        var a=coordinates[i];result.add(a.copy());if(i+1==coordinates.length)break;
        var b=coordinates[i+1];long ax=Math.round(a.x*units),ay=Math.round(a.y*units),bx=Math.round(b.x*units),by=Math.round(b.y*units);
        long dx=bx-ax,dy=by-ay;if(dx==0&&dy==0)continue;
        var between=new ArrayList<GridPoint>();
        for(Object value:points.query(new org.locationtech.jts.geom.Envelope(ax,bx,ay,by))) {
          var point=(GridPoint)value;
          if(point.x()==ax&&point.y()==ay||point.x()==bx&&point.y()==by)continue;
          if((point.x()-ax)*dy==(point.y()-ay)*dx)between.add(point);
        }
        between.sort((p,q)->dx!=0?Long.compare(p.x(),q.x())*(dx>0?1:-1):Long.compare(p.y(),q.y())*(dy>0?1:-1));
        for(var point:between)result.add(new org.locationtech.jts.geom.Coordinate(point.x()/(double)units,point.y()/(double)units));
      }
      return result.toArray(org.locationtech.jts.geom.Coordinate[]::new);
    }
  }

  public static final class BathymetryProfile implements Profile {
    private final Map<String,Integer> zooms;
    private final Map<String,String> inputMetadata;
    final java.util.concurrent.atomic.LongAdder processingFailures=new java.util.concurrent.atomic.LongAdder();
    final java.util.concurrent.ConcurrentLinkedQueue<String> failureSamples=new java.util.concurrent.ConcurrentLinkedQueue<>();
    final java.util.concurrent.atomic.LongAdder portrayedTiles=new java.util.concurrent.atomic.LongAdder();
    final java.util.concurrent.ConcurrentLinkedQueue<Map<String,Object>> portrayalSamples=new java.util.concurrent.ConcurrentLinkedQueue<>();
    final java.util.concurrent.atomic.LongAdder reconciledTiles=new java.util.concurrent.atomic.LongAdder();
    final java.util.concurrent.atomic.DoubleAdder reconciledMissing=new java.util.concurrent.atomic.DoubleAdder(),reconciledExcess=new java.util.concurrent.atomic.DoubleAdder();
    final java.util.concurrent.ConcurrentLinkedQueue<Map<String,Object>> reconciliationSamples=new java.util.concurrent.ConcurrentLinkedQueue<>();
    public BathymetryProfile(Map<String,Integer> zooms) { this(zooms,Map.of()); }
    BathymetryProfile(Map<String,Integer> zooms,Map<String,String> inputMetadata) { this.zooms=Map.copyOf(zooms);this.inputMetadata=Map.copyOf(inputMetadata); }
    @Override public void processFeature(SourceFeature source,FeatureCollector features) {
      try { processFeatureInternal(source,features); }
      catch(RuntimeException failure) { recordFailure(failure); throw failure; }
    }
    private void recordFailure(RuntimeException failure) {
      processingFailures.increment();
      if(failureSamples.size()<20)failureSamples.add(failure.toString());
    }
    private void processFeatureInternal(SourceFeature source,FeatureCollector features) {
      Integer zoom=zooms.get(source.getSource());
      if(zoom==null)throw new IllegalArgumentException("Unregistered GEBCO source");
      Object raw=source.tags().get("depth");
      if(!(raw instanceof Number n)||!DEPTHS.contains(n.intValue()))throw new IllegalArgumentException("Invalid GEBCO depth");
      int depth=((Number)raw).intValue();
      Geometry world;
      try { world=GebcoTileLattice.node(source.worldGeometry(),zoom); }
      catch(com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("GEBCO source projection failed",e); }
      if(!(world instanceof org.locationtech.jts.geom.Polygonal))throw new IllegalArgumentException("GEBCO source must be polygonal");
      var feature=features.geometry("bathymetry_polygon",world).setId(0).setZoomRange(zoom,zoom)
        .setBufferPixels(5).setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0)
        .setPixelTolerance(0).setPixelToleranceAtMaxZoom(0).setPixelToleranceOverrides(z->0)
        .setAttr("depth",depth);
      if(depth<10000)feature.setAttr("depth_max",depth==200?1000:depth+1000);
      Object upper=source.tags().get("depth_max");
      if(depth==10000&&upper!=null||depth<10000&&(!(upper instanceof Number upperNumber)||upperNumber.intValue()!=(depth==200?1000:depth+1000)))
        throw new IllegalArgumentException("Invalid GEBCO depth_max");
    }
    @Override public List<VectorTile.Feature> postProcessLayerFeatures(String layer,int zoom,List<VectorTile.Feature> features) {
      // Entire-tile callback runs first and supplies the canonical global origin.
      return features;
    }
    @Override public Map<String,List<VectorTile.Feature>> postProcessTileFeatures(com.onthegomap.planetiler.geo.TileCoord tile,Map<String,List<VectorTile.Feature>> layers) {
      if(!layers.containsKey("bathymetry_polygon"))return layers;
      try {
        var result=new LinkedHashMap<>(layers);
        result.put("bathymetry_polygon",partitionAtTile(tile,layers.get("bathymetry_polygon"),(missing,excess,junctions)->{
        reconciledTiles.increment();reconciledMissing.add(missing);reconciledExcess.add(excess);
        if(reconciliationSamples.size()<20)reconciliationSamples.add(Map.of("zoom",tile.z(),"x",tile.x(),"y",tile.y(),"kind",missing+excess==0?"exact-shared-boundary-validation":"canonical-support","missingMvtArea",missing,"excessMvtArea",excess,"constrainedSupportJunctions",junctions));
        }));
        result.put("bathymetry_polygon",GebcoTilePortrayal.apply(tile,result.get("bathymetry_polygon"),stats->{
          portrayedTiles.increment();if(portrayalSamples.size()<20) {var row=new LinkedHashMap<String,Object>(stats);row.put("zoom",tile.z());row.put("x",tile.x());row.put("y",tile.y());portrayalSamples.add(row);}
        }));return result;
      }
      catch(RuntimeException failure) { recordFailure(failure); throw failure; }
    }
    @Override public String name() { return "GEBCO bathymetry candidate"; }
    @Override public String version() { return "1"; }
    @Override public String attribution() { return "<a href='https://www.gebco.net/data-products-gridded-bathymetry-data/gebco2026-grid'>GEBCO Compilation Group (2026) GEBCO 2026 Grid</a> (DOI: 10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa); Natural Earth; © OpenStreetMap contributors"; }
    @Override public Map<String,String> extraArchiveMetadata() { var result=new LinkedHashMap<>(Map.of("rbt:status","candidate-qualification-required","rbt:osm_source_read","false",
      "rbt:bathymetry_source","GEBCO Compilation Group (2026) GEBCO 2026 Grid; Natural Earth/OSM ocean masks; not for navigation or safety at sea",
      "rbt:bathymetry_source_doi","10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa",
      "license","[{\"name\":\"GEBCO Compilation Group (2026) GEBCO 2026 Grid\",\"license\":\"Public domain; retain acknowledgement and source terms; not for navigation or safety at sea\",\"url\":\"https://www.gebco.net/data-products-gridded-bathymetry-data/gebco2026-grid\",\"doi\":\"10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa\"},{\"name\":\"Natural Earth\",\"license\":\"Public domain\"},{\"name\":\"OpenStreetMap ocean mask\",\"license\":\"ODbL 1.0\",\"url\":\"https://www.openstreetmap.org/copyright\"}]"));result.putAll(inputMetadata);return Map.copyOf(result); }
    Map<String,Object> diagnostics() { return Map.of("reconciledTiles",reconciledTiles.sum(),"missingMvtArea",reconciledMissing.sum(),"excessMvtArea",reconciledExcess.sum(),"samples",List.copyOf(reconciliationSamples),"portrayedTiles",portrayedTiles.sum(),"portrayalSamples",List.copyOf(portrayalSamples)); }
  }

  /** Always dissolve equal-depth shard edges, including when a collection is valid.
   * All shared vertices have already been quantized by the same SDK lattice. */
  static List<VectorTile.Feature> dissolve(List<VectorTile.Feature> features,int zoom) {
    return dissolve(features,zoom,(missing,excess,junctions)->{});
  }
  static List<VectorTile.Feature> partitionAtTile(com.onthegomap.planetiler.geo.TileCoord tile,List<VectorTile.Feature> features) {
    return partitionAtTile(tile,features,(missing,excess,junctions)->{});
  }
  private static List<VectorTile.Feature> partitionAtTile(com.onthegomap.planetiler.geo.TileCoord tile,List<VectorTile.Feature> features,PartitionReporter report) {
    int scale=RbtPrecision.outputScale(tile.z());double x=tile.x()*256d,y=tile.y()*256d;
    return translate(dissolve(translate(features,x,y,scale),tile.z(),report),-x,-y,scale);
  }
  private static List<VectorTile.Feature> translate(List<VectorTile.Feature> features,double x,double y,int scale) {
    if(x==0&&y==0)return features;
    var output=new ArrayList<VectorTile.Feature>();
    try {
      for(var feature:features) {
        var geometry=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(x,y).transform(feature.geometry().rescale(scale).decode());
        requireIntegerCoordinates(geometry,16<<scale);
        output.add(feature.copyWithIdAndGeometry(0,VectorTile.encodeGeometry(geometry,scale)));
      }
    } catch(com.onthegomap.planetiler.geo.GeometryException e) {throw new IllegalArgumentException("GEBCO global tile-frame translation failed",e);}
    return output;
  }
  private static List<VectorTile.Feature> dissolve(List<VectorTile.Feature> features,int zoom,PartitionReporter report) {
    Map<Map<String,Object>,List<VectorTile.Feature>> groups=new LinkedHashMap<>();
    for(var feature:features)groups.computeIfAbsent(feature.tags(),ignored->new ArrayList<>()).add(feature);
    var output=new ArrayList<VectorTile.Feature>();
    int scale=RbtPrecision.outputScale(zoom); var precision=new PrecisionModel(16<<scale);
    var bands=new ArrayList<Band>();
    for(var group:groups.values()) {
      List<Geometry> parts=new ArrayList<>();
      try {
        for(var feature:group)parts.add(feature.geometry().rescale(scale).decode());
        var geometry=UnaryUnionNG.union(parts,precision);
        if(geometry.isEmpty())continue;
        if(!geometry.isValid()||!(geometry instanceof org.locationtech.jts.geom.Polygonal))
          throw new IllegalArgumentException("GEBCO equal-depth dissolve is invalid");
        bands.add(new Band(group.getFirst(),geometry));
      } catch(com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("GEBCO tile decode failed",e); }
    }
    if(bands.isEmpty())return output;
    bands.sort(java.util.Comparator.comparingInt(b->((Number)b.prototype().tags().get("depth")).intValue()));
    var linework=UnaryUnionNG.union(bands.stream().map(b->b.geometry().getBoundary()).toList(),precision);
    var polygonizer=new org.locationtech.jts.operation.polygonize.Polygonizer();
    polygonizer.add(linework);
    var faces=polygonizer.getPolygons();
    if(!polygonizer.getInvalidRingLines().isEmpty())throw new IllegalArgumentException("Invalid joint GEBCO boundary graph");
    var prepared=bands.stream().map(b->org.locationtech.jts.geom.prep.PreparedGeometryFactory.prepare(b.geometry())).toList();
    var owned=new ArrayList<List<Geometry>>();for(var band:bands)owned.add(new ArrayList<>());
    for(Object value:faces) {
      var face=(org.locationtech.jts.geom.Polygon)value;var point=face.getInteriorPoint();
      for(int i=0;i<bands.size();i++)if(prepared.get(i).covers(point)) {
        // The only new decision is ownership of subpixel overlaps introduced
        // by quantization. Shallower depth wins, independent of feature order.
        owned.get(i).add(face);break;
      }
    }
    var partition=new ArrayList<Geometry>();
    for(int i=0;i<bands.size();i++) {
      var geometry=owned.get(i).isEmpty()?new org.locationtech.jts.geom.GeometryFactory().createPolygon():UnaryUnionNG.union(owned.get(i),precision);
      if(!geometry.isValid())throw new IllegalArgumentException("Invalid joint GEBCO face union");
      partition.add(geometry);
    }
    // This first fixed-grid union defines canonical supported water. Subsequent
    // checks measure the actual integer polygons, without snap-rounding them a
    // second time (which can itself move an already noded shoreline).
    var before=UnaryUnionNG.union(bands.stream().map(Band::geometry).toList(),precision);
    var originalPartition=List.copyOf(partition);
    var correction=reconcileSupport(partition,bands,before);
    Map<String,Object> junctions=new LinkedHashMap<>(constrainSupportJunctions(partition,before,originalPartition,16<<scale));
    if(!junctions.isEmpty())junctions.put("classDepths",bands.stream().map(b->b.prototype().tags().get("depth")).toList());
    List<Geometry> decodedPartition=new ArrayList<>();
    for(int i=0;i<bands.size();i++) {
      var geometry=partition.get(i);if(geometry.isEmpty())continue;
      requireIntegerCoordinates(geometry,16<<scale);
      try {
        // JTS normalize supplies canonical Cartesian shell/hole winding; reverse
        // for MVT y-down winding. No further precision reduction or fixing.
        geometry=geometry.norm().reverse();
        var encoded=VectorTile.encodeGeometry(geometry,scale);
        var decoded=encoded.decode();
        if(!decoded.isValid())throw new IllegalArgumentException("GEBCO quantized partition invalid");
        requireIntegerCoordinates(decoded,16<<scale);decodedPartition.add(decoded);
        output.add(bands.get(i).prototype().copyWithIdAndGeometry(0,encoded));
      } catch(com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("GEBCO partition decode failed",e); }
    }
    var after=physicalUnion(decodedPartition);
    if(floatingOverlay(before,after,org.locationtech.jts.operation.overlayng.OverlayNG.SYMDIFFERENCE).getArea()!=0)
      throw new IllegalArgumentException("GEBCO partition changed supported footprint");
    boolean renoded=false;
    if(!org.locationtech.jts.coverage.CoverageValidator.isValid(decodedPartition.toArray(Geometry[]::new))) {
      renoded=true;decodedPartition=nodeSharedVertices(decodedPartition,16<<scale);
      try {
        for(int i=0;i<output.size();i++) {
          var geometry=decodedPartition.get(i).norm().reverse();requireIntegerCoordinates(geometry,16<<scale);
          var encoded=VectorTile.encodeGeometry(geometry,scale);decodedPartition.set(i,encoded.decode());
          output.set(i,output.get(i).copyWithIdAndGeometry(0,encoded));
        }
      } catch(com.onthegomap.planetiler.geo.GeometryException e) {throw new IllegalArgumentException("GEBCO re-noded decode failed",e);}
      if(!org.locationtech.jts.coverage.CoverageValidator.isValid(decodedPartition.toArray(Geometry[]::new))&&
          !exactSharedBoundaryCertificate(decodedPartition,before,16<<scale)||
        floatingOverlay(before,physicalUnion(decodedPartition),org.locationtech.jts.operation.overlayng.OverlayNG.SYMDIFFERENCE).getArea()!=0)
        throw new IllegalArgumentException("GEBCO final integer coverage is invalid after exact shared noding");
    }
    if(renoded||correction[0]+correction[1]>0||!junctions.isEmpty())report.accept(correction[0]*(16<<scale)*(16<<scale),correction[1]*(16<<scale)*(16<<scale),junctions);
    return output;
  }

  private static List<GridSegment> integerSegments(List<Geometry> geometries,int units) {
    var result=new ArrayList<GridSegment>();var pieces=new ArrayList<Geometry>();int ringId=0;
    for(var geometry:geometries) { requireIntegerCoordinates(geometry,units);polygons(geometry,pieces); }
    for(var value:pieces) {
      var polygon=(org.locationtech.jts.geom.Polygon)value;
      for(int r=-1;r<polygon.getNumInteriorRing();r++) {
        var coords=(r<0?polygon.getExteriorRing():polygon.getInteriorRingN(r)).getCoordinates();
        for(int i=1;i<coords.length;i++) {
          var a=new GridPoint(Math.round(coords[i-1].x*units),Math.round(coords[i-1].y*units));
          var b=new GridPoint(Math.round(coords[i].x*units),Math.round(coords[i].y*units));
          if(!a.equals(b))result.add(new GridSegment(result.size(),ringId,a,b));
        }
        ringId++;
      }
    }
    return result;
  }
  private static org.locationtech.jts.index.strtree.STRtree segmentIndex(List<GridSegment> segments) {
    var index=new org.locationtech.jts.index.strtree.STRtree();
    for(var s:segments)index.insert(new org.locationtech.jts.geom.Envelope(s.a().x(),s.b().x(),s.a().y(),s.b().y()),s);
    index.build();return index;
  }
  private record RationalPoint(java.math.BigInteger x,java.math.BigInteger y,java.math.BigInteger denominator) {}
  private static RationalPoint exactIntersection(GridSegment a,GridSegment b) {
    long rx=a.b().x()-a.a().x(),ry=a.b().y()-a.a().y(),sx=b.b().x()-b.a().x(),sy=b.b().y()-b.a().y();
    long denominator=Math.subtractExact(Math.multiplyExact(rx,sy),Math.multiplyExact(ry,sx));if(denominator==0)return null;
    long dx=b.a().x()-a.a().x(),dy=b.a().y()-a.a().y();
    long numerator=Math.subtractExact(Math.multiplyExact(dx,sy),Math.multiplyExact(dy,sx));
    long other=Math.subtractExact(Math.multiplyExact(dx,ry),Math.multiplyExact(dy,rx));
    if(denominator<0) {denominator=Math.negateExact(denominator);numerator=Math.negateExact(numerator);other=Math.negateExact(other);}
    if(numerator<0||numerator>denominator||other<0||other>denominator)return null;
    var den=java.math.BigInteger.valueOf(denominator);var t=java.math.BigInteger.valueOf(numerator);
    return new RationalPoint(java.math.BigInteger.valueOf(a.a().x()).multiply(den).add(java.math.BigInteger.valueOf(rx).multiply(t)),
      java.math.BigInteger.valueOf(a.a().y()).multiply(den).add(java.math.BigInteger.valueOf(ry).multiply(t)),den);
  }
  static boolean sameHotPixel(RationalPoint q,GridPoint p) {
    return q.x().subtract(java.math.BigInteger.valueOf(p.x()).multiply(q.denominator())).abs().shiftLeft(1).compareTo(q.denominator())<=0&&
      q.y().subtract(java.math.BigInteger.valueOf(p.y()).multiply(q.denominator())).abs().shiftLeft(1).compareTo(q.denominator())<=0;
  }
  private static GridPoint supportEndpoint(double x,double y,org.locationtech.jts.index.strtree.STRtree shore,org.locationtech.jts.index.strtree.STRtree prior) {
    var envelope=new org.locationtech.jts.geom.Envelope(x-Math.ulp(x)*2,x+Math.ulp(x)*2,y-Math.ulp(y)*2,y+Math.ulp(y)*2);
    java.util.Set<GridPoint> common=null;
    for(Object value:shore.query(envelope)) {
      var u=(GridSegment)value;var candidates=new java.util.HashSet<GridPoint>();boolean matched=false;
      for(Object original:prior.query(envelope)) {
        var exact=exactIntersection(u,(GridSegment)original);if(exact==null)continue;
        double qx=exact.x().doubleValue()/exact.denominator().doubleValue(),qy=exact.y().doubleValue()/exact.denominator().doubleValue();
        // ULP comparison only identifies the exact rational intersection that
        // produced this floating overlay coordinate; it never moves a point.
        if(Math.abs(x-qx)>Math.ulp(x)*2||Math.abs(y-qy)>Math.ulp(y)*2)continue;
        matched=true;for(var p:List.of(u.a(),u.b()))if(sameHotPixel(exact,p))candidates.add(p);
      }
      if(matched) { if(common==null)common=candidates;else common.retainAll(candidates); }
    }
    if(common==null||common.isEmpty())throw new IllegalArgumentException("GEBCO fractional junction has no shared constrained support endpoint");
    return common.stream().min(java.util.Comparator.<GridPoint>comparingDouble(p->Math.pow(p.x()-x,2)+Math.pow(p.y()-y,2)).thenComparingLong(GridPoint::x).thenComparingLong(GridPoint::y)).orElseThrow();
  }
  static org.locationtech.jts.geom.Coordinate constrainedSupportEndpoint(Geometry support,List<Geometry> prior,org.locationtech.jts.geom.Coordinate fractional,int units) {
    var result=supportEndpoint(fractional.x*units,fractional.y*units,segmentIndex(integerSegments(List.of(support),units)),segmentIndex(integerSegments(prior,units)));
    return new org.locationtech.jts.geom.Coordinate(result.x()/(double)units,result.y()/(double)units);
  }
  private record CoordinateToken(long x,long y) {
    static CoordinateToken of(org.locationtech.jts.geom.Coordinate c) {return new CoordinateToken(Double.doubleToLongBits(c.x),Double.doubleToLongBits(c.y));}
  }
  private static final class ConstrainedCoordinates extends org.locationtech.jts.geom.util.GeometryEditor.CoordinateOperation {
    private final Map<CoordinateToken,GridPoint> moves;private final int units;
    ConstrainedCoordinates(Map<CoordinateToken,GridPoint> moves,int units) {this.moves=moves;this.units=units;}
    @Override public org.locationtech.jts.geom.Coordinate[] edit(org.locationtech.jts.geom.Coordinate[] coordinates,Geometry parent) {
      var result=new ArrayList<org.locationtech.jts.geom.Coordinate>();
      for(var c:coordinates) {
        var p=moves.get(CoordinateToken.of(c));var point=p==null?c.copy():new org.locationtech.jts.geom.Coordinate(p.x()/(double)units,p.y()/(double)units);
        if(result.isEmpty()||!result.getLast().equals2D(point))result.add(point);
      }
      if(parent instanceof org.locationtech.jts.geom.LinearRing&&result.size()<4)return new org.locationtech.jts.geom.Coordinate[0];
      return result.toArray(org.locationtech.jts.geom.Coordinate[]::new);
    }
  }
  private static Map<String,Object> constrainSupportJunctions(List<Geometry> partition,Geometry support,List<Geometry> prior,int units) {
    var moves=new java.util.HashMap<CoordinateToken,GridPoint>();double maximum=0;
    org.locationtech.jts.index.strtree.STRtree shore=null,original=null;
    for(var geometry:partition)for(var c:geometry.getCoordinates())if(c.x*units!=Math.rint(c.x*units)||c.y*units!=Math.rint(c.y*units)) {
      if(shore==null) {shore=segmentIndex(integerSegments(List.of(support),units));original=segmentIndex(integerSegments(prior,units));}
      var endpoint=supportEndpoint(c.x*units,c.y*units,shore,original);moves.put(CoordinateToken.of(c),endpoint);
      maximum=Math.max(maximum,Math.hypot(endpoint.x()-c.x*units,endpoint.y()-c.y*units));
    }
    if(moves.isEmpty())return Map.of();
    var areas=new ArrayList<Double>();
    for(int i=0;i<partition.size();i++) {
      var before=partition.get(i);var after=new org.locationtech.jts.geom.util.GeometryEditor(before.getFactory()).edit(before,new ConstrainedCoordinates(moves,units));
      requireIntegerCoordinates(after,units);if(!after.isValid())throw new IllegalArgumentException("GEBCO constrained support junction invalid");
      areas.add((after.getArea()-before.getArea())*units*units);partition.set(i,after);
    }
    if(!exactSharedBoundaryCertificate(partition,support,units))throw new IllegalArgumentException("GEBCO constrained support junction changed canonical support or ownership");
    return Map.of("count",moves.size(),"maximumDisplacementMvt",maximum,"classAreaDeltasMvt",areas,"canonicalSupportXorMvt",0);
  }

  static List<Geometry> nodeSharedVertices(List<Geometry> geometries,int units) {
    var unique=new java.util.HashSet<GridPoint>();var index=new org.locationtech.jts.index.strtree.STRtree();
    for(var geometry:geometries) {
      requireIntegerCoordinates(geometry,units);
      for(var c:geometry.getCoordinates())unique.add(new GridPoint(Math.round(c.x*units),Math.round(c.y*units)));
    }
    for(var point:unique)index.insert(new org.locationtech.jts.geom.Envelope(point.x(),point.x(),point.y(),point.y()),point);
    index.build();var result=new ArrayList<Geometry>();
    for(var geometry:geometries)result.add(new org.locationtech.jts.geom.util.GeometryEditor(geometry.getFactory()).edit(geometry,new SharedBoundaryCoordinates(index,units)));
    return result;
  }

  /** Exact alternate certificate for legal multi-sector point contacts rejected
   * by the secondary coverage predicate. No geometric or numeric tolerance. */
  static boolean exactSharedBoundaryCertificate(List<Geometry> partition,Geometry support,int units) {
    for(var geometry:partition)requireIntegerCoordinates(geometry,units);
    requireIntegerCoordinates(support,units);
    if(!compatibleIntegerEdges(partition,units))return false;
    for(var geometry:partition)if(!geometry.isValid()||!(geometry instanceof org.locationtech.jts.geom.Polygonal))return false;
    if(floatingOverlay(support,physicalUnion(partition),org.locationtech.jts.operation.overlayng.OverlayNG.SYMDIFFERENCE).getArea()!=0)return false;
    long sum=0;for(var geometry:partition)sum=Math.addExact(sum,twiceIntegerArea(geometry,units));
    // Valid polygons with union U have no positive-area multiple ownership iff
    // their exact integer area sum equals U. This includes contained polygons.
    return sum==twiceIntegerArea(support,units);
  }
  private static long ringTwiceArea(org.locationtech.jts.geom.LineString ring,int units) {
    var coordinates=ring.getCoordinates();long sum=0;
    for(int i=1;i<coordinates.length;i++) {
      long ax=Math.round(coordinates[i-1].x*units),ay=Math.round(coordinates[i-1].y*units);
      long bx=Math.round(coordinates[i].x*units),by=Math.round(coordinates[i].y*units);
      sum=Math.addExact(sum,Math.subtractExact(Math.multiplyExact(ax,by),Math.multiplyExact(ay,bx)));
    }
    return Math.absExact(sum);
  }
  private static long twiceIntegerArea(Geometry geometry,int units) {
    var parts=new ArrayList<Geometry>();polygons(geometry,parts);long sum=0;
    for(var value:parts) {
      var polygon=(org.locationtech.jts.geom.Polygon)value;long area=ringTwiceArea(polygon.getExteriorRing(),units);
      for(int i=0;i<polygon.getNumInteriorRing();i++)area=Math.subtractExact(area,ringTwiceArea(polygon.getInteriorRingN(i),units));
      sum=Math.addExact(sum,area);
    }
    return sum;
  }

  private record GridSegment(int id,int ring,GridPoint a,GridPoint b) {}
  private static long orientation(GridPoint a,GridPoint b,GridPoint c) {
    return Math.subtractExact(Math.multiplyExact(b.x()-a.x(),c.y()-a.y()),Math.multiplyExact(b.y()-a.y(),c.x()-a.x()));
  }
  private static boolean strictlyInside(GridPoint p,GridPoint a,GridPoint b) {
    return !p.equals(a)&&!p.equals(b)&&orientation(a,b,p)==0&&p.x()>=Math.min(a.x(),b.x())&&p.x()<=Math.max(a.x(),b.x())&&p.y()>=Math.min(a.y(),b.y())&&p.y()<=Math.max(a.y(),b.y());
  }
  /** Check the original integer segments, not a GEOS-noded graph that could
   * conceal hanging nodes or proper crossings. Point contacts are legal. */
  static boolean compatibleIntegerEdges(List<Geometry> geometries,int units) {
    var index=new org.locationtech.jts.index.strtree.STRtree();var segments=new ArrayList<GridSegment>();int ring=0;
    var polygons=new ArrayList<Geometry>();for(var geometry:geometries)polygons(geometry,polygons);
    for(var value:polygons) {
      var polygon=(org.locationtech.jts.geom.Polygon)value;
      for(int r=-1;r<polygon.getNumInteriorRing();r++) {
        var coords=(r<0?polygon.getExteriorRing():polygon.getInteriorRingN(r)).getCoordinates();
        for(int i=1;i<coords.length;i++) {
          var a=new GridPoint(Math.round(coords[i-1].x*units),Math.round(coords[i-1].y*units));
          var b=new GridPoint(Math.round(coords[i].x*units),Math.round(coords[i].y*units));
          if(a.equals(b))continue;var segment=new GridSegment(segments.size(),ring,a,b);segments.add(segment);
          index.insert(new org.locationtech.jts.geom.Envelope(a.x(),b.x(),a.y(),b.y()),segment);
        }
        ring++;
      }
    }
    index.build();
    for(var a:segments)for(Object candidate:index.query(new org.locationtech.jts.geom.Envelope(a.a().x(),a.b().x(),a.a().y(),a.b().y()))) {
      var b=(GridSegment)candidate;if(a.id()>=b.id()||a.ring()==b.ring())continue;
      long ab0=orientation(a.a(),a.b(),b.a()),ab1=orientation(a.a(),a.b(),b.b());
      long ba0=orientation(b.a(),b.b(),a.a()),ba1=orientation(b.a(),b.b(),a.b());
      if(Long.signum(ab0)*Long.signum(ab1)<0&&Long.signum(ba0)*Long.signum(ba1)<0)return false;
      if(strictlyInside(a.a(),b.a(),b.b())||strictlyInside(a.b(),b.a(),b.b())||strictlyInside(b.a(),a.a(),a.b())||strictlyInside(b.b(),a.a(),a.b()))return false;
    }
    return true;
  }

  private static Geometry physicalUnion(List<Geometry> parts) {
    var retained=parts.stream().filter(g->!g.isEmpty()).toList();
    return retained.isEmpty()?new org.locationtech.jts.geom.GeometryFactory().createPolygon():UnaryUnionNG.union(retained,new PrecisionModel());
  }
  private static Geometry floatingOverlay(Geometry a,Geometry b,int operation) {
    return org.locationtech.jts.operation.overlayng.OverlayNG.overlay(a,b,operation,new PrecisionModel());
  }
  private static void polygons(Geometry geometry,List<Geometry> output) {
    if(geometry instanceof org.locationtech.jts.geom.Polygon&&!geometry.isEmpty())output.add(geometry);
    else if(geometry instanceof org.locationtech.jts.geom.GeometryCollection)
      for(int i=0;i<geometry.getNumGeometries();i++)polygons(geometry.getGeometryN(i),output);
  }
  private static Geometry polygonal(Geometry geometry) {
    var parts=new ArrayList<Geometry>();polygons(geometry,parts);return physicalUnion(parts);
  }
  private static void requireIntegerCoordinates(Geometry geometry,int units) {
    for(var coordinate:geometry.getCoordinates())
      if(!Double.isFinite(coordinate.x)||!Double.isFinite(coordinate.y)||coordinate.x*units!=Math.rint(coordinate.x*units)||coordinate.y*units!=Math.rint(coordinate.y*units))
        throw new IllegalArgumentException("GEBCO repair introduced a noninteger MVT vertex "+coordinate.x*units+","+coordinate.y*units);
  }
  private static double[] reconcileSupport(List<Geometry> partition,List<Band> bands,Geometry support) {
    int difference=org.locationtech.jts.operation.overlayng.OverlayNG.DIFFERENCE;
    int intersection=org.locationtech.jts.operation.overlayng.OverlayNG.INTERSECTION;
    var actual=physicalUnion(partition);
    var excess=floatingOverlay(actual,support,difference);
    var missing=floatingOverlay(support,actual,difference);
    double[] areas={missing.getArea(),excess.getArea()};
    if(excess.isEmpty()&&missing.isEmpty())return areas;
    if(!excess.isEmpty())for(int i=0;i<partition.size();i++)
      partition.set(i,polygonal(floatingOverlay(partition.get(i),excess,difference)));
    var pieces=new ArrayList<Geometry>();polygons(missing,pieces);
    pieces.sort((a,b)->a.norm().compareTo(b.norm()));
    var originalBoundaries=partition.stream().map(Geometry::getBoundary).toList();
    for(var piece:pieces) {
      int selected=-1;double bestArea=-1,bestBoundary=-1;
      for(int i=0;i<bands.size();i++) {
        // Explicit floating overlay is essential: a fixed-grid eligibility test
        // can erase the very half-unit triangle being assigned.
        double area=floatingOverlay(piece,bands.get(i).geometry(),intersection).getArea();
        double boundary=floatingOverlay(piece.getBoundary(),originalBoundaries.get(i),intersection).getLength();
        if(area>bestArea||area==bestArea&&boundary>bestBoundary) {selected=i;bestArea=area;bestBoundary=boundary;}
      }
      if(selected<0||bestArea<=0&&bestBoundary<=0)throw new IllegalArgumentException("GEBCO missing integer face has no original owner");
      partition.set(selected,physicalUnion(List.of(partition.get(selected),piece)));
    }
    for(var geometry:partition)if(!geometry.isValid())throw new IllegalArgumentException("GEBCO supported-face correction invalid");
    return areas;
  }

  static String qualificationStatus(BathymetryProfile profile,Map<String,Long> errors) {
    return profile.processingFailures.sum()!=0?"rejected-processing-failures":
      errors.values().stream().mapToLong(Long::longValue).sum()==0?"candidate":"rejected-sdk-geometry-failures";
  }

  static Arguments withLocalOutput(Arguments args,Path output) {
    // SDK treats a forward-slash Windows drive letter as a URI scheme. Override
    // the parsed argument as well as the fallback supplied to setOutput().
    return Arguments.of("output",output.toAbsolutePath().toUri().toString()).orElse(args);
  }
  static List<Class<?>> implementationClasses() {
    var classes=new ArrayList<Class<?>>();classes.addAll(List.of(GebcoBathymetryMain.class.getNestMembers()));
    classes.addAll(List.of(GebcoTileLattice.class.getNestMembers()));classes.addAll(List.of(GebcoTilePortrayal.class.getNestMembers()));classes.add(RbtPrecision.class);
    for(var overlay:List.of(VectorTile.class,com.onthegomap.planetiler.collection.FeatureGroup.class,
        com.onthegomap.planetiler.geo.GeoUtils.class,com.onthegomap.planetiler.render.FeatureRenderer.class))
      classes.addAll(List.of(overlay.getNestMembers()));
    return List.copyOf(classes);
  }
  static String implementationIdentity() throws Exception {
    String code=SourceAcquisitionSupport.codeIdentity(implementationClasses().toArray(Class<?>[]::new));
    return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(
      (code+":"+runtimeIdentity()).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
  }
  static Path runtimeJar() throws Exception {
    Path path=Path.of(Planetiler.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    if(!Files.isRegularFile(path))throw new IllegalArgumentException("Pinned SDK distribution JAR required");
    return path;
  }
  static String runtimeIdentity() throws Exception {
    String actual=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(runtimeJar());
    if(!actual.equals("356fcfb2add293c1f6da579b369006f93eeeac3e361dedd98c4f8660e657436e"))
      throw new IllegalArgumentException("GEBCO pinned SDK runtime identity differs");
    return actual;
  }

  public static void main(String[] argv) throws Exception {
    var args=Arguments.fromArgsOrConfigFile(argv).withDefault("minzoom",0).withDefault("maxzoom",8);
    Path manifest=Path.of(args.getString("gebco_manifest","Candidate static artifact manifest",null)).toRealPath();
    var guards=new ArrayList<SourceAcquisitionSupport.SourceGuard>();
    try {
    guards.add(new SourceAcquisitionSupport.SourceGuard(manifest));
    guards.add(new SourceAcquisitionSupport.SourceGuard(runtimeJar()));
    String manifestSha=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(manifest);
    var json=new ObjectMapper(); var state=json.readTree(manifest.toFile());
    if(!state.path("schema").asText().equals("bst.gebco-bathymetry/v1")||!state.path("status").asText().equals("candidate"))
      throw new IllegalArgumentException("Explicit candidate manifest required");
    if(!state.path("coverage").asText().equals("global")&&!args.getBoolean("allow_bounded_gebco","Allow bounded qualification data",false))
      throw new IllegalArgumentException("Bounded artifact requires --allow-bounded-gebco=true");
    var zooms=new LinkedHashMap<String,Integer>(); var paths=new LinkedHashMap<String,Path>();
    var uniquePaths=new java.util.HashSet<Path>(); var uniqueZooms=new java.util.HashSet<Integer>();
    for(var row:state.path("outputs")) {
      int zoom=row.path("zoom").asInt(-1);
      if(zoom<0||zoom>8)throw new IllegalArgumentException("Invalid exact source zoom");
      Path member=Path.of(row.path("path").asText());
      if(member.isAbsolute()||member.getNameCount()!=1)throw new IllegalArgumentException("Portable tier path must be a basename");
      Path path=manifest.getParent().resolve(member).toRealPath();
      for(var previous:paths.values())if(Files.isSameFile(path,previous))throw new IllegalArgumentException("Aliased GEBCO tiers");
      if(!path.getParent().equals(manifest.getParent())||!uniquePaths.add(path)||!uniqueZooms.add(zoom))
        throw new IllegalArgumentException("Aliased, duplicate or escaping GEBCO tier");
      guards.add(new SourceAcquisitionSupport.SourceGuard(path));
      if(Files.size(path)!=row.path("bytes").asLong()||!SourceAcquisitionSupport.verifiedDigest(path,row).equals(row.path("sha256").asText()))
        throw new IllegalArgumentException("Candidate artifact hash/size differs");
      String name="gebco_z"+zoom+"_"+paths.size(); paths.put(name,path); zooms.put(name,zoom);
    }
    if(paths.isEmpty())throw new IllegalArgumentException("No GEBCO outputs");
    if(state.path("coverage").asText().equals("global")&&!uniqueZooms.equals(Set.of(0,1,2,3,4,5,6,7,8)))
      throw new IllegalArgumentException("Global artifact requires complete nine-tier inventory");
    String outputValue=args.getString("output","Bathy-only candidate MBTiles or PMTiles",null);
    Path output=outputValue.startsWith("file:")?Path.of(java.net.URI.create(outputValue)):Path.of(outputValue);
    args=withLocalOutput(args,output);
    var profile=new BathymetryProfile(zooms,Map.of("rbt:bathymetry_recipe",state.path("fingerprint").asText(),"rbt:bathymetry_manifest_sha256",manifestSha));
    var builder=Planetiler.create(args).setProfile(profile);
    int minimum=args.getInteger("minzoom","Minimum candidate output zoom",0),maximum=args.getInteger("maxzoom","Maximum candidate output zoom",8);
    if(minimum<0||maximum>8||minimum>maximum)throw new IllegalArgumentException("GEBCO candidate zoom range must be within0..8");
    var registered=new ArrayList<Map<String,Object>>();
    for(var entry:paths.entrySet())if(zooms.get(entry.getKey())>=minimum&&zooms.get(entry.getKey())<=maximum) {
      builder.addGeoPackageSource(entry.getKey(),entry.getValue(),null);
      registered.add(Map.of("source",entry.getKey(),"zoom",zooms.get(entry.getKey()),"path",entry.getValue().toString()));
    }
    if(registered.isEmpty())throw new IllegalArgumentException("No GEBCO tiers overlap requested output zooms");
    builder.setOutput(output).run();
    for(var guard:guards)guard.recheck();
    var errors=SdkGeometryLosses.from(builder.stats().dataErrors(),Map.of());
    var receipt=new LinkedHashMap<String,Object>(); receipt.put("schema","bst.gebco-encoded/v1");
    receipt.put("status",qualificationStatus(profile,errors));
    receipt.put("processingFailures",profile.processingFailures.sum()); receipt.put("failureSamples",List.copyOf(profile.failureSamples));
    receipt.put("integerSupportReconciliations",profile.diagnostics());
    receipt.put("manifest",manifest.toString()); receipt.put("manifestSha256",manifestSha);
    receipt.put("implementationSha256",implementationIdentity());
    receipt.put("sdk",Map.of("commit","d88cf89f88b7feed75f2e5c9c87d6e7793c4e614","runtimeJarSha256",runtimeIdentity(),"precision","RbtPrecision","independentSimplification",false,"equalDepthDissolve","joint-integer-face-partition-canonical-support-reconciliation","clipCrossings","globally-prenoded-exact-integer-0-and-plus-minus80","partitionFrame","global zoom MVT lattice; no repeated validation snap"));
    receipt.put("requestedArguments",List.of(argv));
    receipt.put("sourceCoverage",state.path("coverage").asText());
    receipt.put("registeredTiers",registered);
    receipt.put("sdkGeometryFailures",errors); receipt.put("osmSourceRead",false); receipt.put("path",output.toAbsolutePath().toString());
    receipt.put("bytes",Files.size(output)); receipt.put("sha256",org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(output));
    if(output.toString().endsWith(".mbtiles")) {
      try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output.toAbsolutePath())) {
        var metadata=new LinkedHashMap<String,String>();var counts=new LinkedHashMap<Integer,Long>();
        try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT name,value FROM metadata")) {
          while(rows.next())metadata.put(rows.getString(1),rows.getString(2));
        }
        try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT zoom_level,count(*) FROM tiles GROUP BY zoom_level ORDER BY zoom_level")) {
          while(rows.next())counts.put(rows.getInt(1),rows.getLong(2));
        }
        receipt.put("archiveMetadata",metadata); receipt.put("addressedTilesByZoom",counts);
      }
    }
    json.writerWithDefaultPrettyPrinter().writeValue(Path.of(output+".gebco.json").toFile(),receipt);
    if(!receipt.get("status").equals("candidate"))throw new IllegalStateException("SDK geometry failures");
    } finally { for(int i=guards.size()-1;i>=0;i--)guards.get(i).close(); }
  }
}

