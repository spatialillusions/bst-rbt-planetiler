package org.releasablebasemaptiles.rbt.sources;

import static org.releasablebasemaptiles.rbt.Values.*;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Location;
import org.locationtech.jts.geom.Point;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.algorithm.PointLocator;
import org.locationtech.jts.index.strtree.STRtree;
import org.releasablebasemaptiles.rbt.TabularReader;
import org.releasablebasemaptiles.rbt.layers.AirportRules;

/** OurAirports identifiers remain strings; lookup data is small and measured separately from source geometries. */
public final class AirportData {
  public record Airport(String id, String ident, String type, String name, Float elevationFeet, String icao, String iata, String localCode, Point point, List<AirportRules.Runway> runways) {}
  private final Map<String,Airport> airports = new LinkedHashMap<>();
  private final Map<String,List<Airport>> icao = new HashMap<>(), iata = new HashMap<>(), name = new HashMap<>();
  private final STRtree points = new STRtree();
  public long orphanRunwayReferences;
  public static AirportData load(Path airportsFile, Path runwaysFile) throws Exception {
    var result = new AirportData(); var runways = new HashMap<String,List<AirportRules.Runway>>(); var runwayIds = new java.util.HashSet<String>();
    if (runwaysFile != null) TabularReader.read(runwaysFile, ',', Set.of("id", "airport_ref", "length_ft", "surface"), row -> {
      if (nonempty(string(row,"id")) == null) throw new IllegalArgumentException("Missing OurAirports runway ID");
      if (!runwayIds.add(string(row,"id"))) throw new IllegalArgumentException("Duplicate OurAirports runway ID " + row.get("id"));
      runways.computeIfAbsent(string(row,"airport_ref"), key -> new ArrayList<>()).add(new AirportRules.Runway(optionalFloat(row.get("length_ft")), nonempty(string(row,"surface"))));
    });
    TabularReader.read(airportsFile, ',', Set.of("id", "ident", "type", "name", "latitude_deg", "longitude_deg", "elevation_ft", "gps_code", "iata_code", "local_code"), row -> {
      String id = string(row,"id");
      if (nonempty(id) == null) throw new IllegalArgumentException("Missing OurAirports airport ID");
      if (result.airports.containsKey(id)) throw new IllegalArgumentException("Duplicate OurAirports airport ID " + id);
      double lon = Double.parseDouble(string(row,"longitude_deg")), lat = Double.parseDouble(string(row,"latitude_deg"));
      if (!Double.isFinite(lon) || !Double.isFinite(lat) || Math.abs(lon) > 180 || Math.abs(lat) > 90) throw new IllegalArgumentException("Invalid OurAirports coordinate " + id);
      var runwayList = runways.getOrDefault(id, List.of());
      if (runwayList.isEmpty()) runwayList = java.util.Collections.singletonList(new AirportRules.Runway(null,null));
      var airport = new Airport(id,string(row,"ident"),string(row,"type"),string(row,"name"),optionalFloat(row.get("elevation_ft")),string(row,"gps_code"),string(row,"iata_code"),string(row,"local_code"),GeoUtils.JTS_FACTORY.createPoint(new Coordinate(lon,lat)),List.copyOf(runwayList));
      result.airports.put(id, airport);
      if (!AirportRules.ghostPoint(lon,lat)) {
        result.points.insert(airport.point().getEnvelopeInternal(),airport);
        if (!airport.icao().isEmpty()) result.icao.computeIfAbsent(airport.icao(), key -> new ArrayList<>()).add(airport);
        if (!airport.iata().isEmpty()) result.iata.computeIfAbsent(airport.iata(), key -> new ArrayList<>()).add(airport);
        if (!airport.name().isEmpty()) result.name.computeIfAbsent(airport.name(), key -> new ArrayList<>()).add(airport);
      }
    });
    for (var entry : runways.entrySet()) if (!result.airports.containsKey(entry.getKey())) result.orphanRunwayReferences += entry.getValue().size();
    result.points.build(); return result;
  }
  public List<Airport> airports() { return List.copyOf(airports.values()); }
  @SuppressWarnings("unchecked")
  public Set<Airport> matches(Geometry polygon, String icao, String iata, String name) {
    var matches = new java.util.LinkedHashSet<Airport>();
    for (Airport airport : (List<Airport>) points.query(polygon.getEnvelopeInternal())) if (intersectsPoint(polygon,airport.point())) matches.add(airport);
    if (icao != null) matches.addAll(this.icao.getOrDefault(icao,List.of()));
    if (iata != null) matches.addAll(this.iata.getOrDefault(iata,List.of()));
    if (name != null) matches.addAll(this.name.getOrDefault(name,List.of()));
    return matches;
  }
  /** A point-in-polygon predicate can be evaluated even when polygon topology is invalid.
   * Keep the normal predicate for ordinary geometry and fall back only for a topology exception.
   * Boundary points remain intersections, as in the original ST_Intersects query.
   */
  static boolean intersectsPoint(Geometry polygon, Point point) {
    try { return polygon.intersects(point); }
    catch (TopologyException error) {
      return new PointLocator().locate(point.getCoordinate(), polygon) != Location.EXTERIOR;
    }
  }
  public static Float optionalFloat(Object raw) {
    String value = raw == null ? "" : raw.toString(); if (value.isEmpty()) return null;
    float parsed = Float.parseFloat(value);
    if (!Float.isFinite(parsed)) throw new IllegalArgumentException("Non-finite OurAirports number: " + value);
    return parsed;
  }
}
