package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.security.MessageDigest;
import java.util.*;
import org.releasablebasemaptiles.rbt.runtime.SqliteNativeBindingV1;

/** Default-off full candidate AND original archive QA with actual first-class
 * and JNI guards before any payload. No geometry or source producer here. */
public final class RawWaterCompleteArchiveQaV1 {
  private static final ObjectMapper JSON=new ObjectMapper();
  private RawWaterCompleteArchiveQaV1() {}
  private static String sha(byte[] raw)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));}
  private static String sha(Path file)throws Exception{var hash=MessageDigest.getInstance("SHA-256");try(var in=Files.newInputStream(file)){byte[] block=new byte[1<<20];int n;while((n=in.read(block))!=-1)hash.update(block,0,n);}return HexFormat.of().formatHex(hash.digest());}
  private static Path bound(JsonNode row)throws Exception{Path path=Path.of(row.required("path").asText()).toAbsolutePath().normalize();if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(path)||Files.size(path)!=row.required("bytes").longValue()||!sha(path).equals(row.required("sha256").asText()))throw new IllegalArgumentException("Whole archive/configuration identity differs: "+path);return path;}
  private static void publish(Path file,Object value)throws Exception{Files.writeString(file,JSON.writeValueAsString(value)+"\n",StandardOpenOption.CREATE_NEW);try(var channel=FileChannel.open(file,StandardOpenOption.WRITE)){channel.force(true);}}
  public static void main(String[] args)throws Exception {
    if(args.length!=3||!Boolean.getBoolean("rbt.raw_water_complete_archive_qa_v1"))throw new IllegalArgumentException("Default-off complete archive QA needs MANIFEST SHA OUTPUT");
    Path manifest=Path.of(args[0]);if(Files.size(manifest)>4L<<20)throw new IllegalArgumentException("Finite full archive QA manifest required");byte[] raw=Files.readAllBytes(manifest);if(!sha(raw).equals(args[1]))throw new IllegalArgumentException("Exact manifest SHA required");JsonNode p=JSON.readTree(raw);
    Path output=Path.of(args[2]).toRealPath();if(Files.isSymbolicLink(Path.of(args[2])))throw new IllegalArgumentException("Owned ordinary output root required");
    Path guards=bound(p.required("classGuards"));var actual=new ArrayList<String>();var seen=new HashSet<String>();
    for(String line:Files.readAllLines(guards)){String[] row=line.split("\t",-1);if(row.length!=3||!seen.add(row[0])||seen.size()>4096)throw new IllegalArgumentException("Finite unique class guards required");Class<?> type=Class.forName(row[0],false,RawWaterCompleteArchiveQaV1.class.getClassLoader());Path origin=Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();try(var in=type.getResourceAsStream("/"+row[0].replace('.','/')+".class")){if(in==null||!origin.equals(Path.of(row[1]).toRealPath())||!sha(in.readAllBytes()).equals(row[2]))throw new IllegalArgumentException("Actual first CodeSource/resource differs: "+row[0]);}actual.add(line);}
    if(!seen.contains(RawWaterCompleteArchiveQaV1.class.getName())||!seen.contains(ValidateArchive.class.getName()))throw new IllegalArgumentException("Actual QA implementation guard required");publish(output.resolve("qa-actual-first-class-resources.json"),actual);
    JsonNode n=p.required("sqliteBinding");var binding=new SqliteNativeBindingV1.Binding(Path.of(n.required("sdkJar").asText()),Path.of(n.required("library").asText()),n.required("librarySha256").asText());var nativeEvidence=SqliteNativeBindingV1.bindBeforeData(binding);publish(output.resolve("qa-actual-jni-before-data.json"),nativeEvidence);
    JsonNode archives=p.required("archives");if(!archives.isArray()||archives.size()!=6)throw new IllegalArgumentException("All SIX candidate/original archives required");var reports=new ArrayList<Object>();Exception primary=null;
    try{Path contract=bound(p.required("layerContract"));int index=0;for(String kind:List.of("candidate","original"))for(String family:List.of("INLAND","OCEAN","SEASONAL")){JsonNode row=archives.get(index++);if(!kind.equals(row.required("kind").asText())||!family.equals(row.required("family").asText()))throw new IllegalArgumentException("Exact unique whole family/archive order required");Path archive=bound(row);var report=ValidateArchive.scan(archive,new LayerContract(contract),false,2,"coordinate");publish(output.resolve(kind+"-"+family+"-fullqa.json"),report);reports.add(report);if(!"pass".equals(report.get("status"))||((Number)report.get("errors")).longValue()!=0)throw new IllegalStateException("Full archive QA failed; preserve complete actual variant");bound(row);}}
    catch(Exception error){primary=error;throw error;}
    finally{try{SqliteNativeBindingV1.verifyStillLoaded(binding,nativeEvidence);}catch(Exception error){if(primary==null)throw error;primary.addSuppressed(error);}}
    publish(output.resolve("complete-all-six-archive-qa.json"),Map.of("status","complete-six-full-archive-qa","reports",reports,"strictSourceOrderParityOrEuropePlanetAccepted",false));
  }
}
