package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.releasablebasemaptiles.rbt.layers.AirportRules;

class AirportRulesTest {
  @Test void surfacePatternsPrecedeExactMatchesAndRetainUnknownRawValues() throws Exception {
    var rules = new AirportRules(Path.of("config/runway-surfaces.json"));
    assertEquals("ASP",rules.surface("asphalt/concrete")); assertEquals("ALUM-DECK",rules.surface("Aluminium concrete"));
    assertEquals("ASP",rules.surface("Asfalt")); assertEquals("PSP",rules.surface("Steel"));
    assertEquals("GRS",rules.surface("grass")); assertEquals("Unknown New Surface",rules.surface("Unknown New Surface")); assertNull(rules.surface(null));
  }
  @Test void categoryBoundariesAndNullRunwaysFollowSql() {
    assertEquals(1,AirportRules.category(2500000f,new AirportRules.Counts(0,0,0,1,1)));
    assertEquals(2,AirportRules.category(null,new AirportRules.Counts(1,0,0,0,1)));
    assertEquals(2,AirportRules.category(null,new AirportRules.Counts(1,1,0,0,2)));
    assertEquals(3,AirportRules.category(null,new AirportRules.Counts(0,1,0,1,2)));
    assertEquals(4,AirportRules.category(null,new AirportRules.Counts(0,0,0,1,1)));
  }
  @Test void helicopterAndGhostLocationRulesPreserveTheirExactPredicates() {
    assertFalse(AirportRules.airportLabel("Regional Helipad","small_airport"));
    assertEquals("closed_heliport",AirportRules.heliType("Hospital helipad","closed"));
    assertEquals("y",AirportRules.hospital("Regional medical center")); assertEquals(3,AirportRules.heliRank("closed_heliport","y"));
    assertTrue(AirportRules.ghostPoint(0,0)); assertFalse(AirportRules.ghostPoint(2,0));
    assertEquals("501",Values.tileString(501f)); assertEquals("1",Values.tileString(1));
  }
}
