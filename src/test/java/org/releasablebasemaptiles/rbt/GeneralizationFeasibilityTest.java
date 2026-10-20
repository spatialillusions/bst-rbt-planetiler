package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class GeneralizationFeasibilityTest {
  @Test void tileOnlyConnectivityCannotDetermineSourceClusterMembership() throws Exception {
    var reader = new WKTReader();
    var a = reader.read("POLYGON((0 0,300 0,300 10,0 10,0 0))");
    var b = reader.read("POLYGON((290 10,300 10,300 30,0 30,0 20,290 20,290 10))");
    var tile = reader.read("POLYGON((0 0,256 0,256 256,0 256,0 0))");
    assertTrue(a.intersects(b));
    assertFalse(a.intersection(tile).intersects(b.intersection(tile)));
    // The RBT source cluster requires z12 merged/capped behavior even when its
    // connection lies outside the tile. A tile-only adjacency test cannot infer that.
  }
}
