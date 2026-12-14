package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.lang.foreign.*;
import java.math.BigInteger;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** The pinned Wagyu ABI and original ordered integer-ring transport. */
final class WagyuKernel {
  private final java.lang.invoke.MethodHandle clean, free;
  private final int maximum;
  final Map<String,Object> identity;

  WagyuKernel() throws Exception {
    String configured = System.getProperty("rbt.wagyu_config");
    if (JavaWorkerRuntime.isLinux() && (configured == null || configured.isBlank())) {
      throw new IOException("Set rbt.wagyu_config to a pinned Linux Wagyu worker lock");
    }
    Path config = Path.of(configured == null ? "config/wagyu-kernel.json" : configured).toAbsolutePath().normalize();
    var lock = new ObjectMapper().readTree(config.toFile());
    if (JavaWorkerRuntime.isLinux() && !"linux-x86_64".equals(lock.path("platform").asText())) {
      throw new IOException("A Linux x64 Wagyu worker lock is required");
    }
    Path selected = Path.of(lock.path("library").asText());
    Path base = selected.startsWith(".tools") ? config.getParent().getParent() : config.getParent();
    Path library = (selected.isAbsolute() ? selected : base.resolve(selected)).toRealPath();
    String sha = NativePolygonRepair.sha(library);
    if (!sha.equals(lock.path("binarySha256").asText())) throw new IOException("Wagyu library differs from configured identity");
    maximum = lock.path("maximumVertices").asInt();
    var symbols = SymbolLookup.libraryLookup(library, Arena.global());
    clean = WorkerMemoryLimit.bind(symbols, "rbt_wagyu_clean", FunctionDescriptor.of(JAVA_INT,
      ADDRESS, JAVA_LONG, JAVA_LONG, ADDRESS, ADDRESS, ADDRESS, JAVA_LONG));
    free = WorkerMemoryLimit.bind(symbols, "rbt_wagyu_free", FunctionDescriptor.ofVoid(ADDRESS));
    identity = Map.of("wagyuConfigSha256", NativePolygonRepair.sha(config), "wagyuLibrarySha256", sha);
  }

  static List<long[]> decode(byte[] raw, int maximum) throws IOException {
    if (raw.length > JavaGeometryWorker.MAX_BYTES) throw new IOException("Wagyu WKB byte budget exceeded");
    var buffer = ByteBuffer.wrap(raw);
    var commands = new ArrayList<long[]>();
    try { polygon(buffer, (op,x,y)->commands.add(new long[]{op,x,y}), maximum, false,new int[1]); }
    catch (BufferUnderflowException error) { throw new IOException("Truncated Wagyu WKB", error); }
    if (buffer.hasRemaining()) throw new IOException("Trailing Wagyu WKB bytes");
    return commands;
  }

  static int vertices(byte[] raw,int maximum) throws IOException {
    return parse(raw,maximum,(op,x,y)->{});
  }

  private interface Commands {void add(long operation,long x,long y);}

  private static int parse(byte[] raw,int maximum,Commands commands) throws IOException {
    if(raw.length>JavaGeometryWorker.MAX_BYTES)throw new IOException("Wagyu WKB byte budget exceeded");
    var buffer=ByteBuffer.wrap(raw);int[] size={0};
    try{polygon(buffer,commands,maximum,false,size);}catch(BufferUnderflowException error){throw new IOException("Truncated Wagyu WKB",error);}
    if(buffer.hasRemaining())throw new IOException("Trailing Wagyu WKB bytes");return size[0];
  }

  private static int count(ByteBuffer buffer, int maximum) throws IOException {
    int value = buffer.getInt();
    if (value < 0 || value > maximum) throw new IOException("Wagyu count exceeds budget");
    return value;
  }

  private static void polygon(ByteBuffer buffer, Commands commands, int maximum, boolean nested,int[] size) throws IOException {
    byte order = buffer.get();
    if (order != 0 && order != 1) throw new IOException("Invalid WKB byte order");
    buffer.order(order == 1 ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN);
    int kind = buffer.getInt();
    if (kind == 6 && !nested) {
      int polygons = count(buffer, maximum);
      for (int i = 0; i < polygons; i++) polygon(buffer, commands, maximum, true,size);
    } else if (kind == 3) {
      int rings = count(buffer, maximum);
      for (int ring = 0; ring < rings; ring++) {
        int points = count(buffer, maximum - size[0]);
        if (points < 4) throw new IOException("Unclosed or undersized Wagyu ring");
        long firstX=0,firstY=0,lastX=0,lastY=0;
        for (int i = 0; i < points; i++) {
          double x = buffer.getDouble(), y = buffer.getDouble();
          if (!Double.isFinite(x) || !Double.isFinite(y) || x != Math.rint(x) || y != Math.rint(y) ||
              Math.abs(x) > 33_554_432 || Math.abs(y) > 33_554_432) throw new IOException("Wagyu requires bounded integer coordinates");
          if(i==0){firstX=(long)x;firstY=(long)y;}lastX=(long)x;lastY=(long)y;
          commands.add(i == 0 ? 1 : 2, (long) x, (long) y);size[0]++;
        }
        if (firstX!=lastX||firstY!=lastY) throw new IOException("Unclosed Wagyu ring");
      }
    } else throw new IOException("Wagyu requires 2D Polygon or MultiPolygon");
  }

  static byte[] encode(List<long[]> commands) throws IOException {
    var polygons = new ArrayList<List<List<long[]>>>();
    List<long[]> ring = new ArrayList<>();
    for (var command : commands) {
      if (command[0] == 1) { finishRing(polygons, ring); ring = new ArrayList<>(); }
      else if (command[0] != 2 || ring.isEmpty()) throw new IOException("Invalid Wagyu command sequence");
      ring.add(command);
    }
    finishRing(polygons, ring);
    var bytes = new ByteArrayOutputStream();
    var output = new DataOutputStream(bytes);
    output.writeByte(1); output.writeInt(Integer.reverseBytes(6)); output.writeInt(Integer.reverseBytes(polygons.size()));
    for (var polygon : polygons) {
      output.writeByte(1); output.writeInt(Integer.reverseBytes(3)); output.writeInt(Integer.reverseBytes(polygon.size()));
      for (var coordinates : polygon) {
        output.writeInt(Integer.reverseBytes(coordinates.size()));
        for (var point : coordinates) {
          output.writeLong(Long.reverseBytes(Double.doubleToLongBits(point[1])));
          output.writeLong(Long.reverseBytes(Double.doubleToLongBits(point[2])));
        }
      }
    }
    if (bytes.size() > JavaGeometryWorker.MAX_BYTES) throw new IOException("Wagyu output exceeds byte budget");
    return bytes.toByteArray();
  }

  private static void finishRing(List<List<List<long[]>>> polygons, List<long[]> ring) throws IOException {
    if (ring.isEmpty()) return;
    if (ring.size() < 4 || ring.getFirst()[1] != ring.getLast()[1] || ring.getFirst()[2] != ring.getLast()[2]) throw new IOException("Unclosed Wagyu result");
    BigInteger area = BigInteger.ZERO;
    for (int i = 1; i < ring.size(); i++) {
      var a = ring.get(i - 1); var b = ring.get(i);
      area = area.add(BigInteger.valueOf(a[1]).multiply(BigInteger.valueOf(b[2]))
        .subtract(BigInteger.valueOf(b[1]).multiply(BigInteger.valueOf(a[2]))));
    }
    if (area.signum() > 0) polygons.add(new ArrayList<>(List.of(ring)));
    else if (area.signum() < 0 && !polygons.isEmpty()) polygons.getLast().add(ring);
    else throw new IOException("Degenerate or orphan Wagyu ring");
  }

  record Cleaned(byte[] wkb,int vertices) {}
  static final class OutputVerticesExceeded extends IOException {
    final long minimumVertices;
    OutputVerticesExceeded(long minimumVertices) {
      super("Wagyu exceeded its output vertex budget");
      this.minimumVertices = minimumVertices;
    }
  }

  Cleaned apply(byte[] raw, int budget) throws Exception {
    if (budget < 1 || budget > maximum) throw new IOException("Wagyu vertex budget differs from kernel limit");
    int commands = vertices(raw, budget);
    try (var arena = Arena.ofConfined()) {
      var input = arena.allocate(Math.max(8, commands * 24L), 8);
      long[] position={0};
      parse(raw,budget,(op,x,y)->{input.set(JAVA_LONG,position[0],op);input.set(JAVA_LONG,position[0]+8,x);input.set(JAVA_LONG,position[0]+16,y);position[0]+=24;});
      var pointer = arena.allocate(ADDRESS); var count = arena.allocate(JAVA_LONG); var error = arena.allocate(4096);
      MemorySegment output = MemorySegment.NULL;
      try {
        int status = (int) clean.invokeExact(input, (long) commands, (long) budget, pointer, count, error, 4096L);
        output = pointer.get(ADDRESS, 0);
        if (status != 0) {
          String reason = error.getString(0);
          // The pinned ABI returns no count when its post-cleanup size guard fires.
          if (reason.equals("Wagyu output exceeds vertex budget")) throw new OutputVerticesExceeded(budget + 1L);
          throw new IOException("Wagyu cleanup failed: " + reason);
        }
        long size = count.get(JAVA_LONG, 0);
        if (size < 0 || size > 0 && output.address() == 0) throw new IOException("Invalid Wagyu output frame");
        if (size > budget) throw new OutputVerticesExceeded(size);
        var result = new ArrayList<long[]>();
        if (size > 0) {
          var data = output.reinterpret(size * 24);
          for (long i = 0; i < size; i++) result.add(new long[]{data.get(JAVA_LONG, i * 24), data.get(JAVA_LONG, i * 24 + 8), data.get(JAVA_LONG, i * 24 + 16)});
        }
        return new Cleaned(encode(result),Math.toIntExact(size));
      } catch (Throwable failure) { throw WorkerMemoryLimit.asException(failure); }
      finally { if (output.address() != 0) try { free.invokeExact(output); } catch (Throwable failure) { throw WorkerMemoryLimit.asException(failure); } }
    }
  }
}
