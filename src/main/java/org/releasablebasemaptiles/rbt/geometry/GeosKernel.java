package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.file.*;
import java.util.*;

/** Direct bindings to the qualified GEOS C kernel. Input order is preserved. */
final class GeosKernel {
  static final double WATER_GRID = .000001d;
  private static final ThreadLocal<String> ERROR = new ThreadLocal<>();
  private static final MemorySegment ERROR_HANDLER = errorHandler();
  private final Map<String,MethodHandle> functions = new HashMap<>();
  private final SymbolLookup symbols;
  final Map<String,Object> identity;

  GeosKernel() throws Exception { this(false); }

  GeosKernel(boolean preparation) throws Exception {
    boolean linuxWorker = !preparation && JavaWorkerRuntime.isLinux();
    Path config;
    if (linuxWorker) {
      String binding = System.getProperty("rbt.geometry_geos_config");
      if (binding == null || binding.isBlank()) throw new IOException("Set rbt.geometry_geos_config to a pinned Linux GEOS worker lock");
      config = Path.of(binding).toRealPath();
    } else config = Path.of(preparation ? System.getProperty("rbt.preparation_geos_config", "dist/native/abt-geos.json") :
      System.getProperty("rbt.geodesic_config", System.getenv().getOrDefault("RBT_GEODESIC_CONFIG", "dist/native/native-geodesic-windows.json")));
    var configuration = new ObjectMapper().readTree(config.toFile());
    Path library;
    Path core;
    if (linuxWorker) {
      var cpu = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
      if (!Set.of("amd64", "x86_64").contains(cpu) ||
          !"bst.rbt.native-geos/v1".equals(configuration.path("schema").asText()) ||
          !"linux-x86_64".equals(configuration.path("platform").asText()) ||
          !configuration.path("version").asText().matches("[0-9]+\\.[0-9]+\\.[0-9]+") ||
          configuration.path("library").asText().isBlank() || configuration.path("coreLibrary").asText().isBlank()) {
        throw new IOException("A versioned Linux x64 GEOS worker lock is required");
      }
      library = config.getParent().resolve(configuration.path("library").asText()).toRealPath();
      core = config.getParent().resolve(configuration.path("coreLibrary").asText()).toRealPath();
    } else {
      String configured = preparation ? null : System.getProperty("rbt.geos_library", System.getenv("RBT_GEOS_LIBRARY"));
      library = (preparation ? Path.of(configuration.path("library").asText()) : configured == null ?
        Path.of(configuration.path("library").asText()).getParent().resolve("geos_c.dll") : Path.of(configured)).toRealPath();
      core = (preparation ? Path.of(configuration.path("coreLibrary").asText()) : library.resolveSibling("geos.dll")).toRealPath();
    }
    String librarySha = NativePolygonRepair.sha(library);
    String coreSha = NativePolygonRepair.sha(core);
    if ((preparation || linuxWorker) && (!librarySha.equals(configuration.path("librarySha256").asText()) ||
        !coreSha.equals(configuration.path("coreLibrarySha256").asText()))) throw new IOException("GEOS libraries differ from configured identity");
    System.load(core.toString());
    symbols = SymbolLookup.libraryLookup(library, Arena.global());
    String version = pointer("GEOSversion", new MemoryLayout[0]).reinterpret(1024).getString(0);
    String expected = preparation || linuxWorker ? configuration.path("version").asText() :
      System.getProperty("rbt.geos_version", System.getenv().getOrDefault("RBT_GEOS_VERSION", "3.15.0"));
    if (!version.startsWith(expected + "-")) throw new IOException("GEOS version differs from configured kernel: " + version);
    identity = Map.of("geosVersion", version, "geosLibrarySha256", librarySha,
      "geosCoreLibrarySha256", coreSha, "environmentLockSha256", NativePolygonRepair.sha(config));
  }

  private MethodHandle function(String name, MemoryLayout result, MemoryLayout... arguments) {
    return functions.computeIfAbsent(name, ignored -> WorkerMemoryLimit.bind(symbols, name,
      result == null ? FunctionDescriptor.ofVoid(arguments) : FunctionDescriptor.of(result, arguments)));
  }

  Object invoke(String name, MemoryLayout result, MemoryLayout[] arguments, Object... values) throws Exception {
    try { return function(name, result, arguments).invokeWithArguments(values); }
    catch (Throwable error) { throw WorkerMemoryLimit.asException(error); }
  }

  MemorySegment pointer(String name, MemoryLayout[] types, Object... values) throws Exception {
    ERROR.remove();
    MemorySegment result = (MemorySegment) invoke(name, ADDRESS, types, values);
    if (result.address() == 0) {
      String detail = ERROR.get();
      ERROR.remove();
      throw new OperationFailure(name, detail);
    }
    return result;
  }

  static final class OperationFailure extends IOException {
    private final String operation;
    private final String detail;

    OperationFailure(String operation, String detail) {
      super("GEOS operation failed: " + operation + (detail == null ? "" : ": " + detail));
      this.operation = operation;
      this.detail = detail;
    }

    boolean recoverableFixedWaterUnion() {
      return operation.equals("GEOSUnaryUnionPrec_r") && detail != null &&
        (detail.startsWith("TopologyException:") || detail.equals("bad allocation") || detail.equals("std::bad_alloc"));
    }
  }

  private static MemorySegment errorHandler() {
    try {
      var method = MethodHandles.lookup().findStatic(GeosKernel.class, "recordError",
        MethodType.methodType(void.class, MemorySegment.class, MemorySegment.class));
      return Linker.nativeLinker().upcallStub(method, FunctionDescriptor.ofVoid(ADDRESS, ADDRESS), Arena.global());
    } catch (ReflectiveOperationException error) {
      throw new ExceptionInInitializerError(error);
    }
  }

  private static void recordError(MemorySegment message, MemorySegment ignored) {
    try { ERROR.set(message.reinterpret(4096).getString(0)); }
    catch (RuntimeException error) { ERROR.set("Native error message could not be read"); }
  }

  MemorySegment context() throws Exception {
    var ctx = pointer("GEOS_init_r", new MemoryLayout[0]);
    invoke("GEOSContext_setErrorMessageHandler_r", ADDRESS, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS},
      ctx, ERROR_HANDLER, MemorySegment.NULL);
    return ctx;
  }

  void destroy(MemorySegment ctx, MemorySegment geometry) throws Exception {
    if (geometry.address() != 0) invoke("GEOSGeom_destroy_r", null, new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, geometry);
  }

  void finish(MemorySegment ctx) throws Exception {
    invoke("GEOS_finish_r", null, new MemoryLayout[]{ADDRESS}, ctx);
  }

  MemorySegment read(MemorySegment ctx, byte[] raw) throws Exception {
    try (var arena = Arena.ofConfined()) {
      return pointer("GEOSGeomFromWKB_buf_r", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_LONG}, ctx, arena.allocateFrom(JAVA_BYTE, raw), (long) raw.length);
    }
  }

  int points(MemorySegment ctx, MemorySegment geometry) throws Exception {
    return (int) invoke("GEOSGetNumCoordinates_r", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, geometry);
  }

  int kind(MemorySegment ctx, MemorySegment geometry) throws Exception {
    return (int) invoke("GEOSGeomTypeId_r", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, geometry);
  }

  boolean flag(String name, MemorySegment ctx, MemorySegment geometry) throws Exception {
    byte value = (byte) invoke(name, JAVA_BYTE, new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, geometry);
    if (value != 0 && value != 1) throw new IOException("GEOS predicate failed: " + name);
    return value == 1;
  }

  MemorySegment collection(MemorySegment ctx, List<MemorySegment> input) throws Exception {
    try (var arena = Arena.ofConfined()) {
      var pointers = arena.allocate(ADDRESS, input.size());
      for (int i = 0; i < input.size(); i++) pointers.setAtIndex(ADDRESS, i, input.get(i));
      return pointer("GEOSGeom_createCollection_r", new MemoryLayout[]{ADDRESS, JAVA_INT, ADDRESS, JAVA_INT}, ctx, 7, pointers, input.size());
    }
  }

  MemorySegment precision(MemorySegment ctx, MemorySegment geometry, double grid) throws Exception {
    return pointer("GEOSGeom_setPrecision_r", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_DOUBLE, JAVA_INT}, ctx, geometry, grid, 0);
  }

  MemorySegment apply(MemorySegment ctx, MemorySegment geometry, String operation) throws Exception {
    return operation.equals("make-valid") ? pointer("GEOSMakeValid_r", new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, geometry)
      : pointer("GEOSUnaryUnionPrec_r", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_DOUBLE}, ctx, geometry, operation.equals("water") ? WATER_GRID : .001d);
  }

  MemorySegment robustWaterUnion(MemorySegment ctx, MemorySegment geometry) throws Exception {
    // Reset the precision metadata without changing the already reduced input coordinates.
    // The ordinary unary union can then use GEOS's robust overlay strategy before we restore the water grid.
    var floating = (double) invoke("GEOSGeom_getPrecision_r", JAVA_DOUBLE, new MemoryLayout[]{ADDRESS, ADDRESS},
      ctx, geometry) == 0 ? geometry : precision(ctx, geometry, 0);
    try {
      var merged = pointer("GEOSUnaryUnion_r", new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, floating);
      try { return precision(ctx, merged, WATER_GRID); }
      finally { destroy(ctx, merged); }
    } finally { if (floating != geometry) destroy(ctx, floating); }
  }

  static final class OutputBytesExceeded extends IOException {
    final long bytes;
    OutputBytesExceeded(long bytes) { super("Native geometry output exceeds byte limit"); this.bytes=bytes; }
  }

  byte[] write(MemorySegment ctx, MemorySegment geometry, int maximum) throws Exception {
    try (var arena = Arena.ofConfined()) {
      var length = arena.allocate(JAVA_LONG);
      var buffer = pointer("GEOSGeomToWKB_buf_r", new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS}, ctx, geometry, length);
      try {
        long size = length.get(JAVA_LONG, 0);
        if (size < 1) throw new IOException("Native geometry output has invalid byte length");
        if (size > maximum) throw new OutputBytesExceeded(size);
        return buffer.reinterpret(size).toArray(JAVA_BYTE);
      } finally { invoke("GEOSFree_r", null, new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, buffer); }
    }
  }
}
