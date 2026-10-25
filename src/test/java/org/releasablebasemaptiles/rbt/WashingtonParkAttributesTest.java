package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WashingtonParkAttributesTest {
  @TempDir Path temporary;
  private static String attributes(Map<String,?> tags) {
    var result=new TreeMap<String,String>();
    tags.forEach((key,value)->result.put(key,value instanceof Number number?"number:"+Double.toHexString(number.doubleValue()):"string:"+value));
    return result.toString();
  }
  @Test void all14CurrentRawParkAttributeRowsMatchIndependentNormalImportSqlAndExport() throws Exception {
    var mapper=new ObjectMapper();var fixture=mapper.readTree(Path.of("src/test/resources/fixtures/washington-parks-original.json").toFile());
    Path source=Path.of("src/test/resources/fixtures/washington-parks.osm.pbf");
    assertEquals(fixture.path("inputSha256").asText(),java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(source))));
    var expected=new HashSet<String>();
    for(var tile:fixture.path("tiles"))for(var feature:tile.path("features")) {
      Map<String,Object> tags=mapper.convertValue(feature.path("properties"),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});
      expected.add(attributes(tags));
    }
    assertEquals(14,expected.size());
    Path output=temporary.resolve("parks.mbtiles");
    RbtMain.main(new String[]{"--osm-path="+source,"--output="+output,"--layers=park_polygon","--minzoom=9","--maxzoom=13","--threads=4",
      "--bounds=world","--nodemap-type=sortedtable","--nodemap-storage=mmap","--free-osm-after-read=false","--tmpdir="+temporary.resolve("work")});
    var actual=new HashSet<String>();
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output);var sql=connection.createStatement();var rows=sql.executeQuery("SELECT tile_data FROM tiles")) {
      while(rows.next()) {
        byte[] bytes;try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(rows.getBytes(1)))){bytes=gzip.readAllBytes();}
        for(var feature:VectorTile.decode(bytes)){assertEquals("park_polygon",feature.layer());actual.add(attributes(feature.tags()));}
      }
    }
    assertEquals(expected,actual,"Independent source attributes differ; this test does not accept tile geometry/order parity");
    var build=mapper.readTree(Path.of(output+".build.json").toFile());assertEquals(0,build.path("processingFailures").asInt());assertEquals(0,build.path("sdkGeometryFailureCount").asInt());
  }
}
