package com.onthegomap.planetiler;

import com.onthegomap.planetiler.geo.GeoUtils;

/** Imposm-compatible geographic coordinate quantization, in the same 64-bit node slot.
 * Format reference: omniscale/imposm3 cache/binary/serialize.go at
 * 3d25f252a2d7627e1a2600b281c46cc8ec183698. Longitude and latitude each use
 * the same unsigned geographic integer scale; projection happens after decoding.
 */
public final class RbtNodeCoordinates {
  private RbtNodeCoordinates() {}
  private static final double FACTOR = 11930464.7083;
  public static boolean enabled() { return "imposm".equals(System.getProperty("rbt.node_coordinates","planetiler")); }
  public static long encode(double longitude, double latitude) {
    if (!Double.isFinite(longitude) || !Double.isFinite(latitude) || longitude < -180 || longitude > 180 || latitude < -90 || latitude > 90) throw new IllegalArgumentException("Invalid OSM source coordinate");
    long horizontal = (long)((longitude+180)*FACTOR), vertical = (long)((latitude+180)*FACTOR);
    return (horizontal<<32) | vertical;
  }
  public static double longitude(long encoded) { return (encoded>>>32)/FACTOR-180; }
  public static double latitude(long encoded) { return (encoded&0xffffffffL)/FACTOR-180; }
  public static double worldX(long encoded) { return GeoUtils.getWorldX(longitude(encoded)); }
  public static double worldY(long encoded) { return GeoUtils.getWorldY(latitude(encoded)); }

  /** Recover a decoded node value after its geographic/world/geographic round trip.
   * Only a few floating-point ULPs may move: new intersections from polygon repair
   * must not be rounded onto the much coarser Imposm node lattice.
   */
  public static double recoverDecodedCoordinate(double value) {
    if (!Double.isFinite(value) || value < -180 || value > 180) return value;
    double integer = Math.rint((value + 180) * FACTOR);
    if (integer < 0 || integer > 0xffffffffL) return value;
    double decoded = integer / FACTOR - 180;
    return Math.abs(decoded - value) <= 16 * Math.ulp(180.0) ? decoded : value;
  }
}
