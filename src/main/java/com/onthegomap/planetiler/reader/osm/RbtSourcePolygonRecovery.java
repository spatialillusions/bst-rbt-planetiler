package com.onthegomap.planetiler.reader.osm;

import com.carrotsearch.hppc.LongArrayList;
import com.onthegomap.planetiler.RbtMultipolygonAudit;
import com.onthegomap.planetiler.geo.GeometryException;
import java.util.List;
import org.locationtech.jts.geom.Geometry;

/** General source recovery. No relation ID, input hash, or exception-message allowlist. */
public final class RbtSourcePolygonRecovery {
  private RbtSourcePolygonRecovery() {}
  public static boolean enabled() {
    return "repair".equals(System.getProperty("rbt.source_geometry_policy", "strict"));
  }
  @FunctionalInterface public interface Assembler {
    Geometry build(List<LongArrayList> members, boolean imposm) throws GeometryException;
  }
  /** A complete source graph could not form any ring in either supported assembly. */
  public static final class UnusablePolygon extends GeometryException {
    private final long relationId;
    private UnusablePolygon(long relationId, GeometryException first, GeometryException last) {
      super("osm_source_polygon_unusable", "Complete source relation " + relationId +
        " contains no usable ring after bounded assembly and repair", true);
      this.relationId = relationId;
      addSuppressed(first);
      if (last != first) addSuppressed(last);
    }
    public long relationId() { return relationId; }
    @Override public void log(com.onthegomap.planetiler.stats.Stats stats,String statPrefix,String logPrefix) {
      org.releasablebasemaptiles.rbt.SourcePolygonPolicy.recordClassifiedSdkLoss(relationId,statPrefix+"_"+stat());
      super.log(stats,statPrefix,logPrefix);
    }
    @Override public void log(com.onthegomap.planetiler.stats.Stats stats,String statPrefix,String logPrefix,boolean details) {
      if(!details)log(stats,statPrefix,logPrefix);
      else {
        org.releasablebasemaptiles.rbt.SourcePolygonPolicy.recordClassifiedSdkLoss(relationId,statPrefix+"_"+stat());
        super.log(stats,statPrefix,logPrefix,true);
      }
    }
  }
  private static boolean noRing(GeometryException error) {
    return error != null && "osm_invalid_multipolygon_empty_after_fix".equals(error.stat());
  }
  private static void verifyComplete(List<LongArrayList> members, OsmReader.NodeLocationProvider nodes) {
    if (members.isEmpty()) throw new IllegalArgumentException("No complete way members for source polygon recovery");
    long count = 0;
    for (var member : members) {
      count += member.size();
      if (count > 2_000_000) throw new IllegalArgumentException("Source polygon recovery exceeds reference budget");
      for (var cursor : member) {
        var coordinate = nodes.getCoordinate(cursor.value);
        if (coordinate == null || !Double.isFinite(coordinate.x) || !Double.isFinite(coordinate.y))
          throw new IllegalArgumentException("Missing/nonfinite source polygon coordinate");
      }
    }
  }
  public static Geometry build(List<LongArrayList> preferred, List<LongArrayList> original,
    OsmReader.NodeLocationProvider nodes, long relationId, boolean preferImposm, Assembler assembler)
    throws GeometryException {
    Geometry firstGeometry = null;
    GeometryException firstFailure = null;
    boolean partial;
    RbtMultipolygonAudit.beginProbe();
    try { firstGeometry = assembler.build(preferred, preferImposm); }
    catch (GeometryException error) { firstFailure = error; }
    finally { partial = RbtMultipolygonAudit.endProbe(); }
    if (firstFailure == null && !partial && firstGeometry.isValid()) return firstGeometry;

    // Validate every reference, including fragments an assembler might discard.
    // Missing references and implementation/resource errors are never source omissions.
    verifyComplete(original, nodes);
    RbtMultipolygonAudit.beginValidatedSource(relationId);
    try {
      try { return assembler.build(original, true); }
      catch (GeometryException lastFailure) {
        // Do not substitute a partial SDK shape when original Imposm rejects it.
        // Such a discrepancy requires reference qualification, never silent acceptance.
        if (noRing(firstFailure) && noRing(lastFailure)) {
          org.releasablebasemaptiles.rbt.SourcePolygonPolicy.recordUnusable(relationId);
          throw new UnusablePolygon(relationId, firstFailure, lastFailure);
        }
        throw lastFailure;
      }
    } finally { RbtMultipolygonAudit.endValidatedSource(); }
  }
}
