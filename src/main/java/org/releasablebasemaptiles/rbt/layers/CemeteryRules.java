package org.releasablebasemaptiles.rbt.layers;

import java.util.Locale;
import java.util.Set;

/** 024 mixes two ILIKE substring predicates with case-sensitive exact predicates. */
public final class CemeteryRules {
  private CemeteryRules() {}
  public static boolean eligible(String subclass) {
    if(subclass==null)return false;
    String folded=subclass.toLowerCase(Locale.ROOT);
    return folded.contains("cemetery") || folded.contains("graveyard") || Set.of("grave_yard","grave","gravesite","burial_ground").contains(subclass);
  }
}
