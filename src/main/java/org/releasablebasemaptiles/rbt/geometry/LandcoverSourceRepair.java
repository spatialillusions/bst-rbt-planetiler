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
  private static Map<String,Object> terminal=Map.of("completedCalls",0,"state","not-needed");
  public static Geometry makeValid(Geometry geometry) {
    if(geometry.isValid())return geometry;
    try {
      Geometry result=worker().makeValid(geometry,"landcover-source-cascade");result.setSRID(geometry.getSRID());return result;
    } catch(Exception error){throw new IllegalStateException("Native source-cascade MakeValid failed",error);}
  }
  private static synchronized NativeLandcoverUnion worker() throws Exception {
    if(worker==null)worker=new NativeLandcoverUnion(Path.of(System.getProperty("rbt.geometry_repair_directory","test-output/geometry-repairs")).resolve("source-cascade"),2_000_000,"make-valid");
    return worker;
  }
  public static synchronized void close() throws Exception {
    if(worker!=null) {
      try{worker.close();terminal=worker.summary();}
      finally{worker=null;}
    }
  }
  public static synchronized void reset() throws Exception {close();terminal=Map.of("completedCalls",0,"state","not-needed");}
  public static synchronized Map<String,Object> diagnostics(){return terminal;}
}
