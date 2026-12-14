package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.Profile;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmRelationInfo;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.releasablebasemaptiles.rbt.layers.RoadRules;
import org.releasablebasemaptiles.rbt.layers.DirectLayers;
import org.releasablebasemaptiles.rbt.layers.BuildingRules;
import org.releasablebasemaptiles.rbt.layers.RailLayers;
import org.releasablebasemaptiles.rbt.layers.LandcoverLayers;
import org.releasablebasemaptiles.rbt.layers.InfrastructureLayers;
import org.releasablebasemaptiles.rbt.layers.PlaceLayers;
import org.releasablebasemaptiles.rbt.layers.UtilityRules;

/** Development profile. Missing source enrichments/generalization are explicitly reported in metadata. */
public final class RbtProfile implements Profile {
  // Tippecanoe default simplification=1 at line_detail=12: one 4096-grid
  // unit, expressed in Planetiler's 256-pixel tile coordinates.
  public static final double SIMPLIFICATION_PIXELS=256d/4096;
  public static final Set<String> IMPLEMENTED = Set.of(
    "landcover_small_polygon", "bathymetry_polygon", "barrier_point", "barrier_line",
    "building_polygon", "builtup_polygon", "cemetery_label", "cemetery_polygon",
    "culvert_point", "energy_label", "energy_polygon", "ferry_line",
    "glacier_polygon", "grain_point", "grain_polygon", "inland_water_intermittent_polygon",
    "landcover_label", "landcover_polygon", "lock_label", "lock_line",
    "ocean_polygon", "park_polygon", "physical_labels", "pier_line",
    "pier_polygon", "pipeline_line", "place_labels", "poi_point",
    "port_label", "port_polygon", "power_station_label", "power_station_polygon",
    "powerline_line", "pumping_station_label", "pumping_station_polygon", "radar_label",
    "rail_line", "road_line", "road_polygon", "stadium_label",
    "stadium_polygon", "transportation_station_label", "transportation_station_polygon", "us_military_installations_label",
    "us_military_installations_polygon", "utility_point", "water_line", "water_polygon",
    "yard_label", "airport_polygon", "airport_label", "heliport_point", "runway_line",
    "dam_polygon", "dam_line", "dam_label", "hydrographic_label",
    "adm0_line", "adm0_label", "adm1_line", "adm1_label", "adm2_line", "adm2_label"
  );
  private final LayerContract contract;
  private final com.fasterxml.jackson.databind.JsonNode credits;
  private final com.onthegomap.planetiler.geo.PolygonIndex<Boolean> land = com.onthegomap.planetiler.geo.PolygonIndex.create();
  private final java.util.concurrent.ConcurrentLinkedQueue<org.locationtech.jts.geom.Geometry> pendingLand = new java.util.concurrent.ConcurrentLinkedQueue<>();
  private final OsmMappings mappings;
  private final Set<String> enabled;
  private PlaceLayers places = new PlaceLayers();
  private Map<String, String> ngaAffectedLayers = Map.of();
  private String pointOrder="tippecanoe";
  private int minimumOutputZoom=0,maximumOutputZoom=13;
  private GebcoBathymetryInputs gebcoInputs;
  void bindGebco(GebcoBathymetryInputs inputs) {if(gebcoInputs!=null)throw new IllegalStateException("GEBCO already bound");gebcoInputs=inputs;}
  public void verifyGebco() throws Exception {if(gebcoInputs!=null)gebcoInputs.recheck();}
  public Map<String,Object> gebcoProvenance() {return gebcoInputs==null?null:java.util.Collections.unmodifiableMap(gebcoInputs.provenance);}
  public Map<String,Object> gebcoDiagnostics() {return gebcoInputs==null?null:gebcoInputs.profile.diagnostics();}
  private int maximumTileRepairVertices=2_000_000;
  private int maximumLandcoverVertices=2_000_000;
  private int finishRenderThreads=1;
  public void setFinishRenderThreads(int threads) {if(threads<1||threads>64)throw new IllegalArgumentException("Finish render threads must be 1..64");finishRenderThreads=threads;}
  public void setOutputZoomRange(int minimum,int maximum) {
    if(minimum<0 || maximum>13 || minimum>maximum)throw new IllegalArgumentException("RBT output zoom range must be within 0..13");
    minimumOutputZoom=minimum;maximumOutputZoom=maximum;
  }
  public boolean visibleAtAnyOutputZoom(String id,Map<String,Object> attrs) {
    var layer=contract.layer(id);for(int z=minimumOutputZoom;z<=maximumOutputZoom;z++)if(layer.visible(attrs,z))return true;return false;
  }
  private String lineOrder="tippecanoe";
  public String lineOrder() { return lineOrder; }
  public void setLineOrder(String value) {
    if(!Set.of("tippecanoe","planetiler").contains(value))throw new IllegalArgumentException("Unknown line order: "+value);
    lineOrder=value;
  }
  public String pointOrder() { return pointOrder; }
  public void setPointOrder(String value) {
    if(!Set.of("tippecanoe","planetiler").contains(value))throw new IllegalArgumentException("Unknown point order: "+value);
    pointOrder=value;
  }
  private org.releasablebasemaptiles.rbt.geometry.SpatialStore geometryStore;
  private org.releasablebasemaptiles.rbt.geometry.DeferredWater deferredWater;
  private int landcoverNativeWorkers;
  void setLandcoverNativeWorkers(int workers) { landcoverNativeWorkers=workers; }
  private org.releasablebasemaptiles.rbt.geometry.DeferredCemeteries deferredCemeteries;
  private org.releasablebasemaptiles.rbt.geometry.DeferredPorts deferredPorts;
  private org.releasablebasemaptiles.rbt.geometry.DeferredIslands deferredIslands;
  private org.releasablebasemaptiles.rbt.geometry.DeferredAirports deferredAirports = new org.releasablebasemaptiles.rbt.geometry.DeferredAirports(null);
  private org.releasablebasemaptiles.rbt.geometry.DeferredDams deferredDams;
  private org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex damDependencyIndex;
  private org.releasablebasemaptiles.rbt.geometry.DeferredRivers deferredRivers;
  private org.releasablebasemaptiles.rbt.geometry.DeferredLandcover deferredLandcover;
  private Map<String,Object> deferredDiagnostics = Map.of();
  private com.onthegomap.planetiler.stats.Stats stats;
  private Map<Long, String> sourceExceptions = Map.of();
  private SourcePolygonPolicy sourcePolygonPolicy;
  public void setSourcePolygonPolicy(SourcePolygonPolicy policy) {sourcePolygonPolicy=policy;}
  public SourcePolygonPolicy sourcePolygonPolicy() {return sourcePolygonPolicy;}
  private final java.util.concurrent.ConcurrentLinkedQueue<Map<String,Object>> diagnosedSourceFailures = new java.util.concurrent.ConcurrentLinkedQueue<>();
  private final java.util.concurrent.atomic.LongAdder processingFailures = new java.util.concurrent.atomic.LongAdder();
  private final java.util.concurrent.ConcurrentLinkedQueue<Map<String, Object>> failureExamples = new java.util.concurrent.ConcurrentLinkedQueue<>();
  private final com.onthegomap.planetiler.geo.PolygonIndex<Boolean> usa = com.onthegomap.planetiler.geo.PolygonIndex.create();
  private final java.util.concurrent.ConcurrentLinkedQueue<org.locationtech.jts.geom.Geometry> pendingUsa = new java.util.concurrent.ConcurrentLinkedQueue<>();
  private record RoadRoute(long id, String network) implements OsmRelationInfo {}
  private org.locationtech.jts.geom.Geometry buildingSelectionBounds;
  private boolean buildingOwnedShard;
  public void setBuildingSelectionGeometry(org.locationtech.jts.geom.Geometry selection) {buildingSelectionBounds=selection;buildingOwnedShard=true;}
  private org.releasablebasemaptiles.rbt.geometry.NativeGeodesicArea nativeBuildingArea;
  private java.util.function.ToDoubleFunction<org.locationtech.jts.geom.Geometry> buildingAreaCalculator=BuildingRules::groundArea;
  public void enableNativeBuildingArea() throws Exception {
    if(nativeBuildingArea!=null)throw new IllegalStateException("Native building area is already initialized");
    nativeBuildingArea=new org.releasablebasemaptiles.rbt.geometry.NativeGeodesicArea();buildingAreaCalculator=nativeBuildingArea::area;
  }
  public void verifyNativeBuildingArea() throws Exception {if(nativeBuildingArea!=null)nativeBuildingArea.verifyUnchanged();}
  public Map<String,Object> nativeBuildingAreaProvenance(){return nativeBuildingArea==null?Map.of("mode","java"):nativeBuildingArea.provenance();}
  public void setBuildingSelectionBounds(org.locationtech.jts.geom.Envelope bounds) {
    buildingSelectionBounds=bounds==null?null:com.onthegomap.planetiler.geo.GeoUtils.JTS_FACTORY.toGeometry(bounds);
  }

  public RbtProfile(LayerContract contract, OsmMappings mappings, Set<String> enabled) {
    this.contract = contract; this.mappings = mappings; this.enabled = Set.copyOf(enabled);
    try { credits = new com.fasterxml.jackson.databind.ObjectMapper().readTree(java.nio.file.Path.of("config/source-credits.json").toFile()); }
    catch (java.io.IOException e) { throw new java.io.UncheckedIOException("Cannot read source credits",e); }
    for (String layer : enabled) {
      contract.layer(layer);
      if (!IMPLEMENTED.contains(layer)) throw new IllegalArgumentException("Layer is not implemented yet: " + layer);
    }
  }

  @Override public List<OsmRelationInfo> preprocessOsmRelation(OsmElement.Relation relation) {
    String network = relation.getString("network");
    var result = new java.util.ArrayList<OsmRelationInfo>();
    if (relation.hasTag("route", "road") && network != null && !network.isBlank() && !network.contains(":Historic")) result.add(new RoadRoute(relation.id(), network));
    if (enabled.contains("water_line")) {
      var water = mappings.relationMemberRow("waterway_relation",relation);
      if (water != null) result.add(new org.releasablebasemaptiles.rbt.geometry.DeferredRivers.River(relation.id(),nonempty(string(water,"name"))));
    }
    return result.isEmpty() ? null : result;
  }

  @Override public void processFeature(SourceFeature source, FeatureCollector features) {
    try { processFeatureInternal(source, features); }
    catch (RuntimeException e) {
      if(sourcePolygonPolicy!=null && sourcePolygonPolicy.accepts(source,e))return;
      if ("osm".equals(source.getSource()) && matchesDiagnosedSourceFailure(source.id(), e, sourceExceptions)) {
        diagnosedSourceFailures.add(Map.of("source", "osm", "id", source.id(), "error", e.toString(), "diagnosis", sourceExceptions.get(source.id())));
        return;
      }
      processingFailures.increment();
      if (failureExamples.size() < 100) failureExamples.add(Map.of("source", source.getSource(), "id", source.id(), "error", e.toString()));
      throw e;
    }
  }

  public long processingFailures() { return processingFailures.sum()+(gebcoInputs==null?0:gebcoInputs.profile.processingFailures.sum()); }
  public void setSourceExceptions(Map<Long,String> exceptions) { sourceExceptions = Map.copyOf(exceptions); }
  public List<Map<String,Object>> diagnosedSourceFailures() { return List.copyOf(diagnosedSourceFailures); }
  public static boolean matchesDiagnosedSourceFailure(long id, Throwable error, Map<Long,String> exceptions) {
    String expected = exceptions.get(id);
    if (expected == null) return false;
    for (Throwable cause = error; cause != null; cause = cause.getCause()) {
      if (cause instanceof com.onthegomap.planetiler.geo.GeometryException && cause.getMessage() != null && cause.getMessage().contains(expected)) return true;
    }
    return false;
  }
  public void setPlaces(PlaceLayers places) { this.places = places; }
  void setNgaAffectedLayers(Map<String, String> affectedLayers) {
    ngaAffectedLayers = java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(affectedLayers));
  }
  public void closeLookups() throws Exception { try {places.close();} finally {try {if(nativeBuildingArea!=null)nativeBuildingArea.close();} finally {try {if(damDependencyIndex!=null)damDependencyIndex.close();} finally {try{if(sourcePolygonPolicy!=null)sourcePolygonPolicy.close();}finally{if(gebcoInputs!=null)gebcoInputs.close();}}}} }
  public void setStats(com.onthegomap.planetiler.stats.Stats stats) { this.stats = stats; }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices) throws Exception {
    enableGeometryJoins(path,maxRecords,maxClusterVertices,false);
  }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices, boolean landcoverCellPartition) throws Exception {
    enableGeometryJoins(path,maxRecords,maxClusterVertices,landcoverCellPartition,"jts");
  }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices, boolean landcoverCellPartition, String landcoverUnion) throws Exception {
    enableGeometryJoins(path,maxRecords,maxClusterVertices,landcoverCellPartition,landcoverUnion,1);
  }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices, boolean landcoverCellPartition, String landcoverUnion, int waterUnionThreads) throws Exception {
    enableGeometryJoins(path,maxRecords,maxClusterVertices,landcoverCellPartition,landcoverUnion,waterUnionThreads,1);
  }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices, boolean landcoverCellPartition, String landcoverUnion, int waterUnionThreads,int joinThreads) throws Exception {
    enableGeometryJoins(path,maxRecords,maxClusterVertices,landcoverCellPartition,landcoverUnion,waterUnionThreads,joinThreads,waterUnionThreads);
  }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices, boolean landcoverCellPartition, String landcoverUnion, int waterUnionThreads,int joinThreads,int waterConnectivityThreads) throws Exception {
    enableGeometryJoins(path,maxRecords,maxClusterVertices,maxClusterVertices,landcoverCellPartition,landcoverUnion,waterUnionThreads,joinThreads,waterConnectivityThreads);
  }
  public void enableGeometryJoins(java.nio.file.Path path, int maxRecords, int maxClusterVertices, int maxLandcoverClusterVertices, boolean landcoverCellPartition, String landcoverUnion, int waterUnionThreads,int joinThreads,int waterConnectivityThreads) throws Exception {
    if (waterConnectivityThreads < 1 || waterConnectivityThreads > 64) throw new IllegalArgumentException("Water connectivity threads must be 1..64");
    if (waterUnionThreads < 1 || waterUnionThreads > 64) throw new IllegalArgumentException("Water union threads must be 1..64");
    if (joinThreads < 1 || joinThreads > 64) throw new IllegalArgumentException("Join threads must be 1..64");
    if (!Set.of("jts","geos").contains(landcoverUnion) || landcoverCellPartition && landcoverUnion.equals("geos")) throw new IllegalArgumentException("Select JTS with optional partition, or whole-group GEOS");
    maximumTileRepairVertices=maxClusterVertices;
    maximumLandcoverVertices=maxLandcoverClusterVertices;
    if (enabled.stream().anyMatch(Set.of("water_polygon", "water_line", "landcover_polygon", "cemetery_polygon", "cemetery_label", "port_polygon", "port_label", "place_labels", "airport_label", "heliport_point", "dam_polygon", "dam_line", "dam_label")::contains)) {
      geometryStore = new org.releasablebasemaptiles.rbt.geometry.SpatialStore(path);
      if (enabled.contains("water_polygon")) deferredWater = new org.releasablebasemaptiles.rbt.geometry.DeferredWater(geometryStore, maxRecords, maxClusterVertices, waterUnionThreads, waterConnectivityThreads);
      if (enabled.contains("cemetery_polygon") || enabled.contains("cemetery_label")) deferredCemeteries = new org.releasablebasemaptiles.rbt.geometry.DeferredCemeteries(geometryStore,joinThreads);
      if (enabled.contains("port_polygon") || enabled.contains("port_label")) deferredPorts = new org.releasablebasemaptiles.rbt.geometry.DeferredPorts(geometryStore,joinThreads);
      if (enabled.contains("place_labels")) deferredIslands = new org.releasablebasemaptiles.rbt.geometry.DeferredIslands(geometryStore,joinThreads);
      if(enabled.contains("airport_label") || enabled.contains("heliport_point"))deferredAirports = new org.releasablebasemaptiles.rbt.geometry.DeferredAirports(geometryStore,joinThreads);
      if (enabled.stream().anyMatch(Set.of("dam_polygon", "dam_line", "dam_label")::contains)) deferredDams = new org.releasablebasemaptiles.rbt.geometry.DeferredDams(geometryStore,joinThreads);
      if (enabled.contains("water_line")) deferredRivers = new org.releasablebasemaptiles.rbt.geometry.DeferredRivers(geometryStore,maxClusterVertices,joinThreads);
      if (enabled.contains("landcover_polygon")) deferredLandcover = new org.releasablebasemaptiles.rbt.geometry.DeferredLandcover(geometryStore,maxRecords,maxLandcoverClusterVertices,landcoverCellPartition,landcoverUnion,joinThreads);
    }
  }
  public Map<String,Object> deferredDiagnostics() { return deferredDiagnostics; }
  public void setAirportData(org.releasablebasemaptiles.rbt.sources.AirportData data, org.releasablebasemaptiles.rbt.layers.AirportRules rules, int maxMatches) { deferredAirports.setData(data,rules,maxMatches); }
  public void setDamDependencyBudget(long maximumRecords) { if (deferredDams != null) deferredDams.setMaximumRecords(maximumRecords); }
  public void setDamDependencyIndex(org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex value) { if(deferredDams==null)throw new IllegalStateException("Dam layers must be enabled before context selection");deferredDams.setDependencyIndex(value);damDependencyIndex=value; }
  public void verifyDamDependencyIndex() throws Exception { if(damDependencyIndex!=null)damDependencyIndex.verifyUnchanged(); }
  public List<Map<String, Object>> failureExamples() { return List.copyOf(failureExamples); }

  private void processFeatureInternal(SourceFeature source, FeatureCollector features) {
    if (!source.getSource().equals("osm")) { processAuxiliary(source, features); return; }
    // Every OSM point output/dependency requires a mapped tag. Most planet
    // nodes only supply way coordinates; avoid filtering/calling every layer
    // for them. The SDK still stores all their locations in its first pass.
    if (source.isPoint() && source.tags().isEmpty()) return;
    source = mappings.prepare(source);
    DirectLayers.process(source, features, mappings, enabled, this::emit);
    RailLayers.process(source, features, mappings, enabled, this::emit);
    LandcoverLayers.process(source, features, mappings, enabled, this::emitGeometry,deferredLandcover);
    InfrastructureLayers.process(source, features, mappings, enabled, this::emit);
    if (enabled.contains("place_labels")) places.process(source, features, mappings, this::emit);
    if (deferredIslands != null) deferredIslands.process(source, features, mappings, this);
    deferredAirports.process(source, features, mappings, enabled, this);
    if (deferredDams != null) deferredDams.process(source,mappings);
    if (deferredRivers != null) deferredRivers.process(source,mappings);
    if (enabled.contains("utility_point")) for (String table : new String[]{"utility_point", "building_polygon"}) {
      // Building geometry is only needed for the SQL's selected man_made values.
      // Avoid assembling and calculating areas for every ordinary planet building.
      if (table.equals("building_polygon") && !UtilityRules.buildingEligible(source.tags())) continue;
      var utilityRow = mappings.row(table, source);
      if (utilityRow == null) continue;
      boolean onLand = false;
      if (table.equals("utility_point") && "wind".equals(string(utilityRow, "generator_source"))) {
        try { onLand = !land.getIntersecting(source.latLonGeometry()).isEmpty(); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Wind shore lookup failed", e); }
      }
      var attrs = UtilityRules.attributes(utilityRow, source.tags(), table.equals("building_polygon"), onLand);
      if (attrs != null) emit("utility_point", source, features, attrs);
    }
    Map<String, Object> row;
    if (deferredPorts != null && (row = mappings.row("builtup_area", source)) != null && (Set.of("port", "harbour").contains(string(row, "subclass")) || "industrial".equals(string(row, "subclass")) && "port".equals(string(row, "industrial")))) {
      var attrs = new LinkedHashMap<String,Object>(); put(attrs, "name", Values.name(row)); put(attrs, "class", row.get("class")); put(attrs, "subclass", row.get("subclass"));
      for (String field : new String[]{"industrial", "port", "cargo", "access", "port_type"}) put(attrs, field, nonempty(string(row, field)));
      attrs.put("area", (float) OsmMappings.projectedArea(source)); deferredPorts.add(source, attrs);
    }
    if (deferredCemeteries != null && (row = mappings.rowWithoutArea("landuse_polygon", source)) != null) {
      if (org.releasablebasemaptiles.rbt.layers.CemeteryRules.eligible(string(row,"subclass"))) {
        var attrs = new LinkedHashMap<String,Object>(); put(attrs, "name", Values.name(row));
        put(attrs, "class", nonempty(string(row, "class"))); put(attrs, "subclass", nonempty(string(row, "subclass")));
        for (String field : new String[]{"religion", "denomination", "cemetery"}) put(attrs, field, nonempty(string(source.tags(), field)));
        attrs.put("area", (float) OsmMappings.projectedArea(source)); deferredCemeteries.add(source, attrs);
      }
    }
    if (enabled.contains("road_line") && (row = mappings.row("highway_linestring", source)) != null) {
      String network = source.relationInfo(RoadRoute.class).stream().map(r -> r.relation())
        .min(Comparator.comparingInt((RoadRoute r) -> RoadRules.networkPriority(r.network())).thenComparingLong(RoadRoute::id)).map(RoadRoute::network).orElse(null);
      boolean inUsa = false;
      if (trimmed(string(row, "ref")) != null && Set.of("motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link").contains(string(row, "subclass"))) {
        try { inUsa = !usa.getIntersecting(source.latLonGeometry()).isEmpty(); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Road country lookup failed", e); }
      }
      Map<String, Object> result = RoadRules.line(row, source.tags(), network, inUsa);
      if (result != null) emit("road_line", source, features, result);
    }
    if (enabled.contains("road_polygon") && (row = mappings.row("highway_polygon", source)) != null) {
      String kind = string(row, "class"), subclass = string(row, "subclass");
      if (kind.equals("public_transport") && subclass.equals("platform") || kind.equals("highway") && Set.of("pedestrian", "footway", "steps", "path", "cycleway", "bridleway", "corridor").contains(subclass)) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("subclass", kind.equals("public_transport") ? "platform" : subclass);
        attrs.put("area", (float) OsmMappings.projectedArea(source)); put(attrs, "name", Values.name(row));
        emit("road_polygon", source, features, attrs);
      }
    }
    if ((enabled.contains("water_polygon") || enabled.contains("inland_water_intermittent_polygon")) && (row = mappings.row("water_polygon", source)) != null) {
      boolean intermittent = bool(row, "intermittent") || Set.of("intermittent", "seasonal", "drystream").contains(string(row, "subclass"));
      String mapped = classifyWater(string(row, "subclass"));
      if (intermittent || enabled.contains("water_polygon") && org.releasablebasemaptiles.rbt.layers.WaterRules.permanent(mapped)) {
        try {
          var latLon = com.onthegomap.planetiler.geo.GeoUtils.worldToLatLonCoords(source.polygon());
          var valid = org.locationtech.jts.geom.util.GeometryFixer.fix(latLon);
          var simplified = org.locationtech.jts.simplify.TopologyPreservingSimplifier.simplify(valid, 0.000001);
          if (intermittent) emitGeometry("inland_water_intermittent_polygon", source, features, Map.of("z_level", intermittentLevel(latLon)), com.onthegomap.planetiler.geo.GeoUtils.latLonToWorldCoords(simplified));
          else {
            String waterTag = nonempty(string(source.tags(), "water"));
            String type = waterTag == null ? mapped : classifyWater(waterTag);
            int z = org.releasablebasemaptiles.rbt.layers.WaterRules.minimumZoom(BuildingRules.sphericalArea(simplified), type);
            if (deferredWater != null) deferredWater.add(source.id(), simplified, z);
            else emitGeometry("water_polygon", source, features, Map.of("subclass", "water", "z_level", z, "capped", false), com.onthegomap.planetiler.geo.GeoUtils.latLonToWorldCoords(simplified));
          }
        } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read source water polygon", e); }
      }
    }
    if (enabled.contains("water_line") && (row = mappings.row("waterway_linestring", source)) != null) {
      if (!org.releasablebasemaptiles.rbt.layers.WaterRules.lineEligible(string(row,"subclass"))) return;
      String type = classifyWater(string(row, "subclass"));
      double length = OsmMappings.projectedLength(source);
      int z = type.equals("river") || type.equals("canal") ? 10 : type.equals("stream") && length >= 10000 ? 11 : Set.of("stream", "drain", "ditch", "creek").contains(type) ? 12 : 13;
      Map<String, Object> attrs = new LinkedHashMap<>();
      attrs.put("subclass", type); attrs.put("z_level", z);
      put(attrs, "name", nonempty(string(row, "name")));
      put(attrs, "intermittent", bool(row, "is_intermittent") ? true : null);
      put(attrs, "brunnel", bool(row, "is_bridge") ? "bridge" : bool(row, "is_tunnel") ? "tunnel" : null);
      put(attrs, "culvert", "culvert".equals(string(row, "tunnel_type")) ? true : null);
      emit("water_line", source, features, attrs);
    }
  }

  public static int intermittentLevel(org.locationtech.jts.geom.Geometry latLon) {
    double area=BuildingRules.sphericalArea(latLon);
    for(int z=5;z<=7;z++)if(area>=Math.pow(LandcoverLayers.resolution(z),2))return z;
    return 8;
  }

  private void processAuxiliary(SourceFeature source, FeatureCollector features) {
    if(source.getSource().startsWith("gebco_bathymetry_z")) {
      if(gebcoInputs==null)throw new IllegalArgumentException("Unbound GEBCO source");
      gebcoInputs.profile.processFeature(source,features);return;
    }
    if (source.getSource().equals("overture")) {
      Map<String, Object> attrs = BuildingRules.attributes(source,buildingSelectionBounds,buildingAreaCalculator);
      if (attrs != null) emit("building_polygon", source, features, attrs);
      return;
    }
    Map<String, Object> row = new LinkedHashMap<>();
    source.tags().forEach((key, value) -> { if (value != null) row.put(key.toLowerCase(Locale.ROOT), value); });
    String layer = source.getSourceLayer() == null ? "" : source.getSourceLayer().toLowerCase(Locale.ROOT);
    if (source.getSource().startsWith("abt220_")) { emit(source.getSource().substring(7),source,features,row); return; }
    if (source.getSource().startsWith("admin_")) { emit(source.getSource().substring(6),source,features,row); return; }
    if (source.getSource().equals("hydrographic")) { emit("hydrographic_label",source,features,row); return; }
    if (source.getSource().equals("physical_centerlines")) {
      if (nonempty(string(row, "name")) != null) {
        var attrs = InfrastructureLayers.normal(row); put(attrs, "name", Values.name(row)); emit("physical_labels", source, features, attrs);
      }
      return;
    }
    if (source.getSource().equals("disdi")) {
      if (layer.equals("mirtalocations_a")) {
        var attrs = new LinkedHashMap<String, Object>(); attrs.put("area", (float) OsmMappings.projectedArea(source));
        for (String[] field : new String[][]{{"sitereportingcomponent", "component"}, {"countryname", "country"}, {"isjointbase", "jointbase"}, {"siteoperationalstatus", "operstatus"}, {"sitename", "sitename"}, {"statenamecode", "state"}}) put(attrs, field[1], nonempty(string(row, field[0])));
        emit("us_military_installations_polygon", source, features, attrs); emit("us_military_installations_label", source, features, attrs);
      }
      return;
    }
    if (source.getSource().equals("natural_earth")) {
      if (enabled.contains("utility_point") && layer.equals("ne_10m_land")) {
        try { pendingLand.add(org.locationtech.jts.geom.util.GeometryFixer.fix(source.latLonGeometry())); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Land polygon read failed", e); }
      }
      if (layer.equals("ne_10m_geography_regions_polys") && "Island group".equals(string(row, "featurecla")) && nonempty(string(row, "name")) != null) {
        var attrs = new LinkedHashMap<String,Object>(); put(attrs, "name", Values.name(row)); attrs.put("class", "island_group");
        attrs.put("rank", ((Number) row.get("scalerank")).intValue() + 1); emit("place_labels", source, features, attrs);
      }
      if (layer.equals("ne_10m_admin_0_countries") && "USA".equals(string(row, "iso_a3"))) {
        try { pendingUsa.add(org.locationtech.jts.geom.util.GeometryFixer.fix(source.latLonGeometry())); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("USA polygon read failed", e); }
      }

      if (layer.equals("ne_50m_ocean")) emit("ocean_polygon", source, features, Map.of("subclass", "ocean", "z_level", 0));
      if (layer.equals("ne_50m_lakes")) emit("water_polygon", source, features, Map.of("subclass", "lake", "z_level", 1, "capped", false));
      if (Set.of("ne_10m_antarctic_ice_shelves_polys", "ne_10m_glaciated_areas").contains(layer)) {
        Map<String, Object> attrs = new LinkedHashMap<>(Map.of("source", "ne")); put(attrs, "name", nonempty(string(row, "name")));
        emit("glacier_polygon", source, features, attrs);
      }
    } else if (source.getSource().equals("osm_ocean")) {
      emit("ocean_polygon", source, features, Map.of("subclass", "ocean", "z_level", 1));
    } else if (source.getSource().equals("osm_icesheet")) {
      emit("glacier_polygon", source, features, Map.of("source", "osm", "name", "antarctica_icesheet"));
    }
  }

  @Override public void finish(String sourceName, FeatureCollector.Factory collectors, java.util.function.Consumer<FeatureCollector.Feature> next) {
    if(sourceName.equals("osm")&&sourcePolygonPolicy!=null) {
      long unclassified=com.onthegomap.planetiler.RbtMultipolygonAudit.snapshot().stream().filter(row->!sourcePolygonPolicy.acceptsPartial(row)).count();
      sourcePolygonPolicy.checkpoint(processingFailures(),stats==null?Map.of():SdkGeometryLosses.from(stats.dataErrors(),sourcePolygonPolicy.classifiedSdkLosses()),unclassified);
    }
    if (sourceName.equals("natural_earth")) {
      for (var polygon : pendingUsa) usa.put(polygon, true);
      pendingUsa.clear();
      for (var polygon : pendingLand) land.put(polygon, true);
      pendingLand.clear();
    }
    if (sourceName.equals("disdi") && enabled.contains("us_military_installations_label")) {
      var point = com.onthegomap.planetiler.reader.SimpleFeature.fromLatLonGeometry(com.onthegomap.planetiler.geo.GeoUtils.JTS_FACTORY.createPoint(new org.locationtech.jts.geom.Coordinate(-75.16, 19.9175)));
      var features = collectors.get(point);
      emit("us_military_installations_label", point, features, Map.of("area", 116500000f, "country", "Cuba", "sitename", "US Naval Base Guantanamo Bay"));
      for (var feature : features) next.accept(feature);
    }
    if (sourceName.equals("osm") && geometryStore != null) {
      var stage = stats == null ? null : stats.startStage("rbt_joins");
      var renderDirectory=geometryStore.path.toAbsolutePath().resolveSibling(geometryStore.path.getFileName()+".finish-render");
      if(!renderDirectory.startsWith(java.nio.file.Path.of("test-output").toAbsolutePath().normalize()))renderDirectory=java.nio.file.Path.of("test-output/finish-render",java.util.UUID.randomUUID().toString());
      try(var rendering=new org.releasablebasemaptiles.rbt.geometry.ParallelFinishRenderer(next,finishRenderThreads,2L*maximumTileRepairVertices,renderDirectory)) {
        var diagnostics = new LinkedHashMap<String,Object>();
        deferredDiagnostics = diagnostics;
        if (deferredWater != null) diagnostics.put("water", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("water",()->deferredWater.finish(this, collectors, rendering)));
        if (deferredCemeteries != null) diagnostics.put("cemeteries", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("cemeteries",()->deferredCemeteries.finish(this, collectors, rendering)));
        if (deferredPorts != null) diagnostics.put("ports", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("ports",()->deferredPorts.finish(this, collectors, rendering)));
        if (deferredIslands != null) diagnostics.put("islands", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("islands",()->deferredIslands.finish(this, collectors, rendering)));
        if (enabled.contains("airport_label") || enabled.contains("heliport_point")) diagnostics.put("airports", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("airports",()->deferredAirports.finish(this, enabled, collectors, rendering)));
        if (deferredDams != null) diagnostics.put("dams", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("dams",()->deferredDams.finish(this,enabled,collectors,rendering)));
        if (deferredRivers != null) diagnostics.put("rivers", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("rivers",()->deferredRivers.finish(this,collectors,rendering)));
        if (deferredLandcover != null) {
          if (landcoverNativeWorkers>0) {
            rendering.flushPending();
            org.releasablebasemaptiles.rbt.geometry.LandcoverSourceRepair.startLandcoverPhase(landcoverNativeWorkers);
          }
          diagnostics.put("landcover", org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("landcover",()->deferredLandcover.finish(this,collectors,rendering)));
        }
        org.releasablebasemaptiles.rbt.geometry.PerformanceTrace.measure("render-drain",()->{rendering.drain();return null;});diagnostics.put("finishRendering",rendering.diagnostics());
        diagnostics.put("databaseBytes", java.nio.file.Files.size(geometryStore.path));
        diagnostics.put("database",geometryStore.path.toAbsolutePath().toString());
        deferredDiagnostics = diagnostics;
      }
      catch (Exception e) {
        processingFailures.increment(); failureExamples.add(Map.of("source", "osm_finish", "id", -1, "error", e.toString()));
        throw new IllegalStateException("Deferred geometry generation failed", e);
      } finally {
        if (stage != null) stage.stop();
        try { geometryStore.close(); }
        catch (Exception e) { processingFailures.increment(); throw new IllegalStateException("Cannot close geometry store", e); }
      }
    }
  }

  public void emit(String id, SourceFeature source, FeatureCollector features, Map<String, Object> attrs) {
    emitGeometry(id, source, features, attrs, null);
  }

  public void emitGeometry(String id, SourceFeature source, FeatureCollector features, Map<String, Object> attrs, org.locationtech.jts.geom.Geometry worldGeometry) {
    if (!enabled.contains(id)) return;
    LayerContract.Layer layer = contract.layer(id);
    if (worldGeometry == null && layer.geometry().equals("point") && !source.isPoint()) worldGeometry = RbtGeometry.pointOnSurface(source);
    Map<String, Object> encoded = new LinkedHashMap<>();
    for (var field : layer.attributes().entrySet()) {
      Object value = attrs.get(field.getKey());
      if (value == null) continue;
      Object typed = switch (field.getValue()) {
        case "string" -> Values.tileString(value);
        case "bool", "boolean" -> value instanceof Boolean ? value : OsmMappings.truth(value);
        case "int", "integer" -> Values.tileInteger(value);
        case "float", "double" -> value instanceof Number n ? n.doubleValue() : Double.parseDouble(value.toString());
        default -> throw new IllegalArgumentException("Unknown contract type " + field.getValue());
      };
      encoded.put(field.getKey(), typed);
    }
    boolean nativeMilitaryLabels=org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.enabled(id);
    if(nativeMilitaryLabels&&encoded.containsKey("area"))encoded.put("area",org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.area(attrs.get("area")));
    for (int start = Math.max(layer.minzoom(),minimumOutputZoom); start <= Math.min(layer.maxzoom(),maximumOutputZoom); start++) {
      if (!layer.visible(encoded, start)) continue;
      int end = start;
      while (end < Math.min(layer.maxzoom(),maximumOutputZoom) && layer.visible(encoded, end + 1)) end++;
      FeatureCollector.Feature feature = worldGeometry != null ? features.geometry(id, worldGeometry) : switch (layer.geometry()) {
        case "polygon" -> features.polygon(id);
        case "linestring" -> features.line(id);
        case "point" -> source.isPoint() ? features.point(id) : features.pointOnSurface(id);
        default -> throw new IllegalArgumentException("Unsupported geometry " + layer.geometry());
      };
      boolean preserveMaximumDetail=java.util.Arrays.asList(layer.tileFlags().split("\\s+")).contains("--simplify-only-low-zooms");
      // Reuse the internal feature-ID slot to retain the whole-line index through
      // clipping. Strip it before encoding; RBT output IDs remain zero.
      long orderingKey=lineOrder.equals("tippecanoe") && layer.geometry().equals("linestring") ? org.releasablebasemaptiles.rbt.geometry.LineOrder.fromWorldGeometry(feature.getGeometry()) : 0;
      if(org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.usesImportOrder(id)) {
        boolean hilbertOrder = java.util.Arrays.asList(layer.tileFlags().split("\\s+")).contains("--hilbert");
        orderingKey = org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.enabled(id)
          ? org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.orderingId(
            org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.originalGeometry(source), hilbertOrder)
          : org.releasablebasemaptiles.rbt.geometry.TippecanoePolygonImport.orderingId(feature.getGeometry(), hilbertOrder);
      }
      if(pointOrder.equals("tippecanoe")&&layer.geometry().equals("point")&&org.releasablebasemaptiles.rbt.geometry.TippecanoePointGrid.enabled(id))
        orderingKey=org.releasablebasemaptiles.rbt.geometry.TippecanoePointGrid.orderingId(feature.getGeometry());
      feature.setId(orderingKey).setZoomRange(start, end).setBufferPixels(5)
        .setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0).setPixelTolerance(SIMPLIFICATION_PIXELS)
        .setPixelToleranceAtMaxZoom(preserveMaximumDetail && maximumOutputZoom==Math.min(layer.maxzoom(),13)?0:SIMPLIFICATION_PIXELS)
        // SDK render_maxzoom defaults to 14 even with maxzoom=13. Apply the
        // layer's actual RBT maximum explicitly rather than relying on that default.
        .setPixelToleranceOverrides(z -> preserveMaximumDetail && z==Math.min(layer.maxzoom(),13)?0:SIMPLIFICATION_PIXELS);
      // Preserve identical shared land-cover boundaries; no independent polygon simplification.
      if(id.equals("landcover_small_polygon"))feature.setPixelTolerance(0).setPixelToleranceAtMaxZoom(0).setPixelToleranceOverrides(z -> 0);
      encoded.forEach(feature::setAttr);
      // Original unindexed FGB keeps the source's natural increasing FID order.
      // The sourceless Guantanamo UNION ALL exception follows all installations.
      if(nativeMilitaryLabels)org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.metadata(feature.getGeometry(),"disdi".equals(source.getSource())?source.id():Long.MAX_VALUE).forEach(feature::setAttr);
      start = end;
    }
  }

  public static String classifyWater(String value) { return org.releasablebasemaptiles.rbt.layers.WaterRules.classify(value); }

  @Override public Map<String,List<com.onthegomap.planetiler.VectorTile.Feature>> postProcessTileFeatures(com.onthegomap.planetiler.geo.TileCoord tile,Map<String,List<com.onthegomap.planetiler.VectorTile.Feature>> layers) {
    if(gebcoInputs!=null)layers=gebcoInputs.profile.postProcessTileFeatures(tile,layers);
    var overviewLandcover=layers.get(OverviewLandcoverGrid.LAYER);
    if(tile.z()<=4 && overviewLandcover!=null && !overviewLandcover.isEmpty()) {
      layers=new java.util.TreeMap<>(layers);
      layers.put(OverviewLandcoverGrid.LAYER,OverviewLandcoverGrid.apply(tile,overviewLandcover));
    }
    if(!pointOrder.equals("tippecanoe") && !lineOrder.equals("tippecanoe") && !org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.enabled("us_military_installations_label"))return layers;
    try {
      var result=new java.util.TreeMap<>(layers);
      for(var entry:layers.entrySet()) {
        String geometry=contract.layer(entry.getKey()).geometry();
        if(geometry.equals("point")) {
          if(org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.enabled(entry.getKey()))result.put(entry.getKey(),pointOrder.equals("tippecanoe")?
            org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.sortAndFilter(entry.getValue(),tile):
            org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.filter(entry.getValue(),tile));
          else if(pointOrder.equals("tippecanoe"))result.put(entry.getKey(),org.releasablebasemaptiles.rbt.geometry.PointOrder.sort(entry.getValue(),tile));
        }
        if(geometry.equals("linestring") && lineOrder.equals("tippecanoe"))result.put(entry.getKey(),org.releasablebasemaptiles.rbt.geometry.LineOrder.sort(entry.getValue()));
      }
      return result;
    } catch(RuntimeException e) {
      processingFailures.increment();if(failureExamples.size()<100)failureExamples.add(Map.of("source","feature_order","id",-1,"error",e.toString()));throw e;
    }
  }

  @Override public List<com.onthegomap.planetiler.VectorTile.Feature> postProcessLayerFeatures(String id, int zoom, List<com.onthegomap.planetiler.VectorTile.Feature> features) {
    if(id.equals("bathymetry_polygon")&&gebcoInputs!=null)return gebcoInputs.profile.postProcessLayerFeatures(id,zoom,features);
    var definition = contract.layer(id);
    int vertices = id.equals("landcover_polygon") ? maximumLandcoverVertices : maximumTileRepairVertices;
    if(org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.enabled(id,zoom)) {
      try {
        var measuredStats=stats==null?com.onthegomap.planetiler.stats.Stats.inMemory():stats;
        var reduced=org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.process(features,zoom,measuredStats,vertices,SIMPLIFICATION_PIXELS);
        return id.equals("landcover_polygon")||id.equals("us_military_installations_polygon") ? org.releasablebasemaptiles.rbt.geometry.PolygonCoalescer.coalesce(reduced,zoom,measuredStats,vertices) : reduced;
      }
      catch(Exception error) { processingFailures.increment(); if(failureExamples.size()<100)failureExamples.add(Map.of("source","tiny_polygon:"+id,"id",-1,"error",error.toString()));throw new IllegalStateException("Raw polygon tile processing failed",error); }
    }
    if(lineOrder.equals("tippecanoe") && definition.geometry().equals("linestring"))return features.stream().map(f->f.copyWithIdAndGeometry(0,f.geometry())).toList();
    if (definition.geometry().equals("polygon") && java.util.Arrays.asList(definition.tileFlags().split("\\s+")).contains("--coalesce")) {
      try { return org.releasablebasemaptiles.rbt.geometry.PolygonCoalescer.coalesce(features,zoom,stats==null?com.onthegomap.planetiler.stats.Stats.inMemory():stats,vertices); }
      catch (RuntimeException e) {
        processingFailures.increment(); if (failureExamples.size() < 100) failureExamples.add(Map.of("source", "postprocess:" + id, "id", -1, "error", e.toString()));
        throw e;
      }
    }
    if (id.equals("power_station_polygon")) {
      return org.releasablebasemaptiles.rbt.geometry.TilePolygonRecovery.recoverInvalidOnOutputGrid(
        features, zoom, stats == null ? com.onthegomap.planetiler.stats.Stats.inMemory() : stats);
    }
    return features;
  }

  @Override public String name() { return "Planetiler RBT development candidate"; }
  @Override public String version() { return "0.1.0"; }
  @Override public String attribution() { return credits.path("attribution").asText()+(gebcoInputs==null?"":" <a href='https://www.gebco.net/data-products-gridded-bathymetry-data/gebco2026-grid'>GEBCO Compilation Group (2026) GEBCO 2026 Grid</a> (DOI: 10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa)"); }
  @Override public Map<String, String> extraArchiveMetadata() {
    var metadata=new LinkedHashMap<>(Map.of("rbt:status", "partial-development", "rbt:implemented_layers", String.join(",", enabled.stream().sorted().toList()),
      "rbt:tag_compatibility", mappings.compatibility(),
      "rbt:node_coordinates",System.getProperty("rbt.node_coordinates","planetiler"),
      "rbt:point_order",pointOrder,
      "rbt:line_order",lineOrder,
      "rbt:pixel_tolerance",Double.toString(SIMPLIFICATION_PIXELS),
      "license", credits.path("license").toString(),
      "rbt:known_gaps", "Remaining normalization, dissolve/repair/seam parity, global source ranks, source snapshot drift safeguards, dam dependency partitioning, complete Overture preparation, numerical LSIB audit parity, measured planet capacity, and regional/global acceptance pending",
      "rbt:upstream_revision", "9f1f2a3e90176be19f5b8acc398a1123bb140654"));
    metadata.put("rbt:abt_version","2.2.0");
    if(enabled.contains(OverviewLandcoverGrid.LAYER))metadata.put("rbt:overview_landcover_grid_mvt",OverviewLandcoverGrid.POLICY);
    metadata.put("rbt:schema_version","2.1.0");
    metadata.put("rbt:polygon_repair_order",Boolean.getBoolean("rbt.canonical_polygon_repair")?"canonical":"planetiler");
    if ("imposm".equals(System.getProperty("rbt.point_placement", "planetiler"))) metadata.put("rbt:point_placement", "imposm");
    metadata.put("rbt:building_owned_shard",Boolean.toString(buildingOwnedShard));
    if (!ngaAffectedLayers.isEmpty()) {
      metadata.put("rbt:status", "partial-nga-outage");
      metadata.put("rbt:nga_affected_layers", new com.fasterxml.jackson.databind.ObjectMapper().valueToTree(ngaAffectedLayers).toString());
    }
    if(gebcoInputs!=null) {
      var licenses=credits.path("license").deepCopy();
      if(licenses instanceof com.fasterxml.jackson.databind.node.ArrayNode list)list.addObject().put("name","GEBCO Compilation Group (2026) GEBCO 2026 Grid")
        .put("license","Public domain; source terms and safety disclaimer retained with qualified artifact")
        .put("url","https://www.gebco.net/data-products-gridded-bathymetry-data/gebco2026-grid")
        .put("doi","10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa");
      metadata.put("license",licenses.toString());
      metadata.put("rbt:bathymetry_recipe",gebcoInputs.provenance.get("recipeFingerprint").toString());
      metadata.put("rbt:bathymetry_qualification_sha256",gebcoInputs.provenance.get("qualificationSha256").toString());
      metadata.put("rbt:bathymetry_source","GEBCO 2026; Natural Earth/OSM ocean masks; not for navigation or safety at sea");
      metadata.put("rbt:bathymetry_source_doi","10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa");
    }
    return Map.copyOf(metadata);
  }
}
