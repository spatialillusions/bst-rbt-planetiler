package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Selected-layer GDAL adapters, including pinned DISDI curve linearization. */
public final class PrepareVectorAdapters {
  private PrepareVectorAdapters() {}

  public static void main(String[] args) throws Exception {
    require(args.length == 2 && args[0].equals("--request"), "Usage PrepareVectorAdapters --request REQUEST.json");
    System.out.println(JSON.writeValueAsString(prepare(read(Path.of(args[1])))));
  }

  public static ObjectNode prepare(JsonNode request) throws Exception {
    Path context = Path.of(text(request, "context")).toRealPath();
    Path configuration = Path.of(text(request, "gdalConfiguration")).toRealPath();
    List<String> sources = new ArrayList<>();
    if (request.path("sources").isArray()) for (JsonNode source : request.path("sources")) sources.add(source.asText());
    else sources.addAll(List.of("natural_earth_10m", "ne_physical_centerlines"));
    require(!sources.isEmpty() && new HashSet<>(sources).size() == sources.size(), "Unique adapter sources required");
    ObjectNode result = object().put("status", "complete"); ArrayNode results = result.putArray("results");
    try (var gdal = new GdalVectorIo(configuration)) {
      for (String id : sources) {
        require(Set.of("natural_earth_10m", "ne_physical_centerlines", "disdi").contains(id), "Unsupported adapter " + id);
        Path manifest = child(context.resolve("test-data/prepared/auxiliary"), id + "/prepared.json");
        JsonNode prepared = read(manifest);
        require(prepared.path("status").asText().equals("complete"), "Validated raw source required");
        List<JsonNode> selected = new ArrayList<>(); prepared.path("validations").forEach(selected::add);
        JsonNode disdi = id.equals("disdi") ? read(context.resolve("config/disdi-source-preparation.json")) : JSON.nullNode();
        if (id.equals("natural_earth_10m")) {
          Set<String> references = new HashSet<>();
          try (var paths = Files.list(context.resolve("vendor/rbt-schema/carto_sql"))) {
            for (Path sql : paths.filter(path -> path.toString().endsWith(".sql")).toList()) {
              var matcher = Pattern.compile("aux_data\\.(ne_\\w+)").matcher(Files.readString(sql));
              while (matcher.find()) references.add(matcher.group(1));
            }
          }
          selected.removeIf(layer -> !references.contains(layer.path("logicalLayer").asText()));
          Set<String> missing = new HashSet<>(references); selected.forEach(layer -> missing.remove(layer.path("logicalLayer").asText()));
          missing.remove("ne_physical_centerlines"); missing.removeIf(name -> name.startsWith("ne_10m_bathymetry_"));
          require(missing.isEmpty(), "Missing Natural Earth selected layers " + missing);
        }
        require(!selected.isEmpty(), "No selected adapter layers");
        if (id.equals("disdi")) validateDisdi(context, prepared, disdi, selected);
        String relative = id.equals("disdi") ? "disdi-raw-linear-v1" : id;
        Path destination = child(context.resolve("test-data/prepared/adapters"), relative);
        Files.createDirectories(destination);
        try (var lock = new Locked(destination.resolve(".adapter.lock"))) {
          ObjectNode signature = object().put("sourceManifestSha256", sha(manifest)).put("gdalConfigurationSha256", sha(configuration))
            .put("targetCrs", "EPSG:4326").put("geometryPolicy", id.equals("disdi") ? "CONVERT_TO_LINEAR" : "GEOMETRY")
            .put("implementationSha256", SourceAcquisitionSupport.codeIdentity(PrepareVectorAdapters.class, GdalVectorIo.class));
          signature.set("selected", JSON.valueToTree(selected.stream().map(layer -> layer.path("logicalLayer").asText()).toList()));
          if (id.equals("disdi")) signature.put("configurationSha256", sha(context.resolve("config/disdi-source-preparation.json"))).put("arcStepDegrees", 4);
          Path receipt = destination.resolve("selected.source.json"), output = destination.resolve("selected.gpkg"), binding = destination.resolve("request.json");
          if (Files.exists(receipt)) {
            JsonNode old = read(receipt);
            require(same(old.path("signature"), signature) && Files.size(output) == old.path("bytes").asLong(), "Existing adapter selection differs");
            results.add(old); continue;
          }
          if (Files.exists(binding)) require(same(read(binding), signature), "Unfinished adapter belongs to different inputs");
          else publish(binding, signature);
          Path staging = output;
          List<Path> convertedParts = new ArrayList<>();
          if (!Files.exists(output)) {
            staging = destination.resolve("selected-" + java.util.UUID.randomUUID() + ".part.gpkg");
            for (JsonNode layer : selected) {
              Path source = PrepareRawSources.resolve(context, layer.path("path").asText());
              String name = layer.path("logicalLayer").asText();
              if (id.equals("disdi")) {
                Path part = destination.resolve("linear-" + java.util.UUID.randomUUID() + ".part.gpkg");
                gdal.translate(source, layer.path("sourceLayer").asText(), part, name, "CONVERT_TO_LINEAR", false, true);
                convertedParts.add(part);
                gdal.translate(part, name, staging, name, "GEOMETRY", Files.exists(staging), false);
              } else gdal.translate(source, layer.path("sourceLayer").asText(), staging, name, "GEOMETRY", Files.exists(staging), true);
              System.err.println("Adapter " + id + "/" + layer.path("logicalLayer").asText());
            }
          }
          ArrayNode counts = JSON.createArrayNode();
          require(gdal.layers(staging).size() == selected.size(), "Adapter layer inventory differs");
          for (JsonNode layer : selected) {
            String name = layer.path("logicalLayer").asText();
            JsonNode actual = gdal.inspect(staging, name);
            require(actual.path("featureCount").asLong() == layer.path("featureCount").asLong()
              && actual.path("authorityCode").asText().equals("4326"), "Adapter count/CRS differs");
            require(actual.path("fields").size() == layer.path("fields").size(), "Adapter field count differs");
            for (int i = 0; i < actual.path("fields").size(); i++) {
              JsonNode field = actual.path("fields").get(i), expected = layer.path("fields").get(i);
              require(field.path("name").equals(expected.path("name")) && field.path("type").equals(expected.path("type")), "Adapter field names/order/types differ");
            }
            counts.addObject().put("layer", name).put("features", actual.path("featureCount").asLong());
          }
          if (request.path("deep").asBoolean(false)) quickCheck(staging);
          require(sha(manifest).equals(signature.path("sourceManifestSha256").asText()) && sha(configuration).equals(signature.path("gdalConfigurationSha256").asText()), "Adapter source/configuration changed");
          if (!staging.equals(output)) Files.move(staging, output);
          ObjectNode state = object().put("status", "complete").put("path", output.toString()).put("bytes", Files.size(output))
            .put("sha256", sha(output)).put("implementation", "java").put("completedUtc", Instant.now().toString());
          state.set("signature", signature); state.set("layers", counts);
          if (id.equals("disdi")) {
            state.put("kind", disdi.path("kind").asText()).put("sourceSha256", prepared.path("rawSha256").asText())
              .put("configurationSha256", signature.path("configurationSha256").asText()).put("gdalVersion", disdi.path("gdalVersion").asText()).put("arcStepDegrees", 4);
          }
          publish(receipt, state); results.add(state);
          for (Path part : convertedParts) Files.delete(part);
        }
      }
    }
    return result;
  }

  private static void validateDisdi(Path context, JsonNode prepared, JsonNode config, List<JsonNode> layers) throws Exception {
    Path archive = PrepareRawSources.resolve(context, text(prepared, "rawPath"));
    ObjectNode source = object().put("sha256", prepared.path("rawSha256").asText()).put("bytes", Files.size(archive));
    source.set("fileIdentity", prepared.path("rawFileIdentity"));
    require(prepared.path("rawSha256").equals(config.path("rawArchiveSha256"))
      && prepared.path("upstreamCommit").equals(config.path("upstreamCommit"))
      && Files.size(archive) <= config.path("maximumArchiveBytes").asLong()
      && SourceAcquisitionSupport.verifiedDigest(archive, source).equals(config.path("rawArchiveSha256").asText()), "DISDI archive/upstream pin differs");
    require(config.path("arcStepDegrees").asInt() == 4 && prepared.path("members").size() == config.path("expectedMembers").asInt(), "DISDI raw member/arc policy differs");
    long bytes = 0;
    for (JsonNode member : prepared.path("members")) {
      Path path = PrepareRawSources.resolve(context, text(member, "path"));
      require(Files.size(path) == member.path("bytes").asLong(), "DISDI raw member size differs"); bytes = Math.addExact(bytes, Files.size(path));
      if (member.has("sha256")) SourceAcquisitionSupport.verifiedDigest(path, member);
    }
    require(bytes <= config.path("maximumExtractedBytes").asLong() && layers.size() == config.path("layers").size(), "DISDI member/layer budget differs");
    for (JsonNode expected : config.path("layers")) {
      List<JsonNode> found = layers.stream().filter(layer -> layer.path("logicalLayer").equals(expected.path("layer"))).toList();
      require(found.size() == 1 && found.getFirst().path("sourceLayer").equals(expected.path("sourceLayer"))
        && found.getFirst().path("featureCount").asLong() == expected.path("features").asLong(), "DISDI pinned layer/count differs");
    }
  }

  static void quickCheck(Path path) throws Exception {
    try (var database = DriverManager.getConnection("jdbc:sqlite:" + path.toUri() + "?mode=ro");
         var statement = database.createStatement(); var rows = statement.executeQuery("PRAGMA quick_check")) {
      require(rows.next() && rows.getString(1).equals("ok") && !rows.next(), "GeoPackage quick_check failed");
    }
  }
}
