package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipFile;

/** Producer-owned source binding, bounded routine audit and closed candidate publication. */
public final class RegionalRbtControl {
  private RegionalRbtControl() {}
  private static final List<String> FAMILIES = List.of("core", "cemeteries", "landcover", "buildings");
  private static final String MAIN = "org/releasablebasemaptiles/rbt/RbtMain.class";

  public static void main(String[] args) throws Exception {
    require(args.length >= 1, "Usage RegionalRbtControl ACTION [--request FILE | --key VALUE ...]");
    ObjectNode request = object();
    for (int index = 1; index < args.length; index++) {
      String arg = args[index]; require(arg.startsWith("--"), "Expected control option");
      int separator = arg.indexOf('='); String key = arg.substring(2, separator < 0 ? arg.length() : separator).replace('-', '_');
      String value = separator < 0 ? args[++index] : arg.substring(separator + 1);
      if (key.equals("request")) request.setAll((ObjectNode) metadata(Path.of(value)));
      else { require(!request.has(key), "Duplicate control option " + key); request.put(key, value); }
    }
    if (request.has("context")) require(path(request, "context").equals(Path.of("").toAbsolutePath().normalize()), "Control context must equal admitted process cwd");
    System.out.println(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(run(args[0], request)));
  }

  public static ObjectNode run(String action, JsonNode request) throws Exception {
    return switch (action) {
      case "context" -> context(request);
      case "bind" -> bind(request);
      case "audit" -> audit(request);
      case "merge-plan" -> mergePlan(request);
      case "finish" -> finish(request);
      case "publish" -> publishCandidate(request);
      default -> throw new IOException("Unknown RBT control action " + action);
    };
  }

  private static JsonNode metadata(Path path) throws Exception { return JSON.readTree(readBytes(path, 16 * MIB)); }
  private static Path path(JsonNode node, String field) throws Exception { return Path.of(text(node, field)).toAbsolutePath().normalize(); }
  private static Path cwd(JsonNode request) throws Exception {
    Path actual = Path.of("").toAbsolutePath().normalize();
    Path context = request.has("context") ? path(request, "context") : actual;
    // The explicit Java API context supports embedded callers. CLI requests keep the admitted cwd.
    require(context.toRealPath().equals(context), "Exact physical isolated context required"); RegionalNamespace.physical(context); return context;
  }
  private static String mode(JsonNode node) throws Exception { String value = node.path("verification_mode").asText("deep"); require(Set.of("routine", "deep").contains(value), "Unknown verification mode"); return value; }
  private static String scope(JsonNode node) throws Exception {
    String schema = text(node, "schema");
    if (Set.of("bst.rbt.regional-recipe-config/v1", "bst.rbt.regional-source-bindings/v1").contains(schema)) return "regional";
    require(Set.of("bst.rbt.planet-recipe-config/v1", "bst.rbt.planet-source-bindings/v1", "bst.rbt.planet-source-bindings/v2").contains(schema), "Explicit regional/planet source contract required"); return "planet";
  }

  static ObjectNode stamp(Path file) throws Exception {
    Path real = file.toRealPath(); require(Files.isRegularFile(real), "Regular immutable file required");
    ObjectNode identity = JSON.valueToTree(SourceAcquisitionSupport.identity(real));
    ObjectNode result = object().put("path", real.toString()).put("size", identity.path("size").longValue());
    result.set("mtime_ns", identity.path("mtime_ns"));
    if (identity.has("device")) { result.set("device", identity.path("device")); result.set("file_id", identity.path("inode")); }
    else { result.put("device", ((Number) Files.getAttribute(real, "unix:dev")).longValue()); result.put("file_id", ((Number) Files.getAttribute(real, "unix:ino")).longValue()); }
    return result;
  }

  static ObjectNode hashed(Path file) throws Exception {
    try (var guard = new SourceAcquisitionSupport.SourceGuard(file)) { ObjectNode before = stamp(file); before.put("sha256", sha(file)); guard.recheck(); return before; }
  }

  static ObjectNode verifyPin(JsonNode pin, String verification) throws Exception {
    require(pin.isObject() && pin.path("size").isIntegralNumber() && pin.path("size").asLong(-1) >= 0 && pin.path("sha256").asText().matches("[a-f0-9]{64}"), "Invalid bound-file pin");
    Path file = path(pin, "path");
    try (var guard = new SourceAcquisitionSupport.SourceGuard(file)) {
      ObjectNode actual = stamp(file);
      require(actual.path("size").asLong() == pin.path("size").asLong(), "Bound file size changed " + file);
      for (String key : List.of("mtime_ns", "device", "file_id")) if (pin.has(key)) require(same(actual.path(key), pin.path(key)), "Bound file identity changed " + file);
      String digest;
      if (verification.equals("routine") && pin.has("file_id") && RegionalNamespace.windows()) digest = pin.path("sha256").asText();
      else {
        ObjectNode expected = object().put("bytes", actual.path("size").asLong()).put("sha256", pin.path("sha256").asText());
        digest = verification.equals("routine") ? SourceAcquisitionSupport.verifiedDigest(file, expected) : sha(file);
      }
      require(digest.equals(pin.path("sha256").asText()), "Bound file content changed " + file); guard.recheck(); actual.put("sha256", digest); return actual;
    }
  }

  private static ObjectNode normalizedPin(JsonNode pin) {
    ObjectNode result = object(); result.set("path", pin.path("path")); result.set("size", pin.has("bytes") ? pin.path("bytes") : pin.path("size")); result.set("sha256", pin.path("sha256")); return result;
  }

  private static Path recipePath(JsonNode request, JsonNode configuration) throws Exception {
    return request.has("recipe") ? path(request, "recipe") : path(configuration, "recipe_file");
  }

  private static JsonNode recipe(JsonNode request, JsonNode configuration, Path context) throws Exception {
    JsonNode selected = metadata(recipePath(request, configuration));
    require(selected.path("family_layers").isObject() && selected.path("limits").isObject(), "Frozen complete producer recipe required");
    JsonNode contract = metadata(context.resolve("config/layer-contract.json"));
    Set<String> layers = new HashSet<>(); for (JsonNode row : contract.path("layers")) require(layers.add(text(row, "id")), "Duplicate contract layer"); require(layers.size() == 63, "Complete 63-layer contract required");
    Set<String> assigned = new HashSet<>();
    Map<String, Set<String>> special = Map.of("cemeteries", Set.of("cemetery_polygon", "cemetery_label"), "landcover", Set.of("landcover_polygon", "landcover_label", "landcover_small_polygon"), "buildings", Set.of("building_polygon"));
    require(keys(selected.path("family_layers")).equals(new HashSet<>(FAMILIES)), "Exact four family owners required");
    for (String name : FAMILIES) {
      Set<String> family = strings(selected.path("family_layers").path(name));
      if (special.containsKey(name)) require(family.equals(special.get(name)), "Family ownership differs from layer contract");
      for (String layer : family) require(assigned.add(layer), "Layer has duplicate owners");
    }
    require(assigned.equals(layers), "Family layers differ from complete contract");
    require(same(selected.path("limits"), configuration.path("limits")), "Recipe admission limits differ from configuration");
    return selected;
  }

  private static Set<String> keys(JsonNode node) { Set<String> result = new HashSet<>(); node.fieldNames().forEachRemaining(result::add); return result; }
  private static Set<String> strings(JsonNode node) throws Exception { require(node.isArray(), "Layer list required"); Set<String> result = new HashSet<>(); for (JsonNode value : node) require(value.isTextual() && result.add(value.textValue()), "Duplicate/nontext layer"); return result; }

  private static ObjectNode context(JsonNode request) throws Exception {
    Path context = cwd(request), configuration = path(request, "configuration"); JsonNode config = metadata(configuration);
    ObjectNode mergeOptions=MergeOwnedArchives.productionOptions(config.path("merge_options"));
    JsonNode recipe=recipe(request, config, context);
    String format=MergeOwnedArchives.archiveFormat(config.path("archive_format"));
    require(format.equals(MergeOwnedArchives.archiveFormat(recipe.path("archive_format"))),"Archive format differs from recipe");
    if(format.equals("pmtiles"))require(config.path("direct_pmtiles_minimum_free_bytes").isIntegralNumber()
      && config.path("direct_pmtiles_minimum_free_bytes").canConvertToLong() && config.path("direct_pmtiles_minimum_free_bytes").longValue()>=0,"Direct PMTiles requires a volume reserve");
    Path generated = path(recipe, "physical_generated_root"), published = path(request, "publication_root"), alias = context.resolve("test-output");
    require(published.equals(context.getParent().resolve("rbt")), "Publication must be declared run_dir/rbt sibling");
    RegionalNamespace.physical(generated); RegionalNamespace.physical(published);
    if (Files.exists(generated, LinkOption.NOFOLLOW_LINKS) || Files.exists(published, LinkOption.NOFOLLOW_LINKS)) {
      Path namespace = generated.resolve("namespace-binding.json"), ownership = published.resolve("ownership.json");
      require(Files.isRegularFile(namespace) && Files.isRegularFile(ownership) && Files.isDirectory(alias),
          "Incomplete or foreign generated/publication namespace");
      ObjectNode previous = (ObjectNode) metadata(namespace);
      require(same(previous, metadata(ownership)) && alias.toRealPath().equals(generated.toRealPath())
          && previous.path("alias_file_id").bigIntegerValue().equals(RegionalNamespace.linkId(alias))
          && previous.path("context").asText().equals(context.toString())
          && previous.path("physical_generated_root").asText().equals(generated.toString())
          && previous.path("publication_root").asText().equals(published.toString())
          && previous.path("run_id").asText().equals(text(config,"run_id"))
          && same(previous.path("configuration"),hashed(configuration)) &&
          same(previous.path("merge_options"),mergeOptions) && previous.path("archive_format").asText().equals(format),
          "Existing generated namespace is bound to another request");
      if (!Files.isRegularFile(generated.resolve("rbt/source-bindings.json"))) {
        try (var generatedEntries = Files.list(generated); var publishedEntries = Files.list(published)) {
          require(generatedEntries.allMatch(namespace::equals) && publishedEntries.allMatch(ownership::equals),
              "Existing generated or publication namespace contains unowned files");
        }
      }
      return previous.put("status","fresh-physical-generated-namespace-bound");
    }
    require(!Files.exists(generated, LinkOption.NOFOLLOW_LINKS) && !Files.exists(published, LinkOption.NOFOLLOW_LINKS), "Fresh physical/publication roots required");
    if (Files.exists(alias, LinkOption.NOFOLLOW_LINKS)) {
      RegionalNamespace.physical(alias); require(Files.isDirectory(alias), "Existing generated alias is not an empty physical directory");
      try (var children = Files.list(alias)) { require(children.findAny().isEmpty(), "Existing generated namespace contains files"); }
      Files.delete(alias);
    }
    Files.createDirectories(generated); Files.createDirectory(published); RegionalNamespace.create(alias, generated);
    ObjectNode state = object().put("schema", "bst.rbt.owned-generated-namespace/v1").put("context", context.toString()).put("alias", alias.toString())
      .put("alias_file_id", RegionalNamespace.linkId(alias)).put("physical_generated_root", generated.toString()).put("publication_root", published.toString())
      .put("run_id", text(config, "run_id")).put("cleanup", "Only declared physical owned roots; remove this exact namespace link separately after terminal proof; never recurse through it");
    state.set("configuration", hashed(configuration));state.set("merge_options",mergeOptions);state.put("archive_format",format);
    if(format.equals("pmtiles"))state.set("direct_pmtiles_minimum_free_bytes",config.get("direct_pmtiles_minimum_free_bytes"));
    publish(generated.resolve("namespace-binding.json"), state); publish(published.resolve("ownership.json"), state);
    ObjectNode result = state.deepCopy(); result.put("status", "fresh-physical-generated-namespace-bound"); return result;
  }

  private static Path ownedRoot(JsonNode request, boolean fresh) throws Exception {
    Path context = cwd(request), root = path(request, "root"), alias = context.resolve("test-output");
    require(root.equals(alias.toRealPath().resolve("rbt")), "Use exactly owned context/test-output/rbt physical root"); RegionalNamespace.physical(root);
    require(fresh ? !Files.exists(root, LinkOption.NOFOLLOW_LINKS) : Files.isRegularFile(root.resolve("source-bindings.json")), "Fresh root/bound source state required");
    JsonNode namespace = metadata(root.getParent().resolve("namespace-binding.json"));
    require(namespace.path("context").asText().equals(context.toString()) && namespace.path("physical_generated_root").asText().equals(root.getParent().toString())
      && namespace.path("alias_file_id").bigIntegerValue().equals(RegionalNamespace.linkId(alias)), "Declared owned namespace changed"); return root;
  }

  private static JsonNode state(Path root) throws Exception {
    require(!Files.exists(root.resolve("runtime-profile-transition.json")), "Historical runtime-profile transitions require their original qualified controller");
    JsonNode state = metadata(root.resolve("source-bindings.json"));
    if (state.path("implementation").asText().equals("java")) require(state.path("implementationSha256").asText().equals(implementationIdentity()), "Regional control implementation changed since source binding"); return state;
  }

  private static String implementationIdentity() throws Exception { return sha((SourceAcquisitionSupport.codeIdentity(RegionalRbtControl.class, RegionalSourceGeometry.class) + RegionalNamespace.codeIdentity()).getBytes(java.nio.charset.StandardCharsets.UTF_8)); }

  private static ArrayNode requestedBounds(JsonNode request, boolean planet) throws Exception {
    String[] fields = text(request, "bounds").split(",", -1); require(fields.length == 4, "Four explicit bounds required");
    double[] values = new double[4]; ArrayNode result = JSON.createArrayNode(); for (int i = 0; i < 4; i++) { values[i] = Double.parseDouble(fields[i]); require(Double.isFinite(values[i]), "Finite bounds required"); result.add(values[i]); }
    require(values[0] >= -180 && values[2] <= 180 && values[1] >= -85.0511287798066 && values[3] <= 85.0511287798066 && values[0] < values[2] && values[1] < values[3], "Explicit nonwrapping bounds required");
    if (planet) require(values[0] == -180 && values[1] == -85.0511287798066 && values[2] == 180 && values[3] == 85.0511287798066, "Exact full planet bounds required");
    else require(values[2] - values[0] <= 31 && values[3] - values[1] <= 21, "Bounded regional scope required"); return result;
  }

  private static ObjectNode bind(JsonNode request) throws Exception {
    boolean retry = Files.isRegularFile(path(request,"root").resolve("source-bindings.json"),LinkOption.NOFOLLOW_LINKS);
    Path context = cwd(request), root = ownedRoot(request, !retry), configuration = path(request, "configuration"); JsonNode config = metadata(configuration), recipe = recipe(request, config, context);
    boolean planet = scope(config).equals("planet"); String mode = mode(request), sourceKey = planet ? "planet_pbf" : "regional_pbf", shaKey = planet ? "planet_sha256" : "regional_sha256";
    require(!request.has(planet ? "regional_pbf" : "planet_pbf") && !request.has(planet ? "regional_sha256" : "planet_sha256"), "Explicit scope-specific source arguments required");
    Path source = path(request, sourceKey), node = path(request, "node_root"); String sourceSha = text(request, shaKey), parentSha = text(request, "parent_sha256");
    require(sourceSha.matches("[a-f0-9]{64}") && parentSha.matches("[a-f0-9]{64}") && (!planet || sourceSha.equals(parentSha)), "Frozen source/full-parent SHA required");
    require(node.equals(path(recipe, "node_root")) && (retry || !Files.exists(node, LinkOption.NOFOLLOW_LINKS)) && node.getParent() != null && !node.startsWith(root) && !root.startsWith(node), "Fresh disjoint recipe node root required"); RegionalNamespace.physical(node);
    for (String key : List.of("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS", "CLASSPATH")) require(System.getenv(key) == null || System.getenv(key).isEmpty(), "Remove inherited JVM injection before admission");
    require(Files.size(source) > 0 && Files.size(source) <= (planet ? 128L : 16L) * 1024 * MIB, "OSM input exceeds explicit scope ceiling");
    Path overture = path(request, "overture_manifest"); JsonNode raw = metadata(overture);
    require(raw.path("status").asText().equals("complete") && raw.path("id").asText().equals("overture-raw-inputs") && raw.path("formatVersion").asInt() == 1 && raw.path("files").isArray() && !raw.path("files").isEmpty(), "Complete raw Overture input manifest required");
    JsonNode bounds = requestedBounds(request, planet);
    if (retry) {
      JsonNode prior = state(root);
      require(scope(prior).equals(scope(config)) && mode(prior).equals(mode)
          && prior.path("full_parent_sha256").asText().equals(parentSha) && same(prior.path("bounds"),bounds)
          && prior.path("node_root").asText().equals(node.toString()) &&
          path(prior.path("source"),"path").equals(source) && prior.path("source").path("sha256").asText().equals(sourceSha)
          && Files.isSameFile(overture,path(prior.path("overture_manifest"),"path")),
          "Existing source binding differs from the requested sources or scope");
      require(Files.isDirectory(node) && Files.isRegularFile(root.resolve("prepared-input-inventory.json")), "Incomplete prior source binding");
      verifyPin(prior.path("source"),mode); verifyPin(prior.path("overture_manifest"),mode);
      verifyPin(prior.path("namespace_binding"),mode);
      require(same(describePrepared(context,config),metadata(root.resolve("prepared-input-inventory.json"))),
          "Existing prepared source inventory changed");
      for(Path prerequisite:List.of(configuration,recipePath(request,config))){
        JsonNode matched=null;
        for(JsonNode dependency:prior.path("dependencies"))
          if(path(dependency,"path").equals(prerequisite))matched=dependency;
        require(matched!=null,"Configuration or recipe differs from the existing binding");
        verifyPin(matched,mode);
      }
      return object().put("status", (planet ? "planet" : "regional") + "-inputs-bound-no-producer-launched").put("root", root.toString());
    }
    var buildings = RawBuildingInputs.load(overture, new org.locationtech.jts.geom.Envelope(
        bounds.get(0).asDouble(), bounds.get(2).asDouble(), bounds.get(1).asDouble(), bounds.get(3).asDouble()), context);
    System.out.println("READY building inputs files=" + buildings.paths().size() + " release=" + raw.path("overtureRelease").asText());
    ArrayNode dependencies = JSON.createArrayNode();
    for (JsonNode pin : recipe.path("pins")) dependencies.add(verifyPin(normalizedPin(pin), mode));
    dependencies.add(hashed(configuration)); dependencies.add(hashed(recipePath(request, config)));
    ObjectNode profiles = object();
    for (String family : FAMILIES) {
      JsonNode selected = config.path("profiles").path(family); ObjectNode pin = verifyPin(normalizedPin(selected), mode);
      try (ZipFile archive = new ZipFile(pin.path("path").asText())) {
        var names = new HashSet<String>(); var entries = archive.entries(); while (entries.hasMoreElements()) require(names.add(entries.nextElement().getName()), "Duplicate profile class/resource");
        var entry = archive.getEntry(MAIN); require(entry != null && entry.getSize() <= 16 * MIB, "Profile main class absent/oversized");
        try (var input = archive.getInputStream(entry)) { pin.put("main_class_sha256", sha(input.readNBytes((int) (16 * MIB + 1)))); }
      }
      ObjectNode selectedProfile = ((ObjectNode) selected).deepCopy(); selectedProfile.set("main_class_sha256", pin.path("main_class_sha256")); profiles.set(family, selectedProfile);
    }
    ObjectNode catalog = hashed(context.resolve("config/auxiliary-sources.json")); require(raw.path("pins").path("catalogSha256").asText().equals(catalog.path("sha256").asText()), "Raw building manifest catalog differs");
    dependencies.add(verifyPin(normalizedPin(config.path("prepared_auxiliary_baseline")), mode));
    JsonNode namespace = metadata(root.getParent().resolve("namespace-binding.json")); verifyPin(namespace.path("configuration"), mode);
    require(Files.isSameFile(configuration, path(namespace.path("configuration"), "path")), "Configuration differs from bound namespace");
    ObjectNode inventory = describePrepared(context, config); ArrayNode prepared = verifyPrepared(inventory, mode);
    ObjectNode sourcePin;
    try (var guard = new SourceAcquisitionSupport.SourceGuard(source)) {
      if (planet) {
        ObjectNode parent = verifyParent(config, source, sourceSha, mode); dependencies.add(parent);
        sourcePin = mode.equals("routine") ? stamp(source).put("sha256", sourceSha) : hashed(source);
        dependencies.addAll(freshPreparation(config, prepared, parentSha, mode));
      } else sourcePin = verifyPin(object().put("path", source.toString()).put("size", Files.size(source)).put("sha256", sourceSha), mode);
      require(sourcePin.path("sha256").asText().equals(sourceSha), "OSM source differs from frozen receipt"); guard.recheck();
    }
    dependencies.addAll(damBindings(config, sourceSha, context, mode));
    ObjectNode result = object().put("schema", planet ? "bst.rbt.planet-source-bindings/v2" : "bst.rbt.regional-source-bindings/v1")
      .put("verification_mode", mode).put("full_parent_sha256", parentSha).put("scope", planet ? "Full verified planet and complete global ranks; no geographic crop" : "Reference-complete buffered regional context; not global ranks")
      .put("node_root", node.toString()).put("created_at_utc", Instant.now().toString()).put("implementation", "java")
      .put("implementationSha256", implementationIdentity());
    result.set("source", sourcePin); result.set("bounds", requestedBounds(request, planet)); result.set("overture_manifest", hashed(overture)); result.set("catalog", catalog);
    result.set("contract", hashed(context.resolve("config/layer-contract.json"))); result.set("credits", hashed(context.resolve("config/source-credits.json")));
    result.set("profiles", profiles); result.set("dependencies", dependencies); result.set("family_layers", recipe.path("family_layers")); result.set("prepared_inputs", prepared);
    result.set("merge_options",namespace.path("merge_options"));
    result.put("archive_format",MergeOwnedArchives.archiveFormat(namespace.path("archive_format")));
    if(namespace.has("direct_pmtiles_minimum_free_bytes"))result.set("direct_pmtiles_minimum_free_bytes",namespace.get("direct_pmtiles_minimum_free_bytes"));
    result.set("namespace_binding", hashed(root.getParent().resolve("namespace-binding.json"))); result.set("limits", recipe.path("limits")); result.set("external_requirements", recipe.path("integration_requirements"));
    if (planet) {
      Path policy = path(config, "repository").resolve("scripts/lib/source_geometry_policy_v1.py").toRealPath();
      result.set("source_policy", sourcePolicyDependency(policy, dependencies));
    }
    if (planet) { result.put("source_geometry_policy", "repair").put("source_verification", mode.equals("routine") ? "qualified-parent-receipt-and-held-readonly-lease" : "full-sha256").put("regional_selection", false); result.set("parent_planet_receipt", verifyPin(normalizedPin(config.path("parent_planet_receipt")), mode)); }
    require(recipe.path("native_support").path("sources").isMissingNode() || recipe.path("native_support").path("sources").isEmpty(), "Java workflow requires native worker support through the packaged runtime"); result.putArray("native_support");
    Files.createDirectories(root); Files.createDirectories(node);
    for (String name : FAMILIES) { Files.createDirectory(root.resolve(name)); Files.createDirectories(node.resolve(name).resolve("runtime")); Files.createDirectory(root.resolve(name).resolve("native-receipts")); Files.createDirectory(root.resolve(name).resolve("tile-failures")); }
    publish(root.resolve("source-bindings.json"), result); publish(root.resolve("prepared-input-inventory.json"), inventory);
    return object().put("status", (planet ? "planet" : "regional") + "-inputs-bound-no-producer-launched").put("root", root.toString());
  }

  static JsonNode sourcePolicyDependency(Path policy, ArrayNode dependencies) throws IOException {
    JsonNode selected = null;
    for (JsonNode dependency : dependencies) {
      if (dependency.path("path").asText().equals(policy.toString())) {
        require(selected == null, "Duplicate global source-policy dependency");
        selected = dependency;
      }
    }
    require(selected != null, "Verified global source-policy dependency required before generation");
    return selected;
  }

  private static ObjectNode verifyParent(JsonNode config, Path source, String digest, String mode) throws Exception {
    ObjectNode pin = verifyPin(normalizedPin(config.path("parent_planet_receipt")), mode); JsonNode receipt = metadata(path(pin, "path"));
    require(receipt.path("status").asText().equals("verified-planet-source") && receipt.path("validation").path("full_parse").asBoolean() && receipt.path("sha256").asText().equals(digest), "Fully parsed original planet receipt required");
    Path canonical = path(receipt, "path"); require(Files.isSameFile(canonical, source) && Files.size(source) == receipt.path("size").asLong(), "Planet source differs from canonical full parent");
    require(SourceAcquisitionSupport.matchesIdentity(canonical, receipt.path("source_stamp")), "Parent raw file identity changed"); return pin;
  }

  static ArrayNode freshPreparation(JsonNode config, ArrayNode prepared, String parentSha, String mode) throws Exception {
    ObjectNode pin = verifyPin(normalizedPin(config.path("fresh_preparation")), mode); JsonNode document = metadata(path(pin, "path"));
    require(document.path("schema").asText().equals("bst.planet-fresh-source-preparation/v1") && document.path("status").asText().equals("complete-fresh-source-preparation") && document.path("run_id").equals(config.path("run_id")) && document.path("parent_planet_sha256").asText().equals(parentSha) && document.path("numerical_work_executed").asBoolean() && !document.path("stage_receipts").isEmpty(), "Same-run fresh preparation completion required");
    Path base = path(document, "context"); RegionalNamespace.physical(base);
    for (String key : List.of("path", "size", "sha256")) require(same(document.path("prepared_auxiliary_baseline").path(key), config.path("prepared_auxiliary_baseline").path(key)), "Fresh prepared baseline differs");
    Map<Path, JsonNode> outputs = new HashMap<>(); for (JsonNode row : document.path("outputs")) require(outputs.put(path(row, "path").toRealPath(), row) == null, "Duplicate fresh output");
    ArrayNode result = JSON.createArrayNode(); result.add(pin);
    Map<Path, JsonNode> canonicalRaw = new HashMap<>();
    for (JsonNode cohortPin : document.path("source_cohorts")) {
      ObjectNode verified = verifyPin(normalizedPin(cohortPin), mode); result.add(verified); JsonNode cohort = metadata(path(verified, "path"));
      require(cohort.path("schema").asText().equals("bst.java-static-cohort/v1") && cohort.path("status").asText().equals("complete") && cohort.path("files").isArray() && !cohort.path("files").isEmpty(), "Frozen static source cohort required");
      for (JsonNode file : cohort.path("files")) {
        JsonNode receipt = file.path("source"); Path selected = path(file, "path").toRealPath();
        require(receipt.path("status").asText().equals("complete") && receipt.path("sha256").asText().matches("[a-f0-9]{64}") && receipt.path("fileIdentity").isObject(), "Canonical raw cohort lacks immutable content/identity binding");
        require(canonicalRaw.put(selected, receipt) == null, "Duplicate canonical raw cohort member");
      }
    }
    for (JsonNode row : prepared) {
      Path selected = path(row, "path").toRealPath(); JsonNode declared = outputs.get(selected);
      if (selected.startsWith(base)) require(declared != null && declared.path("bytes").asLong() == row.path("size").asLong() && declared.path("sha256").equals(row.path("sha256")), "Prepared reader lacks same-run generation evidence");
      else {
        JsonNode raw = canonicalRaw.get(selected);
        require(raw != null && Set.of("reader-or-source-member", "upstream-lineage").contains(row.path("role").asText()) && raw.path("bytes").asLong(-1) == row.path("size").asLong() && raw.path("sha256").equals(row.path("sha256")), "External prepared input lacks frozen canonical raw provenance");
        try (var guard = new SourceAcquisitionSupport.SourceGuard(selected)) { require(SourceAcquisitionSupport.matchesIdentity(selected, raw.path("fileIdentity")), "Canonical raw cohort identity changed"); guard.recheck(); }
        ((ObjectNode) row).put("role", "canonical-raw");
      }
    }
    for (JsonNode row : document.path("stage_receipts")) {
      ObjectNode proof = verifyPin(normalizedPin(row), mode); JsonNode terminal = metadata(path(proof, "path"));
      boolean original = terminal.path("schema").asText().equals("bst.managed-stage/v1") && terminal.path("assigned_before_resume").asBoolean() && terminal.path("owned_stop_requested").isBoolean() && !terminal.path("owned_stop_requested").booleanValue() && terminal.path("job").path("active_processes").asInt(-1) == 0;
      require(original && terminal.path("status").asText().equals("complete") && terminal.path("exit_code").isIntegralNumber() && terminal.path("exit_code").asInt(-1) == 0, "Actual completed preparation stage required"); result.add(proof);
    }
    return result;
  }

  private static ArrayNode damBindings(JsonNode config, String sourceSha, Path context, String mode) throws Exception {
    ArrayNode bindings = JSON.createArrayNode(); boolean planet = scope(config).equals("planet"); if (!planet && !config.path("auxiliary").has("dam-context")) return bindings;
    Path dam = path(config.path("auxiliary"), "dam-context"); JsonNode receipt = metadata(Path.of(dam + ".source.json"));
    ObjectNode pin = verifyPin(object().put("path", dam.toString()).put("size", receipt.path("bytes").asLong()).put("sha256", receipt.path("sha256").asText()), mode);
    require(receipt.path("status").asText().equals("complete") && receipt.path("kind").asText().equals("dam-target-envelopes-v1") && receipt.path("identity").path("sourceSha256").asText().equals(sourceSha), "Fresh dam context differs from actual OSM source");
    Path base = planet ? path(metadata(path(config.path("fresh_preparation"), "path")), "context") : context; require(dam.toRealPath().startsWith(base), "Dam context outside fresh processing context");
    ObjectNode geometry = RegionalSourceGeometry.dam(receipt, dam, config.path("profiles").path("core").path("sha256").asText());
    bindings.add(pin); bindings.add(hashed(Path.of(dam + ".source.json"))); bindings.add(hashed(path(geometry.path("journal"), "path"))); bindings.add(hashed(path(geometry.path("summary"), "path"))); return bindings;
  }

  static ObjectNode describePrepared(Path context, JsonNode config) throws Exception {
    JsonNode baseline = metadata(path(config.path("prepared_auxiliary_baseline"), "path"));
    require(baseline.path("schema").asText().equals("bst.rbt.prepared-auxiliary-baseline/v2"), "Authoritative prepared baseline v2 required");
    Map<String, String> defaults = new LinkedHashMap<>(PrepareSourceReaders.manifests()); defaults.put("abt220_auxiliary", "test-data/prepared/adapters/abt220/prepared.json");
    require(baseline.path("groups").size() == defaults.size(), "Complete selected baseline groups required");
    var files = new LinkedHashMap<String, ObjectNode>(); ArrayNode groups = JSON.createArrayNode(); Set<String> ids = new HashSet<>();
    for (JsonNode group : baseline.path("groups")) {
      String id = text(group, "id"); require(defaults.containsKey(id) && ids.add(id), "Unknown/duplicate prepared group"); JsonNode expected = group.path("manifest");
      Path selected = id.equals("disdi") ? path(config.path("auxiliary"), "disdi-manifest") : id.endsWith("_context") ? path(expected, "path") : context.resolve(defaults.get(id));
      require(Files.isSameFile(selected, path(expected, "path")), "Selected prepared default/override differs from baseline " + id);
      verifyPin(normalizedPin(expected), "routine"); require(metadata(selected).path("status").asText().equals("complete"), "Incomplete prepared metadata " + id);
      ArrayNode members = groups.addObject().put("id", id).putArray("members"); members.add(addPrepared(files, selected, expected, "provenance-manifest"));
      for (JsonNode row : group.path("files")) {
        Path file = path(row, "path"); members.add(addPrepared(files, file, row, id.endsWith("_context") ? "upstream-lineage" : "reader-or-source-member"));
        String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".shp")) for (String suffix : List.of(".shp", ".shx", ".dbf", ".prj", ".cpg", ".qix", ".sbn", ".sbx", ".qpj")) {
          Path member = file.resolveSibling(file.getFileName().toString().replaceFirst("\\.[^.]+$", suffix));
          if (Set.of(".shp", ".shx", ".dbf", ".prj").contains(suffix)) require(Files.isRegularFile(member), "Required shapefile member missing");
          if (Files.isRegularFile(member) && !files.containsKey(member.toRealPath().toString())) members.add(addPrepared(files, member, null, "current-derived-reader-support"));
        }
        if (name.endsWith(".gpkg") || name.endsWith(".sqlite")) for (String tail : List.of("-wal", "-shm", "-journal")) require(!Files.exists(Path.of(file + tail)), "Prepared database still has journal state");
      }
    }
    long bytes = 0; for (JsonNode row : files.values()) bytes = Math.addExact(bytes, row.path("size").asLong());
    ObjectNode result = object().put("schema", "bst.rbt.prepared-input-inventory/v1").put("payload_bytes", bytes).put("scope", "Explicit selected prepared inputs and current sidecars; no source crop or guessed whole-repository scan"); result.set("groups", groups); result.set("files", JSON.valueToTree(files.values())); return result;
  }

  private static String addPrepared(Map<String, ObjectNode> files, Path file, JsonNode expected, String role) throws Exception {
    ObjectNode row = stamp(file); String key = row.path("path").asText();
    if (expected != null) require(row.path("size").asLong() == expected.path("bytes").asLong(), "Prepared member size differs");
    row.set("expected_sha256", expected == null ? JSON.nullNode() : expected.path("sha256")); row.put("role", role);
    ObjectNode prior = files.get(key);
    if (prior != null && !prior.path("expected_sha256").isNull() && !row.path("expected_sha256").isNull()) require(prior.path("expected_sha256").equals(row.path("expected_sha256")), "Conflicting prepared file digests");
    if (prior == null || prior.path("expected_sha256").isNull()) files.put(key, row); return key;
  }

  private static ArrayNode verifyPrepared(JsonNode inventory, String mode) throws Exception {
    ArrayNode result = JSON.createArrayNode(); Map<String, String> digests = new HashMap<>();
    for (JsonNode item : inventory.path("files")) {
      Path file = path(item, "path"); ObjectNode before = stamp(file);
      for (String key : List.of("path", "size", "device", "file_id", "mtime_ns")) require(same(before.path(key), item.path(key)), "Prepared inventory identity changed");
      String physical = before.path("device").asText() + "/" + before.path("file_id").asText() + "/" + before.path("size").asText() + "/" + before.path("mtime_ns").asText();
      String digest = digests.get(physical);
      if (digest == null) {
        if (item.path("expected_sha256").isNull()) digest = hashed(file).path("sha256").asText();
        else digest = verifyPin(object().put("path", file.toString()).put("size", before.path("size").asLong()).put("sha256", item.path("expected_sha256").asText()), mode).path("sha256").asText();
        digests.put(physical, digest);
      }
      require(same(before, stamp(file)) && (item.path("expected_sha256").isNull() || item.path("expected_sha256").asText().equals(digest)), "Prepared input content differs");
      before.put("sha256", digest).put("role", text(item, "role")).put("historical_digest_verified", !item.path("expected_sha256").isNull()); result.add(before);
    }
    return result;
  }

  private static void loadedFrom(Path log, String className, Path expected) throws Exception {
    String text = new String(readBytes(log, 64 * MIB), java.nio.charset.StandardCharsets.UTF_8);
    var matcher = java.util.regex.Pattern.compile("\\[class,load\\]\\s+" + java.util.regex.Pattern.quote(className) + "\\s+source:\\s+(\\S+)").matcher(text);
    require(matcher.find(), "Missing JVM class origin " + className); String source = matcher.group(1); require(!matcher.find(), "Ambiguous JVM class origin " + className);
    var uri = java.net.URI.create(source); require(uri.getScheme().equals("file") && (uri.getAuthority() == null || uri.getAuthority().isEmpty() || uri.getAuthority().equals("localhost")), "Local class origin required");
    if (uri.getAuthority() != null && !uri.getAuthority().isEmpty()) uri = new java.net.URI("file", null, uri.getPath(), null);
    require(Files.isSameFile(Path.of(uri), expected), "Actual JVM class loaded from another profile");
  }

  static JsonNode qa(Path report, Path archive, JsonNode allowed, String mode) throws Exception {
    JsonNode result = metadata(report); require(result.path("status").asText().equals("pass") && RegionalSourceGeometry.integer(result.path("errors"), 0, 0) == 0 && result.path("archiveBytes").asLong(-1) == Files.size(archive) && strings(allowed).containsAll(keys(result.path("layers"))), "Archive QA differs from actual archive/layers");
    require(result.path("verificationMode").asText("deep").equals(mode), "Archive verification mode differs");
    if (mode.equals("routine")) require(result.path("coverage").path("fullTileDecode").isBoolean() && !result.path("coverage").path("fullTileDecode").asBoolean() && result.path("coverage").path("producerCompletion").asBoolean() && RegionalSourceGeometry.integer(result.path("sampledTiles"), 0, 28) >= 0, "Bounded routine coverage required");
    for (String tail : List.of("-wal", "-journal")) require(!Files.exists(Path.of(archive + tail)), "Archive still has live/recovery journal"); return result;
  }

  private static ObjectNode archivePin(Path archive, JsonNode state) throws Exception { return mode(state).equals("deep") ? hashed(archive) : stamp(archive); }

  private static ObjectNode audit(JsonNode request) throws Exception {
    Path root = ownedRoot(request, false); JsonNode state = state(root); String name = text(request, "family"); require(FAMILIES.contains(name), "Unknown family");
    JsonNode selected = state.path("profiles").path(name); Path profile = path(request, "profile"); String digest = text(request, "profile_sha256");
    require(Files.isSameFile(profile, path(selected, "path")) && selected.path("sha256").asText().equals(digest), "Selected profile differs from binding"); verifyPin(normalizedPin(selected), mode(state));
    Path work = root.resolve(name), archive = work.resolve("output.mbtiles"); JsonNode build = metadata(Path.of(archive + ".build.json"));
    require(build.path("status").asText().equals("partial-development") && RegionalSourceGeometry.integer(build.path("processingFailures"), 0, 0) == 0 && RegionalSourceGeometry.integer(build.path("sdkGeometryFailureCount"), 0, 0) == 0 && build.path("profileArtifactSha256").asText().equals(digest) && build.path("contractSha256").equals(state.path("contract").path("sha256")) && strings(build.path("enabledLayers")).equals(strings(state.path("family_layers").path(name))), "Family source-loss/profile/contract evidence differs");
    ObjectNode geometry = RegionalSourceGeometry.verify(build, archive, state.path("source").path("sha256").asText(), digest);
    Set<Path> workers = new HashSet<>();
    for (String key : List.of("deferredGeometry", "nativeGeometryPool", "nativeGeometryWorkers", "landcoverSourceRepair", "sourceGeometryPolicy", "nativePolygonRepairEvidence")) verifyNativeWorkers(build.path(key), root, workers, digest);
    require(name.equals("buildings") || geometry != null, "Every OSM family requires complete source repair evidence"); require(build.path("osmPbfSourceRead").isBoolean() && build.path("osmPbfSourceRead").asBoolean() != name.equals("buildings"), "Actual OSM/raw building source mode differs");
    loadedFrom(work.resolve("class-load.log"), "org.releasablebasemaptiles.rbt.RbtMain", profile); loadedFrom(work.resolve("class-load.log"), "org.releasablebasemaptiles.rbt.RbtProfile", profile); loadedFrom(work.resolve("qa-class-load.log"), "org.releasablebasemaptiles.rbt.ValidateArchive", profile);
    String mode = mode(state); JsonNode report = qa(work.resolve("archive.validation.json"), archive, state.path("family_layers").path(name), mode);
    ObjectNode result = object().put("status", "family-source-and-" + (mode.equals("deep") ? "full-archive" : "routine-archive") + "-checks-pass").put("family", name).put("verification_mode", mode).put("native_and_process_closure", "Required separately from actual enclosing controller; receipt text alone is insufficient");
    result.set("verification_coverage", report.path("coverage").isMissingNode() ? object().put("fullTileDecode", true) : report.path("coverage")); result.set("archive", archivePin(archive, state)); result.set("build", hashed(Path.of(archive + ".build.json"))); result.set("qa", hashed(work.resolve("archive.validation.json"))); result.set("layers", state.path("family_layers").path(name)); result.set("tiles", report.path("tiles")); result.set("profile", selected); if (geometry != null) result.set("source_geometry", geometry);
    if(name.equals("core")&&build.has("bathymetry"))result.set("bathymetry",build.path("bathymetry"));
    publish(work.resolve("result.json"), result); return result;
  }

  static void verifyNativeWorkers(JsonNode node, Path root, Set<Path> visited) throws Exception {
    verifyNativeWorkers(node, root, visited, null);
  }

  private static void verifyNativeWorkers(JsonNode node, Path root, Set<Path> visited, String profileSha) throws Exception {
    if (node.isObject()) {
      if (node.has("closedSessions")) {
        require(node.path("failed").isBoolean() && !node.path("failed").asBoolean() && node.path("closedSessions").isArray(), "Native worker pool failed");
        long calls = 0;
        for (JsonNode session : node.path("closedSessions")) {
          calls = Math.addExact(calls, RegionalSourceGeometry.integer(session.path("completedCalls"), 0, Long.MAX_VALUE));
          if (node.has("processMemoryLimitBytesEach")) require(nativeMemoryCeiling(session.path("worker")).asLong(-1) == node.path("processMemoryLimitBytesEach").asLong(-2), "Native pool memory admission differs");
          if (node.has("sharedCgroupMemoryCeilingBytes")) require(nativeMemoryCeiling(session.path("worker")).asLong(-1) == node.path("sharedCgroupMemoryCeilingBytes").asLong(-2), "Native pool shared memory admission differs");
        }
        require(calls == node.path("completedCalls").asLong(-1), "Native pool/session calls differ");
      }
      if (node.has("processAlive")) require(node.path("processAlive").isBoolean() && !node.path("processAlive").asBoolean(), "Native session remained live at family completion");
      if (node.path("workerBackend").asText().equals("java-ffm/v1")) {
        long ceiling = RegionalSourceGeometry.integer(nativeMemoryCeiling(node), 1, Long.MAX_VALUE);
        JsonNode kernel = node.path("kernel");
        require(node.path("status").asText().equals("complete"), "Completed native worker receipt required");
        if (node.path("memoryScope").asText().equals("shared-linux-cgroup-v2")) {
          require(!node.has("processMemoryLimitBytes") || !node.has("sharedCgroupMemoryCeilingBytes"), "Duplicate Linux worker memory ceiling");
          RegionalSourceGeometry.integer(kernel.path("cgroupMemoryMaxBytes"), 1, ceiling);
          RegionalSourceGeometry.integer(kernel.path("cgroupMemorySwapMaxBytes"), 0, 0);
          // Linux can briefly exceed memory.max while reclaim is in progress.
          long peak = RegionalSourceGeometry.integer(kernel.path("cgroupPeakMemoryBytes"), 1, Long.MAX_VALUE);
          require(!node.has("peakCommittedMemoryBytes") && (!node.has("peakCgroupMemoryBytes") ||
            RegionalSourceGeometry.integer(node.path("peakCgroupMemoryBytes"), 1, Long.MAX_VALUE) == peak),
            "Native Linux cgroup memory evidence differs");
        } else {
          boolean aggregate = node.path("operation").asText().equals("water");
          String limit = aggregate ? "aggregateCommitLimitBytes" : "processCommitLimitBytes";
          long flags = aggregate ? 0x2200 : 0x100;
          require(!node.has("memoryScope") && !node.has("sharedCgroupMemoryCeilingBytes") && kernel.path(limit).asLong(-1) == ceiling &&
            (kernel.path("limitFlags").asLong() & flags) == flags, "Native kernel memory limit differs");
          RegionalSourceGeometry.integer(kernel.path(aggregate ? "peakJobMemoryUsedBytes" : "peakProcessMemoryUsedBytes"), 0, ceiling);
          if (node.has("peakCommittedMemoryBytes")) RegionalSourceGeometry.integer(node.path("peakCommittedMemoryBytes"), 0, ceiling);
        }
      }
      if (node.path("directory").isTextual()) {
        Path directory = path(node, "directory").toRealPath(), workerFile = directory.resolve("worker.json");
        require(directory.startsWith(root), "Native worker evidence outside owned family root");
        if (node.has("worker") || node.has("processAlive") || node.path("kernel").asText().equals("whole-geos-oversized-v1")) require(Files.isRegularFile(workerFile), "Referenced native terminal receipt missing");
        if (Files.exists(workerFile) && visited.add(directory)) {
          JsonNode worker = metadata(workerFile);
          require(worker.path("status").asText().equals("complete") && worker.path("workerBackend").asText().equals("java-ffm/v1") && worker.path("workerCodeSha256").asText().matches("[a-f0-9]{64}"), "Completed Java native worker evidence required");
          long calls = RegionalSourceGeometry.integer(worker.path("calls"), 0, Long.MAX_VALUE);
          if (node.has("completedCalls")) require(calls == node.path("completedCalls").asLong(-1), "Native session call conservation differs");
          if (node.has("calls")) require(calls == node.path("calls").asLong(-1), "Native water call conservation differs");
          if (node.has("processMemoryLimitBytes") || node.has("sharedCgroupMemoryCeilingBytes"))
            require(RegionalSourceGeometry.integer(nativeMemoryCeiling(node), 1, Long.MAX_VALUE) == nativeMemoryCeiling(worker).asLong(-2), "Native worker memory admission differs");
          if (node.has("helperSha256")) require(node.path("helperSha256").equals(worker.path("workerCodeSha256")), "Native session worker code differs");
          if (Files.exists(directory.resolve("session.json"))) {
            JsonNode session = metadata(directory.resolve("session.json")); require(session.path("status").asText().equals("complete") && session.path("pid").asLong(-1) == worker.path("pid").asLong(-2) && session.path("completedCalls").asLong(-1) == calls, "Native terminal session differs");
            require(session.path("helperSha256").equals(worker.path("workerCodeSha256")) && (profileSha == null || session.path("profileArtifactSha256").asText().equals(profileSha)), "Native terminal profile/code binding differs");
          }
          if (node.has("worker")) require(same(node.path("worker"), worker), "Captured native worker receipt changed");
          verifyNativeWorkers(worker, root, visited, profileSha);
        }
        if (node.path("result").path("workerBackend").asText().equals("java-ffm/v1")) {
          JsonNode run = metadata(directory.resolve("run.json")), result = metadata(directory.resolve("stdout.json"));
          require(run.path("status").asText().equals("complete") && same(run.path("result"), result) && same(node.path("result"), result) && run.path("helperSha256").equals(node.path("helperSha256")) && (profileSha == null || run.path("profileArtifactSha256").asText().equals(profileSha)), "Native polygon repair terminal differs");
        }
      }
    }
    if (node.isContainerNode()) for (JsonNode value : node) verifyNativeWorkers(value, root, visited, profileSha);
  }

  private static JsonNode nativeMemoryCeiling(JsonNode receipt) {
    return receipt.has("sharedCgroupMemoryCeilingBytes") ?
      receipt.path("sharedCgroupMemoryCeilingBytes") : receipt.path("processMemoryLimitBytes");
  }

  private static ArrayNode allLayers(JsonNode state) { ArrayNode result = JSON.createArrayNode(); for (String family : FAMILIES) result.addAll((ArrayNode) state.path("family_layers").path(family)); return result; }

  private static ObjectNode mergePlan(JsonNode request) throws Exception {
    Path root = ownedRoot(request, false); JsonNode state = state(root); String mode = mode(state); ArrayNode sources = JSON.createArrayNode();
    ObjectNode metadata = object();
    ObjectNode metadataJson = object();
    // Planetiler reports observed layers in ID order and can omit layers with no emitted features.
    Map<String, JsonNode> vectorLayers = new java.util.TreeMap<>();
    for (String name : FAMILIES) {
      JsonNode result = metadata(root.resolve(name).resolve("result.json")); Path archive = root.resolve(name).resolve("output.mbtiles");
      require(result.path("status").asText().startsWith("family-source-and-") && result.path("family").asText().equals(name) && result.path("verification_mode").asText("deep").equals(mode) && same(result.path("archive"), archivePin(archive, state)), "Family archive changed after audit");
      JsonNode ownedLayers = state.path("family_layers").path(name);
      ObjectNode source = sources.addObject().put("archive", archive.toString()); source.set("layers", ownedLayers); if (mode.equals("deep")) source.set("expectedTiles", result.path("tiles"));
      ObjectNode familyMetadata = mergeSourceMetadata(archive, name);
      JsonNode familyJson = JSON.readTree(text(familyMetadata, "json"));
      JsonNode familyLayers = familyJson.path("vector_layers");
      ValidateArchive.vectorLayerIds(familyLayers, strings(ownedLayers));
      for (JsonNode layer : familyLayers) {
        String id = layer.path("id").textValue();
        require(layer.path("fields").isObject() && vectorLayers.putIfAbsent(id, layer) == null, "Invalid or duplicate family vector layer metadata: " + id);
      }
      if (name.equals("core")) {
        metadata.setAll(familyMetadata);
        metadataJson.setAll((ObjectNode) familyJson);
      } else if (familyMetadata.has("rbt:overview_landcover_grid_mvt")) {
        metadata.set("rbt:overview_landcover_grid_mvt", familyMetadata.path("rbt:overview_landcover_grid_mvt"));
      }
    }
    metadataJson.putArray("vector_layers").addAll(vectorLayers.values());
    metadata.put("json", JSON.writeValueAsString(metadataJson));
    List<String> boundStrings = new ArrayList<>(); for (JsonNode value : state.path("bounds")) boundStrings.add(value.asText());
    metadata.put("name", "Fresh " + scope(state) + " RBT candidate").put("bounds", String.join(",", boundStrings)).put("rbt:implemented_layers", String.join(",", new TreeSet<>(strings(allLayers(state))))).put("rbt:source_scope", text(state, "scope"));
    String format=MergeOwnedArchives.archiveFormat(state.path("archive_format"));
    ObjectNode plan = object().put("schema", "bst.rbt.owned-layer-merge/v1").put("ownedRoot", root.toString()).put("verificationMode", mode).put("output", root.resolve("output."+format).toString()).put("report", root.resolve("merge-report.json").toString()).put("maximumOutputBytes", state.path("limits").path("maximum_output_bytes").asLong()); plan.put("archiveFormat",format); if(format.equals("pmtiles"))plan.set("minimumFreeBytes",state.path("direct_pmtiles_minimum_free_bytes")); plan.set("sources", sources); plan.set("metadata", metadata); plan.set("mergeOptions",MergeOwnedArchives.productionOptions(state.path("merge_options"))); publish(root.resolve("merge-plan.json"), plan); return object().put("status", "merge-plan-prepared").put("sources", sources.size());
  }

  private static ObjectNode mergeSourceMetadata(Path archive, String family) throws Exception {
    String filter = switch (family) {
      case "core" -> "";
      case "landcover" -> " WHERE name IN ('json','rbt:overview_landcover_grid_mvt')";
      default -> " WHERE name='json'";
    };
    ObjectNode metadata = object();
    try (var connection = DriverManager.getConnection("jdbc:sqlite:" + archive.toUri() + "?mode=ro");
         var statement = connection.createStatement();
         var rows = statement.executeQuery("SELECT substr(name,1,257),substr(value,1,131073) FROM metadata" + filter + " LIMIT 257")) {
      while (rows.next()) {
        String key = rows.getString(1), value = rows.getString(2);
        require(metadata.size() < 256 && key != null && key.length() <= 256 && value != null && value.length() <= 131072 && !metadata.has(key), "Invalid or oversized family metadata: " + family);
        metadata.put(key, value);
      }
    }
    return metadata;
  }

  private static ObjectNode finish(JsonNode request) throws Exception {
    Path root = ownedRoot(request, false); JsonNode state = state(root); String mode = mode(state);
    for (String key : List.of("source", "overture_manifest", "catalog", "contract", "credits", "namespace_binding")) verifyPin(state.path(key), mode);
    for (JsonNode pin : state.path("dependencies")) verifyPin(pin, mode);
    for (JsonNode row : state.path("prepared_inputs")) { ObjectNode pin = ((ObjectNode) row).deepCopy(); pin.remove(List.of("role", "historical_digest_verified")); verifyPin(pin, mode); }
    JsonNode configuration = metadata(path(metadata(root.getParent().resolve("namespace-binding.json")).path("configuration"), "path"));
    require(same(describePrepared(cwd(request), configuration), metadata(root.resolve("prepared-input-inventory.json"))), "Prepared default/sidecar inventory changed");
    String format=MergeOwnedArchives.archiveFormat(state.path("archive_format"));
    JsonNode report = qa(root.resolve("archive.validation.json"), root.resolve("output."+format), allLayers(state), mode), merged = metadata(root.resolve("merge-report.json"));
    require(merged.path("status").asText().equals("pass") && format.equals(MergeOwnedArchives.archiveFormat(merged.path("archiveFormat")))
      && same(format.equals("pmtiles")?merged.path("directPmtiles").path("addressedTiles"):merged.path("tiles"),report.path("tiles")) && merged.path("verificationMode").asText("deep").equals(mode), "Merge completion/verification accounting differs");
    if (mode.equals("routine")) require(merged.path("sourceCount").asInt() == FAMILIES.size() && merged.path("completedSources").asInt() == FAMILIES.size(), "Every declared family stream must complete");
    ObjectNode result = object().put("status", "fresh-" + scope(state) + "-rbt-candidate-complete").put("verification_mode", mode).put("process_native_resource_lifecycle_accepted", false).put("release_accepted", false).put("pending", "Actual enclosing process/native/resource/CPU/closure evidence, compact proof and guarded terminal cleanup");
    result.put("archiveFormat",format);
    JsonNode coreAudit=metadata(root.resolve("core/result.json"));
    if(coreAudit.has("bathymetry")) {
      Path coreBuild=root.resolve("core/output.mbtiles.build.json");require(same(coreAudit.path("build"),hashed(coreBuild)),"Core build provenance changed after audit");
      require(same(coreAudit.path("bathymetry"),metadata(coreBuild).path("bathymetry")),"Core GEBCO provenance differs from actual build");
      result.set("bathymetry",coreAudit.path("bathymetry"));
    }
    result.set("verification_coverage", report.path("coverage").isMissingNode() ? object().put("fullTileDecode", true) : report.path("coverage")); result.set("source", state.path("source")); result.set("full_parent_sha256", state.path("full_parent_sha256")); result.set("family_layers", state.path("family_layers")); result.set("archive", archivePin(root.resolve("output."+format), state)); result.set("qa", hashed(root.resolve("archive.validation.json"))); result.set("conservation", hashed(root.resolve("merge-report.json"))); result.set("tiles", report.path("tiles")); result.set("feature_instances", report.path("features").isMissingNode() ? JSON.nullNode() : report.path("features")); publish(root.resolve("result.json"), result); return result;
  }

  private static ObjectNode publishCandidate(JsonNode request) throws Exception {
    Path root = ownedRoot(request, false); JsonNode state = state(root), namespace = metadata(root.getParent().resolve("namespace-binding.json")); Path destination = path(request, "publication_root");
    RegionalNamespace.physical(destination); require(destination.toString().equals(namespace.path("publication_root").asText()) && same(metadata(destination.resolve("ownership.json")), namespace), "Publication ownership differs");
    String format=MergeOwnedArchives.archiveFormat(state.path("archive_format"));
    JsonNode original = metadata(root.resolve("result.json")); Path source = root.resolve("output."+format), output = destination.resolve("output."+format), staging = destination.resolve("output."+format+".publishing"), pending = destination.resolve("publication.pending.json");
    ObjectNode expected = ((ObjectNode) original.path("archive")).deepCopy(); expected.remove("sha256");
    require(original.path("status").asText().equals("fresh-" + scope(state) + "-rbt-candidate-complete") && same(expected, stamp(source)) && expected.path("size").asLong() <= state.path("limits").path("maximum_output_bytes").asLong(), "Closed archive identity/finite allowance changed");
    ObjectNode binding = object(); binding.set("original_result", hashed(root.resolve("result.json"))); binding.set("source", original.path("archive"));
    try (var lock = new Locked(destination.resolve("publication.lock")); var guard = new SourceAcquisitionSupport.SourceGuard(source)) {
      if (Files.exists(destination.resolve("result.json"))) {
        ObjectNode old = (ObjectNode) metadata(destination.resolve("result.json")); require(same(old.path("original_result"), binding.path("original_result")), "Existing publication belongs to different candidate"); verifyPin(old.path("archive"), mode(state)); return old;
      }
      ObjectNode copied;
      JsonNode prepared = Files.exists(pending) ? metadata(pending) : null;
      if (prepared != null) require(same(prepared.path("binding"), binding), "Pending publication belongs to another candidate");
      if (prepared != null && prepared.path("copied").isObject()) {
        copied = (ObjectNode) prepared.path("copied");
        Path current = Files.exists(output) ? output : staging; ObjectNode pin = copied.deepCopy(); pin.put("path", current.toRealPath().toString()); verifyPin(pin, mode(state));
      } else {
        require(!Files.exists(output) && (prepared != null || !Files.exists(staging)), "Unbound publication output/staging exists");
        if (prepared == null) { ObjectNode intent = object(); intent.set("binding", binding); publish(pending, intent); }
        RegionalNamespace.physical(staging); var digest = MessageDigest.getInstance("SHA-256");
        try (var incoming = Files.newInputStream(source); var outgoing = FileChannel.open(staging, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
          byte[] buffer = new byte[8 * 1024 * 1024]; int count; while ((count = incoming.read(buffer)) != -1) { digest.update(buffer, 0, count); var bytes = ByteBuffer.wrap(buffer, 0, count); while (bytes.hasRemaining()) outgoing.write(bytes); } outgoing.force(true);
        }
        String copiedSha = HexFormat.of().formatHex(digest.digest()); guard.recheck(); copied = stamp(staging).put("sha256", copiedSha);
        if (mode(state).equals("deep")) require(copiedSha.equals(original.path("archive").path("sha256").asText()) && sha(staging).equals(copiedSha), "Publication copy/readback conservation differs");
        ObjectNode completedCopy = object(); completedCopy.set("binding", binding); completedCopy.set("copied", copied); checkpoint(pending, completedCopy);
      }
      if (!Files.exists(output)) Files.move(staging, output);
      copied = copied.deepCopy(); copied.put("path", output.toRealPath().toString()); guard.recheck(); require(same(expected, stamp(source)), "Source changed during publication");
      ObjectNode coverage = original.path("verification_coverage").isObject() ? ((ObjectNode) original.path("verification_coverage")).deepCopy() : object(); coverage.put("inlinePublicationSha256", true).put("publicationReadback", mode(state).equals("deep"));
      ObjectNode result = object().put("status", "published-fresh-" + scope(state) + "-rbt-candidate").put("verification_mode", mode(state)).put("process_native_resource_lifecycle_accepted", false).put("release_accepted", false).put("temporary_duplicate_retention", "Original physical generated archive retained until enclosing closure/payload/proof permits guarded duplicate retirement");
      result.put("archiveFormat",format); result.set("archive", copied); result.set("verification_coverage", coverage); result.set("original_result", binding.path("original_result")); ObjectNode originalArchive = ((ObjectNode) original.path("archive")).deepCopy(); originalArchive.set("sha256", copied.path("sha256")); result.set("original_archive", originalArchive); result.set("family_layers", original.path("family_layers")); result.set("tiles", original.path("tiles"));
      if(original.has("bathymetry"))result.set("bathymetry",original.path("bathymetry"));
      publish(destination.resolve("result.json"), result); Files.delete(pending); return result;
    }
  }
}
