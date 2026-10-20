package org.releasablebasemaptiles.rbt.geometry;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.reader.SourceFeature;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.prep.PreparedGeometryFactory;
import org.locationtech.jts.io.WKBReader;
import org.releasablebasemaptiles.rbt.OsmMappings;
import org.releasablebasemaptiles.rbt.RbtProfile;
import org.releasablebasemaptiles.rbt.layers.AirportRules;
import org.releasablebasemaptiles.rbt.layers.InfrastructureLayers;
import org.releasablebasemaptiles.rbt.sources.AirportData;

/** 021_aeroway: global OurAirports lookup plus disk-backed OSM spatial joins. */
public final class DeferredAirports {
  private final SpatialStore store;
  private AirportData data;
  private AirportRules rules;
  private int maximumMatches = 1_000_000;
  private record OsmMatch(long aerodrome, Long runway, Float area, Float lengthMetres, String surface) {}
  private record Candidate(Float lengthFeet, String surface, Float area) {}
  public DeferredAirports(SpatialStore store) { this.store = store; }
  public void setData(AirportData data, AirportRules rules, int maximumMatches) { this.data = data; this.rules = rules; this.maximumMatches = maximumMatches; }
  public void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, RbtProfile profile) {
    Map<String,Object> row;
    if ((enabled.contains("airport_polygon") || enabled.contains("airport_label")) && (row = mappings.row("aeroway_polygon",source)) != null) {
      var attrs = InfrastructureLayers.normal(row); put(attrs,"name",name(row)); attrs.put("area",(float) OsmMappings.projectedArea(source));
      profile.emit("airport_polygon",source,features,attrs);
      if (enabled.contains("airport_label") && "aerodrome".equals(string(row,"subclass"))) {
        var lookup = new LinkedHashMap<String,Object>(); lookup.put("area",attrs.get("area"));
        put(lookup,"name",nonempty(string(row,"name"))); put(lookup,"icao",nonempty(string(row,"icao"))); put(lookup,"iata",nonempty(string(row,"iata")));
        try { store.add("aerodrome",OsmMappings.imposmId(source),lookup,GeoUtils.worldToLatLonCoords(source.polygon())); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read aerodrome boundary",e); }
      }
    }
    if ((enabled.contains("runway_line") || enabled.contains("airport_label")) && (row = mappings.row("aeroway_linestring",source)) != null) {
      var attrs = InfrastructureLayers.normal(row); attrs.put("length_m",(float) OsmMappings.projectedLength(source)); profile.emit("runway_line",source,features,attrs);
      if (enabled.contains("airport_label") && "runway".equals(string(row,"subclass"))) {
        var lookup = new LinkedHashMap<String,Object>(); lookup.put("length_m",attrs.get("length_m")); put(lookup,"surface",nonempty(string(row,"surface")));
        try { store.add("airport_runway",OsmMappings.imposmId(source),lookup,GeoUtils.worldToLatLonCoords(source.line())); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read runway",e); }
      }
    }
  }
  public Map<String,Object> finish(RbtProfile profile, Set<String> enabled, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    if (data == null || rules == null) throw new IllegalStateException("Airport/heliport labels require OurAirports sources");
    var connection = store.connection(); var reader = new WKBReader(); var json = new ObjectMapper(); long matchCount = 0;
    try (var sql = connection.createStatement()) { sql.execute("CREATE TABLE airport_matches(airport_id TEXT,aerodrome_id INTEGER,runway_id INTEGER,area REAL,length_m REAL,surface TEXT)"); }
    if (enabled.contains("airport_label")) {
      try (var sql = connection.createStatement(); var polygons = sql.executeQuery("SELECT source_id,attrs,geom FROM features WHERE family='aerodrome' ORDER BY source_id,fid");
           var runways = connection.prepareStatement("SELECT f.source_id,f.attrs,f.geom FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='airport_runway' AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? ORDER BY f.source_id,f.fid");
           var insert = connection.prepareStatement("INSERT INTO airport_matches VALUES(?,?,?,?,?,?)")) {
        while (polygons.next()) {
          Geometry polygon = reader.read(polygons.getBytes(3)); var prepared = PreparedGeometryFactory.prepare(polygon); var box = polygon.getEnvelopeInternal();
          @SuppressWarnings("unchecked") Map<String,Object> attrs = json.readValue(polygons.getString(2),Map.class);
          var airports = data.matches(polygon,string(attrs,"icao"),string(attrs,"iata"),string(attrs,"name"));
          airports.removeIf(airport -> !AirportRules.airportLabel(airport.name(),airport.type()));
          if (airports.isEmpty()) continue;
          runways.setDouble(1,box.getMaxX()); runways.setDouble(2,box.getMinX()); runways.setDouble(3,box.getMaxY()); runways.setDouble(4,box.getMinY());
          var matches = new ArrayList<OsmMatch>(); float area = ((Number) attrs.get("area")).floatValue();
          try (var rows = runways.executeQuery()) {
            while (rows.next()) if (prepared.intersects(reader.read(rows.getBytes(3)))) {
              @SuppressWarnings("unchecked") Map<String,Object> runway = json.readValue(rows.getString(2),Map.class);
              matches.add(new OsmMatch(polygons.getLong(1),rows.getLong(1),area,((Number) runway.get("length_m")).floatValue(),string(runway,"surface")));
            }
          }
          if (matches.isEmpty()) matches.add(new OsmMatch(polygons.getLong(1),null,area,null,null));
          for (var airport : airports) for (var match : matches) {
            if (++matchCount > maximumMatches) throw new IllegalStateException("Airport join tuple budget exceeded: " + maximumMatches);
            insert.setString(1,airport.id()); insert.setLong(2,match.aerodrome()); insert.setObject(3,match.runway()); insert.setObject(4,match.area()); insert.setObject(5,match.lengthMetres()); insert.setString(6,match.surface()); insert.executeUpdate();
          }
        }
      }
    }
    connection.commit();
    try (var sql = connection.createStatement()) { sql.execute("CREATE INDEX airport_matches_id ON airport_matches(airport_id)"); }
    long airportLabels = 0, heliports = 0;
    try (var matches = connection.prepareStatement("SELECT area,length_m,surface FROM airport_matches WHERE airport_id=? ORDER BY aerodrome_id,runway_id")) {
      for (var airport : data.airports()) {
        var coordinate = airport.point().getCoordinate(); if (AirportRules.ghostPoint(coordinate.x,coordinate.y)) continue;
        var source = SimpleFeature.fromLatLonGeometry(airport.point()); var features = collectors.get(source);
        if (enabled.contains("airport_label") && AirportRules.airportLabel(airport.name(),airport.type())) {
          matches.setString(1,airport.id()); var osm = new ArrayList<OsmMatch>();
          try (var rows = matches.executeQuery()) {
            while (rows.next()) osm.add(new OsmMatch(0,null,rows.getObject(1)==null?null:rows.getFloat(1),rows.getObject(2)==null?null:rows.getFloat(2),rows.getString(3)));
          }
          if (osm.isEmpty()) osm.add(new OsmMatch(0,null,null,null,null));
          long large = 0, medium = 0, small = 0, unknown = 0, total = 0; Candidate best = null;
          // Retain the SQL's row multiplication: CSV runway rows x matched OSM runway rows.
          for (var runway : airport.runways()) for (var match : osm) {
            Float length = runway.lengthFeet();
            if (length == null && match.lengthMetres() != null) length = (float) (match.lengthMetres() * 3.28084);
            String surface = runway.surface() == null ? match.surface() : runway.surface();
            Candidate candidate = new Candidate(length,surface,match.area()); total++;
            if (length == null) unknown++; else if (length > 4000) large++; else if (length >= 1500) medium++; else small++;
            if (best == null || (length == null ? -1 : length) > (best.lengthFeet()==null ? -1 : best.lengthFeet())) best = candidate;
          }
          var attrs = common(airport); attrs.put("category",AirportRules.category(best.area(),new AirportRules.Counts(large,medium,small,unknown,total)));
          attrs.put("rank",airport.type().equals("closed")?2:1); put(attrs,"runway_length_ft",best.lengthFeet()); put(attrs,"runway_surface",rules.surface(best.surface())); put(attrs,"osm_aerodrome_area",best.area());
          profile.emit("airport_label",source,features,attrs); airportLabels++;
        }
        String type = AirportRules.heliType(airport.name(),airport.type());
        if (enabled.contains("heliport_point") && Set.of("heliport","closed_heliport").contains(type)) {
          var attrs = common(airport); attrs.put("type",type); String hospital = AirportRules.hospital(airport.name()); attrs.put("hospital",hospital); attrs.put("rank",AirportRules.heliRank(type,hospital));
          profile.emit("heliport_point",source,features,attrs); heliports++;
        }
        for (var feature : features) next.accept(feature);
      }
    }
    return Map.of("osmMatchTuples",matchCount,"sourceAirportLabels",airportLabels,"sourceHeliports",heliports,"orphanRunwayRows",data.orphanRunwayReferences);
  }
  private static Map<String,Object> common(AirportData.Airport airport) {
    var attrs = new LinkedHashMap<String,Object>(); attrs.put("type",airport.type()); attrs.put("name",airport.name()); attrs.put("icao",airport.icao()); attrs.put("iata",airport.iata()); attrs.put("local_code",airport.localCode()); put(attrs,"elevation_ft",airport.elevationFeet()); return attrs;
  }
}
