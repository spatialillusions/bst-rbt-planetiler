package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeometryType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Tippecanoe --coalesce semantics: combine equal-attribute parts without another union or rounding. */
public final class PolygonCoalescer {
  private PolygonCoalescer() {}
  public static List<VectorTile.Feature> coalesce(List<VectorTile.Feature> features, int zoom) {
    var groups = new LinkedHashMap<Map<String,Object>, List<VectorTile.Feature>>();
    for (var feature : features) {
      if (feature.geometry().isEmpty()) continue;
      if (feature.geometry().geomType() != GeometryType.POLYGON) throw new IllegalArgumentException("Polygon coalescer received " + feature.geometry().geomType() + " with " + feature.geometry().commands().length + " commands: " + java.util.Arrays.toString(java.util.Arrays.copyOf(feature.geometry().commands(),Math.min(30,feature.geometry().commands().length))));
      groups.computeIfAbsent(feature.tags(), key -> new ArrayList<>()).add(feature);
    }
    var result = new ArrayList<VectorTile.Feature>();
    for (var group : groups.values()) {
      if (group.size() == 1) { result.add(group.getFirst()); continue; }
      var merger = VectorTile.newMerger(GeometryType.POLYGON, RbtPrecision.outputScale(zoom));
      group.stream().sorted(Comparator.comparingInt(f -> f.geometry().hilbertIndex())).map(VectorTile.Feature::geometry).forEachOrdered(merger);
      result.add(group.getFirst().copyWithNewGeometry(merger.finish()));
    }
    return result;
  }
}
