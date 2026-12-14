package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RenderCheckpointTest {
  @TempDir Path work;
  private static final ObjectMapper JSON=new ObjectMapper();
  private static final Path INPUT=Path.of("src/test/resources/fixtures/complete-reserve.osm.pbf");

  @org.junit.jupiter.api.BeforeEach
  void usePhysicalWorkDirectory() throws Exception { work=work.toRealPath(); }

  @Test void resumesAfterArchiveFailureAndRetiresOnlyOnceTheReplacementIsPublished() throws Exception {
    Path checkpoint=work.resolve("checkpoint"), failed=work.resolve("failed.pmtiles");
    var create=arguments(failed,work.resolve("first-sdk"));
    create.addAll(List.of("--rbt-render-checkpoint="+checkpoint,"--rbt-pmtiles-maximum-bytes=16385"));
    var initialFailure=assertThrows(Exception.class,()->RbtMain.main(create.toArray(String[]::new)));
    assertFalse(Files.exists(failed));
    assertTrue(Files.isRegularFile(checkpoint.resolve("seal.json")),()->{
      var log=new java.io.StringWriter();
      initialFailure.printStackTrace(new java.io.PrintWriter(log));
      return log.toString();
    });
    assertTrue(Files.isDirectory(checkpoint.resolve("feature.db")));

    Path resumed=work.resolve("resumed.pmtiles"), straight=work.resolve("straight.pmtiles");
    var resume=arguments(resumed,work.resolve("resume-sdk"));
    resume.addAll(List.of("--rbt-render-checkpoint="+checkpoint,"--rbt-render-checkpoint-mode=resume"));
    RbtMain.main(resume.toArray(String[]::new));
    RbtMain.main(arguments(straight,work.resolve("straight-sdk")).toArray(String[]::new));
    try (var actual=new DirectPmtilesReader(resumed);var expected=new DirectPmtilesReader(straight)) {
      assertEquals(expected.addressed,actual.addressed);
      expected.visit((id,tile)->assertArrayEquals(tile,actual.tile(id)));
      assertEquals(expected.metadata.path("vector_layers"),actual.metadata.path("vector_layers"));
    }
    var build=JSON.readTree(Path.of(resumed+".build.json").toFile());
    assertTrue(build.path("renderCheckpoint").path("resumed").asBoolean());
    assertEquals("complete-source-stage",build.path("sourceGeometryPolicy").path("sourceStageStatus").asText());
    assertTrue(Files.isRegularFile(work.resolve("resumed.pmtiles.source-geometry.json")));
    assertTrue(Files.isRegularFile(checkpoint.resolve("retired.json")));
    assertFalse(Files.exists(checkpoint.resolve("feature.db")));
  }

  @Test void refusesUnsealedGenerationsWrongPlansAndMutatedChunks() throws Exception {
    Path temporary=work.resolve("sdk"),output=work.resolve("output.pmtiles"),root=work.resolve("generation");
    var identity=JSON.createObjectNode().put("planSha256","exact");
    try (var checkpoint=RenderCheckpoint.open(root.toString(),"create",temporary,INPUT,output,"0,0,1,1")) {
      Files.createDirectory(root.resolve("feature.db"));
      Files.write(root.resolve("feature.db/chunk1"),new byte[]{1,2});
      Files.write(root.resolve("feature.db/feature.db.strings"),new byte[]{3,4});
      Files.writeString(root.resolve("feature.db/feature.db.manifest"),
        "{\"chunks\":[{\"filename\":\"chunk1\",\"itemCount\":1,\"bytesInMemory\":256}],\"totalFeatures\":1}");
      assertThrows(Exception.class,()->RenderCheckpoint.open(root.toString(),"create",temporary,INPUT,output,"0,0,1,1"));
      checkpoint.beforeArchive(identity,()->Map.of("processingFailures",0));
    }
    try (var checkpoint=RenderCheckpoint.open(root.toString(),"resume",temporary,INPUT,output,"0,0,1,1")) {
      assertThrows(Exception.class,()->checkpoint.verifyResume(JSON.createObjectNode().put("planSha256","wrong")));
      checkpoint.verifyResume(identity);
      assertTrue(checkpoint.resuming());
    }
    Files.write(root.resolve("feature.db/chunk1"),new byte[]{9,9},StandardOpenOption.TRUNCATE_EXISTING);
    try (var checkpoint=RenderCheckpoint.open(root.toString(),"resume",temporary,INPUT,output,"0,0,1,1")) {
      assertThrows(java.io.IOException.class,()->checkpoint.verifyResume(identity));
    }
    Path unsealed=Files.createDirectory(work.resolve("unsealed"));
    try (var checkpoint=RenderCheckpoint.open(unsealed.toString(),"resume",temporary,INPUT,output,"0,0,1,1")) {
      assertThrows(java.io.IOException.class,()->checkpoint.verifyResume(identity));
    }
  }

  @Test void managedRetirementRequiresTheExactAcceptedSealAndIsIdempotent() throws Exception {
    Path root=work.resolve("managed-checkpoint");
    com.fasterxml.jackson.databind.node.ObjectNode accepted;
    try (var checkpoint=RenderCheckpoint.open(root.toString(),"create",work.resolve("sdk"),INPUT,work.resolve("output.pmtiles"),"0,0,1,1")) {
      Files.createDirectory(root.resolve("feature.db"));
      Files.write(root.resolve("feature.db/chunk1"),new byte[]{1,2});
      Files.write(root.resolve("feature.db/feature.db.strings"),new byte[]{3,4});
      Files.writeString(root.resolve("feature.db/feature.db.manifest"),
        "{\"chunks\":[{\"filename\":\"chunk1\",\"itemCount\":1,\"bytesInMemory\":256}],\"totalFeatures\":1}");
      checkpoint.beforeArchive(JSON.createObjectNode().put("planSha256","exact"),()->Map.of());
      accepted=JSON.valueToTree(checkpoint.report());
    }
    assertThrows(java.io.IOException.class,()->RenderCheckpoint.retireAccepted(root,accepted.deepCopy().put("sealSha256","0".repeat(64))));
    assertTrue(Files.isRegularFile(root.resolve("feature.db/chunk1")));
    RenderCheckpoint.retireAccepted(root,accepted);
    RenderCheckpoint.retireAccepted(root,accepted);
    assertFalse(Files.exists(root.resolve("feature.db")));
    assertEquals(2,JSON.readTree(root.resolve("retired.json").toFile()).path("sortedChunkBytesRetired").intValue());
  }

  private static ArrayList<String> arguments(Path output,Path tmp) {
    return new ArrayList<>(List.of("--osm-path="+INPUT,"--output="+output,"--tmpdir="+tmp,
      "--layers=park_polygon","--threads=2","--minzoom=9","--bounds=17.4,58.7,18.9,59.8",
      "--rbt-pmtiles-minimum-free-bytes=0"));
  }
}
