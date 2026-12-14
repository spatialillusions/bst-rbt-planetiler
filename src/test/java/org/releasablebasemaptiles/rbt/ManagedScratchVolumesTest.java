package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManagedScratchVolumesTest {
  @TempDir Path temporary;
  private Path root() throws IOException {return temporary.toRealPath();}
  private com.fasterxml.jackson.databind.node.ObjectNode policy(Path root) {
    var result=object().put("schema",ManagedScratchVolumes.SCHEMA);
    result.putObject("node").put("root",root.resolve("absent/node").toString()).put("capacityBytes",100).put("minimumFreeBytes",20);
    result.putObject("join").put("root",root.resolve("absent/join").toString()).put("capacityBytes",200).put("minimumFreeBytes",30);
    return result;
  }
  @Test void inspectionIsReadOnlyAndAggregatesOnePhysicalStore() throws Exception {
    Path root=root(),work=root.resolve("run/render");var policy=policy(root);
    ManagedScratchVolumes.validate(policy,work,List.of(root.resolve("context")),400,500,40);
    assertFalse(Files.exists(root.resolve("absent")));assertFalse(Files.exists(work));
    var demands=ManagedScratchVolumes.demands(ManagedScratchVolumes.selections(policy),work,400,500,40);
    assertEquals(1,demands.size());var demand=demands.values().iterator().next();
    assertEquals(1200,demand.capacityBytes());assertEquals(40,demand.minimumFreeBytes());
  }
  @Test void aggregateCapacityRejectsSameStoreOvercommit() throws Exception {
    Path root=root();var policy=policy(root);
    long free=Files.getFileStore(root).getUsableSpace();
    ((com.fasterxml.jackson.databind.node.ObjectNode)policy.path("node")).put("capacityBytes",free);
    ((com.fasterxml.jackson.databind.node.ObjectNode)policy.path("join")).put("capacityBytes",free);
    assertThrows(IOException.class,()->ManagedScratchVolumes.validate(policy,root.resolve("render"),List.of(root.resolve("context")),1,1,0));
    assertFalse(Files.exists(root.resolve("absent")));
  }
  @Test void differentPhysicalStoresRemainSeparateWithoutWritingThem() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(Path.of("D:/")));
    Path root=root();var selected=ManagedScratchVolumes.selections(policy(root));
    var second=new ManagedScratchVolumes.Selection("join",Path.of("D:/geodata/Temp/resource-read-only-demand-test"),300,50);
    var demands=ManagedScratchVolumes.demands(List.of(selected.getFirst(),second),root.resolve("render"),400,500,40);
    assertEquals(2,demands.size());assertEquals(1300,demands.values().stream().mapToLong(ManagedScratchVolumes.Demand::capacityBytes).sum());
  }
  @Test void missingParentsLeaseCleanupAndSameRunReopen() throws Exception {
    Path root=root(),work=root.resolve("run/render"),attempt=Files.createDirectories(root.resolve("attempt"));
    var selected=ManagedScratchVolumes.selections(policy(root));var admitted=ManagedScratchVolumes.demands(selected,work,1,1,0);
    try(var lease=new ManagedScratchVolumes.Lease(selected,work,attempt,admitted)) {
      var options=lease.arguments();assertEquals(2,options.size());
      Path node=Path.of(options.getFirst().substring("--temp-nodes=".length()));
      Files.writeString(node,"disposable node store");
      Path join=Path.of(options.getLast().substring("--rbt-join-scratch-dir=".length()));
      Files.createDirectories(join);Files.writeString(join.resolve("joins.sqlite"),"disposable joins");lease.checkReserves();
    }
    var cleanup=read(attempt.resolve("scratch-volumes-cleanup.json"));assertEquals("retired",cleanup.path("status").asText());
    assertTrue(cleanup.path("reclaimedBytes").asLong()>0);assertEquals(1,cleanup.path("fileStores").size());
    for(var selection:selected)try(var files=Files.list(selection.root())){assertTrue(files.noneMatch(path->path.getFileName().toString().startsWith("attempt-")));}
    try(var lease=new ManagedScratchVolumes.Lease(selected,work,Files.createDirectory(root.resolve("attempt2")),admitted)){assertEquals(2,lease.arguments().size());}
  }
  @Test void ownershipConflictAndProtectedInputOverlapReject() throws Exception {
    Path root=root();var policy=policy(root);Path work=root.resolve("render");
    assertThrows(IOException.class,()->ManagedScratchVolumes.validate(policy,work,List.of(root.resolve("absent")),1,1,0));
    var selected=ManagedScratchVolumes.selections(policy);var admitted=ManagedScratchVolumes.demands(selected,work,1,1,0);
    try(var first=new ManagedScratchVolumes.Lease(selected,work,Files.createDirectory(root.resolve("first")),admitted)) {
      assertThrows(Exception.class,()->new ManagedScratchVolumes.Lease(selected,work,Files.createDirectory(root.resolve("concurrent")),admitted));
    }
    assertThrows(IOException.class,()->new ManagedScratchVolumes.Lease(selected,root.resolve("other-render"),Files.createDirectory(root.resolve("foreign")),admitted));
  }
  @Test void actualRuntimeReserveAndEnvironmentConflictAreGates() throws Exception {
    Path root=root(),work=root.resolve("render");var selected=ManagedScratchVolumes.selections(policy(root));
    var volumes=ManagedScratchVolumes.demands(selected,work,1,1,0);
    var exhausted=new LinkedHashMap<FileStore,ManagedScratchVolumes.Demand>();
    for(var volume:volumes.keySet())exhausted.put(volume,new ManagedScratchVolumes.Demand(1,Long.MAX_VALUE));
    try(var lease=new ManagedScratchVolumes.Lease(selected,work,Files.createDirectory(root.resolve("attempt")),exhausted)) {
      assertThrows(IOException.class,lease::checkReserves);
    }
    var builder=new ProcessBuilder("unused");builder.environment().put("PLANETILER_TEMP_NODES",root.resolve("unadmitted").toString());
    assertThrows(IOException.class,()->ManagedScratchVolumes.environment(builder,true));
    builder.environment().remove("PLANETILER_TEMP_NODES");ManagedScratchVolumes.environment(builder,true);
  }
  @Test void actualChildBuildUsesBothLeasedPathsWithMarkerOutsideFreshJoinDirectory() throws Exception {
    Path root=root(),work=root.resolve("render");var policy=policy(root);
    Path longJoin=root.resolve("j".repeat(Math.max(1,175-root.toString().length()-1)));
    ((com.fasterxml.jackson.databind.node.ObjectNode)policy.path("join")).put("root",longJoin.toString());
    var selected=ManagedScratchVolumes.selections(policy);
    Path attempt=Files.createDirectory(root.resolve("attempt")),output=root.resolve("fixture.pmtiles"),log=root.resolve("build.log");
    var lease=new ManagedScratchVolumes.Lease(selected,work,attempt,ManagedScratchVolumes.demands(selected,work,1,1,0));
    try(lease){
      var options=lease.arguments();Path node=Path.of(options.getFirst().substring("--temp-nodes=".length()));
      Path join=Path.of(options.getLast().substring("--rbt-join-scratch-dir=".length()));
      assertFalse(Files.exists(join));assertTrue(Files.isRegularFile(join.getParent().resolve("lease.json")));
      assertTrue(join.toString().length()>=220);assertTrue(join.resolve("j.sqlite").toString().length()<260);
      String launcher=System.getProperty("os.name").startsWith("Windows")?"java.exe":"java";
      var command=new ArrayList<>(List.of(Path.of(System.getProperty("java.home"),"bin",launcher).toString(),
          "--enable-native-access=ALL-UNNAMED","-Xmx512m","-XX:ActiveProcessorCount=2","-cp",System.getProperty("java.class.path"),RbtMain.class.getName(),
          "--osm-path="+Path.of("src/test/resources/fixtures/complete-reserve.osm.pbf").toRealPath(),
          "--layers=park_polygon","--threads=2","--minzoom=9","--maxzoom=13","--bounds=17.4,58.7,18.9,59.8",
          "--output="+output,"--tmpdir="+root.resolve("sdk"),"--rbt-pmtiles-maximum-bytes=16777216","--rbt-pmtiles-minimum-free-bytes=0"));
      command.addAll(options);
      var builder=new ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log.toFile());ManagedScratchVolumes.environment(builder,true);
      Process child=builder.start();
      try{assertTrue(child.waitFor(60,java.util.concurrent.TimeUnit.SECONDS),"Tiny child fixture exceeded its explicit test deadline");assertEquals(0,child.exitValue(),()->{try{return Files.readString(log);}catch(IOException error){return error.toString();}});}
      finally{if(child.isAlive()){child.destroyForcibly();child.waitFor();}}
      assertTrue(Files.size(output)>512);assertTrue(Files.isRegularFile(Path.of(output+".build.json")));
      assertTrue(Files.readString(log).contains("temp_nodes="+node));
      assertTrue(Files.readString(log).contains("rbt_join_scratch_dir="+join));
    }
    assertEquals("retired",read(attempt.resolve("scratch-volumes-cleanup.json")).path("status").asText());
  }

  @Test void acceptancePinsCleanupAndRejectsRetiredLeaseReappearance() throws Exception {
    Path root=root(),work=root.resolve("render");var selected=ManagedScratchVolumes.selections(policy(root));
    var lease=new ManagedScratchVolumes.Lease(selected,work,Files.createDirectory(root.resolve("attempt")),ManagedScratchVolumes.demands(selected,work,1,1,0));
    Path node=Path.of(lease.arguments().getFirst().substring("--temp-nodes=".length()));
    lease.close();var receipt=object();receipt.set("scratchVolumes",lease.evidence());
    ManagedScratchVolumes.verifyEvidence(receipt);
    Files.createDirectory(node.getParent());
    assertThrows(IOException.class,()->ManagedScratchVolumes.verifyEvidence(receipt));Files.delete(node.getParent());
    Files.writeString(Path.of(receipt.path("scratchVolumes").path("cleanup").path("path").asText()),"{}");
    assertThrows(IOException.class,()->ManagedScratchVolumes.verifyEvidence(receipt));
  }

  @Test void changedLeaseIdentityRejectsCleanupBeforeDeletingPayload() throws Exception {
    Path root=root(),work=root.resolve("render");var selected=ManagedScratchVolumes.selections(policy(root));
    var lease=new ManagedScratchVolumes.Lease(selected,work,Files.createDirectory(root.resolve("attempt")),ManagedScratchVolumes.demands(selected,work,1,1,0));
    Path node=Path.of(lease.arguments().getFirst().substring("--temp-nodes=".length()));
    Files.writeString(node,"preserve on identity mismatch");
    Files.writeString(node.getParent().resolve("lease.json"),"tampered ownership");
    assertThrows(IOException.class,lease::close);
    assertEquals("preserve on identity mismatch",Files.readString(node));
  }

  @Test void junctionRootIsRejectedBeforeAllocation() throws Exception {
    org.junit.jupiter.api.Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Windows"));
    Path root=root(),target=Files.createDirectory(root.resolve("target")),junction=root.resolve("junction");
    var process=new ProcessBuilder("cmd.exe","/c","mklink","/J",junction.toString(),target.toString()).redirectErrorStream(true).start();
    process.getInputStream().transferTo(java.io.OutputStream.nullOutputStream());assertEquals(0,process.waitFor());
    try {assertThrows(IOException.class,()->ManagedScratchVolumes.physical(junction.resolve("child")));}
    finally {Files.delete(junction);}
    assertTrue(Files.isDirectory(target));
  }
}
