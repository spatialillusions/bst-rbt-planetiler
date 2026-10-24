package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.*;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.*;
import org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair;

/** Independent expectations from the actual original import/SQL/export/bundle. */
class RealLandcoverExportTest {
  @TempDir Path temporary;
  private static final GeometryFactory FACTORY=new GeometryFactory();
  private static Coordinate[] coordinates(JsonNode path,double factor) {
    var output=new Coordinate[path.size()];for(int i=0;i<output.length;i++)output[i]=new Coordinate(path.get(i).get(0).asDouble()/factor,path.get(i).get(1).asDouble()/factor);return output;
  }
  private static Geometry geometry(JsonNode feature,double factor) {
    var paths=feature.path("geometry");
    if(feature.path("type").asInt()==1) {
      var points=new ArrayList<Coordinate>();for(var path:paths)Collections.addAll(points,coordinates(path,factor));
      return points.size()==1?FACTORY.createPoint(points.getFirst()):FACTORY.createMultiPointFromCoords(points.toArray(Coordinate[]::new));
    }
    var polygons=new ArrayList<Polygon>();LinearRing shell=null;var holes=new ArrayList<LinearRing>();
    for(var path:paths) {
      var ring=FACTORY.createLinearRing(coordinates(path,factor));
      if(org.locationtech.jts.algorithm.Orientation.isCCW(ring.getCoordinateSequence())) {
        if(shell!=null)polygons.add(FACTORY.createPolygon(shell,holes.toArray(LinearRing[]::new)));shell=ring;holes.clear();
      } else {assertNotNull(shell);holes.add(ring);}
    }
    if(shell!=null)polygons.add(FACTORY.createPolygon(shell,holes.toArray(LinearRing[]::new)));
    return polygons.size()==1?polygons.getFirst():FACTORY.createMultiPolygon(polygons.toArray(Polygon[]::new));
  }
  private static String key(String layer,long id,Map<String,Object> attrs,Geometry geometry) {
    var values=new TreeMap<String,String>();attrs.forEach((name,value)->values.put(name,value instanceof Number number?Double.toHexString(number.doubleValue()):value.getClass().getName()+":"+value));
    return layer+":"+id+":"+values+":"+geometry.norm().toText();
  }
  @Test void all97OriginalFeaturesMatchExactAttributesCanonicalPathsAndLayerSequence() throws Exception {
    checkOriginal("landcover-real-named.osm.pbf",97,27,false,false,"landcover-real-original-tiles.json.gz");
  }
  @Test void all1312NeighborhoodFeaturesMatchOneCompleteRecordedOriginalSequence() throws Exception {
    checkOriginal("landcover-stockholm-neighborhood.osm.pbf",1312,29,true,false,"landcover-neighborhood-original-tiles.json.gz","landcover-neighborhood-original-one-worker-tiles.json.gz");
  }
  @Test void all47PointPlacementFeaturesMatchOriginalPathsAttributesAndSequence() throws Exception {
    checkOriginal("landcover-point-placement.osm.pbf",47,26,true,true,"landcover-point-placement-original-tiles.json.gz");
  }
  @Test void recoveredPlacementPreservesAll97NamedOriginalFeatureInstances() throws Exception {
    checkOriginal("landcover-real-named.osm.pbf",97,27,false,true,"landcover-real-original-tiles.json.gz");
  }
  @Test void recoveredPlacementPreservesAll1312NeighborhoodOriginalFeatureInstances() throws Exception {
    checkOriginal("landcover-stockholm-neighborhood.osm.pbf",1312,29,true,true,"landcover-neighborhood-original-tiles.json.gz","landcover-neighborhood-original-one-worker-tiles.json.gz");
  }
  private static TreeMap<String,List<String>> expectedFeatures(JsonNode tile,ObjectMapper json) {
    var result=new TreeMap<String,List<String>>();
    for(var layer:tile.path("layers"))for(var feature:layer.path("features")) {
      Map<String,Object> attributes=json.convertValue(feature.path("properties"),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});
      result.computeIfAbsent(layer.path("name").asText(),ignored->new ArrayList<>()).add(key(layer.path("name").asText(),feature.path("id").asLong(),attributes,geometry(feature,layer.path("extent").asDouble()/256)));
    }
    return result;
  }
  private void checkOriginal(String source,int featureCount,int tileCount,boolean pointGrid,boolean recoverNodes,String... expected) throws Exception {
    Assumptions.assumeTrue(Files.isRegularFile(Path.of(NativePolygonRepair.defaultPython())));
    var properties=new HashMap<String,String>();for(String property:List.of("rbt.point_grid","rbt.point_placement","rbt.polygon_grid","rbt.multipolygon_segments","rbt.tiny_polygon_reduction","rbt.landcover_simplifier","rbt.landcover_union","rbt.geometry_repair_directory"))properties.put(property,System.getProperty(property));
    try {
      var output=temporary.resolve("real-native.mbtiles");
      RbtMain.main(new String[]{"--osm-path=src/test/resources/fixtures/"+source,"--output="+output,
        "--layers=landcover_polygon,landcover_label","--minzoom=4","--maxzoom=13","--bounds=world","--threads=2",
        "--tag-compatibility=upstream","--multipolygon-segments=imposm","--polygon-grid=tippecanoe","--tiny-polygon-reduction=landcover",
        "--landcover-simplifier=postgis","--landcover-union=geos","--point-grid="+(pointGrid?"tippecanoe":"planetiler"),"--point-placement="+(recoverNodes?"imposm":"planetiler")});
      var json=new ObjectMapper();var fixtures=new ArrayList<JsonNode>();
      String sourceSha=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(Path.of("src/test/resources/fixtures/"+source))));
      for(String name:expected)try(var input=new java.util.zip.GZIPInputStream(Files.newInputStream(Path.of("src/test/resources/fixtures/"+name)))){
        var fixture=json.readTree(input);assertEquals(sourceSha,fixture.path("sourceSha256").asText());fixtures.add(fixture);
      }
      boolean[] matching=new boolean[fixtures.size()];Arrays.fill(matching,true);int count=0,tileIndex=0;
      try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var query=db.prepareStatement("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?")) {
        for(var tile:fixtures.getFirst().path("tiles")) {
          int zoom=tile.path("xyz").get(0).asInt();query.setInt(1,zoom);query.setInt(2,tile.path("xyz").get(1).asInt());query.setInt(3,(1<<zoom)-tile.path("xyz").get(2).asInt()-1);
          try(var rows=query.executeQuery()) {
            assertTrue(rows.next(),"Missing native tile "+tile.path("xyz"));byte[] bytes=rows.getBytes(1);
            if((bytes[0]&255)==0x1f)try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bytes))){bytes=gzip.readAllBytes();}
            var actual=new TreeMap<String,List<String>>();for(var feature:VectorTile.decode(bytes))actual.computeIfAbsent(feature.layer(),ignored->new ArrayList<>()).add(key(feature.layer(),feature.id(),feature.tags(),feature.geometry().decode()));
            count+=actual.values().stream().mapToInt(List::size).sum();
            for(int variant=0;variant<fixtures.size();variant++) {
              var other=fixtures.get(variant).path("tiles").get(tileIndex);assertNotNull(other);assertEquals(tile.path("xyz"),other.path("xyz"));
              if(!expectedFeatures(other,json).equals(actual))matching[variant]=false;
            }
            tileIndex++;
          }
        }
      }
      // One complete native execution must match. Never mix per-tile or per-feature variants.
      assertTrue(java.util.stream.IntStream.range(0,matching.length).anyMatch(index->matching[index]),"No complete original feature sequence matches");
      assertEquals(featureCount,count);var qa=ValidateArchive.scan(output,new LayerContract(Path.of("config/layer-contract.json")));assertEquals("pass",qa.get("status"));assertEquals(tileCount,((Number)qa.get("tiles")).intValue());assertEquals(featureCount,((Number)qa.get("features")).intValue());
      var build=json.readTree(Path.of(output+".build.json").toFile());assertEquals(0,build.path("processingFailures").asLong());assertEquals(0,build.path("sdkGeometryFailureCount").asLong());assertEquals(0,build.path("diagnosedSourceGeometryFailures").size());assertEquals(0,build.path("partialSourceGeometryAudit").size());
    } finally {properties.forEach((name,value)->{if(value==null)System.clearProperty(name);else System.setProperty(name,value);});}
  }
}
