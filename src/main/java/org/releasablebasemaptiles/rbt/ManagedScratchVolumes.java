package org.releasablebasemaptiles.rbt;

import static org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.*;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;

/** Optional public-render scratch placement, admitted by physical FileStore. */
final class ManagedScratchVolumes {
  static final String SCHEMA = "bst.rbt.scratch-volumes/v1";
  private ManagedScratchVolumes() {}
  record Selection(String role, Path root, long capacityBytes, long minimumFreeBytes) {}
  record Demand(long capacityBytes, long minimumFreeBytes) {
    Demand plus(long capacity, long reserve) {
      return new Demand(Math.addExact(capacityBytes, capacity), Math.max(minimumFreeBytes, reserve));
    }
  }
  static List<Selection> selections(JsonNode policy) throws IOException {
    if (policy.isMissingNode()) return List.of();
    require(policy.isObject() && SCHEMA.equals(policy.path("schema").asText()), "Versioned scratchVolumes required");
    for (var field : policy.properties()) require(Set.of("schema", "node", "join").contains(field.getKey()), "Unknown scratch volume field");
    var result = new ArrayList<Selection>();
    for (String role : List.of("node", "join")) {
      var value = policy.path(role);
      if (value.isMissingNode()) continue;
      require(value.isObject(), "Scratch role must be an object");
      for (var field : value.properties()) require(Set.of("root", "capacityBytes", "minimumFreeBytes").contains(field.getKey()), "Unknown scratch role field");
      result.add(new Selection(role, physical(Path.of(text(value,"root"))), number(value,"capacityBytes",false), number(value,"minimumFreeBytes",true)));
    }
    require(!result.isEmpty(), "Select node and/or join scratch volume");
    for (var left : result) for (var right : result)
      if (left != right) require(!overlaps(left.root(),right.root()), "Scratch role roots must be disjoint");
    return List.copyOf(result);
  }
  private static long number(JsonNode value,String key,boolean zero) throws IOException {
    require(value.path(key).isIntegralNumber() && value.path(key).canConvertToLong(), "Integral scratch capacity/reserve required");
    long result=value.path(key).longValue();require(result >= (zero?0:1),"Invalid scratch capacity/reserve");return result;
  }
  static Path physical(Path requested) throws IOException {
    require(requested.isAbsolute() && requested.normalize().equals(requested) && requested.getParent()!=null,"Absolute non-root scratch path required");
    require(GeneratedPaths.canonical(requested).equals(requested),"Physical scratch path required");
    for (Path parent=requested;parent!=null;parent=parent.getParent())
      require(!Files.isSymbolicLink(parent) && (!Files.exists(parent,LinkOption.NOFOLLOW_LINKS) || parent.toRealPath().equals(parent)),"Linked scratch path is forbidden");
    return requested;
  }
  private static boolean overlaps(Path left,Path right) {return left.startsWith(right)||right.startsWith(left);}
  private static FileStore store(Path root) throws IOException {
    Path existing=root;while(!Files.exists(existing,LinkOption.NOFOLLOW_LINKS))existing=existing.getParent();return Files.getFileStore(existing);
  }
  static Map<FileStore,Demand> demands(List<Selection> selected,Path work,long scratch,long archive,long reserve) throws IOException {
    var result=new LinkedHashMap<FileStore,Demand>();result.put(store(work),new Demand(Math.addExact(scratch,archive),reserve));
    for(var item:selected){var volume=store(item.root());result.put(volume,result.getOrDefault(volume,new Demand(0,0)).plus(item.capacityBytes(),item.minimumFreeBytes()));}
    return result;
  }
  static void validate(JsonNode policy,Path work,Collection<Path> protectedInputs,long scratch,long archive,long reserve) throws IOException {
    if(policy.isMissingNode())return;
    var selected=selections(policy);
    for(var item:selected){
      require(!overlaps(item.root(),work),"Separate scratch root overlaps render work");
      for(Path input:protectedInputs)require(!overlaps(item.root(),GeneratedPaths.canonical(input)),"Scratch root overlaps protected render input");
    }
    boolean resume=Files.isRegularFile(work.resolve("render-plan.json"),LinkOption.NOFOLLOW_LINKS);
    for(var entry:demands(selected,work,scratch,archive,reserve).entrySet()){
      long required=resume?entry.getValue().minimumFreeBytes():Math.addExact(entry.getValue().capacityBytes(),entry.getValue().minimumFreeBytes());
      require(entry.getKey().getUsableSpace()>=required,"Insufficient aggregate FileStore capacity for managed render scratch/archive/reserve");
    }
  }
  static Lease open(JsonNode plan,Path attempt) throws Exception {
    if(!plan.has("scratchVolumes"))return null;
    Path work=Path.of(plan.path("work").asText()).getParent();var render=plan.path("render");
    require("bst.rbt.render/v1".equals(render.path("schema").asText()),"Separate scratch volumes require a public render plan");
    var inputs=new ArrayList<Path>();inputs.add(Path.of(plan.path("context").asText()));
    for(var step:plan.path("steps"))for(var input:step.path("inputs"))inputs.add(Path.of(input.asText()));
    var checkpoint=render.path("checkpoint");
    if(checkpoint.has("directory"))inputs.add(Path.of(checkpoint.path("directory").asText()));
    validate(plan.path("scratchVolumes"),work,inputs,render.path("scratchBytes").asLong(),render.path("maximumArchiveBytes").asLong(),plan.path("minimumFreeBytes").asLong());
    return new Lease(selections(plan.path("scratchVolumes")),work,attempt,demands(selections(plan.path("scratchVolumes")),work,render.path("scratchBytes").asLong(),render.path("maximumArchiveBytes").asLong(),plan.path("minimumFreeBytes").asLong()));
  }
  static void environment(ProcessBuilder builder,boolean managed) throws IOException {
    if(!managed)return;
    String inherited=builder.environment().get("PLANETILER_TEMP_NODES");
    require(inherited==null||inherited.isBlank(),"Managed render rejects inherited PLANETILER_TEMP_NODES; declare scratchVolumes.node explicitly");
    builder.environment().remove("PLANETILER_TEMP_NODES");
  }
  static void verifyEvidence(JsonNode receipt) throws IOException {
    if(!receipt.has("scratchVolumes"))return;
    var evidence=receipt.path("scratchVolumes");
    require(SCHEMA.equals(evidence.path("schema").asText()),"Scratch volume acceptance schema differs");
    for(String name:List.of("admission","cleanup")){
      var pin=evidence.path(name);Path path=physical(Path.of(text(pin,"path")));
      String digest;
      try { digest=sha(path); } catch(IOException failure) { throw failure; } catch(Exception failure) { throw new IOException("Cannot verify scratch evidence digest",failure); }
      require(Files.size(path)==pin.path("bytes").asLong(-1)&&digest.equals(pin.path("sha256").asText()),"Accepted scratch volume evidence changed");
    }
    var cleanup=read(Path.of(evidence.path("cleanup").path("path").asText()));
    require(SCHEMA.equals(cleanup.path("schema").asText())&&"retired".equals(cleanup.path("status").asText()),"Scratch volume cleanup is incomplete");
    for(var owned:cleanup.path("owned").properties())require(!Files.exists(Path.of(owned.getValue().asText()),LinkOption.NOFOLLOW_LINKS),"Retired scratch lease reappeared");
  }

  static final class Lease implements AutoCloseable {
    private final Map<String,Path> owned=new LinkedHashMap<>();
    private final Map<Path,JsonNode> markers=new LinkedHashMap<>();
    private final Map<Path,FileChannel> channels=new LinkedHashMap<>();
    private final List<FileLock> locks=new ArrayList<>();
    private final List<Selection> selected;
    private final Map<FileStore,Demand> admitted;
    private final Path work,attempt;
    private boolean closed;
    Lease(List<Selection> selected,Path work,Path attempt,Map<FileStore,Demand> admitted) throws Exception {
      this.selected=selected;this.work=work;this.attempt=attempt;this.admitted=admitted;
      try {
        for(var selection:selected){
          Path root=selection.root();physical(root);Files.createDirectories(root);physical(root);
          physical(root.resolve(".scratch.lock"));
          var channel=FileChannel.open(root.resolve(".scratch.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
          channels.put(root,channel);var lock=channel.tryLock();require(lock!=null,"Scratch root already owned");locks.add(lock);
          Path owner=physical(root.resolve("owner.json"));
          var binding=object().put("schema",SCHEMA).put("work",work.toString()).put("role",selection.role());
          if(Files.exists(owner,LinkOption.NOFOLLOW_LINKS))require(same(read(owner),binding),"Scratch root belongs to another render");
          else {
            try(var entries=Files.list(root)){require(entries.allMatch(p->p.getFileName().toString().equals(".scratch.lock")),"Fresh scratch root contains unowned files");}
            publish(owner,binding);
          }
          Path directory=root.resolve("attempt-"+UUID.randomUUID());Files.createDirectory(directory);physical(directory);
          owned.put(selection.role(),directory);
          Path marker=directory.resolve("lease.json");
          publish(marker,object().put("schema",SCHEMA).put("work",work.toString()).put("attempt",attempt.toString()).put("role",selection.role()));
          markers.put(directory,JSON.valueToTree(SourceAcquisitionSupport.identity(marker)));
        }
        publish(attempt.resolve("scratch-volumes.json"),JSON.valueToTree(snapshot("admitted",0)));
      } catch(Exception failure){try{close();}catch(Exception cleanup){failure.addSuppressed(cleanup);}throw failure;}
    }
    List<String> arguments(){
      var result=new ArrayList<String>();
      if(owned.containsKey("node"))result.add("--temp-nodes="+owned.get("node").resolve("nodes.db"));
      if(owned.containsKey("join"))result.add("--rbt-join-scratch-dir="+owned.get("join").resolve("joins"));
      return result;
    }
    void checkReserves() throws IOException {
      for(var selection:selected){physical(selection.root());require(admitted.containsKey(store(selection.root())),"Scratch physical FileStore changed");}
      for(var entry:admitted.entrySet())require(entry.getKey().getUsableSpace()>=entry.getValue().minimumFreeBytes(),"Managed scratch physical reserve exhausted");
    }
    private Map<String,Object> snapshot(String status,long bytes) throws IOException {
      var result=new LinkedHashMap<String,Object>();result.put("schema",SCHEMA);result.put("status",status);result.put("work",work.toString());var ownedPaths=new LinkedHashMap<String,String>();owned.forEach((role,path)->ownedPaths.put(role,path.toString()));
      result.put("owned",ownedPaths);result.put("leaseMarkers",markers);result.put("reclaimedBytes",bytes);
      var volumes=new ArrayList<Map<String,Object>>();
      for(var selection:selected)volumes.add(Map.of("role",selection.role(),"root",selection.root().toString(),"capacityBytes",selection.capacityBytes(),"minimumFreeBytes",selection.minimumFreeBytes(),"fileStore",store(selection.root()).toString()));
      result.put("volumes",volumes);
      var aggregates=new ArrayList<Map<String,Object>>();
      for(var entry:admitted.entrySet())aggregates.add(Map.of("fileStore",entry.getKey().toString(),"capacityBytes",entry.getValue().capacityBytes(),"minimumFreeBytes",entry.getValue().minimumFreeBytes(),"usableBytes",entry.getKey().getUsableSpace()));
      result.put("fileStores",aggregates);return result;
    }
    JsonNode evidence() throws Exception {
      require(closed,"Scratch volume closure must precede acceptance");
      var result=object().put("schema",SCHEMA);
      result.set("admission",PrepareSourceReaders.pin(attempt.resolve("scratch-volumes.json")));
      result.set("cleanup",PrepareSourceReaders.pin(attempt.resolve("scratch-volumes-cleanup.json")));
      return result;
    }
    @Override public void close() throws Exception {
      if(closed)return;closed=true;Exception problem=null;long bytes=0;
      try {
        var all=new ArrayList<Path>();
        for(Path directory:owned.values()){
          physical(directory);
          Path marker=physical(directory.resolve("lease.json"));
          require(SourceAcquisitionSupport.matchesIdentity(marker,markers.get(directory)),"Scratch lease ownership identity changed");
          List<Path> paths;
          try(var tree=Files.walk(directory)){paths=tree.sorted(Comparator.reverseOrder()).toList();}
          for(Path path:paths){physical(path);require(path.startsWith(directory),"Scratch cleanup escaped ownership");
            if(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS))bytes=Math.addExact(bytes,Files.size(path));
            else require(Files.isDirectory(path,LinkOption.NOFOLLOW_LINKS),"Unexpected scratch entry");}
          all.addAll(paths);
        }
        checkpoint(attempt.resolve("scratch-volumes-cleanup.json"),JSON.valueToTree(snapshot("retiring",bytes)));
        for(Path path:all)Files.delete(path);
        checkpoint(attempt.resolve("scratch-volumes-cleanup.json"),JSON.valueToTree(snapshot("retired",bytes)));
      }catch(Exception failure){problem=failure;}
      finally {
        for(var lock:locks)try{lock.close();}catch(Exception failure){if(problem==null)problem=failure;else problem.addSuppressed(failure);}
        for(var channel:channels.values())try{channel.close();}catch(Exception failure){if(problem==null)problem=failure;else problem.addSuppressed(failure);}
      }
      if(problem!=null)throw problem;
    }
  }
}