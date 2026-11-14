package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;

/** Frozen source geometry for owned shards or a buffered regional GeoJSON mask. */
public record BuildingSelection(Path path,String sha256,Geometry geometry) {
  private static String sha(Path path) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));}
  public static BuildingSelection load(Path path) throws Exception {
    byte[] bytes=Files.readAllBytes(path);
    if(bytes.length>4*1024*1024)throw new IllegalArgumentException("Building selection exceeds 4 MiB");
    var state=new ObjectMapper().readTree(bytes);var rectangles=state.path("rectangles");
    if(state.path("formatVersion").asInt()==1 && state.path("purpose").asText().equals("regional-building-selection")) {
      var geometry=polygonGeometry(state.path("geometry"));
      if(geometry.isEmpty()||!geometry.isValid())throw new IllegalArgumentException("Invalid regional building geometry");
      return new BuildingSelection(path.toAbsolutePath(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),geometry);
    }
    if(state.path("formatVersion").asInt()!=1||!state.path("purpose").asText().equals("owned-building-shard")||!rectangles.isArray()||rectangles.isEmpty()||rectangles.size()>4)throw new IllegalArgumentException("Invalid owned building selection");
    Geometry selection=null;
    for(var r:rectangles) {
      if(r.size()!=4)throw new IllegalArgumentException("Selection rectangle needs four coordinates");
      double w=r.get(0).asDouble(Double.NaN),s=r.get(1).asDouble(Double.NaN),e=r.get(2).asDouble(Double.NaN),n=r.get(3).asDouble(Double.NaN);
      if(!Double.isFinite(w)||!Double.isFinite(s)||!Double.isFinite(e)||!Double.isFinite(n)||w>=e||s>=n||w< -180||e>180||s< -90||n>90)throw new IllegalArgumentException("Invalid WGS84 building selection rectangle");
      var box=GeoUtils.JTS_FACTORY.toGeometry(new Envelope(w,e,s,n));selection=selection==null?box:selection.union(box);
    }
    return new BuildingSelection(path.toAbsolutePath(),HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)),selection);
  }
  private static Geometry polygonGeometry(com.fasterxml.jackson.databind.JsonNode geometry) {
    var coordinates=geometry.path("coordinates");
    if(geometry.path("type").asText().equals("Polygon"))return polygon(coordinates);
    if(!geometry.path("type").asText().equals("MultiPolygon")||!coordinates.isArray()||coordinates.isEmpty())throw new IllegalArgumentException("Regional selection requires Polygon/MultiPolygon GeoJSON");
    var parts=new org.locationtech.jts.geom.Polygon[coordinates.size()];
    for(int index=0;index<parts.length;index++)parts[index]=polygon(coordinates.get(index));
    return GeoUtils.JTS_FACTORY.createMultiPolygon(parts);
  }
  private static org.locationtech.jts.geom.Polygon polygon(com.fasterxml.jackson.databind.JsonNode rings) {
    if(!rings.isArray()||rings.isEmpty())throw new IllegalArgumentException("Empty regional polygon");
    var holes=new org.locationtech.jts.geom.LinearRing[rings.size()-1];
    for(int index=1;index<rings.size();index++)holes[index-1]=ring(rings.get(index));
    return GeoUtils.JTS_FACTORY.createPolygon(ring(rings.get(0)),holes);
  }
  private static org.locationtech.jts.geom.LinearRing ring(com.fasterxml.jackson.databind.JsonNode positions) {
    if(!positions.isArray()||positions.size()<4)throw new IllegalArgumentException("Regional rings require four closed positions");
    var coordinates=new org.locationtech.jts.geom.Coordinate[positions.size()];
    for(int index=0;index<coordinates.length;index++) {
      var position=positions.get(index);
      double x=position.path(0).asDouble(Double.NaN),y=position.path(1).asDouble(Double.NaN);
      if(!position.isArray()||position.size()!=2||!Double.isFinite(x)||!Double.isFinite(y)||x< -180||x>180||y< -90||y>90)throw new IllegalArgumentException("Invalid WGS84 regional position");
      coordinates[index]=new org.locationtech.jts.geom.Coordinate(x,y);
    }
    return GeoUtils.JTS_FACTORY.createLinearRing(coordinates);
  }
  public void verifyUnchanged() throws Exception {if(!sha(path).equals(sha256))throw new IllegalArgumentException("Building source selection changed during generation");}
  public Map<String,Object> provenance(){return Map.of("path",path.toString(),"sha256",sha256,"bounds",BuildingShardPlan.coordinates(geometry.getEnvelopeInternal()));}
}
