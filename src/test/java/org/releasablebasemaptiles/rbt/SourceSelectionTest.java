package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SourceSelectionTest {
  @Test void placeSubsetCannotMasqueradeAsACompleteBasemapPlanet() throws Exception {
    var selection=new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"sourceSelection\":{\"completeLayers\":[\"place_labels\"],\"auxiliaryOnlyMaxzoom\":3,\"auxiliaryOnlyLayers\":[\"water_polygon\",\"ocean_polygon\"]}}");
    assertDoesNotThrow(()->RbtMain.validateSourceSelection(selection,Set.of("place_labels","water_polygon","ocean_polygon"),3));
    assertDoesNotThrow(()->RbtMain.validateSourceSelection(selection,Set.of("place_labels"),13));
    assertThrows(IllegalArgumentException.class,()->RbtMain.validateSourceSelection(selection,Set.of("water_polygon"),4));
    assertThrows(IllegalArgumentException.class,()->RbtMain.validateSourceSelection(selection,Set.of("road_line"),3));
  }
}
