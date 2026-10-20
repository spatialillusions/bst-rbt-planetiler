package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.io.WKTReader;

class CollapsedPolygonTest {
  @Test void aTinyDonutCannotTurnIntoALineInAPolygonLayer() throws Exception {
    // Reduced pixel-coordinate reproducer of relation 6403751, Washington z9.
    // Both rings approach the same grid triangle; ring collapse must stay polygonal.
    var shape=new WKTReader().read("POLYGON((42.958719 67.853219,42.923379 67.888004,42.912729 67.888004,42.879648 67.853219,42.880777 67.842031,42.918161 67.807640,42.925577 67.807246,42.958719 67.840889,42.958719 67.853219),(42.918374 67.821034,42.891671 67.846719,42.918374 67.874491,42.945108 67.848767,42.918374 67.821034))");
    assertTrue(shape.isValid());
    shape=com.onthegomap.planetiler.geo.DouglasPeuckerSimplifier.simplify(shape,0.1);
    var reduced=com.onthegomap.planetiler.geo.GeoUtils.snapAndFixPolygon(shape,com.onthegomap.planetiler.stats.Stats.inMemory(),"diagnostic");
    assertTrue(reduced.isEmpty() || reduced instanceof Polygonal,()->"Polygon snapping returned "+reduced);
    assertTrue(reduced.isValid());
  }
}
