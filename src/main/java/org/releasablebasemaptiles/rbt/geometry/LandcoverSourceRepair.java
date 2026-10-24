package org.releasablebasemaptiles.rbt.geometry;

import java.nio.file.Path;
import java.util.Map;
import org.locationtech.jts.geom.Geometry;

/** Optional exact GEOS linework MakeValid for source-cascade geometries.
 * Valid geometry is left unchanged. Invalid geometry uses one persistent worker
 * with the existing 2-GiB process / 120-second call / vertex and WKB limits.
 */
public final class LandcoverSourceRepair {
  private LandcoverSourceRepair() {}
  private static NativeLandcoverUnion worker;
  private static final java.util.concurrent.atomic.AtomicLong repairedCalls=new java.util.concurrent.atomic.AtomicLong();
  private static Map<String,Object> terminal=Map.of("completedCalls",0,"state","not-needed");
  public static Geometry makeValid(Geometry geometry) {
    if(geometry.isValid())return geometry;
    try {
      Geometry result=NativeGeometryWorkers.configuredWorkers()>1
        ? NativeGeometryWorkers.apply("make-valid",java.util.List.of(geometry),"landcover-source-cascade",2_000_000)
        : worker().makeValid(geometry,"landcover-source-cascade");
      repairedCalls.incrementAndGet();result.setSRID(geometry.getSRID());return result;
    } catch(Exception error){throw new IllegalStateException("Native source-cascade MakeValid failed",error);}
  }
  private static synchronized NativeLandcoverUnion worker() throws Exception {
    if(worker==null)worker=new NativeLandcoverUnion(Path.of(System.getProperty("rbt.geometry_repair_directory","test-output/geometry-repairs")).resolve("source-cascade"),2_000_000,"make-valid");
    return worker;
  }
  public static synchronized void close() throws Exception {
    NativeGeometryWorkers.close();
    if(worker!=null) {
      try{worker.close();terminal=worker.summary();}
      finally{worker=null;}
    }
  }
  public static synchronized void reset() throws Exception {close();NativeGeometryWorkers.reset();repairedCalls.set(0);terminal=Map.of("completedCalls",0,"state","not-needed");}
  public static synchronized Map<String,Object> diagnostics(){
    if(NativeGeometryWorkers.configuredWorkers()==1)return terminal;
    var pool=NativeGeometryWorkers.diagnostics();var result=new java.util.LinkedHashMap<String,Object>();result.put("mode","shared-native-pool");result.put("completedCalls",repairedCalls.get());result.put("pool",pool);
    var sessions=(java.util.List<?>)pool.getOrDefault("closedSessions",java.util.List.of());
    if(!sessions.isEmpty())result.put("worker",((Map<?,?>)sessions.getFirst()).get("worker"));
    return result;
  }
}
