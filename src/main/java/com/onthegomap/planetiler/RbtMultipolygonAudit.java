package com.onthegomap.planetiler;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Reports partial rings while preserving Imposm/SDK geometry behavior. One generation per JVM. */
public final class RbtMultipolygonAudit {
  private RbtMultipolygonAudit() {}
  private static volatile Map<Long,String> reviewed=Map.of();
  private static final ConcurrentHashMap<Long,Map<String,Object>> records=new ConcurrentHashMap<>();
  public static void configure(Map<Long,String> reviewedForThisInput) {
    reviewed=Map.copyOf(reviewedForThisInput);records.clear();
  }
  private static final ThreadLocal<Boolean> probePartial = new ThreadLocal<>();
  private static final ThreadLocal<Long> validatedSource = new ThreadLocal<>();
  public static void beginValidatedSource(long id) {
    if (validatedSource.get()!=null) throw new IllegalStateException("Nested source validation scope");
    validatedSource.set(id);
  }
  public static void endValidatedSource() { validatedSource.remove(); }
  public static void beginProbe() {
    if (probePartial.get()!=null) throw new IllegalStateException("Nested multipolygon assembly probe");
    probePartial.set(false);
  }
  public static boolean endProbe() {
    boolean partial=Boolean.TRUE.equals(probePartial.get());probePartial.remove();return partial;
  }
  public static void record(long id,int unclosed,int closed) {
    if (probePartial.get()!=null) { probePartial.set(true);return; }

    String message="error building multipolygon "+id+": "+unclosed+" unclosed rings discarded while retaining "+closed+" closed rings";
    boolean handled=Long.valueOf(id).equals(validatedSource.get());
    int maximum=handled?Integer.getInteger("rbt.source_geometry_max_partials",10000):1000;
    if(records.size()>=maximum && !records.containsKey(id))throw new IllegalStateException("Partial-ring diagnostic budget exceeded; inspect the source before continuing");
    if(handled)org.releasablebasemaptiles.rbt.SourcePolygonPolicy.recordPartial(id,unclosed,closed);
    String expected=reviewed.get(id);
    records.put(id,Map.of("source","osm","type","relation","id",id,"unclosedRings",unclosed,"closedRings",closed,"error",message,"reviewed",expected!=null && message.contains(expected),"handledByPolicy",handled));
  }
  public static List<Map<String,Object>> snapshot() {
    return records.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
  }
}
