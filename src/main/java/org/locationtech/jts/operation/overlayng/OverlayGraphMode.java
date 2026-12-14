package org.locationtech.jts.operation.overlayng;

import java.util.function.Supplier;

/** Allows a synchronous topology repair to use normalized keys on its own thread. */
public final class OverlayGraphMode {
  private static final ThreadLocal<Boolean> UNIFORM_REPAIR = new ThreadLocal<>();

  private OverlayGraphMode() {}

  public static boolean usesUniformKeys() {
    return Boolean.TRUE.equals(UNIFORM_REPAIR.get()) ||
      Boolean.getBoolean("rbt.experimental_normalized_graph_keys");
  }

  public static <T> T withUniformKeys(Supplier<T> operation) {
    if (usesUniformKeys()) return operation.get();
    UNIFORM_REPAIR.set(true);
    try {
      return operation.get();
    } finally {
      UNIFORM_REPAIR.remove();
    }
  }
}
