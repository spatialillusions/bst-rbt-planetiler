package org.releasablebasemaptiles.rbt;

import java.util.List;
import java.util.Map;

/** Pinned SDK catch-and-omit paths, distinct from successful snap/union repairs. */
public final class SdkGeometryLosses {
  private SdkGeometryLosses() {}
  private static final List<String> PREFIXES=List.of("feature_point_","feature_line_","feature_partial_line_","feature_polygon_","feature_centroid_","feature_centroid_if_convex_","feature_point_on_surface_","feature_innermost_point_","feature_line_midpoint_","feature_point_along_line_","min_zoom_for_size_failure","source_feature_pixel_size_at_zoom_failure","slice_line_or_polygon_","write_tile_features_");
  public static Map<String,Long> from(Map<String,? extends Number> counters) {
    return from(counters,Map.of());
  }
  public static Map<String,Long> from(Map<String,? extends Number> counters,Map<String,Long> classified) {
    classified.forEach((key,value)->{
      if(!key.endsWith("_osm_source_polygon_unusable")||value<0||!counters.containsKey(key)||value>counters.get(key).longValue())throw new IllegalArgumentException("Classified source counter differs from SDK evidence");
    });
    var result=new java.util.TreeMap<String,Long>();
    counters.forEach((key,value)->{long remaining=value.longValue()-classified.getOrDefault(key,0L);if(remaining>0 && PREFIXES.stream().anyMatch(key::startsWith))result.put(key,remaining);});
    return java.util.Collections.unmodifiableMap(result);
  }
}
