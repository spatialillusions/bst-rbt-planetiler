package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.*;
import java.util.*;

/** Direct bindings to the qualified GEOS C kernel. Input order is preserved. */
final class GeosKernel {
  private final Map<String,MethodHandle> functions = new HashMap<>();
  private final SymbolLookup symbols;
  final Map<String,Object> identity;

  GeosKernel() throws Exception { this(false); }

  GeosKernel(boolean preparation) throws Exception {
    Path config = Path.of(preparation ? System.getProperty("rbt.preparation_geos_config", "dist/native/abt-geos.json") : System.getProperty("rbt.geodesic_config",
      System.getenv().getOrDefault("RBT_GEODESIC_CONFIG", "dist/native/native-geodesic-windows.json")));
    String configured = preparation ? null : System.getProperty("rbt.geos_library", System.getenv("RBT_GEOS_LIBRARY"));
    var json = new ObjectMapper();
    var configuration = json.readTree(config.toFile());
    Path library = preparation ? Path.of(configuration.path("library").asText()) : configured == null ? Path.of(configuration.path("library").asText()).getParent().resolve("geos_c.dll") : Path.of(configured);
    library = library.toRealPath();
    Path core = (preparation ? Path.of(configuration.path("coreLibrary").asText()) : library.resolveSibling("geos.dll")).toRealPath();
    if (preparation && (!NativePolygonRepair.sha(library).equals(configuration.path("librarySha256").asText()) ||
        !NativePolygonRepair.sha(core).equals(configuration.path("coreLibrarySha256").asText()))) throw new IOException("Preparation GEOS libraries differ from configured identity");
    System.load(core.toString());
    symbols = SymbolLookup.libraryLookup(library, Arena.global());
    String version = pointer("GEOSversion", new MemoryLayout[0]).reinterpret(1024).getString(0);
    String expected = preparation ? configuration.path("version").asText() : System.getProperty("rbt.geos_version", System.getenv().getOrDefault("RBT_GEOS_VERSION", "3.15.0"));
    if (!version.startsWith(expected + "-")) throw new IOException("GEOS version differs from configured kernel: " + version);
    identity = Map.of("geosVersion", version, "geosLibrarySha256", NativePolygonRepair.sha(library),
      "geosCoreLibrarySha256", NativePolygonRepair.sha(core), "environmentLockSha256", NativePolygonRepair.sha(config));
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
    MemorySegment result = (MemorySegment) invoke(name, ADDRESS, types, values);
    if (result.address() == 0) throw new IOException("GEOS operation failed: " + name);
    return result;
  }

  MemorySegment context() throws Exception { return pointer("GEOS_init_r", new MemoryLayout[0]); }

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
      : pointer("GEOSUnaryUnionPrec_r", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_DOUBLE}, ctx, geometry, operation.equals("water") ? .000001d : .001d);
  }

  byte[] write(MemorySegment ctx, MemorySegment geometry, int maximum) throws Exception {
    try (var arena = Arena.ofConfined()) {
      var length = arena.allocate(JAVA_LONG);
      var buffer = pointer("GEOSGeomToWKB_buf_r", new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS}, ctx, geometry, length);
      try {
        long size = length.get(JAVA_LONG, 0);
        if (size < 1 || size > maximum) throw new IOException("Native geometry output exceeds byte limit");
        return buffer.reinterpret(size).toArray(JAVA_BYTE);
      } finally { invoke("GEOSFree_r", null, new MemoryLayout[]{ADDRESS, ADDRESS}, ctx, buffer); }
    }
  }
}
