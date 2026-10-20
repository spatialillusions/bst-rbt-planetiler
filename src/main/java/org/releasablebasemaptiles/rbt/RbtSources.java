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

  public static List<Map<String,Object>> register(Planetiler builder, Set<String> enabled, Arguments args) throws Exception {
    var inputs = new java.util.ArrayList<Map<String,Object>>();
    if (enabled.stream().anyMatch(Set.of("us_military_installations_polygon", "us_military_installations_label")::contains)) {
      Path data = selectedSource("disdi"); builder.addGeoPackageSource("disdi", data, null); inputs.add(describe("disdi", data, Path.of("test-data/prepared/adapters/disdi/selected.source.json")));
    }
    if (enabled.contains("physical_labels")) {
      Path data = selectedSource("ne_physical_centerlines"); builder.addGeoPackageSource("physical_centerlines", data, null); inputs.add(describe("ne_physical_centerlines", data, Path.of("test-data/prepared/adapters/ne_physical_centerlines/selected.source.json")));
    }
    if (enabled.stream().anyMatch(Set.of("road_line", "builtup_polygon", "glacier_polygon", "ocean_polygon", "water_polygon", "place_labels", "utility_point")::contains)) {
      builder.addGeoPackageSource("natural_earth", selectedSource("natural_earth_10m"), null);
      inputs.add(describe("natural_earth_10m", selectedSource("natural_earth_10m"), Path.of("test-data/prepared/adapters/natural_earth_10m/selected.source.json")));
    }
    if (enabled.contains("ocean_polygon")) {
      Path data = preparedSource("osm_ocean"); builder.addShapefileSource("osm_ocean", data); inputs.add(describe("osm_ocean", data, Path.of("test-data/prepared/auxiliary/osm_ocean/prepared.json")));
    }
    if (enabled.contains("glacier_polygon")) {
      Path data = preparedSource("osm_icesheet"); builder.addShapefileSource("osm_icesheet", data); inputs.add(describe("osm_icesheet", data, Path.of("test-data/prepared/auxiliary/osm_icesheet/prepared.json")));
    }
    if (enabled.contains("place_labels")) inputs.add(describe("nga_geonames_populated_places", preparedSource("nga_geonames_populated_places"), Path.of("test-data/prepared/auxiliary/nga_geonames_populated_places/prepared.json")));
    if (enabled.contains("airport_label") || enabled.contains("heliport_point")) inputs.add(describe("ourairports_airports",preparedSource("ourairports_airports"),Path.of("test-data/prepared/auxiliary/ourairports_airports/prepared.json")));
    if (enabled.contains("airport_label")) inputs.add(describe("ourairports_runways",preparedSource("ourairports_runways"),Path.of("test-data/prepared/auxiliary/ourairports_runways/prepared.json")));
    if (enabled.contains("building_polygon")) {
      String region = args.getString("region", "Prepared regional source name", "stockholm");
      Path path = Path.of(args.getString("buildings_path", "Prepared building GeoParquet", "test-data/prepared/regions/" + region + "/overture-buildings.parquet"));
      Path manifest = path.resolveSibling("overture-buildings.source.json");
      if (!Files.isRegularFile(path) || !Files.isRegularFile(manifest) || !"complete".equals(new ObjectMapper().readValue(manifest.toFile(), Map.class).get("status"))) throw new IllegalArgumentException("Prepare bounded Overture sources first: " + path);
      builder.addParquetSource("overture", List.of(path));
      inputs.add(describe("overture_buildings", path, manifest));
    }
    return List.copyOf(inputs);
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
