package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.zip.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ProducerRunTest {
  @TempDir Path temporary;
  private static final ObjectMapper JSON=new ObjectMapper();

  @Test void managedBuildUsesShortAttemptJoinPathUnlessItHasASeparateJoinLease() {
    var plan=JSON.createObjectNode();
    plan.putObject("render").put("format","pmtiles");
    var step=JSON.createObjectNode().put("id","render-pmtiles").put("command","build");
    Path scratch=temporary.resolve("supervision").resolve("s-attempt");
    String expected="--rbt-join-scratch-dir="+scratch.resolve("joins");
    assertEquals(expected,ProducerRun.defaultManagedJoinScratch(plan,step,true,scratch));
    assertNull(ProducerRun.defaultManagedJoinScratch(plan,step,false,scratch));
    assertNull(ProducerRun.defaultManagedJoinScratch(plan,step,true,null));
    assertNull(ProducerRun.defaultManagedJoinScratch(plan,step.deepCopy().put("command","verify"),true,scratch));
    var volumes=plan.putObject("scratchVolumes");
    volumes.putObject("node");
    assertEquals(expected,ProducerRun.defaultManagedJoinScratch(plan,step,true,scratch));
    volumes.putObject("join");
    assertNull(ProducerRun.defaultManagedJoinScratch(plan,step,true,scratch));
  }

  @Test void checksEveryLeafEntrypointBeforeStartingAnyStage() throws Exception {
    Path context=Files.createDirectory(temporary.resolve("context"));
    var plan=JSON.createObjectNode().put("schema","bst.java-producer-run/v1")
        .put("context",context.toString()).put("work",temporary.resolve("run").toString()).put("memoryMiB",1024);
    var steps=plan.putArray("steps");
    for(String command:List.of("doctor","missing-command")) {
      var step=steps.addObject().put("id",command).put("command",command).put("heapMiB",256);
      step.putArray("arguments");step.putArray("inputs");step.putArray("outputs");
    }
    Path request=temporary.resolve("plan.json");Files.writeString(request,JSON.writeValueAsString(plan));
    assertThrows(IllegalArgumentException.class,()->ProducerRun.run(request));
    assertFalse(Files.exists(temporary.resolve("run")));
    assertThrows(IllegalArgumentException.class,()->RbtCli.requireLeafCommand("run"));
  }

  @Test void tinyInputsResumeAcrossFreshJvmInvocationsAndRejectChangedSources() throws Exception {
    Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"));
    Path root=temporary.toRealPath(),context=Files.createDirectory(root.resolve("context"));
    Path archive=root.resolve("source.zip");
    try(var output=new ZipOutputStream(Files.newOutputStream(archive))){output.putNextEntry(new ZipEntry("fixture.csv"));output.write("id,name\n1,test\n".getBytes());output.closeEntry();}
    Path catalog=root.resolve("catalog.json");
    var source=JSON.createObjectNode();source.putArray("entries").addObject().put("id","fixture").put("path","auxiliary/fixture.zip")
      .put("format","csv").put("zipped",true).put("localSource",archive.toString());
    Files.writeString(catalog,JSON.writeValueAsString(source));
    Path request=root.resolve("acquisition.json"),result=root.resolve("acquisition-result.json");
    Files.writeString(request,JSON.writeValueAsString(Map.of("catalog",catalog.toString(),"store",root.resolve("store").toString(),
      "cohort",root.resolve("cohort").toString(),"offline",true,"maxAgeSeconds",0)));
    var plan=JSON.createObjectNode().put("schema","bst.java-producer-run/v1").put("context",context.toString()).put("work",root.resolve("run").toString()).put("memoryMiB",1024);
    var step=plan.putArray("steps").addObject().put("id","acquire").put("command","acquire").put("heapMiB",256).put("threads",2);
    step.putArray("arguments").add("static").add("--request").add(request.toString()).add("--result").add(result.toString());
    step.putArray("inputs").add(catalog.toString()).add(archive.toString()).add(request.toString());
    step.putArray("outputs").add(result.toString()).add(root.resolve("cohort/static-sources.json").toString());
    Path file=root.resolve("plan.json");Files.writeString(file,JSON.writeValueAsString(plan));
    assertEquals(0,invoke(file,root.resolve("first.log")));
    var supervision=JSON.readTree(root.resolve("run/result.json").toFile());
    var initial=supervision.path("kernel");var terminal=supervision.path("kernelFinal");
    for(String key:List.of("limitFlags","processCommitLimitBytes","aggregateCommitLimitBytes"))assertEquals(initial.path(key),terminal.path(key),key);
    assertTrue(terminal.path("peakProcessMemoryUsedBytes").asLong()>0);
    assertTrue(terminal.path("peakJobMemoryUsedBytes").asLong()>=initial.path("peakJobMemoryUsedBytes").asLong());
    byte[] accepted=Files.readAllBytes(root.resolve("run/steps/acquire/accepted.json"));
    assertEquals(0,invoke(file,root.resolve("second.log")));
    assertTrue(Files.readString(root.resolve("second.log")).contains("REUSE acquire"));
    assertArrayEquals(accepted,Files.readAllBytes(root.resolve("run/steps/acquire/accepted.json")));
    Files.writeString(archive,"changed input");
    assertNotEquals(0,invoke(file,root.resolve("changed.log")));
    assertEquals("failed",JSON.readTree(root.resolve("run/result.json").toFile()).path("status").asText());
  }

  private int invoke(Path plan,Path log) throws Exception {
    var command=List.of(Path.of(System.getProperty("java.home"),"bin/java.exe").toString(),"-Xmx256m","-XX:ActiveProcessorCount=2","--enable-native-access=ALL-UNNAMED",
      "-cp",System.getProperty("java.class.path"),RbtCli.class.getName(),"run","--request",plan.toString());
    Process child=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile()).start();
    try{assertTrue(child.waitFor(60,TimeUnit.SECONDS),"Tiny fixture exceeded its qualification deadline");return child.exitValue();}
    finally{if(child.isAlive()){child.destroyForcibly();child.waitFor();}}
  }
}
