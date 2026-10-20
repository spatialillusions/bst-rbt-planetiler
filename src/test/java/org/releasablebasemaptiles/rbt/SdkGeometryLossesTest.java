package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SdkGeometryLossesTest {
  @Test void catchAndOmitCountersRejectWhileSuccessfulRepairCountersRemainDiagnostics() {
    var counters=Map.of("feature_polygon_invalid_polygon",2L,"write_tile_features_snap_fix_failure",3L,"slice_line_or_polygon_invalid_polygon",4L,"render_snap_fix_input",9400L,"render_snap_fix_input2",3L,"coalesce_union_topology_repair",1L,"feature_centroid_empty",0L);
    assertEquals(Map.of("feature_polygon_invalid_polygon",2L,"write_tile_features_snap_fix_failure",3L,"slice_line_or_polygon_invalid_polygon",4L),SdkGeometryLosses.from(counters));
    assertTrue(SdkGeometryLosses.from(Map.of("render_snap_fix_input",1L)).isEmpty());
  }
}
