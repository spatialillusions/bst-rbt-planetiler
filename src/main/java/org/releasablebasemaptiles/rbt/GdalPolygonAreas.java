package org.releasablebasemaptiles.rbt;

import static java.lang.foreign.ValueLayout.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.sql.Connection;

/** The existing OGR transform/area sequence through its C API, without Python bindings. */
final class GdalPolygonAreas {
  private GdalPolygonAreas() {}

  static long copy(Connection database, Path source, Path configuration) throws Exception {
    var config = new ObjectMapper().readTree(configuration.toFile());
    Path library = config.hasNonNull("gdalLibrary") ? Path.of(config.path("gdalLibrary").asText())
      : Path.of(config.path("library").asText()).getParent().resolve("gdal.dll");
    library = library.toRealPath();
    // GDAL's process-global driver registry retains its library until process exit.
    var symbols = SymbolLookup.libraryLookup(library, Arena.global());
    var register = bind(symbols, "GDALAllRegister", FunctionDescriptor.ofVoid());
    var option = bind(symbols, "CPLSetConfigOption", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
    var open = bind(symbols, "OGROpen", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, ADDRESS));
    var close = bind(symbols, "OGR_DS_Destroy", FunctionDescriptor.ofVoid(ADDRESS));
    var getLayer = bind(symbols, "OGR_DS_GetLayer", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT));
    var next = bind(symbols, "OGR_L_GetNextFeature", FunctionDescriptor.of(ADDRESS, ADDRESS));
    var resetError = bind(symbols, "CPLErrorReset", FunctionDescriptor.ofVoid());
    var errorType = bind(symbols, "CPLGetLastErrorType", FunctionDescriptor.of(JAVA_INT));
    var destroyFeature = bind(symbols, "OGR_F_Destroy", FunctionDescriptor.ofVoid(ADDRESS));
    var fieldIndex = bind(symbols, "OGR_F_GetFieldIndex", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    var fieldSet = bind(symbols, "OGR_F_IsFieldSetAndNotNull", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    var fieldString = bind(symbols, "OGR_F_GetFieldAsString", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT));
    var getGeometry = bind(symbols, "OGR_F_GetGeometryRef", FunctionDescriptor.of(ADDRESS, ADDRESS));
    var clone = bind(symbols, "OGR_G_Clone", FunctionDescriptor.of(ADDRESS, ADDRESS));
    var destroyGeometry = bind(symbols, "OGR_G_DestroyGeometry", FunctionDescriptor.ofVoid(ADDRESS));
    var transformGeometry = bind(symbols, "OGR_G_Transform", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
    var area = bind(symbols, "OGR_G_Area", FunctionDescriptor.of(JAVA_DOUBLE, ADDRESS));
    var newReference = bind(symbols, "OSRNewSpatialReference", FunctionDescriptor.of(ADDRESS, ADDRESS));
    var destroyReference = bind(symbols, "OSRDestroySpatialReference", FunctionDescriptor.ofVoid(ADDRESS));
    var epsg = bind(symbols, "OSRImportFromEPSG", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
    var axis = bind(symbols, "OSRSetAxisMappingStrategy", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT));
    var newTransform = bind(symbols, "OCTNewCoordinateTransformation", FunctionDescriptor.of(ADDRESS, ADDRESS, ADDRESS));
    var destroyTransform = bind(symbols, "OCTDestroyCoordinateTransformation", FunctionDescriptor.ofVoid(ADDRESS));
    long rows = 0;
    try (var arena = Arena.ofConfined();
         var insert = database.prepareStatement("INSERT INTO aux_data.fieldmaps_adm0_polygon VALUES(?,?)")) {
      MemorySegment dataset = MemorySegment.NULL, from = MemorySegment.NULL, to = MemorySegment.NULL, transform = MemorySegment.NULL;
      try {
        option.invokeExact(arena.allocateFrom("GDAL_DATA"), arena.allocateFrom(config.path("gdalData").asText()));
        option.invokeExact(arena.allocateFrom("PROJ_DATA"), arena.allocateFrom(config.path("projData").asText()));
        option.invokeExact(arena.allocateFrom("PROJ_NETWORK"), arena.allocateFrom("OFF"));
        register.invokeExact();
        dataset = (MemorySegment) open.invokeExact(arena.allocateFrom(source.toString()), 0, MemorySegment.NULL);
        require(dataset.address() != 0, "Cannot open administrative polygon dataset");
        MemorySegment layer = (MemorySegment) getLayer.invokeExact(dataset, 0);
        require(layer.address() != 0, "Administrative polygon layer is missing");
        from = (MemorySegment) newReference.invokeExact(MemorySegment.NULL);
        to = (MemorySegment) newReference.invokeExact(MemorySegment.NULL);
        require(from.address() != 0 && to.address() != 0, "Cannot allocate OGR spatial references");
        require((int) epsg.invokeExact(from, 4326) == 0 && (int) epsg.invokeExact(to, 3857) == 0, "Cannot initialize administrative CRS");
        axis.invokeExact(from, 0);
        axis.invokeExact(to, 0);
        transform = (MemorySegment) newTransform.invokeExact(from, to);
        require(transform.address() != 0, "Cannot initialize administrative coordinate transform");
        MemorySegment idName = arena.allocateFrom("adm0_id");
        while (true) {
          resetError.invokeExact();
          MemorySegment feature = (MemorySegment) next.invokeExact(layer);
          if (feature.address() == 0) {
            require((int) errorType.invokeExact() < 3, "Administrative polygon read failed");
            break;
          }
          MemorySegment geometry = MemorySegment.NULL;
          try {
            int idIndex = (int) fieldIndex.invokeExact(feature, idName);
            require(idIndex >= 0, "Administrative adm0_id field is missing");
            if ((int) fieldSet.invokeExact(feature, idIndex) == 0) insert.setNull(1, java.sql.Types.VARCHAR);
            else {
              MemorySegment text = (MemorySegment) fieldString.invokeExact(feature, idIndex);
              insert.setString(1, text.reinterpret(Long.MAX_VALUE).getString(0));
            }
            MemorySegment original = (MemorySegment) getGeometry.invokeExact(feature);
            if (original.address() == 0) insert.setNull(2, java.sql.Types.DOUBLE);
            else {
              geometry = (MemorySegment) clone.invokeExact(original);
              require(geometry.address() != 0 && (int) transformGeometry.invokeExact(geometry, transform) == 0,
                "Administrative polygon transformation failed");
              insert.setDouble(2, (double) area.invokeExact(geometry));
            }
            insert.addBatch();
            rows++;
            if (rows % 16 == 0) insert.executeBatch();
          } finally {
            if (geometry.address() != 0) destroyGeometry.invokeExact(geometry);
            destroyFeature.invokeExact(feature);
          }
        }
        if (rows % 16 != 0) insert.executeBatch();
      } finally {
        if (transform.address() != 0) destroyTransform.invokeExact(transform);
        if (to.address() != 0) destroyReference.invokeExact(to);
        if (from.address() != 0) destroyReference.invokeExact(from);
        if (dataset.address() != 0) close.invokeExact(dataset);
      }
    } catch (Throwable error) {
      if (error instanceof Exception exception) throw exception;
      if (error instanceof Error fatal) throw fatal;
      throw new IllegalStateException("GDAL area invocation failed", error);
    }
    return rows;
  }

  private static MethodHandle bind(SymbolLookup symbols, String name, FunctionDescriptor signature) {
    return Linker.nativeLinker().downcallHandle(symbols.find(name).orElseThrow(), signature);
  }
  private static void require(boolean condition, String message) {
    if (!condition) throw new IllegalArgumentException(message);
  }
}
