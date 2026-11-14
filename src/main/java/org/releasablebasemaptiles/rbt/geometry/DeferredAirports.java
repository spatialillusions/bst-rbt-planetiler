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
  private final int threads;
  private record OsmMatch(long aerodrome, Long runway, Float area, Float lengthMetres, String surface) {}
  private record Candidate(Float lengthFeet, String surface, Float area) {}
  public DeferredAirports(SpatialStore store) { this(store,1); }
  public DeferredAirports(SpatialStore store,int threads) {this.store=store;this.threads=threads;}
  public void setData(AirportData data, AirportRules rules, int maximumMatches) { this.data = data; this.rules = rules; this.maximumMatches = maximumMatches; }
  public void process(SourceFeature source, FeatureCollector features, OsmMappings mappings, Set<String> enabled, RbtProfile profile) {
    Map<String,Object> row;
    if ((enabled.contains("airport_polygon") || enabled.contains("airport_label")) && (row = mappings.row("aeroway_polygon",source)) != null) {
      Geometry geographic; Geometry repairedWorld = null;
      try {
        geographic = GeoUtils.worldToLatLonCoords(source.polygon());
        if ("aerodrome".equals(string(row,"subclass")) && source instanceof com.onthegomap.planetiler.reader.osm.OsmSourceFeature<?> osm &&
            osm.originalElement().type() == com.onthegomap.planetiler.reader.osm.OsmElement.Type.RELATION && !geographic.isValid()) {
          geographic = repairImportedRelation(geographic);
          repairedWorld = GeoUtils.latLonToWorldCoords(geographic);
        }
      } catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read airport boundary",e); }
      var attrs = InfrastructureLayers.normal(row); put(attrs,"name",name(row));
      attrs.put("area",(float) (repairedWorld == null ? OsmMappings.projectedArea(source) : repairedWorld.getArea() * OsmMappings.EARTH_CIRCUMFERENCE * OsmMappings.EARTH_CIRCUMFERENCE));
      profile.emitGeometry("airport_polygon",source,features,attrs,repairedWorld);
      if (enabled.contains("airport_label") && "aerodrome".equals(string(row,"subclass"))) {
        var lookup = new LinkedHashMap<String,Object>(); lookup.put("area",attrs.get("area"));
        put(lookup,"name",nonempty(string(row,"name"))); put(lookup,"icao",nonempty(string(row,"icao"))); put(lookup,"iata",nonempty(string(row,"iata")));
        store.add("aerodrome",OsmMappings.imposmId(source),lookup,geographic);
      }
    }
    if ((enabled.contains("runway_line") || enabled.contains("airport_label")) && (row = mappings.row("aeroway_linestring",source)) != null) {
      var attrs = org.releasablebasemaptiles.rbt.layers.RunwayRules.line(row,source.tags()); if(attrs==null)return; attrs.put("length_m",(float) OsmMappings.projectedLength(source)); profile.emit("runway_line",source,features,attrs);
      if (enabled.contains("airport_label") && "aeroway".equals(string(row,"class")) && "runway".equals(string(row,"subclass"))) {
        var lookup = new LinkedHashMap<String,Object>(); lookup.put("length_m",attrs.get("length_m")); put(lookup,"surface",nonempty(string(row,"surface")));
        try { store.add("airport_runway",OsmMappings.imposmId(source),lookup,GeoUtils.worldToLatLonCoords(source.line())); }
        catch (com.onthegomap.planetiler.geo.GeometryException e) { throw new IllegalArgumentException("Cannot read runway",e); }
      }
    }
  }
  /** Imposm repairs invalid multipolygon relations in geographic coordinates with GEOS buffer(0). */
  public static Geometry repairImportedRelation(Geometry geometry) {
    if (geometry.isValid()) return geometry;
    Geometry repaired=geometry.buffer(0);
    if (repaired.isEmpty() || !repaired.isValid() || !(repaired instanceof org.locationtech.jts.geom.Polygon || repaired instanceof org.locationtech.jts.geom.MultiPolygon))
      throw new IllegalArgumentException("Airport relation repair did not produce a valid polygon");
    return repaired;
  }
  public Map<String,Object> finish(RbtProfile profile, Set<String> enabled, FeatureCollector.Factory collectors, Consumer<FeatureCollector.Feature> next) throws Exception {
    if (data == null || rules == null) throw new IllegalStateException("Airport/heliport labels require OurAirports sources");
    var connection=store.connection();long[] counts={0,0,0};var stages=new LinkedHashMap<String,Object>();
    try (var sql = connection.createStatement()) { sql.execute("CREATE TABLE airport_matches(airport_id TEXT,aerodrome_id INTEGER,runway_id INTEGER,area REAL,length_m REAL,surface TEXT)"); }
    connection.commit();
    if (enabled.contains("airport_label")) {
      try(var inputs=new SpatialReadWorkers(store.path);var work=new OrderedWorkQueue<java.util.List<MatchTuple>>("airport-matching",threads,64L*1024*1024);
           var sql=connection.createStatement();var polygons=sql.executeQuery("SELECT source_id,attrs,geom FROM features WHERE family='aerodrome' ORDER BY source_id,fid");
           var insert = connection.prepareStatement("INSERT INTO airport_matches VALUES(?,?,?,?,?,?)")) {
        while (polygons.next()) {
          long id=polygons.getLong(1);String attributes=polygons.getString(2);byte[] bytes=polygons.getBytes(3);
          work.submit(Math.max(1,bytes.length),()->{
          var input=inputs.get();Geometry polygon=input.wkb.read(bytes);var prepared=PreparedGeometryFactory.prepare(polygon);var box=polygon.getEnvelopeInternal();var attrs=input.attrs(attributes);
          var airports = data.matches(polygon,string(attrs,"icao"),string(attrs,"iata"),string(attrs,"name"));
          airports.removeIf(airport -> !AirportRules.airportLabel(airport.name(),airport.type()));
          if (airports.isEmpty()) return java.util.List.of();
          var runways=input.statement("SELECT f.source_id,f.attrs,f.geom,f.fid FROM bounds b CROSS JOIN features f ON f.fid=b.fid WHERE f.family='airport_runway' AND b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? ORDER BY f.source_id,f.fid");
          runways.setDouble(1,box.getMaxX()); runways.setDouble(2,box.getMinX()); runways.setDouble(3,box.getMaxY()); runways.setDouble(4,box.getMinY());
          var matches = new ArrayList<OsmMatch>(); float area = ((Number) attrs.get("area")).floatValue();
          try (var rows = runways.executeQuery()) {
            while (rows.next()) if (prepared.intersects(input.geometry(rows,4,3))) {
              if((long)(matches.size()+1)*airports.size()>maximumMatches)throw new IllegalStateException("Airport join tuple budget exceeded: "+maximumMatches);
              var runway=input.attrs(rows.getString(2));
              matches.add(new OsmMatch(id,rows.getLong(1),area,((Number) runway.get("length_m")).floatValue(),string(runway,"surface")));
            }
          }
          if (matches.isEmpty()) matches.add(new OsmMatch(id,null,area,null,null));
          var tuples=new ArrayList<MatchTuple>();
          for (var airport : airports) for (var match : matches) {
            if(tuples.size()>=maximumMatches)throw new IllegalStateException("Airport join tuple budget exceeded: "+maximumMatches);
            tuples.add(new MatchTuple(airport.id(),match));
          }
          return tuples;
          },tuples->{for(var tuple:tuples){
            if(++counts[0]>maximumMatches)throw new IllegalStateException("Airport join tuple budget exceeded: "+maximumMatches);
            var match=tuple.match;insert.setString(1,tuple.airport);insert.setLong(2,match.aerodrome());insert.setObject(3,match.runway());insert.setObject(4,match.area());insert.setObject(5,match.lengthMetres());insert.setString(6,match.surface());insert.executeUpdate();
          }});
        }
        work.drain();stages.put("matching",Map.of("workers",work.diagnostics(),"readers",inputs.diagnostics()));
      }
    }
    connection.commit();
    try (var sql = connection.createStatement()) { sql.execute("CREATE INDEX airport_matches_id ON airport_matches(airport_id)"); }
    connection.commit();
    try(var inputs=new SpatialReadWorkers(store.path);var work=new OrderedWorkQueue<Labels>("airport-labels",threads,1_000_000)) {
      for (var airport : data.airports()) {
        var coordinate = airport.point().getCoordinate(); if (AirportRules.ghostPoint(coordinate.x,coordinate.y)) continue;
        work.submit(1,()->{
        Map<String,Object> airportAttrs=null,heliAttrs=null;
        if (enabled.contains("airport_label") && AirportRules.airportLabel(airport.name(),airport.type())) {
          var matches=inputs.get().statement("SELECT area,length_m,surface FROM airport_matches WHERE airport_id=? ORDER BY aerodrome_id,runway_id");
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
          airportAttrs=attrs;
        }
        String type = AirportRules.heliType(airport.name(),airport.type());
        if (enabled.contains("heliport_point") && Set.of("heliport","closed_heliport").contains(type)) {
          var attrs = common(airport); attrs.put("type",type); String hospital = AirportRules.hospital(airport.name()); attrs.put("hospital",hospital); attrs.put("rank",AirportRules.heliRank(type,hospital));
          heliAttrs=attrs;
        }
        return new Labels(airport,airportAttrs,heliAttrs);
        },result->{
        var source=SimpleFeature.fromLatLonGeometry(result.airport.point());var features=collectors.get(source);
        if(result.airportAttrs!=null){profile.emit("airport_label",source,features,result.airportAttrs);counts[1]++;}
        if(result.heliAttrs!=null){profile.emit("heliport_point",source,features,result.heliAttrs);counts[2]++;}
        for (var feature : features) next.accept(feature);
        });
      }
      work.drain();stages.put("labels",Map.of("workers",work.diagnostics(),"readers",inputs.diagnostics()));
    }
    return Map.of("osmMatchTuples",counts[0],"sourceAirportLabels",counts[1],"sourceHeliports",counts[2],"orphanRunwayRows",data.orphanRunwayReferences,"stages",stages);
  }
  private record MatchTuple(String airport,OsmMatch match) {}
  private record Labels(AirportData.Airport airport,Map<String,Object> airportAttrs,Map<String,Object> heliAttrs) {}
  private static Map<String,Object> common(AirportData.Airport airport) {
    var attrs = new LinkedHashMap<String,Object>(); attrs.put("type",airport.type()); attrs.put("name",airport.name()); attrs.put("icao",airport.icao()); attrs.put("iata",airport.iata()); attrs.put("local_code",airport.localCode()); put(attrs,"elevation_ft",airport.elevationFeet()); return attrs;
  }
}
