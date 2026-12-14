package org.releasablebasemaptiles.rbt.geometry;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicLong;
import org.locationtech.jts.geom.CoordinateSequence;
import org.locationtech.jts.geom.CoordinateSequenceFilter;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.geom.util.PolygonExtracter;

/** Optional exact GEOS linework MakeValid for source-cascade geometries. */
public final class LandcoverSourceRepair {
  private static final int MAXIMUM_NATIVE_VERTICES = 2_000_000;
  // A bounded repair can create more segments than its input. Keep the Java
  // fallback noding input small even when the native vertex cap is much higher.
  private static final int MAXIMUM_FALLBACK_VERTICES = 1024;
  private static final System.Logger LOGGER = System.getLogger(LandcoverSourceRepair.class.getName());
  private static final AtomicLong repairedCalls = new AtomicLong();
  private static final AtomicLong oversizedInputs = new AtomicLong(), oversizedOutputs = new AtomicLong(),
    oversizedCascades = new AtomicLong(), warnings = new AtomicLong(), sampledPolygons = new AtomicLong(),
    droppedPolygons = new AtomicLong(), droppedHoles = new AtomicLong();
  private static NativeLandcoverUnion worker;
  private static Map<String,Object> terminal = Map.of("completedCalls",0,"state","not-needed");

  private LandcoverSourceRepair() {}

  @FunctionalInterface interface NativeRepair {
    Geometry apply(Geometry geometry) throws Exception;
  }

  public static Geometry makeValid(Geometry geometry) {
    return makeValid(geometry,MAXIMUM_NATIVE_VERTICES,input -> {
      Geometry result = NativeGeometryWorkers.useSharedLandcoverWorkers()
        ? NativeGeometryWorkers.apply("make-valid",java.util.List.of(input),"landcover-source-cascade",MAXIMUM_NATIVE_VERTICES)
        : worker().makeValid(input,"landcover-source-cascade");
      repairedCalls.incrementAndGet();
      return result;
    });
  }

  static Geometry makeValid(Geometry geometry,int maximum,NativeRepair nativeRepair) {
    if (geometry.isValid()) return geometry;
    if (geometry.getNumPoints()>maximum) {
      oversizedInputs.incrementAndGet();
      warn("invalid input has "+geometry.getNumPoints()+" vertices, above its limit of "+maximum);
      return recover(geometry,maximum,0);
    }
    try {
      Geometry result = nativeRepair.apply(geometry);
      result.setSRID(geometry.getSRID());
      return result;
    } catch (NativeLandcoverUnion.OutputBudgetExceeded size) {
      oversizedOutputs.incrementAndGet();
      warn(size.getMessage());
      return recover(geometry,maximum,0);
    } catch (Exception error) {
      throw new IllegalStateException("Native source-cascade MakeValid failed",error);
    }
  }

  public static Geometry simplify(Geometry geometry,double areaTolerance) {
    return simplify(geometry,areaTolerance,MAXIMUM_NATIVE_VERTICES);
  }

  static Geometry simplify(Geometry geometry,double areaTolerance,int maximum) {
    if (geometry.getNumPoints()<=maximum)
      return makeValid(EffectiveAreaSimplifier.simplify(geometry,areaTolerance));
    if (!Double.isFinite(areaTolerance)||areaTolerance<0||areaTolerance>=Float.MAX_VALUE)
      throw new IllegalArgumentException("Expected finite nonnegative effective-area tolerance below float maximum");
    oversizedCascades.incrementAndGet();
    warn("cascade input has "+geometry.getNumPoints()+" vertices, above its limit of "+maximum);
    return recover(geometry,maximum,areaTolerance);
  }

  private static void warn(String reason) {
    long ordinal=warnings.incrementAndGet();
    if (ordinal<=10 || Long.bitCount(ordinal)==1) {
      LOGGER.log(System.Logger.Level.WARNING,"Land-cover source repair "+reason
        +", using bounded polygon repair (fallback "+ordinal+")");
    }
  }

  private static Geometry recover(Geometry geometry,int maximum,double areaTolerance) {
    geometry.apply(new CoordinateSequenceFilter() {
      @Override public void filter(CoordinateSequence sequence,int index) {
        if (!Double.isFinite(sequence.getX(index)) || !Double.isFinite(sequence.getY(index)) ||
          areaTolerance>0 && !Double.isNaN(sequence.getZ(index)))
          throw new IllegalArgumentException("Land-cover fallback requires finite XY coordinates and a 2D effective-area input");
      }
      @Override public boolean isDone() { return false; }
      @Override public boolean isGeometryChanged() { return false; }
    });
    var polygons = new ArrayList<Polygon>();
    recoverParts(geometry,Math.max(4,Math.min(maximum,MAXIMUM_FALLBACK_VERTICES)),Math.max(4,maximum),areaTolerance,polygons);
    Geometry result;
    if (polygons.isEmpty()) result = geometry.getFactory().createPolygon();
    else if (polygons.size()==1) result = polygons.getFirst();
    // Individual repaired pieces can overlap. Keep those pieces available to
    // the downstream tile/cell union, without an unbounded source-level union.
    else result = geometry.getFactory().createGeometryCollection(polygons.toArray(Polygon[]::new));
    result.setSRID(geometry.getSRID());
    return result;
  }

  private static void recoverParts(Geometry geometry,int workLimit,int outputLimit,double tolerance,ArrayList<Polygon> output) {
    if (geometry.isEmpty()) return;
    if (geometry instanceof GeometryCollection) {
      for (int i=0;i<geometry.getNumGeometries();i++)
        recoverParts(geometry.getGeometryN(i),workLimit,outputLimit,tolerance,output);
    } else if (geometry instanceof Polygon polygon) {
      var candidate = polygon.getNumPoints()<=workLimit ? polygon : sample(polygon,workLimit);
      if (tolerance>0) candidate = (Polygon)EffectiveAreaSimplifier.simplify(candidate,tolerance);
      try {
        Geometry repaired = candidate.isValid() ? candidate : GeometryFixer.fix(candidate);
        int before = output.size();
        for (Object part : PolygonExtracter.getPolygons(repaired)) {
          var area = (Polygon)part;
          if (!area.isEmpty() && area.getArea()>0)
            OversizedGeometry.split(area,outputLimit,0,piece -> output.add((Polygon)piece));
        }
        if (output.size()==before) droppedPolygons.incrementAndGet();
      } catch (TopologyException failure) {
        droppedPolygons.incrementAndGet();
      }
    }
  }

  private record Hole(int index,double envelopeArea) {}

  private static Polygon sample(Polygon polygon,int limit) {
    sampledPolygons.incrementAndGet();
    int holeCount = polygon.getNumInteriorRing();
    var shell = polygon.getExteriorRing();
    int shellLimit = holeCount==0 ? limit : Math.min(shell.getNumPoints(),Math.max(4,limit*3/4));
    int holeSlots = Math.min(holeCount,(limit-shellLimit)/4);
    var largest = new PriorityQueue<Hole>(Comparator.comparingDouble(Hole::envelopeArea)
      .thenComparing(Comparator.comparingInt(Hole::index).reversed()));
    if (holeSlots>0) {
      for (int i=0;i<holeCount;i++) {
        var hole = new Hole(i,polygon.getInteriorRingN(i).getEnvelopeInternal().getArea());
        if (largest.size()<holeSlots) largest.add(hole);
        else if (largest.comparator().compare(hole,largest.element())>0) {
          largest.remove();
          largest.add(hole);
        }
      }
    }
    droppedHoles.addAndGet(holeCount-largest.size());
    var holes = largest.stream().sorted(Comparator.comparingInt(Hole::index)).toList();
    var rings = new LinearRing[holes.size()];
    int holeLimit = holes.isEmpty() ? 0 : (limit-shellLimit)/holes.size();
    for (int i=0;i<rings.length;i++) rings[i] = sampleRing(polygon.getInteriorRingN(holes.get(i).index()),holeLimit);
    return polygon.getFactory().createPolygon(sampleRing(shell,shellLimit),rings);
  }

  private static LinearRing sampleRing(LinearRing ring,int maximum) {
    var source = ring.getCoordinateSequence();
    if (source.size()<=maximum) return ring;
    int distinct = source.size()-1, target = maximum-1;
    var selected = new TreeSet<Integer>();
    if (target>=5) {
      int west=0,east=0,south=0,north=0;
      for (int i=1;i<distinct;i++) {
        if (source.getX(i)<source.getX(west)) west=i;
        if (source.getX(i)>source.getX(east)) east=i;
        if (source.getY(i)<source.getY(south)) south=i;
        if (source.getY(i)>source.getY(north)) north=i;
      }
      selected.add(west); selected.add(east); selected.add(south); selected.add(north);
    }
    int uniform = target-selected.size();
    for (int i=0;i<uniform;i++) selected.add((int)((long)i*distinct/uniform));
    // Extrema can coincide with regular samples. Keep at least a closed triangle.
    for (int i=0;selected.size()<3;i++) selected.add(i);
    var factory = ring.getFactory();
    var result = factory.getCoordinateSequenceFactory().create(selected.size()+1,source.getDimension(),source.getMeasures());
    int index=0;
    for (int selectedIndex : selected) {
      for (int dimension=0;dimension<source.getDimension();dimension++)
        result.setOrdinate(index,dimension,source.getOrdinate(selectedIndex,dimension));
      index++;
    }
    for (int dimension=0;dimension<source.getDimension();dimension++)
      result.setOrdinate(index,dimension,result.getOrdinate(0,dimension));
    return factory.createLinearRing(result);
  }

  private static synchronized NativeLandcoverUnion worker() throws Exception {
    if (worker==null) worker=new NativeLandcoverUnion(Path.of(System.getProperty("rbt.geometry_repair_directory",
      "test-output/geometry-repairs")).resolve("source-cascade"),MAXIMUM_NATIVE_VERTICES,"make-valid");
    return worker;
  }

  public static synchronized void close() throws Exception {
    NativeGeometryWorkers.close();
    closeDedicated();
  }

  public static synchronized void startLandcoverPhase(int workers) throws Exception {
    closeDedicated();
    NativeGeometryWorkers.startLandcoverPhase(workers);
  }

  private static void closeDedicated() throws Exception {
    if (worker!=null) {
      try { worker.close(); terminal=worker.summary(); }
      finally { worker=null; }
    }
  }

  public static synchronized void reset() throws Exception {
    close();
    NativeGeometryWorkers.reset();
    for (var counter : java.util.List.of(repairedCalls,oversizedInputs,oversizedOutputs,oversizedCascades,warnings,
      sampledPolygons,droppedPolygons,droppedHoles)) counter.set(0);
    terminal=Map.of("completedCalls",0,"state","not-needed");
  }

  public static synchronized Map<String,Object> diagnostics() {
    var result=new LinkedHashMap<String,Object>();
    if (NativeGeometryWorkers.configuredWorkers()==1) result.putAll(terminal);
    else {
      var pool=NativeGeometryWorkers.sourceDiagnostics();
      result.put("mode","shared-native-pool");
      result.put("completedCalls",repairedCalls.get());
      result.put("pool",pool);
      var sessions=(java.util.List<?>)pool.getOrDefault("closedSessions",java.util.List.of());
      if (!sessions.isEmpty()) result.put("worker",((Map<?,?>)sessions.getFirst()).get("worker"));
    }
    result.put("vertexBudgetRecovery",Map.of("oversizedInputs",oversizedInputs.get(),"oversizedOutputs",oversizedOutputs.get(),
      "oversizedCascades",oversizedCascades.get(),"sampledPolygons",sampledPolygons.get(),"droppedPolygons",droppedPolygons.get(),
      "holesOmittedDuringSampling",droppedHoles.get()));
    return result;
  }
}
