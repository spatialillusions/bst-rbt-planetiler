package org.releasablebasemaptiles.rbt.geometry;

import java.util.ArrayList;
import java.util.List;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.util.GeometryFixer;
import org.locationtech.jts.io.ByteOrderValues;
import org.locationtech.jts.io.ParseException;
import org.locationtech.jts.io.WKBReader;
import org.locationtech.jts.io.WKBWriter;

/** Default-off structure provider candidate. No profile or family routing uses this API. */
public final class JavaWaterStructureRepairV1 {
  private JavaWaterStructureRepairV1() {}

  public record Input(long component, List<Long> sourceOrdinals, List<String> sourceWkbSha256, byte[] unionWkb) {
    public Input {
      sourceOrdinals = List.copyOf(sourceOrdinals);
      sourceWkbSha256 = List.copyOf(sourceWkbSha256);
      unionWkb = unionWkb.clone();
      if (sourceOrdinals.isEmpty() || sourceOrdinals.size() != sourceWkbSha256.size()
          || unionWkb.length == 0 || unionWkb.length > 32 * 1024 * 1024)
        throw new IllegalArgumentException("Complete finite whole source provenance and union WKB required");
      for (String sha : sourceWkbSha256)
        if (!sha.matches("[0-9a-f]{64}")) throw new IllegalArgumentException("Raw source WKB signature required");
    }
    @Override public byte[] unionWkb() { return unionWkb.clone(); }
  }

  public record Result(byte[] rereadWkb, byte[] primitiveWkb, List<byte[]> orderedPolygonWkb,
                       String primitiveType, int srid, int dimension, int coordinates) {
    public Result {
      rereadWkb = rereadWkb.clone(); primitiveWkb = primitiveWkb.clone();
      orderedPolygonWkb = copy(orderedPolygonWkb);
    }
    @Override public byte[] rereadWkb() { return rereadWkb.clone(); }
    @Override public byte[] primitiveWkb() { return primitiveWkb.clone(); }
    @Override public List<byte[]> orderedPolygonWkb() { return copy(orderedPolygonWkb); }
    private static List<byte[]> copy(List<byte[]> source) {
      var result = new ArrayList<byte[]>();
      for (byte[] value : source) result.add(value.clone());
      return List.copyOf(result);
    }
  }

  public static Result repair(Input input) throws ParseException {
    Geometry shape = new WKBReader().read(input.unionWkb());
    if (shape.getSRID() != 0 || shape.getNumPoints() > 1_000_000 || shape.getDimension() != 2)
      throw new IllegalArgumentException("Bound complete two-dimensional SRID-zero whole polygon required");
    // Explicit policy of this candidate; equivalence is decided by the full raw-output check.
    WKBWriter writer = new WKBWriter(2, ByteOrderValues.LITTLE_ENDIAN, false);
    byte[] reread = writer.write(shape);
    GeometryFixer fixer = new GeometryFixer(shape);
    fixer.setKeepCollapsed(true);
    fixer.setKeepMulti(true);
    Geometry fixed = fixer.getResult();
    byte[] primitive = writer.write(fixed);
    var parts = new ArrayList<byte[]>();
    append(fixed, writer, parts);
    return new Result(reread, primitive, parts, fixed.getGeometryType(), fixed.getSRID(),
        fixed.getDimension(), fixed.getNumPoints());
  }

  private static void append(Geometry geometry, WKBWriter writer, List<byte[]> parts) {
    if (geometry.isEmpty()) return;
    if (geometry instanceof Polygon) parts.add(writer.write(geometry));
    else if (geometry instanceof GeometryCollection)
      for (int i = 0; i < geometry.getNumGeometries(); i++) append(geometry.getGeometryN(i), writer, parts);
    // Match the explicit dimension-two polygon-dump carrier, retaining primitive WKB separately.
    else if (geometry.getDimension() == 2) throw new IllegalArgumentException("Unknown area carrier");
  }
}
