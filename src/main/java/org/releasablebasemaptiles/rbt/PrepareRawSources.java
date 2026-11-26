package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.csv.CsvMapper;
import com.fasterxml.jackson.dataformat.csv.CsvSchema;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.locationtech.jts.io.WKBReader;
import org.releasablebasemaptiles.rbt.acquisition.SourceArchives;

/** Raw catalog verification, bounded archive extraction and routine GDAL/text inspection. */
public final class PrepareRawSources {
  private PrepareRawSources() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage PrepareRawSources --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(prepare(read(Path.of(args[1])))));
  }

  public static ObjectNode prepare(JsonNode request) throws Exception {
    Path context = Path.of(text(request, "context")).toRealPath();
    Path catalogPath = request.has("catalog") ? Path.of(text(request, "catalog")) : context.resolve("config/auxiliary-sources.json");
    JsonNode catalog = read(catalogPath);
    JsonNode cohort = JSON.nullNode();
    if (request.has("cohort")) {
      Path selected = Path.of(text(request, "cohort"));
      cohort = read(Files.isDirectory(selected) ? selected.resolve("static-sources.json") : selected);
      require(cohort.path("status").asText().equals("complete"), "Complete static source cohort required");
    }
    String only = request.path("only").asText("*");
    long maximum = number(request, "maximumExtractionBytes", 1024L * 1024 * MIB);
    int maximumEntries = Math.toIntExact(number(request, "maximumArchiveEntries", 100000));
    long reserve = number(request, "reserveBytes", 5_000_000_000L);
    try (var gdal = new GdalVectorIo(Path.of(text(request, "gdalConfiguration")))) {
      ObjectNode result = object().put("status", "complete").put("implementation", "java");
      var results = result.putArray("results");
      for (JsonNode entry : catalog.path("entries")) {
        if (entry.path("format").asText().equals("geoparquet") || !matches(only, text(entry, "id"))) continue;
        String id = text(entry, "id");
        Path raw = child(context.resolve("test-data"), text(entry, "path"));
        JsonNode acquired;
        if (!cohort.isNull()) {
          JsonNode selected = null;
          for (JsonNode file : cohort.path("files")) if (file.path("id").asText().equals(id)) { require(selected == null, "Duplicate cohort source"); selected = file; }
          require(selected != null, "Cohort source missing " + id);
          raw = Path.of(text(selected, "path")).toRealPath(); acquired = selected.path("source");
        } else acquired = read(Path.of(raw + ".source.json"));
        require(acquired.path("status").asText().equals("complete"), "Raw source incomplete " + id);
        try (var sourceGuard = new SourceAcquisitionSupport.SourceGuard(raw)) {
          SourceAcquisitionSupport.verifiedDigest(raw, acquired);
          Path destination = child(context.resolve("test-data/prepared/auxiliary"), id);
          Files.createDirectories(destination);
          try (var lock = new Locked(destination.resolve(".prepare.lock"))) {
            Path receipt = destination.resolve("prepared.json");
            if (Files.exists(receipt)) {
              JsonNode previous = read(receipt);
              require(previous.path("rawSha256").equals(acquired.path("sha256")), "Prepared source belongs to different raw input");
              for (JsonNode member : previous.path("members")) require(Files.exists(resolve(context, member.path("path").asText())), "Prepared archive member missing");
              results.add(previous); continue;
            }
            ObjectNode state = object().put("id", id).put("status", "complete").put("deep", request.path("deep").asBoolean(false))
              .put("rawPath", raw.toString()).put("rawSha256", acquired.path("sha256").asText()).put("implementation", "java");
            state.set("upstreamCommit", acquired.has("upstreamCommit") ? acquired.get("upstreamCommit") : JSON.nullNode());
            state.set("rawFileIdentity", JSON.valueToTree(SourceAcquisitionSupport.identity(raw)));
            var members = state.putArray("members");
            if (entry.path("zipped").asBoolean()) {
              for (JsonNode member : SourceArchives.extractVerified(raw, destination, maximum, maximumEntries, reserve, acquired.path("sha256").asText())) {
                var record = members.addObject().put("path", child(destination, member.path("name").asText()).toString())
                  .put("bytes", member.path("bytes").asLong()).put("crc32", member.path("crc32").asText()).put("sha256", member.path("sha256").asText());
                record.set("fileIdentity", member.path("fileIdentity"));
              }
            }
            var validations = state.putArray("validations");
            for (JsonNode load : entry.path("importLayers")) {
              Path source = member(entry, load, destination, raw);
              ObjectNode validation;
              if (List.of("txt", "csv").contains(entry.path("format").asText())) validation = inspectText(entry, load, source);
              else {
                String selector = load.path("aux_source_name").asText(load.path("aux_layer_name").asText("*"));
                String selectedLayer = selectLayer(id, load.path("aux_layer_name").asText(), selector, gdal.layers(source), source);
                validation = gdal.inspect(source, selectedLayer);
                var unique = new HashSet<String>();
                for (JsonNode field : validation.path("fields")) require(unique.add(field.path("name").asText().toLowerCase(Locale.ROOT)), "Case-folded source fields ambiguous");
                long[] decoded = {0};
                String logical = load.path("aux_layer_name").asText(selectedLayer);
                boolean bathymetry = logical.matches("ne_10m_bathymetry_[a-k]_(200|1000|2000|3000|4000|5000|6000|7000|8000|9000|10000)");
                if (bathymetry) {
                  require(validation.path("authorityCode").asText().equals("4326"), "Bathymetry CRS must be EPSG4326");
                  for (String suffix : List.of(".shp", ".shx", ".dbf", ".prj")) require(Files.exists(Path.of(source.toString().replaceFirst("\\.[^.]+$", suffix))), "Bathymetry sidecar missing");
                }
                boolean deep = request.path("deep").asBoolean(false);
                gdal.sample(source, selectedLayer, deep ? Long.MAX_VALUE : 10, feature -> {
                  if (feature.wkb() == null) return;
                  try {
                    var geometry = new WKBReader().read(feature.wkb());
                    if (!geometry.isEmpty()) decoded[0]++;
                    if (bathymetry) {
                      String depth = feature.properties().keySet().stream().filter(name -> name.equalsIgnoreCase("depth")).findFirst().orElseThrow();
                      int expectedDepth = Integer.parseInt(logical.substring(logical.lastIndexOf('_') + 1));
                      require(feature.properties().get(depth) instanceof Number value && value.intValue() == expectedDepth, "Bathymetry depth differs");
                      require(!geometry.isEmpty() && (geometry.getGeometryType().equals("Polygon") || geometry.getGeometryType().equals("MultiPolygon")), "Bathymetry polygon geometry required");
                    }
                  } catch (Exception error) { throw new IllegalStateException("Source geometry sample failed", error); }
                });
                if (bathymetry && deep) require(decoded[0] == validation.path("featureCount").asLong(), "Bathymetry null/empty geometries");
                validation.put("logicalLayer", logical).put("sampleGeometriesDecoded", decoded[0]);
              }
              validation.put("path", source.toString()); validations.add(validation);
            }
            state.put("completedUtc", Instant.now().toString());
            sourceGuard.recheck();
            publish(receipt, state); results.add(state);
            System.err.println("Prepared raw source " + id + " inputs " + validations.size());
          }
        }
      }
      require(!results.isEmpty(), "No matching raw sources"); return result;
    }
  }

  static Path resolve(Path context, String path) { Path value = Path.of(path); return value.isAbsolute() ? value : context.resolve(value); }
  static boolean matches(String pattern, String value) {
    String expression = Pattern.quote(pattern).replace("*", "\\E.*\\Q").replace("?", "\\E.\\Q");
    return Pattern.compile(expression, Pattern.CASE_INSENSITIVE).matcher(value).matches();
  }

  static String selectLayer(String sourceId, String logicalLayer, String selector, List<String> available, Path source) throws Exception {
    // The publisher added a point suffix in FY25. Preserve the logical ABT
    // layer name and reject ambiguous archives that contain both versions.
    boolean disdiPoints = sourceId.equals("disdi") && logicalLayer.equals("MirtaLocations");
    List<String> selected = available.stream()
      .filter(name -> matches(selector, name) || disdiPoints && matches("*MirtaLocations_P", name)).toList();
    require(selected.size() == 1, "Expected exactly one GDAL layer " + logicalLayer + " (" + selector + ") in " + source
      + "; matched " + selected + " from " + available);
    return selected.getFirst();
  }

  private static Path member(JsonNode entry, JsonNode load, Path extracted, Path raw) throws Exception {
    if (!entry.path("zipped").asBoolean()) return raw;
    List<Path> selected;
    try (var paths = Files.walk(extracted)) {
      selected = paths.filter(path -> entry.path("format").asText().equals("gdb")
        ? Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) && path.getFileName().toString().endsWith(".gdb")
        : Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) && path.getFileName().toString().equalsIgnoreCase(load.path("aux_file_name").asText())).toList();
    }
    require(selected.size() == 1, "Expected exactly one archive source member");
    Path result = selected.getFirst(); child(extracted, extracted.relativize(result).toString().replace('\\', '/')); return result;
  }

  static ObjectNode inspectText(JsonNode entry, JsonNode load, Path source) throws Exception {
    char delimiter = entry.path("id").asText().startsWith("nga_") ? '\t' : entry.path("id").asText().equals("usgs_domestic_names") ? '|' : ',';
    CsvSchema schema = CsvSchema.emptySchema().withColumnSeparator(delimiter);
    long count = 0, missing = 0;
    ObjectNode result = object().put("delimiter", Character.toString(delimiter));
    String flags = load.path("aux_load_options").asText("");
    String x = coordinateName(flags, "X"), y = coordinateName(flags, "Y");
    if (entry.path("id").asText().equals("ourairports_runways")) { x = null; y = null; }
    try (var input = Files.newBufferedReader(source, StandardCharsets.UTF_8);
         var rows = new CsvMapper().readerFor(String[].class).with(schema)
           .with(com.fasterxml.jackson.dataformat.csv.CsvParser.Feature.WRAP_AS_ARRAY).<String[]>readValues(input)) {
      require(rows.hasNext(), "Text source has no header");
      String[] headers = rows.next();
      if (headers.length > 0 && headers[0].startsWith("\ufeff")) headers[0] = headers[0].substring(1);
      var names = new ArrayList<String>();
      for (String name : headers) names.add(name.toLowerCase(Locale.ROOT));
      require(headers.length >= 2 && new HashSet<>(names).size() == names.size(), "Invalid/duplicate source headers");
      int xIndex = x == null ? -1 : names.indexOf(x.toLowerCase(Locale.ROOT)), yIndex = y == null ? -1 : names.indexOf(y.toLowerCase(Locale.ROOT));
      require(x == null || xIndex >= 0 && yIndex >= 0, "Coordinate columns missing");
      var unwrapped = result.putArray("unwrappedLongitudes");
      while (rows.hasNext()) {
        String[] row = rows.next();
        if (row.length == 0) continue;
        require(row.length == headers.length, "Source row column count differs"); count++;
        if (xIndex >= 0) {
          if (row[xIndex].isEmpty() || row[yIndex].isEmpty()) missing++;
          else {
            double longitude = Double.parseDouble(row[xIndex]), latitude = Double.parseDouble(row[yIndex]);
            require(Double.isFinite(longitude) && Double.isFinite(latitude) && longitude >= -540 && longitude <= 540 && latitude >= -90 && latitude <= 90, "Invalid source coordinates");
            if (longitude < -180 || longitude > 180) unwrapped.addObject().put("record", count).put("longitude", longitude).put("latitude", latitude)
              .put("normalizedLongitude", ((longitude + 180) % 360 + 360) % 360 - 180);
          }
        }
      }
      require(count > 0, "Text source contains no records");
      result.put("rows", count).put("missingCoordinates", missing).put("invalidCoordinates", 0);
      result.set("headers", JSON.valueToTree(headers)); return result;
    }
  }

  private static String coordinateName(String flags, String axis) {
    var matcher = Pattern.compile(axis + "_POSSIBLE_NAMES=(\\w+)").matcher(flags); return matcher.find() ? matcher.group(1) : null;
  }
}
