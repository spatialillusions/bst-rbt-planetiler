package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onthegomap.planetiler.Planetiler;
import com.onthegomap.planetiler.config.Arguments;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles;

/** Owns the sorted SDK feature store until an archive has been accepted or explicitly retained. */
final class RenderCheckpoint implements AutoCloseable {
  private static final ObjectMapper JSON=new ObjectMapper()
    .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
    .enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
    .enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private static final int MAX_SEAL_BYTES=32<<20, MAX_CHUNKS=100_000;
  private static final String SCHEMA="bst.rbt-post-sort-checkpoint/v1";
  private static final String SEAL="seal.json", FEATURE_DB="feature.db";
  private static final Set<String> NON_SOURCE_ARGS=Set.of("output","tmpdir","layer_stats","force",
    "rbt_render_checkpoint","rbt_render_checkpoint_mode","rbt_pmtiles_maximum_bytes","rbt_pmtiles_minimum_free_bytes",
    "geometry_repair_directory","rbt_geometry_repair_directory","rbt_render_checkpoint_seal_sha256",
    "temp_nodes","rbt_join_scratch_dir");

  @FunctionalInterface interface Evidence { Map<String,Object> collect() throws Exception; }

  private final Path root,features,seal;
  private final java.nio.file.attribute.BasicFileAttributes rootIdentity;
  private final FileChannel lockChannel;
  private final FileLock lock;
  private final boolean resuming;
  private ObjectNode state;
  private String sealSha;

  static RenderCheckpoint open(String requested,String mode,Path temporary,Path input,Path output,String bounds) throws IOException {
    if (requested.isBlank()) return null;
    if (!Set.of("create","resume","auto").contains(mode)) throw new IllegalArgumentException("Invalid checkpoint mode");
    if (bounds.isBlank()) throw new IllegalArgumentException("Render checkpoints require explicit bounds");
    Path proposed=Path.of(requested).toAbsolutePath().normalize();
    Path temp=canonical(temporary), source=canonical(input), target=canonical(output);
    Path resolved=canonical(proposed);
    if (!resolved.equals(proposed) || insideEither(proposed,temp)||insideEither(proposed,source)||insideEither(proposed,target)||
        insideEither(proposed,canonical(Path.of("test-data"))))
      throw new IllegalArgumentException("Render checkpoint must be canonical and separate from SDK scratch, inputs and output");
    boolean resume=mode.equals("resume") || mode.equals("auto") && Files.exists(proposed.resolve(SEAL),LinkOption.NOFOLLOW_LINKS);
    if (!resume) {
      Files.createDirectories(proposed.getParent());
      if (!proposed.getParent().toRealPath().equals(proposed.getParent()))
        throw new IOException("Render checkpoint parent must be canonical: "+proposed.getParent());
      Files.createDirectory(proposed);
    }
    return new RenderCheckpoint(proposed,resume);
  }

  private RenderCheckpoint(Path root,boolean resume) throws IOException {
    this.root=root; this.features=root.resolve(FEATURE_DB); this.seal=root.resolve(SEAL);
    rootIdentity=attributes(root);
    verifyRoot();
    resuming=resume;
    FileChannel channel=FileChannel.open(root.resolve("checkpoint.lock"),StandardOpenOption.CREATE,
      StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
    try {
      lock=channel.tryLock();
      if (lock==null) throw new IOException("Render checkpoint is already in use: "+root);
      lockChannel=channel;
    } catch (IOException|RuntimeException error) { channel.close(); throw error; }
  }

  private static Path canonical(Path path) throws IOException {
    Path absolute=path.toAbsolutePath().normalize(), existing=absolute;
    var missing=new ArrayDeque<Path>();
    while (!Files.exists(existing,LinkOption.NOFOLLOW_LINKS)) {
      missing.addFirst(existing.getFileName());
      existing=existing.getParent();
    }
    Path result=existing.toRealPath();
    for (Path component:missing) result=result.resolve(component);
    return result;
  }

  private static boolean insideEither(Path a,Path b) { return a.startsWith(b)||b.startsWith(a); }
  boolean resuming() { return resuming; }
  Path directory() { return root; }
  Arguments sdkArguments(Arguments args) {
    return Arguments.of("reuse_featuredb",true,"temp_features",features.toString()).orElse(args);
  }

  ObjectNode fingerprint(Arguments args,Path input,Path inputReceipt,Map<String,Object> dependencies,String planSha,String knownSourceSha) throws Exception {
    var values=new TreeMap<>(args.toMap());
    NON_SOURCE_ARGS.forEach(values::remove);
    Path sdk=Path.of(Planetiler.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    if (!Files.isRegularFile(sdk)) throw new IOException("Render checkpoint requires verified SDK runtime JAR");
    Path profile=Path.of(RbtMain.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    String profileSha=Files.isRegularFile(profile)?hash(profile):SourceAcquisitionSupport.codeIdentity(RbtMain.class,RenderCheckpoint.class,DirectTileArchive.class);
    var result=JSON.createObjectNode().put("argumentsSha256",digest(JSON.writeValueAsBytes(values)))
      .put("profileSha256",profileSha).put("sdkSha256",hash(sdk)).put("planSha256",planSha)
      .put("format","pmtiles").put("tileOrder","HILBERT");
    result.set("source",JSON.valueToTree(pinInput(input,knownSourceSha==null)));
    if (knownSourceSha!=null) result.put("sourceSha256",knownSourceSha);
    if (Files.isRegularFile(inputReceipt)) result.set("sourceReceipt",JSON.valueToTree(pinInput(inputReceipt,true)));
    result.set("dependencies",JSON.valueToTree(dependencies));
    return result;
  }

  static Map<String,Object> pinInput(Path path,boolean deep) throws Exception {
    Path real=path.toRealPath();
    if (!Files.isRegularFile(real,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid checkpoint input: "+path);
    var result=new LinkedHashMap<String,Object>();
    result.put("path",real.toString());
    var identity=SourceAcquisitionSupport.identity(real);
    if (deep) result.put("sha256",hash(real));
    if (!identity.equals(SourceAcquisitionSupport.identity(real))) throw new IOException("Checkpoint input changed: "+real);
    result.put("identity",identity);
    return result;
  }

  void verifyResume(ObjectNode fingerprint) throws Exception { verifyResume(fingerprint,""); }

  void verifyResume(ObjectNode fingerprint,String expectedSealSha) throws Exception {
    if (!resuming || state!=null) throw new IllegalStateException("Checkpoint resume is not available");
    verifyRoot();
    byte[] raw=readBounded(seal);
    String observed=digest(raw);
    if (!expectedSealSha.isEmpty() && !expectedSealSha.equals(observed))
      throw new IOException("Render checkpoint seal differs from the managed attempt receipt");
    var candidate=JSON.readTree(raw);
    if (!(candidate instanceof ObjectNode object) || !SCHEMA.equals(candidate.path("schema").asText()) ||
        !ReceiptFiles.same(candidate.path("identity"),fingerprint) || !candidate.path("evidence").isObject())
      throw new IOException("Render checkpoint inputs, software or rendering configuration differ");
    if (!ReceiptFiles.same(candidate.path("inventory"),inventory()))
      throw new IOException("Sorted render checkpoint inventory differs");
    verifyEvidenceFiles(object.path("evidence"));
    state=object;
    sealSha=observed;
  }

  void beforeArchive(ObjectNode fingerprint,Evidence callback) throws Exception {
    verifyRoot();
    if (resuming) {
      if (state==null || !sealSha.equals(hash(seal))) throw new IOException("Render checkpoint seal changed");
      return;
    }
    if (state!=null || Files.exists(seal,LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Fresh sorted render checkpoint required");
    var evidence=JSON.<ObjectNode>valueToTree(callback.collect());
    retainEvidenceFiles(evidence);
    verifyEvidenceFiles(evidence);
    var candidate=JSON.createObjectNode().put("schema",SCHEMA);
    candidate.set("identity",fingerprint);
    candidate.set("evidence",evidence);
    candidate.set("inventory",inventory());
    byte[] bytes=JSON.writeValueAsBytes(candidate);
    if (bytes.length>MAX_SEAL_BYTES) throw new IOException("Render checkpoint seal exceeds size budget");
    Path unpublished=root.resolve("seal.partial");
    boolean ownsPartial=false;
    try {
      try (var file=FileChannel.open(unpublished,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
        ownsPartial=true;
        var buffer=java.nio.ByteBuffer.wrap(bytes);
        while(buffer.hasRemaining()) file.write(buffer);
        file.force(true);
      }
      Files.createLink(seal,unpublished);
    } finally { if (ownsPartial) Files.delete(unpublished); }
    state=candidate;
    sealSha=digest(bytes);
  }

  JsonNode evidence() {
    if (state==null) throw new IllegalStateException("Post-sort evidence is unsealed");
    return state.path("evidence");
  }

  Map<String,Object> report() {
    if (state==null) throw new IllegalStateException("Post-sort checkpoint did not run");
    return Map.of("schema",SCHEMA,"directory",root.toString(),"sealSha256",sealSha,"resumed",resuming,
      "chunks",state.path("inventory").path("chunks").size(),
      "features",state.path("inventory").path("totalFeatures").longValue());
  }

  static void retireUnsealed(Path directory,Path journal) throws Exception {
    Path root=canonical(directory);
    if (!root.equals(directory) || Files.exists(root.resolve(SEAL),LinkOption.NOFOLLOW_LINKS))
      throw new IOException("Only an owned unsealed checkpoint can be discarded");
    var files=new ArrayList<Path>();
    long bytes=0;
    try (var checkpoint=new RenderCheckpoint(root,true)) {
      if (Files.exists(checkpoint.seal,LinkOption.NOFOLLOW_LINKS))
        throw new IOException("Cannot discard a sealed checkpoint");
      if (Files.exists(checkpoint.features,LinkOption.NOFOLLOW_LINKS)) {
        if (!attributes(checkpoint.features).isDirectory() || !checkpoint.features.toRealPath().equals(checkpoint.features))
          throw new IOException("Unowned incomplete feature store");
        try (var children=Files.newDirectoryStream(checkpoint.features)) {
          for (Path child:children) {
            String name=child.getFileName().toString();
            if (!Set.of(FEATURE_DB+".manifest",FEATURE_DB+".strings").contains(name)) chunkName(name);
            if (files.size()>MAX_CHUNKS) throw new IOException("Incomplete chunk list exceeds its bound");
            bytes=Math.addExact(bytes,checkFile(child).size());
            files.add(child);
          }
        }
        files.add(checkpoint.features);
      }
      try (var children=Files.newDirectoryStream(root)) {
        for (Path child:children) {
          String name=child.getFileName().toString();
          if (name.equals("checkpoint.lock") || child.equals(checkpoint.features)) continue;
          if (!Set.of("seal.partial","source-journal.jsonl","source-summary.json").contains(name))
            throw new IOException("Unknown entry in incomplete checkpoint: "+child);
          bytes=Math.addExact(bytes,checkFile(child).size());files.add(child);
        }
      }
      ReceiptFiles.checkpoint(journal,JSON.valueToTree(Map.of("directory",root.toString(),"status","retiring-unsealed","bytes",bytes)));
      for (Path file:files) Files.delete(file);
    }
    Files.delete(root.resolve("checkpoint.lock"));
    Files.delete(root);
    ReceiptFiles.checkpoint(journal,JSON.valueToTree(Map.of("directory",root.toString(),"status","retired-unsealed","bytes",bytes)));
  }

  static void retireAccepted(Path root,JsonNode committed) throws IOException {
    Path canonical=canonical(root);
    String expected=committed.path("sealSha256").asText();
    if (!SCHEMA.equals(committed.path("schema").asText()) || !expected.matches("[0-9a-f]{64}") ||
        !canonical.toString().equals(committed.path("directory").asText()))
      throw new IOException("Managed acceptance lacks an owned checkpoint receipt");
    try (var checkpoint=new RenderCheckpoint(canonical,true)) {
      byte[] raw=readBounded(checkpoint.seal);
      if (!expected.equals(digest(raw))) throw new IOException("Accepted render checkpoint seal differs");
      Path retired=canonical.resolve("retired.json");
      if (Files.exists(retired,LinkOption.NOFOLLOW_LINKS)) {
        if (!expected.equals(JSON.readTree(readBounded(retired)).path("sealSha256").asText()))
          throw new IOException("Retired render checkpoint disagrees with acceptance");
        return;
      }
      var sealed=JSON.readTree(raw);
      if (!(sealed instanceof ObjectNode object) || !SCHEMA.equals(sealed.path("schema").asText()))
        throw new IOException("Accepted checkpoint seal schema differs");
      checkpoint.state=object;
      checkpoint.sealSha=expected;
      checkpoint.retire();
    }
  }

  // This method is called only after ordinary archive acceptance. Managed
  // runners can retain the generation until their independent verification.
  void retire() throws IOException {
    verifyRoot();
    if (state==null || !sealSha.equals(hash(seal))) throw new IOException("Cannot retire an unowned checkpoint");
    var files=state.path("inventory");
    long retiredBytes=0;
    for (var entry : files.path("chunks")) {
      Path path=features.resolve(chunkName(entry.path("name").asText()));
      deleteVerified(path,entry);
      retiredBytes=Math.addExact(retiredBytes,entry.path("bytes").asLong());
    }
    deleteVerified(features.resolve(FEATURE_DB+".manifest"),files.path("manifest"));
    deleteVerified(features.resolve(FEATURE_DB+".strings"),files.path("strings"));
    Files.delete(features);
    for (var entry : state.path("evidence").path("sourceEvidenceFiles"))
      deleteVerified(sourceEvidencePath(entry),entry);
    var retired=new LinkedHashMap<>(report());
    retired.put("sortedChunkBytesRetired",retiredBytes);
    Files.writeString(root.resolve("retired.json"),JSON.writeValueAsString(retired),StandardOpenOption.CREATE_NEW);
  }

  private static void deleteVerified(Path file,JsonNode pin) throws IOException {
    checkFile(file);
    if (!stampMatches(file,pin)) throw new IOException("Render checkpoint file changed before cleanup: "+file);
    Files.delete(file);
  }

  private ObjectNode inventory() throws IOException {
    if (!attributes(features).isDirectory() || !features.toRealPath().equals(features))
      throw new IOException("Missing sorted render feature directory");
    Path manifest=features.resolve(FEATURE_DB+".manifest");
    Path strings=features.resolve(FEATURE_DB+".strings");
    byte[] manifestBytes=readBounded(manifest);
    var description=JSON.readTree(manifestBytes);
    if (description==null || !description.isObject()) throw new IOException("Invalid sorted SDK manifest");
    var entries=description.path("chunks");
    if (!entries.isArray() || entries.isEmpty() || entries.size()>MAX_CHUNKS)
      throw new IOException("Invalid sorted SDK chunk inventory");
    var allowed=new HashSet<String>(Set.of(manifest.getFileName().toString(),strings.getFileName().toString()));
    var files=JSON.createArrayNode();
    long count=0;
    for (var item : entries) {
      String name=chunkName(item.path("filename").asText());
      if (!allowed.add(name) || !item.path("itemCount").isInt() || item.path("itemCount").intValue()<0 ||
          !item.path("bytesInMemory").isInt() || item.path("bytesInMemory").intValue()<0)
        throw new IOException("Invalid sorted SDK chunk row");
      count=Math.addExact(count,item.path("itemCount").intValue());
      files.add(pin(features.resolve(name),name,null));
    }
    try (var actual=Files.list(features)) {
      if (actual.filter(path -> !allowed.contains(path.getFileName().toString())).findAny().isPresent())
        throw new IOException("Unlisted file in sorted SDK feature store");
    }
    if (!description.path("totalFeatures").isIntegralNumber() || description.path("totalFeatures").longValue()!=count)
      throw new IOException("Sorted SDK feature accounting differs");
    var result=JSON.createObjectNode().put("totalFeatures",count);
    result.set("manifest",pin(manifest,manifest.getFileName().toString(),manifestBytes));
    result.set("strings",pin(strings,strings.getFileName().toString(),null));
    result.set("chunks",files);
    return result;
  }

  private static String chunkName(String name) throws IOException {
    if (!name.matches("chunk[1-9][0-9]{0,9}")) throw new IOException("Unexpected SDK chunk name: "+name);
    return name;
  }

  private static ObjectNode pin(Path path,String name,byte[] captured) throws IOException {
    var before=checkFile(path);
    String hash=hash(path);
    if(captured!=null && !digest(captured).equals(hash)) throw new IOException("Sorted SDK manifest changed: "+path);
    var after=checkFile(path);
    var result=JSON.createObjectNode().put("name",name).put("bytes",before.size()).put("sha256",hash)
      .put("fileKey",String.valueOf(before.fileKey())).put("modified",before.lastModifiedTime().toString());
    if (!sameStamp(after,result)) throw new IOException("Render checkpoint file changed while hashing: "+path);
    return result;
  }

  private static boolean stampMatches(Path path,JsonNode pin) throws IOException { return sameStamp(checkFile(path),pin); }
  private static boolean sameStamp(java.nio.file.attribute.BasicFileAttributes attrs,JsonNode pin) {
    return attrs.size()==pin.path("bytes").asLong(-1) && String.valueOf(attrs.fileKey()).equals(pin.path("fileKey").asText()) &&
      attrs.lastModifiedTime().toString().equals(pin.path("modified").asText());
  }

  private void retainEvidenceFiles(ObjectNode evidence) throws IOException {
    JsonNode originals=evidence.path("sourceEvidenceFiles");
    if (originals.isMissingNode()) return;
    if (!originals.isArray() || originals.size()!=2) throw new IOException("Incomplete checkpoint source evidence");
    var retained=JSON.createArrayNode();
    for (int i=0;i<originals.size();i++) {
      var record=originals.get(i);
      Path original=Path.of(record.path("path").asText());
      if (!stampMatches(original,record)) throw new IOException("Changed checkpoint source evidence");
      Path owned=root.resolve(i==0?"source-journal.jsonl":"source-summary.json");
      if (Files.getFileStore(original).equals(Files.getFileStore(root))) Files.createLink(owned,original);
      else Files.copy(original,owned);
      var pinned=pinEvidence(owned);
      if (!pinned.path("sha256").equals(record.path("sha256")) || !stampMatches(original,record))
        throw new IOException("Checkpoint source audit changed during retention");
      retained.add(pinned);
    }
    evidence.set("sourceEvidenceFiles",retained);
  }

  private Path sourceEvidencePath(JsonNode pin) throws IOException {
    Path path=Path.of(pin.path("path").asText());
    if (!root.resolve("source-journal.jsonl").equals(path) && !root.resolve("source-summary.json").equals(path))
      throw new IOException("Unowned checkpoint source evidence path");
    return path;
  }

  private void verifyEvidenceFiles(JsonNode evidence) throws IOException {
    var records=evidence.path("sourceEvidenceFiles");
    if (evidence.path("sourceGeometryPolicy").path("sourceStageSealed").asBoolean() &&
        (!records.isArray() || records.size()!=2)) throw new IOException("Checkpoint source-stage audit is incomplete");
    for (var record : records) {
      Path path=sourceEvidencePath(record);
      if (!stampMatches(path,record) || !record.path("sha256").asText().equals(hash(path)) || !stampMatches(path,record))
        throw new IOException("Sealed source audit changed: "+path);
    }
  }

  static ObjectNode pinEvidence(Path path) throws IOException {
    Path real=path.toRealPath();
    return pin(real,real.getFileName().toString(),null).put("path",real.toString());
  }

  private void verifyRoot() throws IOException {
    var current=attributes(root);
    if (!current.isDirectory() || !root.toRealPath().equals(root) ||
        !Objects.equals(rootIdentity.fileKey(),current.fileKey()) || !rootIdentity.creationTime().equals(current.creationTime()))
      throw new IOException("Render checkpoint ownership changed: "+root);
  }

  private static java.nio.file.attribute.BasicFileAttributes attributes(Path path) throws IOException {
    return Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
  }

  private static java.nio.file.attribute.BasicFileAttributes checkFile(Path path) throws IOException {
    var result=attributes(path);
    if (!result.isRegularFile() || !path.toRealPath().equals(path)) throw new IOException("Unowned render checkpoint file: "+path);
    return result;
  }

  private static byte[] readBounded(Path path) throws IOException {
    if (checkFile(path).size()>MAX_SEAL_BYTES) throw new IOException("Render checkpoint metadata exceeds size budget");
    try (var stream=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
      byte[] raw=stream.readNBytes(MAX_SEAL_BYTES+1);
      if (raw.length>MAX_SEAL_BYTES) throw new IOException("Render checkpoint metadata exceeds size budget");
      return raw;
    }
  }

  static String hash(Path path) throws IOException {
    var digest=sha256();
    try (var stream=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)) {
      byte[] buffer=new byte[1<<20];
      for (int n;(n=stream.read(buffer))>=0;) {
        BoundedPmtiles.checkInterrupted();
        digest.update(buffer,0,n);
      }
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static String digest(byte[] raw) { return HexFormat.of().formatHex(sha256().digest(raw)); }

  private static MessageDigest sha256() {
    try { return MessageDigest.getInstance("SHA-256"); }
    catch (java.security.NoSuchAlgorithmException e) { throw new AssertionError(e); }
  }

  @Override public void close() throws IOException {
    try (lockChannel) { lock.close(); }
  }
}
