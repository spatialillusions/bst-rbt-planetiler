package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** The original OGR Normalize, UnionCascaded and SetPrecision sequence through C. */
final class GdalRepairWorker {
  private final SymbolLookup symbols;
  private final Map<String,MethodHandle> functions = new HashMap<>();

  private GdalRepairWorker() throws Exception {
    Path configuration = Path.of(System.getProperty("rbt.geodesic_config", System.getenv().getOrDefault("RBT_GEODESIC_CONFIG", "dist/native/native-geodesic-windows.json")));
    var config = new ObjectMapper().readTree(configuration.toFile());
    Path library = config.hasNonNull("gdalLibrary") ? Path.of(config.path("gdalLibrary").asText())
      : Path.of(config.path("library").asText()).getParent().resolve("gdal.dll");
    if (config.hasNonNull("gdalLibrarySha256") && !NativePolygonRepair.sha(library).equals(config.path("gdalLibrarySha256").asText())) {
      throw new IOException("GDAL repair library differs from the configured pin");
    }
    symbols = SymbolLookup.libraryLookup(library.toRealPath(), Arena.global());
  }

  private Object call(String name, MemoryLayout result, MemoryLayout[] types, Object... values) throws Exception {
    var method = functions.computeIfAbsent(name, ignored -> WorkerMemoryLimit.bind(symbols, name,
      result == null ? FunctionDescriptor.ofVoid(types) : FunctionDescriptor.of(result, types)));
    try { return method.invokeWithArguments(values); }
    catch (Throwable error) { throw WorkerMemoryLimit.asException(error); }
  }

  private MemorySegment pointer(String name, MemoryLayout[] types, Object... values) throws Exception {
    var result = (MemorySegment) call(name, ADDRESS, types, values);
    if (result.address() == 0) throw new IOException("OGR operation failed: " + name);
    return result;
  }

  private int integer(String name, MemorySegment geometry) throws Exception {
    return (int) call(name, JAVA_INT, new MemoryLayout[]{ADDRESS}, geometry);
  }

  private void destroy(MemorySegment geometry) throws Exception {
    if (geometry.address() != 0) call("OGR_G_DestroyGeometry", null, new MemoryLayout[]{ADDRESS}, geometry);
  }

  static void run(Map<String,String> options) throws Exception {
    double grid = Double.parseDouble(options.get("grid-size"));
    if (grid != 1d / 16 && grid != 1d / 64) throw new IOException("Unsupported repair grid");
    Path source = Path.of(options.get("input")).toRealPath();
    Path output = Path.of(options.get("output")).toAbsolutePath().normalize();
    Path generated = Path.of("test-output").toRealPath();
    if (!source.startsWith(generated) || !output.getParent().toRealPath().startsWith(generated) || source.equals(output) ||
        Files.exists(output, LinkOption.NOFOLLOW_LINKS) || Files.size(source) > JavaGeometryWorker.MAX_BYTES) throw new IOException("Fresh owned repair files required");
    long memoryCeiling = JavaWorkerRuntime.framedWorkerMemoryCeiling();
    var memory = JavaGeometryWorker.memoryMonitor(memoryCeiling, false);
    byte[] raw;
    try (var input = new GZIPInputStream(Files.newInputStream(source))) { raw = input.readNBytes(JavaGeometryWorker.MAX_BYTES + 1); }
    if (raw.length > JavaGeometryWorker.MAX_BYTES) throw new IOException("Decoded repair byte budget exceeded");
    var kernel = new GdalRepairWorker();
    kernel.repair(raw, output, grid, memoryCeiling, memory);
  }

  private void repair(byte[] raw, Path output, double grid, long memoryCeiling,
                      JavaGeometryWorker.MemoryMonitor memory) throws Exception {
    MemorySegment input = MemorySegment.NULL, collection = MemorySegment.NULL, normalized = MemorySegment.NULL,
      united = MemorySegment.NULL, fixed = MemorySegment.NULL;
    try (var arena = Arena.ofConfined()) {
      var holder = arena.allocate(ADDRESS);
      int status = (int) call("OGR_G_CreateFromWkb", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS, JAVA_INT},
        arena.allocateFrom(JAVA_BYTE, raw), MemorySegment.NULL, holder, raw.length);
      input = holder.get(ADDRESS, 0);
      if (status != 0 || input.address() == 0) throw new IOException("OGR cannot read repair input");
      int kind = integer("OGR_G_GetGeometryType", input);
      if (kind != 3 && kind != 6) throw new IOException("Repair requires polygonal input");
      collection = pointer("OGR_G_CreateGeometry", new MemoryLayout[]{JAVA_INT}, 6);
      int parts = kind == 3 ? 1 : integer("OGR_G_GetGeometryCount", input);
      for (int i = 0; i < parts; i++) {
        var part = kind == 3 ? input : pointer("OGR_G_GetGeometryRef", new MemoryLayout[]{ADDRESS, JAVA_INT}, input, i);
        if (integer("OGR_G_IsValid", part) != 1 || (int) call("OGR_G_AddGeometry", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, collection, part) != 0) throw new IOException("Repair requires individually valid components");
      }
      normalized = pointer("OGR_G_Normalize", new MemoryLayout[]{ADDRESS}, collection);
      united = pointer("OGR_G_UnionCascaded", new MemoryLayout[]{ADDRESS}, normalized);
      fixed = pointer("OGR_G_SetPrecision", new MemoryLayout[]{ADDRESS, JAVA_DOUBLE, JAVA_INT}, united, grid, 0);
      if (integer("OGR_G_IsValid", fixed) != 1 || integer("OGR_G_IsEmpty", fixed) != 1 && integer("OGR_G_GetDimension", fixed) != 2) throw new IOException("OGR repair did not produce valid area output");
      int size = integer("OGR_G_WkbSize", fixed);
      if (size < 1) throw new IOException("Invalid OGR repair output size");
      if (size > JavaGeometryWorker.MAX_BYTES) {
        System.out.println(new ObjectMapper().writeValueAsString(Map.of("status", "size-limit",
          "inputSha256", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw)),
          "outputBytes", size)));
        return;
      }
      var bytes = arena.allocate(size);
      if ((int) call("OGR_G_ExportToWkb", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT, ADDRESS}, fixed, 1, bytes) != 0) throw new IOException("OGR cannot serialize repair output");
      byte[] result = bytes.toArray(JAVA_BYTE);
      Path partial = output.resolveSibling(output.getFileName() + ".partial");
      try (var gzip = new GZIPOutputStream(Files.newOutputStream(partial, StandardOpenOption.CREATE_NEW))) { gzip.write(result); }
      Files.move(partial, output, StandardCopyOption.ATOMIC_MOVE);
      var receipt = new LinkedHashMap<String,Object>();
      receipt.put("status", "complete"); receipt.put("gridSize", grid); receipt.put("inputParts", parts);
      receipt.put("outputParts", integer("OGR_G_GetGeometryCount", fixed));
      receipt.put("inputSha256", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw)));
      receipt.put("outputSha256", HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(result)));
      receipt.put("workerBackend", "java-ffm/v1");
      JavaWorkerRuntime.describeMemoryCeiling(receipt, memoryCeiling);
      receipt.put("kernel", memory.snapshot());
      System.out.println(new ObjectMapper().writeValueAsString(receipt));
    } finally {
      destroy(fixed); destroy(united); destroy(normalized); destroy(collection); destroy(input);
    }
  }
}
