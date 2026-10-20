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
  public static void record(long id,int unclosed,int closed) {
    String message="error building multipolygon "+id+": "+unclosed+" unclosed rings discarded while retaining "+closed+" closed rings";
    if(records.size()>=1000 && !records.containsKey(id))throw new IllegalStateException("Partial-ring diagnostic budget exceeded; inspect the source before continuing");
    String expected=reviewed.get(id);
    records.put(id,Map.of("source","osm","type","relation","id",id,"unclosedRings",unclosed,"closedRings",closed,"error",message,"reviewed",expected!=null && message.contains(expected)));
  }
  public static List<Map<String,Object>> snapshot() {
    return records.entrySet().stream().sorted(Map.Entry.comparingByKey()).map(Map.Entry::getValue).toList();
  }
}
