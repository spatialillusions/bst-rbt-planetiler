package org.releasablebasemaptiles.rbt;

import java.util.Set;

final class AbtAuxiliaryOutputs {
  static final String BATHYMETRY = "bathymetry_polygon";
  private static final Set<String> LAND = Set.of("builtup_polygon", "landcover_small_polygon");
  private static final Set<String> LEGACY = Set.of("builtup_polygon", "landcover_small_polygon", BATHYMETRY);

  private AbtAuxiliaryOutputs() {}

  static boolean validInventory(Set<String> layers, boolean needsNaturalEarth) {
    return LEGACY.equals(layers) || !needsNaturalEarth && LAND.equals(layers);
  }
}
