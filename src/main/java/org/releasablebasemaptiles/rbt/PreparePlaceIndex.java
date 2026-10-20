package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import org.releasablebasemaptiles.rbt.layers.NgaPlaceIndex;

/** Prepare once from a completed recovery TSV; publish only a verified complete index. */
public final class PreparePlaceIndex {
  private PreparePlaceIndex() {}
  public static void main(String[] args) throws Exception {
    if (args.length!=2) throw new IllegalArgumentException("Usage: PreparePlaceIndex SOURCE_MANIFEST OUTPUT.sqlite");
    var mapper=new ObjectMapper();Path sourceManifest=Path.of(args[0]),output=Path.of(args[1]).toAbsolutePath().normalize();
    Path allowed=Path.of("test-data/prepared").toAbsolutePath().normalize();
    if (!output.startsWith(allowed) && !output.startsWith(Path.of("test-output").toAbsolutePath().normalize())) throw new IllegalArgumentException("Index output must be under test-data/prepared or test-output");
    Files.createDirectories(output.getParent());
    Path realParent=output.getParent().toRealPath();
    if (!realParent.startsWith(allowed.toRealPath()) && !realParent.startsWith(Path.of("test-output").toRealPath())) throw new IllegalArgumentException("Index output junction escapes generated directories");
    Path lock=Path.of(output+".lock");
    Files.writeString(lock,Long.toString(ProcessHandle.current().pid()),java.nio.file.StandardOpenOption.CREATE_NEW);
    try {
      var state=mapper.readTree(sourceManifest.toFile());Path source=Path.of(state.path("path").asText());
      String expected=state.path("sha256").asText();
      if (!"complete".equals(state.path("status").asText()) || !expected.matches("[a-f0-9]{64}") || !Files.isRegularFile(source) || Files.size(source)!=state.path("bytes").asLong() || !sha256(source).equals(expected)) throw new IllegalArgumentException("Source manifest/hash is not complete and valid");
      Path manifest=Path.of(output+".source.json");
      if (Files.exists(output) || Files.exists(manifest)) {
        if (Files.isRegularFile(output) && Files.isRegularFile(manifest)) {
          var existing=mapper.readTree(manifest.toFile());
          if ("complete".equals(existing.path("status").asText()) && expected.equals(existing.path("sourceSha256").asText()) && NgaPlaceIndex.VERSION.equals(existing.path("version").asText()) && sha256(output).equals(existing.path("sha256").asText())) {
            try(var ignored=NgaPlaceIndex.open(output,expected)) { System.out.println("Verified existing NGA place index: "+output);return; }
          }
        }
        throw new IllegalArgumentException("Existing index is incomplete or belongs to another source; preserve it and select a fresh output path");
      }
      Path staging=output.resolveSibling(output.getFileName()+".partial-"+java.util.UUID.randomUUID());
      long rows=NgaPlaceIndex.build(source,staging,expected);
      if (rows!=state.path("rows").asLong() || !sha256(source).equals(expected)) throw new IllegalArgumentException("Source changed or index row count differs; unpublished staging file retained: "+staging);
      try(var ignored=NgaPlaceIndex.open(staging,expected)) { }
      String hash=sha256(staging);
      var result=new LinkedHashMap<String,Object>();
      result.put("status","complete");result.put("version",NgaPlaceIndex.VERSION);result.put("path",output.toString());result.put("bytes",Files.size(staging));result.put("sha256",hash);result.put("sourceManifest",sourceManifest.toAbsolutePath().toString());result.put("sourceSha256",expected);result.put("rows",rows);result.put("completedUtc",java.time.Instant.now().toString());result.put("javaVersion",System.getProperty("java.version"));result.put("readerPageCacheBytes",4*1024*1024);
      Path stagedManifest=Path.of(staging+".source.json");mapper.writerWithDefaultPrettyPrinter().writeValue(stagedManifest.toFile(),result);
      Files.move(staging,output,java.nio.file.StandardCopyOption.ATOMIC_MOVE);
      Files.move(stagedManifest,manifest,java.nio.file.StandardCopyOption.ATOMIC_MOVE);
      System.out.println("Prepared NGA place index: "+rows+" rows, "+Files.size(output)+" bytes, "+hash);
    } finally { Files.delete(lock); }
  }
  public static String sha256(Path file) throws Exception {
    var digest=java.security.MessageDigest.getInstance("SHA-256");
    try(var stream=Files.newInputStream(file)) { byte[] buffer=new byte[1024*1024];int count;while((count=stream.read(buffer))>=0)digest.update(buffer,0,count); }
    return java.util.HexFormat.of().formatHex(digest.digest());
  }
}
