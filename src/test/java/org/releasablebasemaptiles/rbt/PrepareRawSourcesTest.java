package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class PrepareRawSourcesTest {
  @Test void disdiPointSelectionSupportsBothPublisherConventionsWithoutSelectingPolygons() throws Exception {
    Path source = Path.of("fixture.gdb");
    for (String points : List.of("FY24MirtaLocations", "FY25MIRTALocations_P")) {
      List<String> layers = List.of(points, "FY25MirtaLocations_A");
      assertEquals(points, PrepareRawSources.selectLayer("disdi", "MirtaLocations", "*MirtaLocations", layers, source));
      assertEquals(layers.getLast(), PrepareRawSources.selectLayer("disdi", "MirtaLocations_A", "*MirtaLocations_A", layers, source));
    }
    for (List<String> layers : List.of(List.of("FY25MirtaLocations_A"), List.of("FY24MirtaLocations", "FY25MIRTALocations_P"))) {
      assertThrows(IOException.class, () -> PrepareRawSources.selectLayer("disdi", "MirtaLocations", "*MirtaLocations", layers, source));
    }
  }
}
