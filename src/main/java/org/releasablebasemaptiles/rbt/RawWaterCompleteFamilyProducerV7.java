package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.*;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.*;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandJournalV1.Family;
import org.releasablebasemaptiles.rbt.runtime.SqliteNativeBindingV1;

/** Default-off first complete-family driver. The owner admits and holds the
 * original physical slot/resources, binds actual runtime/files/processes and
 * adopts generated inputs only after their producer's authoritative terminal.
 * State databases use a separately declared ordinary C: root; transports,
 * receipts use D:; candidate archives stay on C: until exact closed-file mirroring.
 * Outer binding covers BOTH physical trees.
 * Each invocation consumes ALL three families, never a selector or cropped
 * source. Separate native bodies preserve whole operands and full lifetimes.
 * This driver never reads native oracle payloads during production phases.
 * Source/API existence is not execution, parity, performance or acceptance.
 */
public final class RawWaterCompleteFamilyProducerV7 {
  public static final String ENABLE_PROPERTY="rbt.raw_water_complete_family_producer_v7";
  private static final ObjectMapper JSON=new ObjectMapper();
  private RawWaterCompleteFamilyProducerV7() {}
  private static String text(JsonNode node,String key) throws IOException {
    JsonNode value=node.get(key);
    if(value==null||!value.isTextual()||value.textValue().isEmpty())throw new IOException("Required exact text: "+key);
    return value.textValue();
  }
  private static long number(JsonNode node,String key) throws IOException {
    JsonNode value=node.get(key);
    if(value==null||!value.isIntegralNumber()||!value.canConvertToLong())throw new IOException("Required exact integer: "+key);
    return value.longValue();
  }
  private static int integer(JsonNode node,String key) throws IOException {return Math.toIntExact(number(node,key));}
  private static String digest(String value) throws IOException {
    if(!value.matches("[0-9a-f]{64}"))throw new IOException("Exact SHA256 required");return value;
  }
  private static String sha(Path path) throws Exception {
    var digest=MessageDigest.getInstance("SHA-256");byte[] block=new byte[1<<20];
    try(var in=Files.newInputStream(path)){int n;while((n=in.read(block))!=-1)digest.update(block,0,n);}
    return HexFormat.of().formatHex(digest.digest());
  }
  private static String sha(byte[] bytes) throws Exception {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
  private static void publish(Path path,Object value) throws Exception {
    Files.writeString(path,JSON.writeValueAsString(value)+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
    try(var out=FileChannel.open(path,StandardOpenOption.WRITE)){out.force(true);}
  }
  private static Path bound(JsonNode row) throws Exception {
    Path path=Path.of(text(row,"path")).toAbsolutePath().normalize();
    if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(path)||Files.size(path)!=number(row,"bytes")||!sha(path).equals(digest(text(row,"sha256"))))
      throw new IOException("Complete bound input size/SHA differs: "+path);
    return path;
  }
  private static Path owned(Path root,JsonNode family,String key) throws Exception {
    String name=text(family,key);Path relative=Path.of(name);
    if(relative.isAbsolute()||relative.getNameCount()!=1||name.equals(".")||name.equals(".."))throw new IOException("One owned output member required");
    Path result=root.resolve(relative).normalize();
    if(!result.getParent().equals(root)||Files.isSymbolicLink(result))throw new IOException("Owned output path differs");return result;
  }
  private static void classGuards(Path manifest,Path receipt) throws Exception {
    if(Files.size(manifest)>4L<<20)throw new IOException("Finite class manifest required");
    var seen=new HashSet<String>();var output=new ArrayList<String>();
    for(String line:Files.readAllLines(manifest,StandardCharsets.UTF_8)) {
      String[] row=line.split("\t",-1);
      if(row.length!=3||!seen.add(row[0])||seen.size()>4096)throw new IOException("Finite unique first-class resource manifest required");
      Class<?> type=Class.forName(row[0],false,RawWaterCompleteFamilyProducerV7.class.getClassLoader());
      Path origin=Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
      try(var in=type.getResourceAsStream("/"+row[0].replace('.','/')+".class")) {
        if(in==null||!origin.equals(Path.of(row[1]).toRealPath())||!sha(in.readAllBytes()).equals(digest(row[2])))throw new IOException("Actual first CodeSource/resource differs: "+row[0]);
      }
      output.add(line);
    }
    if(!seen.contains(RawWaterCompleteFamilyProducerV7.class.getName())||!seen.contains(SqliteNativeBindingV1.class.getName())||!seen.contains(RawWaterExternalTilerV8.class.getName()))
      throw new IOException("Actual driver/binder/corrected tiler guards required");
    publish(receipt,Map.of("actualFirstResources",output,"qualifiedOuterRuntimeAndPhysicalBindingStillRequired",true));
  }
  private static Filter filter(JsonNode value,int depth,int[] nodes) throws Exception {
    if(depth>32||++nodes[0]>512||!value.isArray()||value.size()<2)throw new IOException("Finite whole original filter required");
    String op=value.get(0).textValue();
    if("all".equals(op)||"any".equals(op)) {
      var terms=new ArrayList<Filter>();for(int i=1;i<value.size();i++)terms.add(filter(value.get(i),depth+1,nodes));
      return op.equals("all")?new All(terms):new Any(terms);
    }
    if(value.size()!=3||!value.get(1).isTextual())throw new IOException("Original comparison carrier differs");
    String left=value.get(1).textValue();Operand operand=left.equals("$zoom")?new Zoom():new Property(left);
    JsonNode right=value.get(2);Object literal;
    if(right.isBoolean())literal=right.booleanValue();else if(right.isIntegralNumber()&&right.canConvertToInt())literal=right.intValue();
    else if(right.isTextual())literal=right.textValue();else throw new IOException("Original typed filter literal differs");
    Operator operator=switch(op){case "=="->Operator.EQ;case ">="->Operator.GE;case "<="->Operator.LE;case "<"->Operator.LT;case ">"->Operator.GT;default->throw new IOException("Original filter operator differs");};
    return new Compare(operator,operand,new Literal(literal));
  }
  private static Filter originalFilter(JsonNode family,Family kind) throws Exception {
    JsonNode command=family.get("actualSourceCommand");if(command==null||!command.isArray()||command.size()>512)throw new IOException("Whole bound original command vector required");
    String value=null;for(int i=0;i<command.size();i++) {
      if(!command.get(i).isTextual())throw new IOException("Original argv text required");
      if(command.get(i).textValue().equals("-j")) {
        if(value!=null||++i==command.size()||!command.get(i).isTextual())throw new IOException("Unique complete original filter required");value=command.get(i).textValue();
      }
    }
    if(kind==Family.SEASONAL){if(value!=null)throw new IOException("Seasonal original has no filter");return null;}
    if(value==null||value.length()>65536)throw new IOException("Complete original typed filter absent/oversize");
    JsonNode root=JSON.readTree(value);if(!root.isObject()||root.size()!=1||!root.has("*"))throw new IOException("Exact wildcard original filter required");
    return filter(root.get("*"),0,new int[1]);
  }
  private static RawWaterWorldCommandJournalV1.Binding binding(JsonNode config) throws Exception {
    JsonNode counts=config.get("counts"),maxima=config.get("sourceMaxima");
    if(integer(config,"geometryScale")!=0||!config.path("detectWrap").asBoolean()||config.path("useSourceWinding").asBoolean()||config.path("reverseSourceWinding").asBoolean()||integer(config,"originalCpus")!=16)
      throw new IOException("Actual qualified original world32/default16 configuration required");
    var original=new RawWaterWorldCommandsV1.Configuration(0,true,false,false,integer(maxima,"coordinates"),integer(config,"maximumFeatureCommands"),text(config,"originalCommandSha256"),text(config,"originalAlgorithmSha256"));
    return new RawWaterWorldCommandJournalV1.Binding(Family.valueOf(text(config,"family")),text(config,"typedSourceSha256"),text(config,"fgbSha256"),number(counts,"features"),number(counts,"coordinates"),number(counts,"parts"),number(counts,"rings"),original,16,number(config,"originalInitialSequence"));
  }
  private static RawWaterCleanupStreamV1.Header header(JsonNode row) throws Exception {
    return new RawWaterCleanupStreamV1.Header(integer(row,"family"),RawWaterCleanupStreamV1.Kind.valueOf(text(row,"kind")),text(row,"sourceSignatureSha256"),text(row,"providerBinarySha256"),text(row,"providerHelperSha256"),text(row,"providerConfigurationSha256"),text(row,"runNonceSha256"),integer(row,"maximumCommands"),number(row,"maximumRequests"),number(row,"maximumBytes"));
  }
  private static RawWaterExternalTilerV8.Configuration configuration(JsonNode family,Family kind) throws Exception {
    JsonNode limits=family.get("tilerLimits");
    var cap=new RawWaterExternalTilerV8.Limits(number(limits,"maximumDatabaseBytes"),number(limits,"maximumPlacedRows"),number(limits,"maximumPlacedCommands"),number(limits,"maximumVisitedTiles"),number(limits,"maximumSelectedFeatures"),integer(limits,"maximumGroupCommands"),integer(limits,"maximumTileCommands"),integer(limits,"maximumTileFeatures"),integer(limits,"maximumTileBytes"),number(limits,"maximumArchiveBytes"));
    return new RawWaterExternalTilerV8.Configuration(kind,kind==Family.SEASONAL?new Coordinate(1,1,0):new Coordinate(0,0,0),kind==Family.SEASONAL?8:0,originalFilter(family,kind),text(family,"sourceSignatureSha256"),header(family.get("perFeatureHeader")),header(family.get("coalescedHeader")),cap);
  }
  private static void requireAdopted(JsonNode adopted,Path path) throws Exception {
    if(adopted==null||!adopted.isArray())throw new IOException("Owner-adopted generated input receipts required");
    int matches=0;for(JsonNode row:adopted)if(Path.of(text(row,"path")).toAbsolutePath().normalize().equals(path)){bound(row);matches++;}
    if(matches!=1)throw new IOException("Unique owner-adopted exact generated input required: "+path);
  }
  private static String adoptedSha(JsonNode adopted,Path path) throws Exception {requireAdopted(adopted,path);for(JsonNode row:adopted)if(Path.of(text(row,"path")).toAbsolutePath().normalize().equals(path))return text(row,"sha256");throw new AssertionError();}
  private static Object family(String phase,JsonNode value,Path root,Path stateRoot,Path contract) throws Exception {
    Family kind=Family.valueOf(text(value,"family"));Path output=root.resolve(kind.name()).toRealPath();
    if(!output.getParent().equals(root)||Files.isSymbolicLink(root.resolve(kind.name())))throw new IOException("Existing owned ordinary family root required");
    Path stateFamily=stateRoot.resolve(kind.name()).toRealPath();
    if(!stateFamily.getParent().equals(stateRoot)||Files.isSymbolicLink(stateRoot.resolve(kind.name())))throw new IOException("Existing owned ordinary state-family root required");
    Path transport=stateFamily.resolve("transport").toRealPath();
    if(!transport.getParent().equals(stateFamily)||Files.isSymbolicLink(stateFamily.resolve("transport")))throw new IOException("Owned ordinary C transport root required");
    Path db=owned(stateFamily,value,"databaseName"),per=owned(transport,value,"perFeatureRequestName"),perReply=owned(transport,value,"perFeatureReplyName"),groups=owned(transport,value,"coalescedRequestName"),groupReply=owned(transport,value,"coalescedReplyName"),archive=owned(stateFamily,value,"archiveName");
    JsonNode adopted=value.get("adoptedInputs");Object result;
    if(phase.equals("qa")) {
      requireAdopted(adopted,archive);var qa=ValidateArchive.scan(archive,new LayerContract(contract),false,2,"coordinate");
      publish(output.resolve("qa-result.json"),qa);
      if(!"pass".equals(qa.get("status"))||((Number)qa.get("errors")).longValue()!=0)throw new IOException("Actual full-family QA failed; retain full actual variant");return qa;
    }
    if(phase.equals("prepare") && value.has("adoptCompletePreparation")) {
      Path original=bound(value.get("adoptCompletePreparation"));JsonNode receipt=JSON.readTree(Files.readAllBytes(original));
      if(!kind.name().equals(text(receipt,"family")) || !"prepare".equals(text(receipt,"phase")))throw new IOException("Exact same complete source-family preparation receipt required");
      JsonNode oldDb=receipt.required("generated").required("checkpoint"),oldRequest=receipt.required("generated").required(per.getFileName().toString());
      requireAdopted(adopted,db);requireAdopted(adopted,per);
      if(Files.size(db)!=number(oldDb,"bytes") || !sha(db).equals(text(oldDb,"sha256")) || Files.size(per)!=number(oldRequest,"bytes") || !sha(per).equals(text(oldRequest,"sha256")))throw new IOException("Complete adopted checkpoint/transport must be byte-exact");
      var generated=Map.of("checkpoint",Map.of("path",db.toString(),"bytes",Files.size(db),"sha256",sha(db)),per.getFileName().toString(),Map.of("path",per.toString(),"bytes",Files.size(per),"sha256",sha(per)));
      var retained=Map.of("family",kind.name(),"phase",phase,"result",receipt.required("result"),"generated",generated,"adoptedOwnCompleteSourcePreparation",original.toString(),"originalEnclosingProducerStillFailed",true,"outerActualProducerTerminalBeforeAdoptionRequired",true);
      publish(output.resolve("prepare-result.json"),retained);return retained;
    }
    var configuration=configuration(value,kind);
    if(!phase.equals("seed"))requireAdopted(adopted,db);
    try(var store=new RawWaterExternalTilerV8.Store(db,configuration,phase.equals("seed"))) {
      switch(phase) {
        case "seed" -> {
          JsonNode config=value.get("configuration"),world=value.get("world"),index=value.get("index"),maxima=config.get("sourceMaxima");
          var sourceBinding=binding(config);if(sourceBinding.family()!=kind)throw new IOException("Whole source family binding differs");
          var input=new RawWaterWorldReadStreamV2.Input(Path.of(text(world,"path")),text(world,"sha256"),Path.of(text(index,"path")),text(index,"sha256"),sourceBinding,number(value,"finalSerializerCounter"));
          var admission=new RawWaterWorldReadStreamV2.Admission(number(world,"bytes"),number(index,"bytes"),number(config,"maximumIndexHeapBytes"),Math.toIntExact(sourceBinding.features()),integer(maxima,"coordinates"),integer(maxima,"parts"),integer(maxima,"rings"),integer(config,"maximumFeatureCommands"),number(config,"maximumCommandsAcrossPhases"));
          store.seed(input,admission);result=Map.of("features",sourceBinding.features(),"coordinates",sourceBinding.coordinates(),"phase","seeded");
        }
        case "prepare" -> {
          // Finite stage names only; every command contributes in actual stream
          // order. This compact digest is diagnostic, never a parity waiver.
          var digest=MessageDigest.getInstance("SHA-256");var counts=new TreeMap<String,Long>();var bytes=new ByteArrayOutputStream();var data=new DataOutputStream(bytes);
          var commandBytes=java.nio.ByteBuffer.allocate(18).order(java.nio.ByteOrder.BIG_ENDIAN);
          RawWaterExternalTilerV8.Observer observer=event->{
            if(!Set.of("clip-before","clip-after","filter","tiny","simplify","scale").contains(event.stage()))throw new IOException("Unexpected stage observer name");
            counts.merge(event.stage(),1L,Math::addExact);bytes.reset();data.writeUTF(event.stage());data.writeInt(event.coordinate().z());data.writeInt(event.coordinate().x());data.writeInt(event.coordinate().y());data.writeLong(event.sourceReadSequence());data.writeInt(event.flag());data.writeInt(event.commands().size());digest.update(bytes.toByteArray());
            for(var command:event.commands()){commandBytes.clear();commandBytes.put((byte)command.operation()).put((byte)command.necessary()).putLong(command.x()).putLong(command.y());digest.update(commandBytes.array());}
          };
          Object preparation;
          if(value.has("resumePreparation")) {
            JsonNode resume=value.required("resumePreparation");Path partial=bound(resume.required("originalPartial"));Path audit=bound(resume.required("actualAudit"));
            JsonNode evidence=JSON.readTree(Files.readAllBytes(audit)).required("families").required(kind.name());
            if(!"complete-readonly-actual-failed-transaction-frontier".equals(JSON.readTree(Files.readAllBytes(audit)).required("status").asText()) ||
              number(evidence,"sourceRows")!=number(value.required("configuration").required("counts"),"features") ||
              !text(evidence.required("state"),"source").equals(text(value,"sourceSignatureSha256")))throw new IOException("Exact actual same whole-source checkpoint audit required");
            int generation=integer(evidence,"currentGeneration"),task=integer(evidence,"minimumProvenCommittedTaskPrefix");
            long committed=number(evidence.required("lastPrepared"),"sequence");
            preparation=store.resumePreparation(per,observer,generation,task,committed,partial);
          } else preparation=store.prepare(per,observer);
          result=Map.of("preparation",preparation,"orderedStageCounts",counts,"orderedStageDigestSha256",HexFormat.of().formatHex(digest.digest()),"orderedStageDigestScope",value.has("resumePreparation")?"NEW work only; inherited prefix separately checked byte-for-byte":"Whole newly executed source preparation");
        }
        case "group" -> result=store.group(per,adoptedSha(adopted,per),perReply,adoptedSha(adopted,perReply),groups);
        case "archive" -> result=store.archive(groups,adoptedSha(adopted,groups),groupReply,adoptedSha(adopted,groupReply),archive);
        default -> throw new IOException("Unknown complete producer phase");
      }
    }
    // Close all JDBC handles before publishing mutable checkpoint adoption.
    var generated=new LinkedHashMap<String,Object>();generated.put("checkpoint",Map.of("path",db.toString(),"bytes",Files.size(db),"sha256",sha(db)));
    for(Path file:switch(phase){case "prepare"->List.of(per);case "group"->List.of(groups);case "archive"->List.of(archive);default->List.<Path>of();})generated.put(file.getFileName().toString(),Map.of("path",file.toString(),"bytes",Files.size(file),"sha256",sha(file)));
    var receipt=Map.of("family",kind.name(),"phase",phase,"result",result,"generated",generated,"outerActualProducerTerminalBeforeAdoptionRequired",true);
    publish(output.resolve(phase+"-result.json"),receipt);return receipt;
  }
  public static void main(String[] args) throws Exception {
    if(args.length!=4||!Boolean.getBoolean(ENABLE_PROPERTY))throw new IllegalArgumentException("Default-off complete driver requires PHASE MANIFEST SHA OUTPUT");
    String phase=args[0];if(!Set.of("seed","prepare","group","archive","qa").contains(phase))throw new IllegalArgumentException("Whole-family producer phase required");
    Path manifest=Path.of(args[1]);if(Files.size(manifest)>16L<<20)throw new IOException("Finite complete producer manifest required");
    byte[] raw=Files.readAllBytes(manifest);if(!sha(raw).equals(digest(args[2])))throw new IOException("Exact complete manifest SHA differs");
    JsonNode plan=JSON.readTree(raw);if(!"raw-water-complete-family-producer-v7".equals(text(plan,"schema"))||!phase.equals(text(plan,"phase")))throw new IOException("Exact driver schema/phase required");
    digest(text(plan,"qualifiedOuterBindingsSha256"));
    Path root=Path.of(args[3]).toRealPath();if(!root.equals(Path.of(text(plan,"ownedWorkRoot")).toRealPath())||Files.isSymbolicLink(Path.of(args[3])))throw new IOException("Declared owned work root differs");
    Path stateRoot=Path.of(text(plan,"ownedStateRoot")).toRealPath();
    if(Files.isSymbolicLink(Path.of(text(plan,"ownedStateRoot")))||!stateRoot.getRoot().toString().equalsIgnoreCase("C:\\")||!root.getRoot().toString().equalsIgnoreCase("D:\\")||stateRoot.equals(root))throw new IOException("Exact independently owned C state and D output roots required");
    JsonNode families=plan.get("families");if(families==null||!families.isArray()||families.size()!=3)throw new IOException("ALL THREE complete families required");
    long features=0,coordinates=0;int i=0;
    for(JsonNode row:families){if(!text(row,"family").equals(Family.values()[i++].name()))throw new IOException("Unique original family order required");features=Math.addExact(features,number(row.get("configuration").get("counts"),"features"));coordinates=Math.addExact(coordinates,number(row.get("configuration").get("counts"),"coordinates"));}
    if(features!=1150272||coordinates!=117733761)throw new IOException("Complete currently qualified source totals required; no subset admission");
    Path guards=bound(plan.get("classGuards")),contract=bound(plan.get("layerContract"));classGuards(guards,root.resolve(phase+"-actual-class-resources.json"));
    JsonNode nativeBinding=plan.get("sqliteBinding");var binding=new SqliteNativeBindingV1.Binding(Path.of(text(nativeBinding,"sdkJar")),Path.of(text(nativeBinding,"library")),text(nativeBinding,"librarySha256"));
    var evidence=SqliteNativeBindingV1.bindBeforeData(binding);publish(root.resolve(phase+"-actual-jni-before-data.json"),evidence);
    var results=new ArrayList<Object>();Exception primary=null;
    try {for(JsonNode row:families)results.add(family(phase,row,root,stateRoot,contract));}
    catch(Exception error){primary=error;try{publish(root.resolve(phase+"-primary-failure.json"),Map.of("error",error.toString(),"suppressed",Arrays.stream(error.getSuppressed()).map(Throwable::toString).toList(),"partialFamilyResults",results,"wholeProducerAccepted",false));}catch(Exception cleanup){error.addSuppressed(cleanup);}throw error;}
    finally {try{SqliteNativeBindingV1.verifyStillLoaded(binding,evidence);}catch(Exception cleanup){if(primary==null)throw cleanup;primary.addSuppressed(cleanup);}}
    publish(root.resolve(phase+"-complete.json"),Map.of("status","complete-all-three-family-phase","phase",phase,"families",results,"strictNativeParityOrEuropePlanetAcceptance",false,"actualOuterKernelTerminalStillRequired",true));
  }
}
