package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.geo.GeometryException;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.stats.Stats;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.geom.util.PolygonExtracter;
import org.locationtech.jts.operation.valid.IsValidOp;
import org.slf4j.LoggerFactory;

/** Java-side output-grid recovery shared by tile postprocessors. */
public final class TilePolygonRecovery {
  private static final org.slf4j.Logger LOGGER = LoggerFactory.getLogger(TilePolygonRecovery.class);
  private static final AtomicLong WARNINGS = new AtomicLong();
  private static final AtomicLong OUTPUT_GRID_WARNINGS = new AtomicLong();

  private TilePolygonRecovery() {}

  /** Checks the serialized geometry at the same precision used by the tile encoder. */
  public static List<VectorTile.Feature> recoverInvalidOnOutputGrid(List<VectorTile.Feature> features,
      int zoom, Stats stats) {
    List<VectorTile.Feature> output = features;
    int scale = RbtPrecision.outputScale(zoom);
    for (int i = 0; i < features.size(); i++) {
      var feature = features.get(i);
      if (feature.geometry().geomType() != GeometryType.POLYGON || feature.geometry().isEmpty()) continue;
      try {
        Geometry original = feature.geometry().rescale(scale).decode();
        if (original.isEmpty() || !(original instanceof Polygonal)) continue;
        var error = new IsValidOp(original).getValidationError();
        if (error == null) continue;
        // Preserve the faces of an already gridded pinched shell. Precision reduction
        // can renode nearby edges, so use it only if the direct fix fails after encoding.
        Geometry fixed = GeometryFixer.fix(original);
        var encoded = validOnOutputGrid(fixed, original, scale);
        if (encoded == null && !fixed.isEmpty()) {
          var snapped = GeoUtils.snapAndFixPolygon(fixed, new PrecisionModel(16 << scale),
            stats, feature.layer() + "_tile_snap");
          encoded = validOnOutputGrid(snapped, original, scale);
        }
        if (encoded == null) {
          warnOutputGrid(feature, zoom, stats, false, error.toString());
          continue;
        }
        if (output == features) output = new ArrayList<>(features);
        output.set(i, feature.copyWithNewGeometry(encoded));
        warnOutputGrid(feature, zoom, stats, true, error.toString());
      } catch (GeometryException | IllegalArgumentException | TopologyException failure) {
        warnOutputGrid(feature, zoom, stats, false, failure.toString());
      }
    }
    return output;
  }

  private static VectorTile.VectorGeometry validOnOutputGrid(Geometry fixed, Geometry original, int scale)
      throws GeometryException {
    if (!(fixed instanceof Polygonal) || fixed.isEmpty()) return null;
    var encoded = VectorTile.encodeGeometry(CemeteryTinyPolygons.orient(fixed, false), scale);
    var decoded = encoded.decode();
    return decoded instanceof Polygonal && !decoded.isEmpty() && decoded.isValid()
      && original.getEnvelopeInternal().covers(decoded.getEnvelopeInternal()) ? encoded : null;
  }

  private static void warnOutputGrid(VectorTile.Feature feature, int zoom, Stats stats, boolean recovered,
      String reason) {
    stats.dataError(feature.layer() + (recovered ? "_tile_recovered" : "_tile_recovery_failed"));
    long count = OUTPUT_GRID_WARNINGS.incrementAndGet();
    if (count <= 20 || Long.bitCount(count) == 1) {
      LOGGER.warn("Output-grid polygon recovery {} at z{} on {} feature {} ({}).",
        recovered ? "succeeded" : "failed", zoom, feature.layer(), Long.toUnsignedString(feature.id()), reason);
    }
  }

  static void warn(VectorTile.Feature feature, int zoom, int vertices, int maximum, Stats stats, String stage) {
    warn(feature, zoom, stats, stage, "vertex limit (" + vertices + " > " + maximum + ")");
  }

  static void warn(VectorTile.Feature feature, int zoom, Stats stats, String stage, String reason) {
    stats.dataError(stage + "_oversized_recovered");
    long count = WARNINGS.incrementAndGet();
    if (count <= 20 || Long.bitCount(count) == 1) {
      LOGGER.warn("{} z{} {} feature {} reached a size limit ({}). Using bounded polygon output (warning {}).",
        stage, zoom, feature.layer(), Long.toUnsignedString(feature.id()), reason, count);
    }
  }

  static List<VectorTile.Feature> recover(Geometry geometry, VectorTile.Feature feature, long id, int zoom,
      int maximum, Stats stats, String stage) throws GeometryException {
    int scale = RbtPrecision.outputScale(zoom);
    var precision = new PrecisionModel(16 << scale);
    var output = new ArrayList<VectorTile.Feature>();
    var polygons = PolygonExtracter.getPolygons(geometry);
    if (polygons.isEmpty() && !geometry.isEmpty()) throw new IllegalArgumentException("Expected polygonal tile geometry");
    // Work on separate shells. Overlaps across pieces can remain, but the
    // equal-attribute fills still cover the same area.
    for (Object part : polygons) {
      var snapped = GeoUtils.snapAndFixPolygon((Polygon) part, precision, stats, stage);
      if (snapped.isEmpty()) {
        stats.dataError(stage + "_oversized_collapsed");
        continue;
      }
      var result = OversizedGeometry.splitOnTileGrid(snapped, Math.max(4, maximum), precision, piece -> {
        var oriented = CemeteryTinyPolygons.orient(piece, false);
        var encoded = VectorTile.encodeGeometry(oriented, scale);
        if (encoded.isEmpty()) stats.dataError(stage + "_oversized_collapsed");
        else output.add(feature.copyWithIdAndGeometry(id, encoded));
      });
      if (result.dropped() > 0) stats.dataError(stage + "_oversized_collapsed");
    }
    return output;
  }
}
