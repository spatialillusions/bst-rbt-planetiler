package org.releasablebasemaptiles.rbt.geometry;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Attribute;
import org.releasablebasemaptiles.rbt.geometry.RawWaterTileStageV1.OutputTile;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandJournalV1.Family;

/** Default-off, bounded deterministic encoding for the three complete families.
 * Original INT32 source values become MVT int for nonnegative values and sint
 * for negative values, as stringified_to_mvt_value() does after the original
 * integer coercion. No numeric carrier, source multiplicity or order waiver.
 * Geometry must already have passed the actual cleanup/close stage.
 */
public final class RawWaterFamilyMvtEncoderV1 {
  public static final String ENABLE_PROPERTY = "rbt.raw_water_family_mvt_encoder_v1";
  private RawWaterFamilyMvtEncoderV1() {}
  private static final class Bounded extends ByteArrayOutputStream {
    private final int maximum;
    Bounded(int maximum) { this.maximum = maximum; }
    private void budget(int n) {
      if (n < 0 || count > maximum - n) throw new IllegalArgumentException("Whole encoded tile exceeds byte admission");
    }
    @Override public synchronized void write(int value) { budget(1); super.write(value); }
    @Override public synchronized void write(byte[] bytes, int offset, int n) { budget(n); super.write(bytes, offset, n); }
  }
  private static void uint(Bounded out, long value) {
    while ((value & ~127L) != 0) { out.write((int) (value & 127) | 128); value >>>= 7; } out.write((int) value);
  }
  private static void number(Bounded out, int field, long value) { uint(out, (long) field << 3); uint(out, value); }
  private static void blob(Bounded out, int field, byte[] bytes) {
    uint(out, ((long) field << 3) | 2); uint(out, bytes.length); out.write(bytes, 0, bytes.length);
  }
  private static byte[] value(Attribute attr, int maximum) {
    var out = new Bounded(maximum);
    switch (attr.carrier()) {
      case STRING -> blob(out, 1, ((String) attr.value()).getBytes(StandardCharsets.UTF_8));
      case INT32 -> {
        long n = (Integer) attr.value();
        if (n >= 0) number(out, 4, n); else number(out, 6, (n << 1) ^ (n >> 63));
      }
      case BOOL -> number(out, 7, (Boolean) attr.value() ? 1 : 0);
    }
    return out.toByteArray();
  }
  private static byte[] geometry(List<Command> commands, int maximum) {
    var out = new Bounded(maximum); long x = 0, y = 0; boolean ring = false;
    for (int i = 0; i < commands.size();) {
      int operation = commands.get(i).operation(), end = i + 1;
      while (end < commands.size() && commands.get(end).operation() == operation) end++;
      int n = end - i;
      if (operation == 7) {
        if (n != 1 || !ring) throw new IllegalArgumentException("Exact polygon ClosePath required");
        uint(out, 15); ring = false;
      } else {
        if (operation == 1) {
          if (n != 1 || ring) throw new IllegalArgumentException("Exact closed ring then single MoveTo required");
          ring = true;
        } else if (operation != 2 || !ring) throw new IllegalArgumentException("Exact polygon Move/Line/Close required");
        uint(out, ((long) n << 3) | operation);
        for (int k = i; k < end; k++) {
          var command = commands.get(k);
          for (long delta : new long[]{Math.subtractExact(command.x(), x), Math.subtractExact(command.y(), y)}) {
            long zigzag = (delta << 1) ^ (delta >> 63);
            if (zigzag < 0 || zigzag > 0xffffffffL) throw new IllegalArgumentException("Exact MVT delta exceeds uint32");
            uint(out, zigzag);
          }
          x = command.x(); y = command.y();
        }
      }
      i = end;
    }
    if (ring || commands.isEmpty()) throw new IllegalArgumentException("Complete nonempty closed final geometry required");
    return out.toByteArray();
  }
  public static byte[] encode(Family family, OutputTile tile, int maximumTileBytes) {
    if (!Boolean.getBoolean(ENABLE_PROPERTY)) throw new IllegalStateException("Family encoder is default-off");
    Objects.requireNonNull(family); Objects.requireNonNull(tile);
    if (maximumTileBytes < 32 || maximumTileBytes > 64 << 20 || tile.features().isEmpty())
      throw new IllegalArgumentException("Finite whole tile encoding admission required");
    var layerName = switch (family) {
      case INLAND -> "water_polygon";
      case OCEAN -> "ocean_polygon";
      case SEASONAL -> "inland_water_intermittent_polygon";
    };
    var names = switch (family) {
      case INLAND -> List.of("subclass", "z_level", "capped");
      case OCEAN -> List.of("subclass", "z_level");
      case SEASONAL -> List.<String>of();
    };
    var keys = new ArrayList<String>(); var values = new ArrayList<byte[]>();
    var valueIds = new LinkedHashMap<String, Integer>(); var layer = new Bounded(maximumTileBytes);
    blob(layer, 1, layerName.getBytes(StandardCharsets.UTF_8));
    for (var feature : tile.features()) {
      if (feature.attributes().size() != names.size()) throw new IllegalArgumentException("Complete family attributes required");
      var tags = new Bounded(maximumTileBytes);
      for (int i = 0; i < names.size(); i++) {
        var attr = feature.attributes().get(i);
        if (!attr.name().equals(names.get(i)) || attr.carrier().ordinal() != i)
          throw new IllegalArgumentException("Exact source attribute carrier/order differs");
        if (!keys.contains(attr.name())) keys.add(attr.name());
        byte[] bytes = value(attr, maximumTileBytes); String key = HexFormat.of().formatHex(bytes);
        Integer id = valueIds.get(key);
        if (id == null) { id = values.size(); values.add(bytes); valueIds.put(key, id); }
        uint(tags, keys.indexOf(attr.name())); uint(tags, id);
      }
      var encoded = new Bounded(maximumTileBytes);
      blob(encoded, 2, tags.toByteArray()); number(encoded, 3, 3);
      blob(encoded, 4, geometry(feature.commands(), maximumTileBytes)); blob(layer, 2, encoded.toByteArray());
    }
    for (var key : keys) blob(layer, 3, key.getBytes(StandardCharsets.UTF_8));
    for (var value : values) blob(layer, 4, value);
    number(layer, 5, 1L << tile.detail()); number(layer, 15, 2);
    var out = new Bounded(maximumTileBytes); blob(out, 3, layer.toByteArray()); return out.toByteArray();
  }
}
