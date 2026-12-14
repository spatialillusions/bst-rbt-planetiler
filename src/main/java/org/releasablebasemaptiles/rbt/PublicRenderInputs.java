package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.onthegomap.planetiler.config.Arguments;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import org.locationtech.jts.geom.Envelope;

/** Resolves the exact files the maintained profile reads, using its public preparation receipts. */
final class PublicRenderInputs {
  private static final String ADAPTERS = "test-data/prepared/adapters/";
  private static final String RAW = "test-data/prepared/auxiliary/";
  private static final String INDEXES = "test-data/prepared/indexes/";
  private static final String GLOBAL_PLACES = "test-data/auxiliary/nga-rest/global/populated_places/";
  private static final Set<String> OVERRIDES = Set.of("layout", "region", "buildingsManifest", "buildingsPath",
      "adminPath", "hydrographicPath", "ngaPlacesManifest", "ngaPlacesIndex", "abt220AuxiliaryManifest",
      "disdiManifest", "disdiPath", "damContext", "bathymetrySelection");

  private PublicRenderInputs() {}

  static List<String> select(JsonNode request, Path context, Path osm, String osmSha, String profileSha,
      Set<String> layers, Envelope bounds, int minzoom, int maxzoom, boolean planet, String nga,
      String tagCompatibility, Set<Path> inputs)
      throws Exception {
    JsonNode options = request.path("auxiliary");
    require(options.isMissingNode() || options.isObject(), "Render auxiliary must be an object");
    for (var option : options.properties()) require(OVERRIDES.contains(option.getKey()),
        "Unknown render auxiliary option " + option.getKey());
    boolean preparedLayout = options.has("layout");
    require(!preparedLayout || text(options, "layout").equals("prepared-v1"), "Unknown render auxiliary layout");
    String region = options.path("region").asText(planet ? "global" : "stockholm");
    require(region.matches("[a-zA-Z0-9][a-zA-Z0-9_-]{0,63}"), "Portable prepared region name required");
    var args = new ArrayList<String>();
    if(options.has("region")||planet)args.add("--region=" + region);

    if (any(layers, "road_line", "builtup_polygon", "glacier_polygon", "ocean_polygon", "water_polygon", "place_labels", "utility_point"))
      complete(context, context.resolve(ADAPTERS + "natural_earth_10m/selected.source.json"), inputs);
    if (layers.contains("physical_labels"))
      complete(context, context.resolve(ADAPTERS + "ne_physical_centerlines/selected.source.json"), inputs);
    if (layers.contains("ocean_polygon") && visible(context, "ocean_polygon", minzoom, maxzoom, java.util.Map.of("z_level", 1)))
      complete(context, context.resolve(RAW + "osm_ocean/prepared.json"), inputs);
    if (layers.contains("glacier_polygon") && visible(context, "glacier_polygon", minzoom, maxzoom, java.util.Map.of("source", "osm")))
      complete(context, context.resolve(RAW + "osm_icesheet/prepared.json"), inputs);
    if (any(layers, "airport_label", "heliport_point")) {
      complete(context, context.resolve(RAW + "ourairports_airports/prepared.json"), inputs);
      inputs.add(context.resolve("config/runway-surfaces.json").toRealPath());
    }
    if (layers.contains("airport_label")) complete(context, context.resolve(RAW + "ourairports_runways/prepared.json"), inputs);

    if (any(layers, "us_military_installations_polygon", "us_military_installations_label")) {
      String adapter = preparedLayout ? "disdi-raw-linear-v1" : "disdi";
      if (preparedLayout) require(options.has("disdiManifest") == options.has("disdiPath"),
          "Supply both auxiliary.disdiManifest and auxiliary.disdiPath to override the prepared DISDI selection");
      Path manifest = selected(options, "disdiManifest", context.resolve(ADAPTERS + adapter + "/selected.source.json"));
      if (preparedLayout) manifest = manifest.toRealPath();
      JsonNode disdi = complete(context, manifest, inputs);
      if (preparedLayout || options.has("disdiPath")) {
        Path data = selected(options, "disdiPath", context.resolve(ADAPTERS + adapter + "/selected.gpkg"));
        if (preparedLayout) data = RbtSources.verifiedDisdi(data.toRealPath(), manifest, context, false);
        args.add("--disdi-path=" + data);
        args.add("--disdi-manifest=" + manifest);
        inputs.add(data.toRealPath());
        String kind = disdi.path("kind").asText();
        if (Set.of("gdal-raw-linearized-disdi-v2", "gdal-raw-linearized-disdi-v3").contains(kind)) {
          Path policy = context.resolve("config/disdi-source-preparation.json").toRealPath();
          inputs.add(policy);
          if (kind.equals("gdal-raw-linearized-disdi-v3")) {
            inputs.add(context.resolve(read(policy).path("sourceManifest").asText(RAW + "disdi/prepared.json")).toRealPath());
          }
        }
      } else require(!options.has("disdiManifest"), "disdiManifest requires disdiPath");
    }
    boolean bathymetry = layers.contains("bathymetry_polygon");
    require(bathymetry || !options.has("bathymetrySelection"), "bathymetrySelection requires the bathymetry layer");
    boolean naturalEarthBathymetry = false;
    if (bathymetry) {
      var explicit = options.has("bathymetrySelection") ? selected(options, "bathymetrySelection", null) : null;
      var selection = GebcoBathymetryInputs.planSelection(context, explicit);
      inputs.addAll(selection.inputs());
      args.addAll(selection.arguments());
      naturalEarthBathymetry = !selection.gebco();
    }
    boolean overtureAbt = any(layers, "landcover_small_polygon", "builtup_polygon");
    if (overtureAbt || naturalEarthBathymetry) {
      Path manifest = selected(options, "abt220AuxiliaryManifest", context.resolve(ADAPTERS + "abt220/prepared.json"));
      if (preparedLayout) manifest = manifest.toRealPath();
      JsonNode prepared = completeAbt(context, manifest, layers, naturalEarthBathymetry, inputs);
      if (prepared.path("scope").asText().equals("regional")) {
        require(!planet && covers(prepared, bounds),
            "Regional ABT preparation does not establish coverage for this render");
      }
      if (planet && overtureAbt) bindGlobalAbtLineage(prepared, inputs);
      args.add("--abt220-auxiliary-manifest=" + manifest);
    }
    nga(options, context, osm, layers, bounds, planet, region, nga, preparedLayout, args, inputs);
    if (any(layers, "dam_polygon", "dam_line", "dam_label") && (planet || options.has("damContext"))) {
      Path dam = selected(options, "damContext", planet && preparedLayout ? context.resolve(INDEXES + "dam-context.sqlite") : null);
      if (preparedLayout) dam = dam.toRealPath();
      Path manifest = Path.of(dam + ".source.json").toRealPath();
      JsonNode prepared = read(manifest);
      require(prepared.path("status").asText().equals("complete") &&
          prepared.path("kind").asText().equals("dam-target-envelopes-v1"),
          "Dam context has no complete preparation receipt");
      JsonNode identity = prepared.path("identity");
      String damSource = identity.path("sourceSha256").asText();
      require(osmSha.equals(damSource), "Dam context was prepared for OSM " + damSource + "; selected OSM is " + osmSha);
      require(profileSha == null || profileSha.equals(identity.path("profileSha256").asText()),
          "Dam context was prepared for a different profile JAR; prepare it with the selected distribution");
      require(tagCompatibility.equals(identity.path("tagCompatibility").textValue()),
          "Dam context tagCompatibility differs from the render request; prepare it with --tag-compatibility=" + tagCompatibility);
      require(
          prepared.path("bytes").asLong(-1)==Files.size(dam) && sha(dam).equals(prepared.path("sha256").asText()),
          "Dam context has no matching complete preparation receipt");
      inputs.add(manifest); inputs.add(dam.toRealPath());
      args.add("--dam-context=" + dam);
    }
    if (layers.contains("building_polygon")) {
      require(options.has("buildingsManifest") != options.has("buildingsPath"),
          "Select exactly one of auxiliary.buildingsManifest or auxiliary.buildingsPath");
      if (options.has("buildingsManifest")) {
        Path manifest = selected(options, "buildingsManifest", null).toRealPath();
        JsonNode binding = read(manifest);
        boolean imported = binding.path("schema").asText().equals(ImportOvertureBuildings.SCHEMA);
        require(!planet || !imported && binding.path("scope").asText().equals("global"),
            "Planet render requires a global Overture building manifest");
        var source = RawBuildingInputs.load(manifest, bounds, context);
        if(!imported) inputs.add(context.resolve("config/auxiliary-sources.json").toRealPath());
        inputs.add(manifest);
        for (Path data : source.paths()) {
          inputs.add(data);
          if(!imported) inputs.add(Path.of(data + ".source.json").toRealPath());
        }
        args.add("--buildings-mode=raw");
        args.add("--buildings-manifest=" + manifest);
      } else {
        require(!planet, "Planet render requires a global Overture building manifest");
        Path data = selected(options, "buildingsPath", null).toRealPath();
        Path manifest = data.resolveSibling("overture-buildings.source.json").toRealPath();
        JsonNode prepared = read(manifest);
        require(prepared.path("status").asText().equals("complete") &&
            (!prepared.hasNonNull("path") || Files.isSameFile(data, context.resolve(text(prepared, "path")))) &&
            Files.size(data) == prepared.path("bytes").asLong(-1),
            "Overture receipt does not identify its prepared data file");
        verifyDigest(data, prepared);
        inputs.add(manifest);
        inputs.add(data);
        require(covers(prepared, bounds),
            "Prepared Overture receipt must establish coverage for the requested bounds");
        args.add("--buildings-path=" + data);
      }
    }
    return List.copyOf(args);
  }

  private static void bindGlobalAbtLineage(JsonNode prepared, Set<Path> inputs) throws Exception {
    require(prepared.path("schema").asText().equals("bst.abt220.prepared/v1") && globalAbtScope(prepared),
        "Planet render requires a globally sourced ABT preparation receipt");
    JsonNode extractPin = abtInput(prepared, "overture_extract");
    JsonNode receiptPin = abtInput(prepared, "overture_extract_receipt");
    Path boundPath = Path.of(text(receiptPin, "path"));
    require(boundPath.isAbsolute() && Files.isRegularFile(boundPath) && boundPath.equals(boundPath.toRealPath()),
        "Planet ABT requires its pinned physical Overture extraction receipt");
    byte[] receiptBytes = readBytes(boundPath, 16 * MIB);
    require(receiptBytes.length == number(receiptPin, "bytes", -1) && sha(receiptBytes).equals(text(receiptPin, "sha256")),
        "Planet ABT Overture extraction receipt differs from its pin");
    JsonNode extraction = JSON.readTree(receiptBytes);
    JsonNode sourcePins = extraction.path("sourcePins");
    require(extraction.path("schema").asText().equals("abt.overture-landcover-extract/v1") &&
        extraction.path("status").asText().equals("complete") && globalAbtScope(extraction) &&
        extraction.path("source").asText().equals("fresh-raw-parquet") &&
        extraction.path("product").asText().equals("base/land_cover") &&
        extraction.path("upstreamCommit").asText().equals(PrepareOvertureLandcover.UPSTREAM) &&
        extraction.path("predicate").asText().equals(PrepareOvertureLandcover.PREDICATE) &&
        extraction.path("sources").isArray() && !extraction.path("sources").isEmpty() &&
        sourcePins.path("plan").asText().matches("[a-f0-9]{64}") &&
        sourcePins.path("receipt").asText().matches("[a-f0-9]{64}"),
        "Planet ABT requires a complete global Overture land-cover extraction");
    // Preparation verified the intermediate. Its receipt remains useful after the payload is retired.
    Path extractPath = Path.of(text(extractPin, "path"));
    long extractBytes = number(extractPin, "bytes", -1);
    String extractSha = text(extractPin, "sha256");
    require(extractPath.isAbsolute() && extractPath.equals(extractPath.normalize()) &&
        extractPath.equals(Path.of(text(extraction, "path"))) &&
        extractBytes > 0 && extractBytes == number(extraction, "bytes", -1) &&
        extractSha.matches("[a-f0-9]{64}") && extractSha.equals(text(extraction, "sha256")),
        "Planet ABT Overture extraction data identity differs from its pin");
    inputs.add(boundPath);
  }

  private static boolean globalAbtScope(JsonNode receipt) {
    return (!receipt.has("scope") || receipt.path("scope").asText().equals("global")) &&
        !receipt.has("bounds") && !receipt.has("processingBounds") && !receipt.has("region_bounds") &&
        !receipt.has("region_geometries") && !receipt.has("coverageEvidence");
  }

  private static JsonNode abtInput(JsonNode prepared, String role) throws Exception {
    JsonNode selected = null;
    for (JsonNode input : prepared.path("inputs")) {
      if (!input.path("role").asText().equals(role)) continue;
      require(selected == null, "Duplicate planet ABT input pin " + role);
      selected = input;
    }
    require(selected != null, "Missing planet ABT input pin " + role);
    return selected;
  }

  private static void nga(JsonNode options, Path context, Path osm, Set<String> layers, Envelope bounds, boolean planet,
      String region, String policy, boolean preparedLayout, List<String> args, Set<Path> inputs) throws Exception {
    var configuration = new LinkedHashMap<String,String>();
    boolean preparedPlaces = preparedLayout && layers.contains("place_labels");
    if (preparedPlaces) require(options.has("ngaPlacesManifest") == options.has("ngaPlacesIndex"),
        "Supply both auxiliary.ngaPlacesManifest and auxiliary.ngaPlacesIndex to override the prepared NGA selection");
    Path placesManifest = context.resolve(GLOBAL_PLACES + "records.source.json");
    Path placesData = placesManifest.resolveSibling("records.tsv");
    Path placesIndex = context.resolve(INDEXES + "nga-places-global.sqlite");
    Path hydrographic = context.resolve(ADAPTERS + "hydrographic-label/labels.parquet");
    boolean inferPlaces = preparedPlaces && !options.has("ngaPlacesManifest") &&
        preparedNgaCohort(policy, placesData, placesManifest, placesIndex, Path.of(placesIndex + ".source.json"));
    boolean inferHydrographic = preparedLayout && layers.contains("hydrographic_label") && !options.has("hydrographicPath") &&
        preparedNgaCohort(policy, hydrographic, hydrographic.resolveSibling("labels.source.json"));
    for (String key : List.of("adminPath", "hydrographicPath", "ngaPlacesManifest", "ngaPlacesIndex")) {
      Path preparedPath = switch (key) {
        case "hydrographicPath" -> inferHydrographic ? hydrographic : null;
        case "ngaPlacesManifest" -> inferPlaces ? placesManifest : null;
        case "ngaPlacesIndex" -> inferPlaces ? placesIndex : null;
        default -> null;
      };
      if (!options.has(key) && preparedPath == null) continue;
      String argument = switch (key) {
        case "adminPath" -> "admin_path";
        case "hydrographicPath" -> "hydrographic_path";
        case "ngaPlacesManifest" -> "nga_places_manifest";
        default -> "nga_places_index";
      };
      Path path = selected(options, key, preparedPath);
      configuration.put(argument, (options.has(key) ? path : path.toRealPath()).toString());
    }
    if (configuration.containsKey("nga_places_manifest")) {
      Path manifest = Path.of(configuration.get("nga_places_manifest"));
      Path data = inferPlaces ? placesData.toRealPath() : context.resolve(text(read(manifest), "path"));
      if (preparedPlaces && !inferPlaces) {
        Path index = Path.of(configuration.get("nga_places_index"));
        requireRegularNgaFiles(data, manifest, index, Path.of(index + ".source.json"));
      }
      configuration.put("nga_places_path", data.toString());
    }
    if (!preparedLayout && planet && layers.contains("place_labels") && !configuration.containsKey("nga_places_index")
        && (configuration.containsKey("nga_places_manifest") || Files.exists(placesManifest)))
      configuration.put("nga_places_index", placesIndex.toString());
    var lookup = new LinkedHashMap<>(configuration);
    if (options.has("region") || planet) lookup.put("region",region);
    lookup.put("osm_path",osm.toString());
    lookup.put("bounds",bounds.getMinX()+","+bounds.getMinY()+","+bounds.getMaxX()+","+bounds.getMaxY());
    lookup.put("nga_outage_policy",policy);
    var verified = NgaRenderSources.resolve(Arguments.of(lookup), layers, context);
    if (any(layers, "place_labels", "hydrographic_label") && osm.getParent().equals(context.resolve("test-data/extracts"))) {
      Path extractConfiguration = context.resolve("config/osm-extracts.json");
      if (Files.isRegularFile(extractConfiguration)) inputs.add(extractConfiguration.toRealPath());
    }
    var places = verified.places();
    if (places != null && places.source() != null) {
      inputs.add(context.resolve("config/nga-rest-sources.json").toRealPath());
      inputs.add(places.source().data().toRealPath());
      inputs.add(places.source().manifest().toRealPath());
      Path cohort = places.source().manifest().resolveSibling("acquisition-cohort.json");
      if (Files.exists(cohort)) inputs.add(cohort.toRealPath());
      if (places.index() != null) {
        inputs.add(places.index().toRealPath());
        inputs.add(Path.of(places.index()+".source.json").toRealPath());
      }
    }
    for (var layer : verified.layers()) {
      inputs.add(layer.data().toRealPath());
      inputs.add(layer.manifest().toRealPath());
    }
    configuration.forEach((name, value) -> args.add("--"+name.replace('_','-')+"="+value));
  }

  private static boolean preparedNgaCohort(String policy, Path... files) throws Exception {
    if (policy.equals("allow-partial") && Arrays.stream(files).allMatch(path -> Files.notExists(path, LinkOption.NOFOLLOW_LINKS))) {
      return false;
    }
    requireRegularNgaFiles(files);
    return true;
  }

  private static void requireRegularNgaFiles(Path... files) throws Exception {
    for (Path path : files) require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
        "Missing, linked or nonregular prepared NGA input " + path);
  }

  private static boolean covers(JsonNode prepared, Envelope bounds) {
    JsonNode coverage=prepared.path("processingBounds");
    if(coverage.isMissingNode())coverage=prepared.path("bounds");
    if(coverage.isArray()&&coverage.size()==4&&
        java.util.stream.StreamSupport.stream(coverage.spliterator(),false).allMatch(c->c.isNumber()&&Double.isFinite(c.doubleValue()))) {
      double west=coverage.get(0).doubleValue(),south=coverage.get(1).doubleValue();
      double east=coverage.get(2).doubleValue(),north=coverage.get(3).doubleValue();
      return west<east&&south<north&&new Envelope(west,east,south,north).covers(bounds);
    }
    return false;
  }

  private static boolean visible(Path context, String layer, int minzoom, int maxzoom, java.util.Map<String, Object> tags)
      throws Exception {
    LayerContract.Layer contract = new LayerContract(context.resolve("config/layer-contract.json")).layer(layer);
    for (int z = minzoom; z <= maxzoom; z++) if (contract.visible(tags, z)) return true;
    return false;
  }

  private static JsonNode complete(Path context, Path manifest, Set<Path> inputs) throws Exception {
    JsonNode state = completeReceipt(manifest, inputs);
    List<JsonNode> members = new ArrayList<>();
    for (String field : List.of("outputs", "members", "validations")) state.path(field).forEach(members::add);
    if (state.hasNonNull("path")) members.add(state);
    require(!members.isEmpty(), "Prepared receipt lacks its file inventory " + manifest);
    for (JsonNode member : members) bindMember(context, member, inputs);
    return state;
  }

  private static JsonNode completeAbt(Path context, Path manifest, Set<String> layers, boolean needsNaturalEarth,
      Set<Path> inputs) throws Exception {
    JsonNode state = completeReceipt(manifest, inputs);
    require(state.path("schema").asText().equals("bst.abt220.prepared/v1") &&
        state.path("upstream_commit").asText().equals(PrepareAbtAuxiliary.UPSTREAM),
        "Fresh release-pinned ABT2.2 auxiliary receipt required");
    var outputs = new LinkedHashMap<String, JsonNode>();
    for (JsonNode member : state.path("outputs")) {
      String layer = text(member, "layer");
      require(outputs.putIfAbsent(layer, member) == null, "Duplicate ABT2.2 auxiliary output " + layer);
    }
    require(AbtAuxiliaryOutputs.validInventory(outputs.keySet(), needsNaturalEarth),
        "Complete ABT2.2 auxiliary layer inventory required");
    for (var output : outputs.entrySet()) {
      String layer = output.getKey();
      if (!layers.contains(layer) || layer.equals(AbtAuxiliaryOutputs.BATHYMETRY) && !needsNaturalEarth) continue;
      var pin = output.getValue();
      require(pin.path("bytes").isIntegralNumber() && pin.path("sha256").isTextual(),
          "ABT2.2 auxiliary output lacks a size or digest " + layer);
      bindMember(context, pin, inputs);
    }
    return state;
  }

  private static JsonNode completeReceipt(Path manifest, Set<Path> inputs) throws Exception {
    require(Files.isRegularFile(manifest), "Prepare the selected input first. Missing receipt " + manifest);
    inputs.add(manifest.toRealPath());
    JsonNode state = read(manifest);
    require(state.path("status").asText().equals("complete"), "Prepared input is not complete " + manifest);
    return state;
  }

  private static void bindMember(Path context, JsonNode member, Set<Path> inputs) throws Exception {
    Path data = context.resolve(text(member, "path")).toRealPath();
    require(Files.isRegularFile(data), "Missing prepared file " + data);
    if (member.has("bytes")) require(Files.size(data) == member.path("bytes").asLong(-1), "Prepared file length differs " + data);
    if (member.has("sha256")) verifyDigest(data, member);
    inputs.add(data);
    if (data.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".shp")) {
      String name = data.getFileName().toString();
      for (String suffix : List.of(".dbf", ".shx", ".prj", ".cpg", ".qix", ".sbn", ".sbx", ".qpj")) {
        Path sidecar = data.resolveSibling(name.substring(0, name.length() - 4) + suffix);
        if (Files.exists(sidecar)) inputs.add(sidecar.toRealPath());
      }
    }
  }

  private static void verifyDigest(Path data, JsonNode member) throws Exception {
    JsonNode identity = member.path("fileIdentity");
    if (identity.isMissingNode()) identity = member.path("source_stamp");
    String checksum = text(member, "sha256");
    require(checksum.matches("[a-f0-9]{64}") &&
        (identity.isObject() && SourceAcquisitionSupport.matchesIdentity(data, identity) || sha(data).equals(checksum)),
        "Prepared file digest differs " + data);
  }

  private static boolean any(Set<String> layers, String... ids) {
    for (String id : ids) if (layers.contains(id)) return true;
    return false;
  }

  private static Path selected(JsonNode options, String name, Path fallback) throws Exception {
    if (!options.has(name)) {
      require(fallback != null, "Select a prepared input with auxiliary." + name);
      return fallback;
    }
    Path path = Path.of(text(options, name));
    require(path.isAbsolute() && path.normalize().equals(GeneratedPaths.canonical(path)),
        "Absolute physical path required for auxiliary." + name);
    return path.normalize();
  }
}
