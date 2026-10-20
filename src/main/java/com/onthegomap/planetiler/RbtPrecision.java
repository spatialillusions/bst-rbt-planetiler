package com.onthegomap.planetiler;

/** The inspected RBT base-layer precision schedule; independent of intermediate geometry precision. */
public final class RbtPrecision {
  private RbtPrecision() {}

  public static int outputScale(int zoom) {
    return zoom == 13 && !"false".equals(System.getProperty("rbt.precision.enabled")) ? 2 : 0;
  }
}
