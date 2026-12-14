package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.geo.GeometryException;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.reader.osm.OsmElement;
import com.onthegomap.planetiler.reader.osm.OsmSourceFeature;
import com.onthegomap.planetiler.reader.osm.RbtSourcePolygonRecovery;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Bounded, explicit source outcomes. Unexpected failures never become omissions. */
public final class SourcePolygonPolicy implements AutoCloseable {
  static final String MANAGED_ATTEMPT_PROPERTY = "rbt.internal.source_geometry_attempt";
  static final String EVIDENCE_DIRECTORY = "source-geometry";
  static final String JOURNAL_FILE = "source-geometry.jsonl";
  static final String SUMMARY_FILE = "source-geometry.json";
  private static boolean modeBound;
  public static final class Mode implements AutoCloseable {
    private final String previousPolicy=System.getProperty("rbt.source_geometry_policy");
    private final String previousBudget=System.getProperty("rbt.source_geometry_max_partials");
    private boolean closed;
    private Mode(String policy,int partialBudget) {
      if(!Set.of("strict","repair").contains(policy)||partialBudget<1||partialBudget>100000)throw new IllegalArgumentException("Finite recognized source mode required");
      synchronized(SourcePolygonPolicy.class) {
        if(modeBound)throw new IllegalStateException("A source geometry mode is already bound");
        modeBound=true;
        System.setProperty("rbt.source_geometry_policy",policy);System.setProperty("rbt.source_geometry_max_partials",Integer.toString(partialBudget));
      }
    }
    @Override public void close() {
      synchronized(SourcePolygonPolicy.class) {
      if(!closed) {
        if(previousPolicy==null)System.clearProperty("rbt.source_geometry_policy");else System.setProperty("rbt.source_geometry_policy",previousPolicy);
        if(previousBudget==null)System.clearProperty("rbt.source_geometry_max_partials");else System.setProperty("rbt.source_geometry_max_partials",previousBudget);
        closed=true;modeBound=false;
      }
    }
  }
  }
  public static Mode bindMode(String policy,int partialBudget) {return new Mode(policy,partialBudget);}
  private static volatile SourcePolygonPolicy active;
  private final ObjectMapper json=new ObjectMapper();
  private final Path journal,summary;
  private final BufferedWriter writer;
  private final int maximumUnusable,maximumPartial;
  private final long maximumBytes;
  private final Set<Long> unusable=new HashSet<>();
  private final Map<Long,Map<String,Object>> partial=new LinkedHashMap<>();
  private final Map<String,Long> classifiedSdkLosses=new java.util.TreeMap<>();
  private long journalBytes;
  private String failure;
  private String sourceStageStatus="pending",journalSha256;
  private Map<String,Object> provenance=Map.of();
  private boolean sealed,closed;

  public SourcePolygonPolicy(Path output,int maximumUnusable,int maximumPartial,long maximumBytes) throws IOException {
    if(maximumUnusable<1||maximumUnusable>100_000||maximumPartial<1||maximumPartial>100_000||maximumBytes<1024*1024||maximumBytes>1024L*1024*1024)
      throw new IllegalArgumentException("Finite source-outcome budgets required");
    synchronized(SourcePolygonPolicy.class) {
      if(active!=null)throw new IllegalStateException("A source-outcome producer is already active");
      this.maximumUnusable=maximumUnusable;this.maximumPartial=maximumPartial;this.maximumBytes=maximumBytes;
      String attempt=System.getProperty(MANAGED_ATTEMPT_PROPERTY);
      if(attempt==null) {
        journal=Path.of(output+"."+JOURNAL_FILE).toAbsolutePath();
        summary=Path.of(output+"."+SUMMARY_FILE).toAbsolutePath();
        Files.createDirectories(journal.getParent());
      } else {
        Path evidence=managedEvidence(output,Path.of(attempt));
        journal=evidence.resolve(JOURNAL_FILE);
        summary=evidence.resolve(SUMMARY_FILE);
      }
      if(Files.exists(summary,LinkOption.NOFOLLOW_LINKS))throw new IllegalArgumentException("Fresh source-outcome summary required");
      writer=Files.newBufferedWriter(journal,java.nio.charset.StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
      active=this;
    }
  }

  static Path managedEvidence(Path output,Path attempt) throws IOException {
    Path archive=output.toAbsolutePath().normalize();
    Path steps=archive.resolveSibling("supervision").resolve("steps").resolve("render-pmtiles");
    Path evidence=attempt.resolve(EVIDENCE_DIRECTORY);
    if(!archive.getFileName().toString().equals("output.pmtiles")||!attempt.isAbsolute()||
       !steps.equals(attempt.getParent())||
       !attempt.getFileName().toString().matches("attempt-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")||
       !Files.isDirectory(evidence,LinkOption.NOFOLLOW_LINKS)||!evidence.toRealPath().equals(evidence))
      throw new IOException("Physical source evidence directory owned by the managed render attempt required");
    return evidence;
  }
  static com.fasterxml.jackson.databind.JsonNode restoreCheckpointEvidence(Path output,
      com.fasterxml.jackson.databind.JsonNode policy,Path sealedJournal,Path sealedSummary) throws Exception {
    var mapper=new ObjectMapper();
    var audit=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.read(sealedSummary);
    if (!"complete-source-stage".equals(audit.path("status").asText()) ||
        !audit.path("processingFailures").isIntegralNumber() || audit.path("processingFailures").longValue()!=0 ||
        !audit.path("unclassifiedPartialCount").isIntegralNumber() || audit.path("unclassifiedPartialCount").longValue()!=0 ||
        !audit.path("unexpectedSdkLosses").isObject() || !audit.path("unexpectedSdkLosses").isEmpty())
      throw new IOException("Cannot restore an unqualified checkpoint source audit");
    for (var field : policy.properties()) {
      if (!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(field.getValue(),audit.path(field.getKey())))
        throw new IOException("Checkpoint source audit summary differs for "+field.getKey());
    }
    long expectedBytes=policy.path("journalBytes").asLong(-1);
    String expectedSha=policy.path("journalSha256").asText();
    if (expectedBytes<0 || expectedBytes>1024L*1024*1024 || Files.size(sealedJournal)!=expectedBytes ||
        !expectedSha.matches("[0-9a-f]{64}") || !expectedSha.equals(RenderCheckpoint.hash(sealedJournal)))
      throw new IOException("Cannot restore an inconsistent checkpoint source journal");
    String attempt=System.getProperty(MANAGED_ATTEMPT_PROPERTY);
    Path journal,summary;
    if (attempt==null) {
      journal=Path.of(output+"."+JOURNAL_FILE).toAbsolutePath().normalize();
      summary=Path.of(output+"."+SUMMARY_FILE).toAbsolutePath().normalize();
      // An ordinary retry can keep its own original, still verified audit.
      Path originalJournal=Path.of(policy.path("journal").asText()).toAbsolutePath().normalize();
      Path originalSummary=Path.of(policy.path("summary").asText()).toAbsolutePath().normalize();
      if (journal.equals(originalJournal) && summary.equals(originalSummary) &&
          Files.isRegularFile(journal,LinkOption.NOFOLLOW_LINKS) && Files.isRegularFile(summary,LinkOption.NOFOLLOW_LINKS) &&
          expectedSha.equals(RenderCheckpoint.hash(journal)) &&
          RenderCheckpoint.hash(summary).equals(RenderCheckpoint.hash(sealedSummary))) return policy;
    } else {
      Path evidence=managedEvidence(output,Path.of(attempt));
      journal=evidence.resolve(JOURNAL_FILE);
      summary=evidence.resolve(SUMMARY_FILE);
    }
    if (Files.exists(summary,LinkOption.NOFOLLOW_LINKS)) throw new IOException("Fresh source-outcome summary required");
    var relocatedPolicy=((com.fasterxml.jackson.databind.node.ObjectNode)policy).deepCopy()
      .put("journal",journal.toString()).put("summary",summary.toString());
    var relocatedAudit=((com.fasterxml.jackson.databind.node.ObjectNode)audit).deepCopy()
      .put("journal",journal.toString()).put("summary",summary.toString());
    Files.copy(sealedJournal,journal);
    if (!expectedSha.equals(RenderCheckpoint.hash(journal))) throw new IOException("Copied checkpoint source journal differs");
    Files.writeString(summary,mapper.writerWithDefaultPrettyPrinter().writeValueAsString(relocatedAudit),StandardOpenOption.CREATE_NEW);
    return relocatedPolicy;
  }

  public static void recordPartial(long id,int unclosed,int retained) {
    var selected=active;if(selected!=null)selected.partial(id,unclosed,retained);
  }
  public synchronized void bindProvenance(Path input,String inputSha256,String profileIdentity) throws IOException {
    if(!provenance.isEmpty()||journalBytes!=0||!inputSha256.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Fresh source identity binding required");
    provenance=Map.of("input",input.toAbsolutePath().toString(),"inputBytes",Files.size(input),"inputSha256",inputSha256,"profileIdentity",profileIdentity);
  }
  public static void recordUnusable(long id) {var selected=active;if(selected!=null)selected.unusable(id);}
  private synchronized void unusable(long id) {
    if(unusable.contains(id))return;
    if(unusable.size()>=maximumUnusable) {failure="Unusable source outcome count budget exceeded";throw new IllegalStateException(failure);}
    append(Map.of("kind","unusable-polygon","source","osm","type","relation","id",id,"reason","osm_source_polygon_unusable","referencesComplete",true));
    unusable.add(id);
  }
  public static void recordClassifiedSdkLoss(long id,String counter) {
    var selected=active;
    if(selected!=null)synchronized(selected) {
      if(!selected.unusable.contains(id)||!counter.endsWith("_osm_source_polygon_unusable"))throw new IllegalStateException("Unbound source-outcome SDK counter");
      selected.classifiedSdkLosses.merge(counter,1L,Math::addExact);
    }
  }
  public synchronized Map<String,Long> classifiedSdkLosses() {return Map.copyOf(classifiedSdkLosses);}
  private synchronized void append(Map<String,Object> row) {
    if(sealed||closed)throw new IllegalStateException("Source outcome after source-stage closure");
    try {
      String line=json.writeValueAsString(row)+"\n";
      long size=line.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
      if(size>maximumBytes-journalBytes)throw new IllegalStateException("Source outcome journal budget exceeded");
      writer.write(line);journalBytes+=size;
    } catch(Exception error) {
      if(failure==null)failure=error.toString();
      throw new IllegalStateException("Cannot retain required source-outcome evidence",error);
    }
  }
  private synchronized void partial(long id,int unclosed,int retained) {
    if(unclosed<1||retained<1)throw new IllegalArgumentException("A partial source outcome must retain closed rings");
    var row=Map.<String,Object>of("kind","retained-partial","source","osm","type","relation","id",id,"unclosedRings",unclosed,"closedRings",retained);
    if(partial.containsKey(id)) {
      if(!partial.get(id).equals(row))throw new IllegalStateException("Source outcome changed within one producer");
      return;
    }
    if(partial.size()>=maximumPartial) {failure="Partial source outcome count budget exceeded";throw new IllegalStateException(failure);}
    append(row);partial.put(id,row);
  }
  public boolean accepts(SourceFeature source,RuntimeException error) {
    if(!"osm".equals(source.getSource()) || !(source instanceof OsmSourceFeature<?> osm) || osm.originalElement().type()!=OsmElement.Type.RELATION)return false;
    Throwable current=error;
    for(int depth=0;depth<8&&current!=null;depth++) {
      if(current instanceof RbtSourcePolygonRecovery.UnusablePolygon outcome) {
        if(outcome.relationId()!=source.id())throw new IllegalStateException("Source outcome relation identity differs");
        synchronized(this) {
          if(!unusable.contains(source.id()))throw new IllegalStateException("Unrecorded source outcome");
        }
        return true;
      }
      if(current instanceof GeometryException.Uncaught || current.getClass()==IllegalArgumentException.class)current=current.getCause();
      else return false;
    }
    return false;
  }
  public synchronized boolean acceptsPartial(Map<String,Object> row) {
    if(!Boolean.TRUE.equals(row.get("handledByPolicy")) || !(row.get("id") instanceof Number id))return false;
    var recorded=partial.get(id.longValue());
    return recorded!=null&&recorded.get("unclosedRings").equals(row.get("unclosedRings"))&&recorded.get("closedRings").equals(row.get("closedRings"));
  }
  public synchronized Map<String,Object> report() {
    var report=new LinkedHashMap<String,Object>();
    report.put("formatVersion",1);report.put("policy","repair");report.put("algorithm","complete-source-imposm-recovery-v1");
    report.put("unusablePolygonCount",unusable.size());report.put("partialPolygonCount",partial.size());
    report.put("maximumUnusablePolygons",maximumUnusable);report.put("maximumPartialPolygons",maximumPartial);
    report.put("maximumJournalBytes",maximumBytes);report.put("journalBytes",journalBytes);report.put("journal",journal.toString());
    report.put("classifiedSdkLosses",classifiedSdkLosses());
    report.put("summary",summary.toString());report.put("sourceStageSealed",sealed);report.put("failure",failure);
    report.put("sourceStageStatus",sourceStageStatus);report.put("journalSha256",journalSha256);
    report.put("provenance",provenance);
    return report;
  }
  public synchronized void checkpoint(long processingFailures,Map<String,?> unexpectedSdkLosses) {
    checkpoint(processingFailures,unexpectedSdkLosses,0);
  }
  public synchronized void checkpoint(long processingFailures,Map<String,?> unexpectedSdkLosses,long unclassifiedPartials) {
    try {
      writer.flush();sealed=true;
      sourceStageStatus=failure==null&&processingFailures==0&&unexpectedSdkLosses.isEmpty()&&unclassifiedPartials==0&&!provenance.isEmpty()?"complete-source-stage":"rejected-source-stage";
      journalSha256=org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex.sha256(journal);
      var report=new LinkedHashMap<>(report());report.put("processingFailures",processingFailures);report.put("unexpectedSdkLosses",unexpectedSdkLosses);
      report.put("unclassifiedPartialCount",unclassifiedPartials);
      report.put("status",sourceStageStatus);
      Files.writeString(summary,json.writerWithDefaultPrettyPrinter().writeValueAsString(report),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
      if(!"complete-source-stage".equals(report.get("status")))throw new IllegalStateException("Source stage rejected before geometry joins; inspect "+summary);
    } catch(Exception error) {sourceStageStatus="rejected-source-stage";if(failure==null)failure=error.toString();throw new IllegalStateException("Cannot publish source-stage audit",error);}
  }
  public synchronized void requireComplete() {
    if(!sealed||failure!=null||!sourceStageStatus.equals("complete-source-stage")||!Files.isRegularFile(summary))throw new IllegalStateException("Complete source-stage audit required before publication");
  }
  @Override public synchronized void close() throws IOException {
    if(!closed) {
      try {writer.close();} finally {closed=true;synchronized(SourcePolygonPolicy.class){if(active==this)active=null;}}
    }
  }
}
