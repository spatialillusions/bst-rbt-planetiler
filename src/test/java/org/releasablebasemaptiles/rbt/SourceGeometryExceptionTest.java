package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.geo.GeometryException;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SourceGeometryExceptionTest {
  @Test void exceptionRequiresExactIdAndARecognizedGeometryCause() {
    var allowed = Map.of(123L, "error building multipolygon 123: no rings to process after fixing");
    var geometry = new IllegalArgumentException("Cannot read polygon", new GeometryException("osm_invalid_multipolygon", allowed.get(123L)));
    assertTrue(RbtProfile.matchesDiagnosedSourceFailure(123, geometry, allowed));
    assertFalse(RbtProfile.matchesDiagnosedSourceFailure(124, geometry, allowed));
    assertFalse(RbtProfile.matchesDiagnosedSourceFailure(123, new IllegalArgumentException(allowed.get(123L)), allowed));
    assertFalse(RbtProfile.matchesDiagnosedSourceFailure(123, new GeometryException("osm_invalid_multipolygon", "a different geometry failure"), allowed));
  }
}
