package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.Planetiler;
import com.onthegomap.planetiler.config.Arguments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class RbtSources {
  private RbtSources() {}
  public record NgaSource(Path data, Path manifest) {}
  public static NgaSource ngaSource(String family, String region) throws Exception {
    // Keep the bounded development lookup stable when a global download completes mid-session.
    for (String scope : new String[]{region,"global"}) {
      Path manifest = Path.of("test-data/auxiliary/nga-rest",scope,family,"records.source.json");
      if (!Files.isRegularFile(manifest)) continue;
      var state = new ObjectMapper().readValue(manifest.toFile(),Map.class); Path data = Path.of(state.get("path").toString());
      if ("complete".equals(state.get("status")) && Files.isRegularFile(data) && Files.size(data) == ((Number)state.get("bytes")).longValue()) return new NgaSource(data,manifest);
    }
    throw new IllegalArgumentException("Acquire complete NGA REST " + family + " inputs first; original feature-class ZIP coverage is incomplete");
  }
  @SuppressWarnings("unchecked")
  public static Path preparedSource(String id) throws Exception {
    Path report = Path.of("test-data/prepared/auxiliary", id, "prepared.json");
    if (!Files.isRegularFile(report)) throw new IllegalArgumentException("Prepare auxiliary source first: " + id);
    Map<String, Object> prepared = new ObjectMapper().readValue(report.toFile(), Map.class);
    if (!"complete".equals(prepared.get("status"))) throw new IllegalArgumentException("Auxiliary source is not finalized: " + id);
    var validations = (List<Map<String, Object>>) prepared.get("validations");
    Path data = Path.of(validations.getFirst().get("path").toString());
    if (!Files.exists(data)) throw new IllegalArgumentException("Prepared data missing: " + data);
    return data;
  }

  private static boolean visible(LayerContract contract,Arguments args,String layer,Map<String,Object> attrs) {
    for(int z=args.getInteger("minzoom","Minimum output zoom",0);z<=args.getInteger("maxzoom","Maximum output zoom",13);z++)if(contract.layer(layer).visible(attrs,z))return true;
    return false;
  }
  public static List<Map<String,Object>> register(Planetiler builder, Set<String> enabled, Arguments args,LayerContract contract) throws Exception {
    var inputs = new java.util.ArrayList<Map<String,Object>>();
    if(enabled.stream().anyMatch(Set.of("landcover_small_polygon","bathymetry_polygon","builtup_polygon")::contains)) {
      Path manifest=Path.of(args.getString("abt220_auxiliary_manifest","Verified fresh ABT2.2 prepared geometry receipt", "test-data/prepared/adapters/abt220/prepared.json"));
      var prepared=new ObjectMapper().readTree(manifest.toFile());
      if(!"bst.abt220.prepared/v1".equals(prepared.path("schema").asText()) || !"complete".equals(prepared.path("status").asText()) ||
        !"9f1f2a3e90176be19f5b8acc398a1123bb140654".equals(prepared.path("upstream_commit").asText()))
        throw new IllegalArgumentException("Fresh release-pinned ABT2.2 auxiliary receipt required");
      var found=new java.util.HashSet<String>();
      for(var item:prepared.path("outputs")) {
        String id=item.path("layer").asText();
        if(!Set.of("landcover_small_polygon","bathymetry_polygon","builtup_polygon").contains(id) || !found.add(id))
          throw new IllegalArgumentException("Unexpected or duplicate ABT2.2 auxiliary layer");
        if(!enabled.contains(id))continue;
        Path data=Path.of(item.path("path").asText());
        if(Files.size(data)!=item.path("bytes").asLong() || !SourceAcquisitionSupport.verifiedDigest(data,item).equals(item.path("sha256").asText()))
          throw new IllegalArgumentException("Prepared ABT2.2 geometry identity differs: "+id);
        builder.addGeoPackageSource("abt220_"+id,data,null);
        inputs.add(describe("abt220_"+id,data,manifest));
      }
      if(!found.equals(Set.of("landcover_small_polygon","bathymetry_polygon","builtup_polygon")))
        throw new IllegalArgumentException("Complete ABT2.2 auxiliary layer inventory required");
    }
    if (enabled.stream().anyMatch(Set.of("us_military_installations_polygon", "us_military_installations_label")::contains)) {
      String override=args.getString("disdi_path","Optional verified versioned DISDI adapter","");
      Path manifest=override.isEmpty()?Path.of("test-data/prepared/adapters/disdi/selected.source.json"):Path.of(args.getString("disdi_manifest","Versioned DISDI adapter receipt",null));
      Path data=override.isEmpty()?selectedSource("disdi"):verifiedDisdi(Path.of(override),manifest);
      builder.addGeoPackageSource("disdi", data, null); inputs.add(describe("disdi", data, manifest));
    }
    if (enabled.contains("physical_labels")) {
      Path data = selectedSource("ne_physical_centerlines"); builder.addGeoPackageSource("physical_centerlines", data, null); inputs.add(describe("ne_physical_centerlines", data, Path.of("test-data/prepared/adapters/ne_physical_centerlines/selected.source.json")));
    }
    if (enabled.stream().anyMatch(Set.of("road_line", "builtup_polygon", "glacier_polygon", "ocean_polygon", "water_polygon", "place_labels", "utility_point")::contains)) {
      builder.addGeoPackageSource("natural_earth", selectedSource("natural_earth_10m"), null);
      inputs.add(describe("natural_earth_10m", selectedSource("natural_earth_10m"), Path.of("test-data/prepared/adapters/natural_earth_10m/selected.source.json")));
    }
    if (enabled.contains("ocean_polygon") && visible(contract,args,"ocean_polygon",Map.of("z_level",1))) {
      Path data = preparedSource("osm_ocean"); builder.addShapefileSource("osm_ocean", data); inputs.add(describe("osm_ocean", data, Path.of("test-data/prepared/auxiliary/osm_ocean/prepared.json")));
    }
    if (enabled.contains("glacier_polygon") && visible(contract,args,"glacier_polygon",Map.of("source","osm"))) {
      Path data = preparedSource("osm_icesheet"); builder.addShapefileSource("osm_icesheet", data); inputs.add(describe("osm_icesheet", data, Path.of("test-data/prepared/auxiliary/osm_icesheet/prepared.json")));
    }
    if (enabled.contains("place_labels")) inputs.add(describe("nga_geonames_populated_places",Path.of(args.getString("nga_places_path","Frozen NGA populated-place records",null)),Path.of(args.getString("nga_places_manifest","Frozen NGA populated-place provenance",null))));
    if (enabled.contains("airport_label") || enabled.contains("heliport_point")) inputs.add(describe("ourairports_airports",preparedSource("ourairports_airports"),Path.of("test-data/prepared/auxiliary/ourairports_airports/prepared.json")));
    if (enabled.contains("airport_label")) inputs.add(describe("ourairports_runways",preparedSource("ourairports_runways"),Path.of("test-data/prepared/auxiliary/ourairports_runways/prepared.json")));
    if (enabled.contains("hydrographic_label")) {
      String region = args.getString("region","Prepared regional source name","stockholm");
      Path regional = Path.of("test-data/prepared/regions",region,"hydrographic-label/labels.parquet");
      // Use regional recovery until the complete global NGA source has been acquired/prepared.
      Path data = Path.of(args.getString("hydrographic_path","Prepared hydrographic labels GeoParquet",regional.toString()));
      Path manifest = data.resolveSibling("labels.source.json");
      if (!Files.isRegularFile(data) || !Files.isRegularFile(manifest)) throw new IllegalArgumentException("Run scripts/prepare-hydrographic.py first");
      var state = new ObjectMapper().readValue(manifest.toFile(),Map.class);
      if (!"complete".equals(state.get("status")) || Files.size(data) != ((Number)state.get("bytes")).longValue()) throw new IllegalArgumentException("Hydrographic adapter is not finalized: " + data);
      builder.addParquetSource("hydrographic",List.of(data)); inputs.add(describe("hydrographic_labels",data,manifest));
    }
    if (enabled.stream().anyMatch(id -> id.matches("adm[012]_(line|label)"))) {
      Path directory = Path.of(args.getString("admin_path","Prepared administrative GeoParquet directory","test-data/prepared/adapters/admin"));
      Path manifest = directory.resolve("admin.source.json");
      if (!Files.isRegularFile(manifest)) throw new IllegalArgumentException("Run scripts/prepare-admin.py first");
      var state = new ObjectMapper().readTree(manifest.toFile());
      if (!"complete".equals(state.path("status").asText())) throw new IllegalArgumentException("Administrative adapter is not finalized");
      var found = new java.util.HashSet<String>();
      for (var item : state.path("outputs")) {
        String id = item.path("layer").asText();
        if (!enabled.contains(id)) continue;
        Path data = directory.resolve(id + ".parquet");
        if (!Files.isRegularFile(data) || Files.size(data) != item.path("bytes").asLong()) throw new IllegalArgumentException("Administrative adapter missing/changed: " + id);
        builder.addParquetSource("admin_" + id,List.of(data));
        var description = new java.util.LinkedHashMap<>(describe(id,data,manifest));
        description.put("sha256",item.path("sha256").asText()); description.put("rows",item.path("rows").asLong()); description.put("lsibAuditSha256",state.path("lsibAuditSha256").asText());
        inputs.add(description); found.add(id);
      }
      if (enabled.stream().anyMatch(id -> id.matches("adm[012]_(line|label)") && !found.contains(id))) throw new IllegalArgumentException("Administrative layer absent from manifest");
    }
    if (enabled.contains("building_polygon")) {
      String mode=args.getString("buildings_mode","Building source: prepared or experimental raw","prepared");
      if(mode.equals("raw")) {
        if(args.getBoolean("free_overture_after_read","Delete building inputs after reading",false))throw new IllegalArgumentException("Raw Overture inputs must be retained for provenance and reuse");
        var raw=RawBuildingInputs.load(args);builder.addParquetSource("overture",raw.paths());inputs.add(raw.provenance());
      } else if(mode.equals("prepared")) {
      String region = args.getString("region", "Prepared regional source name", "stockholm");
      Path path = Path.of(args.getString("buildings_path", "Prepared building GeoParquet", "test-data/prepared/regions/" + region + "/overture-buildings.parquet"));
      Path manifest = path.resolveSibling("overture-buildings.source.json");
      if (!Files.isRegularFile(path) || !Files.isRegularFile(manifest) || !"complete".equals(new ObjectMapper().readValue(manifest.toFile(), Map.class).get("status"))) throw new IllegalArgumentException("Prepare bounded Overture sources first: " + path);
      builder.addParquetSource("overture", List.of(path));
      inputs.add(describe("overture_buildings", path, manifest));
      } else throw new IllegalArgumentException("Unknown building source mode: "+mode);
    }
    return List.copyOf(inputs);
  }

  static Path verifiedDisdi(Path data,Path manifest) throws Exception {
    var state=new ObjectMapper().readTree(manifest.toFile());
    boolean legacy="gdal-linearized-disdi-v1".equals(state.path("kind").asText());
    boolean raw="gdal-raw-linearized-disdi-v2".equals(state.path("kind").asText());
    boolean current="gdal-raw-linearized-disdi-v3".equals(state.path("kind").asText());
    if(!"complete".equals(state.path("status").asText()) || !(legacy||raw||current) ||
      state.path("bytes").asLong()!=Files.size(data) || !SourceAcquisitionSupport.verifiedDigest(data,state).equals(state.path("sha256").asText()) ||
      legacy&&!"1b6431806972b7186f6ae5bea099cc1bcb6f095a03f1afb1d625f14362ca832d".equals(state.path("sourceSha256").asText()) || state.path("arcStepDegrees").asDouble()!=4)
      throw new IllegalArgumentException("Versioned DISDI adapter identity/linearization receipt differs");
    var layers=new java.util.HashMap<String,Long>();
    for(var layer:state.path("layers"))if(layers.put(layer.path("layer").asText(),layer.path("features").asLong())!=null)throw new IllegalArgumentException("Duplicate DISDI layer receipt");
    if(current) {
      if(!layers.keySet().equals(Set.of("MirtaLocations","MirtaLocations_A")))throw new IllegalArgumentException("DISDI adapter layer inventory differs");
      var json=new ObjectMapper();
      Path config=Path.of("config/disdi-source-preparation.json");var policy=json.readTree(config.toFile());
      Path source=Path.of(policy.path("sourceManifest").asText("test-data/prepared/auxiliary/disdi/prepared.json"));
      var prepared=json.readTree(source.toFile());
      var signature=state.path("signature");
      var selected=new java.util.HashSet<String>();
      for(var value:signature.path("selected"))if(!selected.add(value.asText()))throw new IllegalArgumentException("Duplicate DISDI selected layer");
      if(!signature.isObject()||!SourceAcquisitionSupport.fingerprint(signature).equals(state.path("signatureSha256").asText())||
        !signature.path("sourceManifestSha256").equals(state.path("sourceManifestSha256"))||
        !signature.path("configurationSha256").equals(state.path("configurationSha256"))||
        signature.path("arcStepDegrees").asDouble()!=4||!signature.path("geometryPolicy").asText().equals("CONVERT_TO_LINEAR")||
        !signature.path("targetCrs").asText().equals("EPSG:4326")||!selected.equals(layers.keySet()))throw new IllegalArgumentException("DISDI preparation signature differs");
      if(!prepared.path("status").asText().equals("complete")||!prepared.path("rawSha256").asText().equals(state.path("sourceSha256").asText())||
        !SourceAcquisitionSupport.fingerprint(prepared.path("members")).equals(state.path("rawInventorySha256").asText())||
        prepared.path("members").size()!=state.path("rawMembers").asInt()||
        !org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.sha256(config).equals(state.path("configurationSha256").asText())||
        !org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.sha256(source).equals(state.path("sourceManifestSha256").asText()))throw new IllegalArgumentException("DISDI source receipt/inventory differs");
      for(var layer:state.path("layers")) {
        if(layer.path("features").asLong(-1)<0||layer.path("sourceFeatures").asLong(-2)!=layer.path("features").asLong()||
          !layer.path("fidPolicy").asText().equals("preserve-source-fids")||!layer.path("crs").asText().equals("EPSG:4326")||
          !layer.path("inputFields").isArray()||!layer.path("inputFields").equals(layer.path("outputFields")))throw new IllegalArgumentException("DISDI input/output conservation differs");
      }
      return data;
    }
    if(!layers.equals(Map.of("MirtaLocations",831L,"MirtaLocations_A",825L)))throw new IllegalArgumentException("Versioned DISDI adapter has incomplete source coverage");
    if(raw) {
      Path config=Path.of("config/disdi-source-preparation.json");var lock=new ObjectMapper().readTree(config.toFile());
      String configSha=org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.sha256(config);
      if(!lock.path("rawArchiveSha256").asText().equals(state.path("sourceSha256").asText())||
        !lock.path("gdalVersion").asText().equals(state.path("gdalVersion").asText())||
        lock.path("expectedMembers").asInt()!=state.path("rawMembers").asInt()||!configSha.equals(state.path("configurationSha256").asText()))throw new IllegalArgumentException("Raw DISDI source/runtime/member identity differs");
      var expected=new java.util.HashMap<String,com.fasterxml.jackson.databind.JsonNode>();
      for(var row:lock.path("layers"))expected.put(row.path("layer").asText(),row);
      for(var row:state.path("layers")) {
        var reference=expected.get(row.path("layer").asText());
        String comparison=row.path("comparison").asText("exact-wkb");
        if(reference==null)throw new IllegalArgumentException("Unknown raw DISDI layer fingerprint");
        String fingerprint=reference.path("fingerprintSha256").asText();
        if(comparison.equals("canonical-geometry")) {
          if(!fingerprint.equals(row.path("referenceFingerprintSha256").asText()) ||
            !row.path("actualFingerprintSha256").asText().matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Raw DISDI canonical comparison lacks its original ordered reference");
          fingerprint=reference.path("normalizedFingerprintSha256").asText();
          if(!fingerprint.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Raw DISDI canonical reference is absent");
        } else if(!comparison.equals("exact-wkb"))throw new IllegalArgumentException("Unknown raw DISDI fingerprint comparison");
        if(!fingerprint.equals(row.path("fingerprintSha256").asText()))throw new IllegalArgumentException("Raw DISDI ordered source fingerprint differs");
      }
      var mapper=new ObjectMapper().configure(com.fasterxml.jackson.databind.SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS,true);
      @SuppressWarnings("unchecked") var signature=mapper.treeToValue(state.path("signature"),Map.class);
      String signatureSha=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(signature)));
      if(!signatureSha.equals(state.path("signatureSha256").asText())||!configSha.equals(state.path("signature").path("configurationSha256").asText())||
        !state.path("sourceSha256").equals(state.path("signature").path("sourceSha256"))||!state.path("kind").equals(state.path("signature").path("kind")))throw new IllegalArgumentException("Raw DISDI preparation signature differs");
    }
    return data;
  }

  private static Map<String,Object> describe(String id, Path data, Path manifest) throws Exception {
    var result = new java.util.LinkedHashMap<String,Object>();
    var state = new ObjectMapper().readValue(manifest.toFile(), Map.class);
    result.put("id", id); result.put("path", data.toAbsolutePath().toString()); result.put("bytes", Files.size(data)); result.put("provenanceFile", manifest.toAbsolutePath().toString());
    result.put("provenanceSha256", java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(manifest))));
    for (String key : new String[]{"sha256", "rawSha256", "signature", "catalogSha256", "overtureRelease", "processingBounds", "rows"}) if (state.containsKey(key)) result.put(key, state.get(key));
    return result;
  }

  public static Path selectedSource(String id) throws Exception {
    Path manifest = Path.of("test-data/prepared/adapters", id, "selected.source.json");
    if (!Files.isRegularFile(manifest)) throw new IllegalArgumentException("Run scripts/prepare-vector-adapters.py for " + id);
    var report = new ObjectMapper().readValue(manifest.toFile(), Map.class);
    Path result = Path.of(report.get("path").toString());
    if (!"complete".equals(report.get("status")) || !Files.isRegularFile(result) || Files.size(result) != ((Number) report.get("bytes")).longValue()) throw new IllegalArgumentException("Selected adapter is not finalized: " + id);
    return result;
  }
}
