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

/** Frozen exact source rectangles, including disjoint physical dateline copies. */
public record BuildingSelection(Path path,String sha256,Geometry geometry) {
  private static String sha(Path path) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path)));}
  public static BuildingSelection load(Path path) throws Exception {
    byte[] bytes=Files.readAllBytes(path);var state=new ObjectMapper().readTree(bytes);var rectangles=state.path("rectangles");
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
  public void verifyUnchanged() throws Exception {if(!sha(path).equals(sha256))throw new IllegalArgumentException("Building source selection changed during generation");}
  public Map<String,Object> provenance(){return Map.of("path",path.toString(),"sha256",sha256,"bounds",BuildingShardPlan.coordinates(geometry.getEnvelopeInternal()));}
}
