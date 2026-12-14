package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublicDirectPmtilesTest {
  @TempDir Path work;

  @Test void boundedSampleFindsZoomEdgesThroughNestedDirectoriesAndIgnoresGaps() throws Exception {
    Path output=work.resolve("nested.pmtiles");
    var metadata=object().put("format","pbf").put("minzoom","0").put("maxzoom","13");
    List<Long> atFour=new ArrayList<>(),atSix=new ArrayList<>();
    BoundedPmtiles.write(output,work.resolve("nested-scratch"),metadata,0,sink->{
      for (int zoom : List.of(4,6)) {
        var addresses=zoom==4?atFour:atSix;
        for (int x=0;x<8;x++) {
          sink.put(zoom,x,0,new byte[]{(byte)(x+1)});
          addresses.add(DirectPmtilesFormat.id(zoom,x,0));
        }
      }
    },2,4);
    try (var reader=new DirectPmtilesReader(output)) {
      assertTrue(reader.leafBytes>0);
      assertEquals(atFour.stream().min(Long::compare).orElseThrow(),reader.edgeTile(4,true));
      assertEquals(atFour.stream().max(Long::compare).orElseThrow(),reader.edgeTile(4,false));
      assertEquals(-1,reader.edgeTile(5,true));
      assertEquals(-1,reader.edgeTile(5,false));
      assertEquals(atSix.stream().min(Long::compare).orElseThrow(),reader.edgeTile(6,true));
      assertEquals(atSix.stream().max(Long::compare).orElseThrow(),reader.edgeTile(6,false));
    }
  }

  @Test void directProducerMatchesTheFormerBridgeAndSupportsBoundedAndDeepChecks() throws Exception {
    work=work.toRealPath();
    Path input=Files.copy(Path.of("src/test/resources/fixtures/complete-reserve.osm.pbf"),
      work.resolve("complete-reserve.osm.pbf"));
    Path receipt=work.resolve("osm.json");
    var source=object().put("schema","bst.rbt.osm-import/v1").put("status","complete")
        .put("path",input.toString()).put("bytes",Files.size(input)).put("sha256",sha(input));
    source.set("source_stamp",JSON.valueToTree(SourceAcquisitionSupport.identity(input)));
    source.putObject("validation").put("full_parse",true);
    source.putObject("import").put("scope","regional");
    publish(receipt,source);
    var bounds=JSON.valueToTree(List.of(17.4,58.7,18.9,59.8));
    String plan="b".repeat(64);
    Path direct=work.resolve("direct.pmtiles"),mbtiles=work.resolve("reference.mbtiles"),bridge=work.resolve("bridge.pmtiles");
    var options=List.of("--osm-path="+input,"--osm-receipt="+receipt,"--layers=park_polygon","--threads=2",
        "--minzoom=9","--bounds=17.4,58.7,18.9,59.8");
    var target=new ArrayList<>(options);
    target.addAll(List.of("--output="+direct,"--tmpdir="+work.resolve("sdk-direct"),
        "--rbt-public-render-plan-sha256="+plan,"--rbt-pmtiles-maximum-bytes=16777216","--rbt-pmtiles-minimum-free-bytes=0"));
    RbtMain.main(target.toArray(String[]::new));
    try (var files=Files.list(work)) {assertFalse(files.anyMatch(path->path.toString().endsWith(".mbtiles")));}
    target=new ArrayList<>(options);
    target.addAll(List.of("--output="+mbtiles,"--tmpdir="+work.resolve("sdk-reference")));
    RbtMain.main(target.toArray(String[]::new));
    PublicRenderPmtiles.write(mbtiles,bridge,work.resolve("legacy-assembly"),plan,0,16*MIB);
    try (var actual=new DirectPmtilesReader(direct); var expected=new DirectPmtilesReader(bridge)) {
      assertEquals(expected.addressed,actual.addressed);
      assertEquals(expected.minZoom,actual.minZoom);
      assertEquals(expected.maxZoom,actual.maxZoom);
      assertArrayEquals(expected.bounds,actual.bounds);
      for (String key : List.of("vector_layers","rbt:implemented_layers","rbt:public_render_plan_sha256","format","minzoom","maxzoom"))
        assertEquals(expected.metadata.path(key),actual.metadata.path(key),key);
      expected.visit((id,tile)->assertArrayEquals(tile,actual.tile(id),"PMTiles address "+id));
    }

    Set<String> layers=Set.of("park_polygon");
    var contract=new LayerContract(Path.of("config/layer-contract.json"));
    Path build=Path.of(direct+".build.json");
    var routine=DirectPmtilesValidation.verifyProducer(direct,build,layers,"regional","routine",contract,false,plan,bounds,"reference-2026-09");
    assertEquals("pass",routine.get("status"));
    assertTrue(((Number)routine.get("sampledTiles")).longValue()>0);
    assertTrue(((Number)routine.get("sampledTiles")).longValue()<=28);
    assertEquals(sha(direct),routine.get("archiveSha256"));
    var deep=DirectPmtilesValidation.verifyProducer(direct,build,layers,"regional","deep",contract,false,plan,bounds,"reference-2026-09");
    assertEquals("pass",deep.get("status"));
    assertEquals("pass",DirectPmtilesValidation.scanStandalone(direct,layers,contract).get("status"));
    assertThrows(java.io.IOException.class,()->DirectPmtilesValidation.verifyProducer(
        direct,build,layers,"regional","routine",contract,false,"a".repeat(64),bounds,"reference-2026-09"));
    assertThrows(java.io.IOException.class,()->DirectPmtilesValidation.verifyProducer(
        direct,build,layers,"planet","routine",contract,false,plan,bounds,"reference-2026-09"));
    var mismatch=assertThrows(java.io.IOException.class,()->DirectPmtilesValidation.verifyProducer(
        direct,build,layers,"regional","routine",contract,false,plan,bounds,"upstream"));
    assertTrue(mismatch.getMessage().contains("tag compatibility metadata"));
  }
}
