package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.PlaceLayers;
import org.releasablebasemaptiles.rbt.layers.PlaceLayers.NaturalEarth;

class PlaceRulesTest {
  @Test void capitalOverridesAndRankPrecedence() {
    assertNull(PlaceLayers.capital(1, "Taipei", "yes", true));
    assertEquals(2, PlaceLayers.capital(60715062, "Bujumbura", "no", true));
    assertEquals(3, PlaceLayers.capital(235857686, "The Hague", "no", true));
    assertEquals(1, PlaceLayers.rank("city", "Taipei", "", null, null));
    assertEquals(4, PlaceLayers.rank("city", "Irvine", "", null, new NaturalEarth("Irvine", "Irvine", 12, 4000000, 0, 0)));
    assertEquals(2, PlaceLayers.rank("city", "Other", "", null, new NaturalEarth("Other", "Other", 12, 4000000, 0, 0)));
    assertEquals(10, PlaceLayers.rank("town", "Other", "", null, null));
  }
  @Test void matchingUsesDegreeRadiusAndExactNameBeforeHigherRank() {
    var index = new PlaceLayers();
    var exact = new NaturalEarth("Fort Worth", "Fort Worth", 8, 100000, 0, 0);
    index.addNe(exact); index.addNe(new NaturalEarth("Ft. Worth", "Ft. Worth", 14, 10000000, 0, 0));
    assertEquals(exact, index.matchNe("Fort Worth", "", 0, 0));
    assertEquals(exact, index.matchNe("Fort Worth", "", 0.1, 0));
    assertNull(index.matchNe("Fort Worth", "", 0.10001, 0));
    assertTrue(SqlText.like("a_b, region", "a\\_b,%"));
  }
}
