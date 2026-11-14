package org.releasablebasemaptiles.rbt.layers;

import static org.releasablebasemaptiles.rbt.Values.*;
import java.util.Map;

/** ABT 2.2.0 021_aeroway.sql export.runway_line; minimum zoom remains 11. */
public final class RunwayRules {
  private RunwayRules() {}
  public static Map<String,Object> line(Map<String,Object> row, Map<String,Object> tags) {
    String state = LifecycleRules.type(string(row,"class"), string(row,"subclass"), tags, "aeroway");
    if (LifecycleRules.future(state)) return null;
    var attrs = InfrastructureLayers.normal(row);
    attrs.put("class", "aeroway"); attrs.put("lifecycle_type", state);
    attrs.put("subclass", LifecycleRules.subject(string(row,"class"), string(row,"subclass"), tags, "aeroway", "unknown"));
    return attrs;
  }
}
