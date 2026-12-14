package org.releasablebasemaptiles.rbt;

import static java.lang.foreign.ValueLayout.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Streaming GDAL C API I/O and VectorTranslate using the qualified installed native runtime. */
public final class GdalVectorIo implements AutoCloseable {
  public record Field(String name, int type) {}
  public record FieldStatus(boolean set, boolean nullValue) {}
  public record Feature(Map<String, Object> properties, byte[] wkb, long fid, List<FieldStatus> fieldStatus) {
    public Feature(Map<String, Object> properties, byte[] wkb) { this(properties, wkb, -1); }
    public Feature(Map<String, Object> properties, byte[] wkb, long fid) { this(properties, wkb, fid, List.of()); }
  }
  private static final MemoryLayout[] POINTER = {ADDRESS};
  private final SymbolLookup symbols;
  private final Map<String, MethodHandle> methods = new HashMap<>();

  static Path requestConfiguration(JsonNode request) throws IOException {
    return selectConfiguration(request.has("gdalConfiguration") ? Path.of(text(request, "gdalConfiguration")) : null);
  }

  static Path selectConfiguration(Path requested) throws IOException {
    if (requested != null) return requested;
    String configuration = System.getProperty("rbt.geodesic_config", "");
    require(!configuration.isBlank(), "Configure the standalone GIS runtime or supply a GDAL configuration");
    return Path.of(configuration);
  }

  public GdalVectorIo(Path configuration) throws Exception {
    var config = org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(configuration);
    Path library = config.hasNonNull("gdalLibrary") ? Path.of(config.path("gdalLibrary").asText())
      : Path.of(config.path("library").asText()).getParent().resolve("gdal.dll");
    if (config.hasNonNull("gdalLibrarySha256")) require(sha(library).equals(config.path("gdalLibrarySha256").asText()), "GDAL library pin changed");
    if (config.hasNonNull("projDbSha256")) require(sha(Path.of(text(config, "projDb"))).equals(text(config, "projDbSha256")), "PROJ database pin changed");
    symbols = SymbolLookup.libraryLookup(library.toRealPath(), Arena.global());
    if (config.hasNonNull("gdalVersion")) require(version().equals(text(config, "gdalVersion")), "GDAL native version differs from its pin");
    try (var arena = Arena.ofConfined()) {
      for (String key : List.of("GDAL_DATA", "PROJ_DATA", "PROJ_NETWORK", "OGR_ARC_STEPSIZE", "GDAL_NUM_THREADS")) {
        String value = switch (key) {
          case "GDAL_DATA" -> config.path("gdalData").asText();
          case "PROJ_DATA" -> config.path("projData").asText();
          case "PROJ_NETWORK" -> "OFF";
          case "OGR_ARC_STEPSIZE" -> "4";
          default -> "1";
        };
        call("CPLSetConfigOption", null, new MemoryLayout[]{ADDRESS, ADDRESS}, arena.allocateFrom(key), arena.allocateFrom(value));
      }
    }
    call("GDALAllRegister", null, new MemoryLayout[]{});
  }

  private Object call(String name, MemoryLayout result, MemoryLayout[] parameters, Object... arguments) throws Exception {
    MethodHandle method = methods.computeIfAbsent(name, ignored -> Linker.nativeLinker().downcallHandle(
      symbols.find(name).orElseThrow(), result == null ? FunctionDescriptor.ofVoid(parameters) : FunctionDescriptor.of(result, parameters)));
    try { return method.invokeWithArguments(arguments); }
    catch (Throwable error) {
      if (error instanceof Exception exception) throw exception;
      if (error instanceof Error fatal) throw fatal;
      throw new IllegalStateException("GDAL C API invocation failed " + name, error);
    }
  }

  private MemorySegment pointer(String name, MemoryLayout[] parameters, Object... arguments) throws Exception {
    MemorySegment result = (MemorySegment) call(name, ADDRESS, parameters, arguments);
    require(result.address() != 0, "GDAL returned null " + name); return result;
  }

  private MemorySegment open(Path source, Arena arena) throws Exception {
    return pointer("OGROpen", new MemoryLayout[]{ADDRESS, JAVA_INT, ADDRESS}, arena.allocateFrom(source.toString()), 0, MemorySegment.NULL);
  }

  private MemorySegment layer(MemorySegment dataset, String name, Arena arena) throws Exception {
    return name == null ? pointer("OGR_DS_GetLayer", new MemoryLayout[]{ADDRESS, JAVA_INT}, dataset, 0)
      : pointer("OGR_DS_GetLayerByName", new MemoryLayout[]{ADDRESS, ADDRESS}, dataset, arena.allocateFrom(name));
  }

  private MemorySegment crs(Arena arena) throws Exception {
    MemorySegment result = pointer("OSRNewSpatialReference", POINTER, MemorySegment.NULL);
    require((int) call("OSRImportFromEPSG", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT}, result, 4326) == 0, "Cannot initialize EPSG4326");
    call("OSRSetAxisMappingStrategy", null, new MemoryLayout[]{ADDRESS, JAVA_INT}, result, 0); return result;
  }

  private static String string(MemorySegment value) { return value.address() == 0 ? null : value.reinterpret(Long.MAX_VALUE).getString(0); }

  public String version() throws Exception {
    try (var arena = Arena.ofConfined()) { return string(pointer("GDALVersionInfo", POINTER, arena.allocateFrom("RELEASE_NAME"))); }
  }

  public List<String> layers(Path source) throws Exception {
    try (var arena = Arena.ofConfined()) {
      MemorySegment dataset = open(source, arena);
      try {
        int count = (int) call("OGR_DS_GetLayerCount", JAVA_INT, POINTER, dataset);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
          MemorySegment selected = pointer("OGR_DS_GetLayer", new MemoryLayout[]{ADDRESS, JAVA_INT}, dataset, i);
          result.add(string((MemorySegment) call("OGR_L_GetName", ADDRESS, POINTER, selected)));
        }
        return result;
      } finally { call("OGR_DS_Destroy", null, POINTER, dataset); }
    }
  }

  public ObjectNode inspect(Path source, String layerName) throws Exception {
    try (var arena = Arena.ofConfined()) {
      MemorySegment dataset = open(source, arena);
      try {
        MemorySegment selected = layer(dataset, layerName, arena);
        ObjectNode result = object().put("sourceLayer", string((MemorySegment) call("OGR_L_GetName", ADDRESS, POINTER, selected)))
          .put("featureCount", (long) call("OGR_L_GetFeatureCount", JAVA_LONG, new MemoryLayout[]{ADDRESS, JAVA_INT}, selected, 1));
        MemorySegment definition = pointer("OGR_L_GetLayerDefn", POINTER, selected);
        result.put("geometryType", (int) call("OGR_FD_GetGeomType", JAVA_INT, POINTER, definition));
        int count = (int) call("OGR_FD_GetFieldCount", JAVA_INT, POINTER, definition);
        var fields = result.putArray("fields");
        var orderedFields = JSON.createArrayNode();
        for (int i = 0; i < count; i++) {
          MemorySegment field = pointer("OGR_FD_GetFieldDefn", new MemoryLayout[]{ADDRESS, JAVA_INT}, definition, i);
          int type = (int) call("OGR_Fld_GetType", JAVA_INT, POINTER, field);
          fields.addObject().put("name", string((MemorySegment) call("OGR_Fld_GetNameRef", ADDRESS, POINTER, field)))
            .put("type", string((MemorySegment) call("OGR_GetFieldTypeName", ADDRESS, new MemoryLayout[]{JAVA_INT}, type))).put("ogrType", type);
          orderedFields.addArray().add(string((MemorySegment) call("OGR_Fld_GetNameRef", ADDRESS, POINTER, field))).add(type)
            .add((int) call("OGR_Fld_GetSubType", JAVA_INT, POINTER, field)).add((int) call("OGR_Fld_GetWidth", JAVA_INT, POINTER, field))
            .add((int) call("OGR_Fld_GetPrecision", JAVA_INT, POINTER, field)).add((int) call("OGR_Fld_IsNullable", JAVA_INT, POINTER, field))
            .add(string((MemorySegment) call("OGR_Fld_GetDefault", ADDRESS, POINTER, field)));
        }
        MemorySegment reference = (MemorySegment) call("OGR_L_GetSpatialRef", ADDRESS, POINTER, selected);
        if (reference.address() != 0) {
          MemorySegment output = arena.allocate(ADDRESS);
          require((int) call("OSRExportToWkt", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, reference, output) == 0, "Cannot export layer CRS");
          MemorySegment text = output.get(ADDRESS, 0);
          result.put("crs", string(text)); call("VSIFree", null, POINTER, text);
          result.put("authorityCode", string((MemorySegment) call("OSRGetAuthorityCode", ADDRESS, new MemoryLayout[]{ADDRESS, ADDRESS}, reference, MemorySegment.NULL)));
        } else result.putNull("crs");
        ObjectNode schema = object(); schema.set("fields", orderedFields); schema.set("geometryType", result.get("geometryType")); schema.set("crs", result.get("crs"));
        result.set("schema", schema);
        return result;
      } finally { call("OGR_DS_Destroy", null, POINTER, dataset); }
    }
  }

  /** Read scalar attributes, nulls, FIDs and ISO little-endian WKB in source order. */
  public void read(Path source, String layerName, Consumer<Feature> consumer) throws Exception {
    stream(source, layerName, Long.MAX_VALUE, true, consumer, false, false, false);
  }

  /** Sample JTS-readable geometry using temporary linear copies; source geometry stays unchanged. */
  public void sample(Path source, String layerName, long maximum, Consumer<Feature> consumer) throws Exception {
    require(maximum >= 0, "Nonnegative feature sample limit required");
    stream(source, layerName, maximum, false, consumer, false, false, true);
  }

  private void stream(Path source, String layerName, long maximum, boolean geographic, Consumer<Feature> consumer,
      boolean typedFlags, boolean normalize, boolean linearSample) throws Exception {
    try (var arena = Arena.ofConfined()) {
      MemorySegment dataset = open(source, arena), expected = crs(arena);
      try {
        MemorySegment selected = layer(dataset, layerName, arena);
        MemorySegment reference = (MemorySegment) call("OGR_L_GetSpatialRef", ADDRESS, POINTER, selected);
        if (geographic) require(reference.address() != 0 && (int) call("OSRIsSame", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, reference, expected) == 1, "EPSG4326 input required");
        MemorySegment definition = pointer("OGR_L_GetLayerDefn", POINTER, selected);
        int count = (int) call("OGR_FD_GetFieldCount", JAVA_INT, POINTER, definition);
        List<Field> fields = new ArrayList<>();
        for (int i = 0; i < count; i++) {
          MemorySegment field = pointer("OGR_FD_GetFieldDefn", new MemoryLayout[]{ADDRESS, JAVA_INT}, definition, i);
          fields.add(new Field(string((MemorySegment) call("OGR_Fld_GetNameRef", ADDRESS, POINTER, field)),
            (int) call("OGR_Fld_GetType", JAVA_INT, POINTER, field)));
        }
        call("CPLErrorReset", null, new MemoryLayout[]{});
        long observed = 0;
        while (observed < maximum) {
          MemorySegment feature = (MemorySegment) call("OGR_L_GetNextFeature", ADDRESS, POINTER, selected);
          if (feature.address() == 0) break;
          try (var frame = Arena.ofConfined()) {
            Map<String, Object> values = new LinkedHashMap<>();
            List<FieldStatus> status = new ArrayList<>();
            for (int i = 0; i < fields.size(); i++) {
              Field field = fields.get(i); Object value = null;
              if ((int) call("OGR_F_IsFieldSetAndNotNull", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i) != 0) {
                value = switch (field.type()) {
                  case 0 -> call("OGR_F_GetFieldAsInteger", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i);
                  case 12 -> call("OGR_F_GetFieldAsInteger64", JAVA_LONG, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i);
                  case 2 -> call("OGR_F_GetFieldAsDouble", JAVA_DOUBLE, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i);
                  case 4, 6, 9, 10, 11 -> string((MemorySegment) call("OGR_F_GetFieldAsString", ADDRESS, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i));
                  default -> throw new java.io.IOException("Unsupported streaming OGR field type " + field.type());
                };
              }
              values.put(field.name(), value);
              if (typedFlags) status.add(new FieldStatus((int) call("OGR_F_IsFieldSet", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i) != 0,
                (int) call("OGR_F_IsFieldNull", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i) != 0));
            }
            MemorySegment geometry = (MemorySegment) call("OGR_F_GetGeometryRef", ADDRESS, POINTER, feature);
            byte[] wkb = null;
            if (geometry.address() != 0) {
              if (normalize) geometry = pointer("OGR_G_Normalize", POINTER, geometry);
              else if (linearSample) geometry = pointer("OGR_G_GetLinearGeometry",
                new MemoryLayout[]{ADDRESS, JAVA_DOUBLE, ADDRESS}, geometry, 4.0, MemorySegment.NULL);
              try {
              int bytes = (int) call("OGR_G_WkbSize", JAVA_INT, POINTER, geometry);
              require(bytes > 0 && bytes <= 64 * MIB, "Geometry WKB byte limit exceeded");
              MemorySegment raw = frame.allocate(bytes);
              require((int) call("OGR_G_ExportToIsoWkb", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_INT, ADDRESS}, geometry, 1, raw) == 0, "Cannot export geometry WKB");
              wkb = raw.toArray(JAVA_BYTE);
              } finally { if (normalize || linearSample) call("OGR_G_DestroyGeometry", null, POINTER, geometry); }
            }
            consumer.accept(new Feature(values, wkb, (long) call("OGR_F_GetFID", JAVA_LONG, POINTER, feature), status));
            observed++;
          } finally { call("OGR_F_Destroy", null, POINTER, feature); }
        }
        require((int) call("CPLGetLastErrorType", JAVA_INT, new MemoryLayout[]{}) < 3, "GDAL feature stream failed");
      } finally {
        call("OSRDestroySpatialReference", null, POINTER, expected); call("OGR_DS_Destroy", null, POINTER, dataset);
      }
    }
  }

  /** Explicit qualification fingerprint compatible with retained Python GDAL reference fixtures. */
  public ObjectNode fingerprint(Path source, String layerName, boolean normalize) throws Exception {
    ObjectNode metadata = inspect(source, layerName);
    var digest = java.security.MessageDigest.getInstance("SHA-256");
    long[] count = {0};
    stream(source, layerName, Long.MAX_VALUE, false, feature -> {
      try {
        var attributes = JSON.createArrayNode().add(feature.fid());
        var values = attributes.addArray();
        int index = 0;
        for (Object value : feature.properties().values()) {
          FieldStatus status = feature.fieldStatus().get(index++);
          var item = values.addArray().add(status.set()).add(status.nullValue()); item.add(JSON.valueToTree(value));
        }
        byte[] encoded = SourceAcquisitionSupport.canonical(attributes).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] geometry = feature.wkb() == null ? new byte[0] : feature.wkb();
        digest.update(java.nio.ByteBuffer.allocate(16).putLong(encoded.length).putLong(geometry.length).array());
        digest.update(encoded); digest.update(geometry); count[0]++;
      } catch (Exception error) { throw new IllegalStateException("Cannot fingerprint vector feature", error); }
    }, true, normalize, false);
    ObjectNode result = object().put("features", count[0]).put("orderedFeatureSha256", java.util.HexFormat.of().formatHex(digest.digest()));
    result.set("schema", metadata.path("schema")); return result;
  }

  public void translate(Path source, String sourceLayer, Path output, String outputLayer, String geometryType,
      boolean update, boolean transform) throws Exception {
    translate(source, sourceLayer, output, outputLayer, geometryType, update, transform, "GPKG");
  }

  void translate(Path source, String sourceLayer, Path output, String outputLayer, String geometryType,
      boolean update, boolean transform, String format) throws Exception {
    require(update || !Files.exists(output), "Fresh vector translation output required");
    Files.createDirectories(output.toAbsolutePath().getParent());
    try (var arena = Arena.ofConfined()) {
      MemorySegment dataset = open(source, arena);
      List<String> options = new ArrayList<>(List.of("-f", format, "-preserve_fid", "-nlt", geometryType, "-nln", outputLayer, "-lco",
        format.equals("GPKG") ? "SPATIAL_INDEX=YES" : "ENCODING=UTF-8"));
      if (update) options.add("-update");
      if (transform) options.addAll(List.of("-t_srs", "EPSG:4326"));
      options.add(sourceLayer);
      MemorySegment args = strings(arena, options);
      MemorySegment configuration = pointer("GDALVectorTranslateOptionsNew", new MemoryLayout[]{ADDRESS, ADDRESS}, args, MemorySegment.NULL);
      MemorySegment sources = arena.allocate(ADDRESS); sources.set(ADDRESS, 0, dataset);
      MemorySegment error = arena.allocate(JAVA_INT);
      try {
        MemorySegment translated = (MemorySegment) call("GDALVectorTranslate", ADDRESS,
          new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS}, arena.allocateFrom(output.toString()), MemorySegment.NULL, 1, sources, configuration, error);
        require(translated.address() != 0 && error.get(JAVA_INT, 0) == 0, "GDAL VectorTranslate failed");
        require((int) call("GDALClose", JAVA_INT, POINTER, translated) == 0, "GDAL output close failed");
      } finally { call("GDALVectorTranslateOptionsFree", null, POINTER, configuration); call("OGR_DS_Destroy", null, POINTER, dataset); }
    }
  }

  public long spatialIndex(Path source, boolean create) throws Exception {
    try (var arena = Arena.ofConfined()) {
      MemorySegment dataset = pointer("OGROpen", new MemoryLayout[]{ADDRESS, JAVA_INT, ADDRESS}, arena.allocateFrom(source.toString()), create ? 1 : 0, MemorySegment.NULL);
      try {
        MemorySegment selected = layer(dataset, null, arena);
        String name = string((MemorySegment) call("OGR_L_GetName", ADDRESS, POINTER, selected));
        require(name.matches("[A-Za-z0-9_]+"), "Explicit safe shapefile layer name required");
        long count = (long) call("OGR_L_GetFeatureCount", JAVA_LONG, new MemoryLayout[]{ADDRESS, JAVA_INT}, selected, 1);
        require(count > 0, "Nonempty shapefile required");
        if (create) {
          MemorySegment result = (MemorySegment) call("OGR_DS_ExecuteSQL", ADDRESS, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS, ADDRESS},
            dataset, arena.allocateFrom("CREATE SPATIAL INDEX ON " + name), MemorySegment.NULL, MemorySegment.NULL);
          if (result.address() != 0) call("OGR_DS_ReleaseResultSet", null, new MemoryLayout[]{ADDRESS, ADDRESS}, dataset, result);
          require((int) call("OGR_DS_SyncToDisk", JAVA_INT, POINTER, dataset) == 0, "Spatial-index flush failed");
        } else require((int) call("OGR_L_TestCapability", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, selected, arena.allocateFrom("FastSpatialFilter")) != 0, "Spatial index is unusable");
        return count;
      } finally { call("OGR_DS_Destroy", null, POINTER, dataset); }
    }
  }

  private static MemorySegment strings(Arena arena, List<String> values) {
    MemorySegment result = arena.allocate(ADDRESS, values.size() + 1);
    for (int i = 0; i < values.size(); i++) result.setAtIndex(ADDRESS, i, arena.allocateFrom(values.get(i)));
    result.setAtIndex(ADDRESS, values.size(), MemorySegment.NULL); return result;
  }

  public Writer create(Path output, String name, List<Field> fields, int geometryType) throws Exception {
    return new Writer(output, name, fields, geometryType);
  }

  public final class Writer implements AutoCloseable {
    private final Arena arena = Arena.ofConfined();
    private final MemorySegment dataset;
    private final MemorySegment selected;
    private final MemorySegment definition;
    private final List<Field> fields;
    private long count;
    private boolean closed;

    private Writer(Path output, String name, List<Field> fields, int geometryType) throws Exception {
      require(!Files.exists(output), "Fresh vector writer output required"); Files.createDirectories(output.toAbsolutePath().getParent());
      this.fields = List.copyOf(fields);
      MemorySegment driver = pointer("GDALGetDriverByName", POINTER, arena.allocateFrom("GPKG"));
      dataset = pointer("GDALCreate", new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS}, driver, arena.allocateFrom(output.toString()), 0, 0, 0, 0, MemorySegment.NULL);
      MemorySegment reference = crs(arena);
      try { selected = pointer("GDALDatasetCreateLayer", new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS, JAVA_INT, ADDRESS}, dataset, arena.allocateFrom(name), reference, geometryType, strings(arena, List.of("SPATIAL_INDEX=YES"))); }
      finally { call("OSRDestroySpatialReference", null, POINTER, reference); }
      for (Field field : fields) {
        MemorySegment description = pointer("OGR_Fld_Create", new MemoryLayout[]{ADDRESS, JAVA_INT}, arena.allocateFrom(field.name()), field.type());
        try { require((int) call("OGR_L_CreateField", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS, JAVA_INT}, selected, description, 0) == 0, "Cannot create output field"); }
        finally { call("OGR_Fld_Destroy", null, POINTER, description); }
      }
      definition = pointer("OGR_L_GetLayerDefn", POINTER, selected);
      require((int) call("OGR_L_StartTransaction", JAVA_INT, POINTER, selected) == 0, "Cannot start vector transaction");
    }

    public long count() { return count; }

    public void write(Feature value) throws Exception {
      require(!closed, "Vector writer closed");
      try (var frame = Arena.ofConfined()) {
        MemorySegment feature = pointer("OGR_F_Create", POINTER, definition);
        try {
          for (int i = 0; i < fields.size(); i++) {
            Object data = value.properties().get(fields.get(i).name());
            if (data == null) { call("OGR_F_SetFieldNull", null, new MemoryLayout[]{ADDRESS, JAVA_INT}, feature, i); continue; }
            switch (fields.get(i).type()) {
              case 0 -> call("OGR_F_SetFieldInteger", null, new MemoryLayout[]{ADDRESS, JAVA_INT, JAVA_INT}, feature, i, ((Number) data).intValue());
              case 12 -> call("OGR_F_SetFieldInteger64", null, new MemoryLayout[]{ADDRESS, JAVA_INT, JAVA_LONG}, feature, i, ((Number) data).longValue());
              case 2 -> call("OGR_F_SetFieldDouble", null, new MemoryLayout[]{ADDRESS, JAVA_INT, JAVA_DOUBLE}, feature, i, ((Number) data).doubleValue());
              case 4, 6 -> call("OGR_F_SetFieldString", null, new MemoryLayout[]{ADDRESS, JAVA_INT, ADDRESS}, feature, i, frame.allocateFrom(data.toString()));
              default -> throw new java.io.IOException("Unsupported writer OGR field type " + fields.get(i).type());
            }
          }
          if (value.fid() >= 0) require((int) call("OGR_F_SetFID", JAVA_INT, new MemoryLayout[]{ADDRESS, JAVA_LONG}, feature, value.fid()) == 0, "Cannot preserve feature ID");
          if (value.wkb() != null) {
            MemorySegment geometryOut = frame.allocate(ADDRESS), raw = frame.allocateFrom(JAVA_BYTE, value.wkb());
            require((int) call("OGR_G_CreateFromWkb", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS, ADDRESS, JAVA_INT}, raw, MemorySegment.NULL, geometryOut, value.wkb().length) == 0, "Cannot decode output WKB");
            MemorySegment geometry = geometryOut.get(ADDRESS, 0);
            try { require((int) call("OGR_F_SetGeometry", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, feature, geometry) == 0, "Cannot set output geometry"); }
            finally { call("OGR_G_DestroyGeometry", null, POINTER, geometry); }
          }
          require((int) call("OGR_L_CreateFeature", JAVA_INT, new MemoryLayout[]{ADDRESS, ADDRESS}, selected, feature) == 0, "Cannot write output feature");
          count++;
        } finally { call("OGR_F_Destroy", null, POINTER, feature); }
      }
      if (count % 10000 == 0) {
        require((int) call("OGR_L_CommitTransaction", JAVA_INT, POINTER, selected) == 0, "Cannot commit output batch");
        require((int) call("OGR_L_StartTransaction", JAVA_INT, POINTER, selected) == 0, "Cannot restart output batch");
      }
    }

    @Override public void close() throws Exception {
      if (closed) return;
      closed = true;
      try { require((int) call("OGR_L_CommitTransaction", JAVA_INT, POINTER, selected) == 0, "Cannot commit output transaction"); }
      finally { try { require((int) call("GDALClose", JAVA_INT, POINTER, dataset) == 0, "Cannot close vector output"); } finally { arena.close(); } }
    }
  }

  @Override public void close() { /* GDAL's process-global registry retains the loaded library. */ }
}
