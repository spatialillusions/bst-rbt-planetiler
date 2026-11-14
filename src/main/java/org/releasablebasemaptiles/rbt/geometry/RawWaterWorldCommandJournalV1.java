package org.releasablebasemaptiles.rbt.geometry;

import java.io.*;
import java.nio.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.releasablebasemaptiles.rbt.geometry.NativeWaterCommandsV1.Command;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.Attribute;
import org.releasablebasemaptiles.rbt.geometry.RawWaterSourceStageV1.PolygonPart;
import org.releasablebasemaptiles.rbt.geometry.RawWaterWorldCommandsV1.Configuration;

/** Default-off complete-family source-to-world journal candidate. The existing
 * validated source readers supply rows; only one feature's geometry is owned here.
 * A separately admitted finite index holds primitive provenance, never geometry.
 * This class does not start a native process or qualify original/native parity.
 */
public final class RawWaterWorldCommandJournalV1 {
  public static final String ENABLE_PROPERTY="rbt.raw_water_world_command_journal_v1";
  private RawWaterWorldCommandJournalV1() {}
  public enum Family {
    INLAND(1,List.of("subclass","z_level","capped")),OCEAN(2,List.of("subclass","z_level")),SEASONAL(3,List.of());
    private final int code;private final List<String> names;
    Family(int code,List<String> names){this.code=code;this.names=names;}
  }
  public record Binding(Family family,String typedSourceSha256,String fgbSha256,
                        long features,long coordinates,long parts,long rings,
                        Configuration originalConfiguration,int originalCpus,long originalInitialSequence) {
    public Binding {
      Objects.requireNonNull(family);Objects.requireNonNull(originalConfiguration);sha(typedSourceSha256);sha(fgbSha256);
      if(features<1||features>2_000_000||coordinates<4||parts<features||rings<parts||
          originalCpus<1||originalCpus>1024||originalInitialSequence<0)throw new IllegalArgumentException("Complete bound original family totals/configuration required");
    }
  }
  public record Limits(long maximumJournalBytes,long maximumIndexBytes,long maximumIndexHeapBytes,
                       long maximumIndexEntries,long maximumCommandsAcrossPhases) {
    public Limits {
      if(maximumJournalBytes<256||maximumJournalBytes>16L*1024*1024*1024||maximumIndexBytes<128||
          maximumIndexHeapBytes<128||maximumIndexHeapBytes>384L*1024*1024||maximumIndexEntries<1||
          maximumIndexEntries>2_000_000||maximumCommandsAcrossPhases<12)throw new IllegalArgumentException("Finite admitted journal/index/heap/command limits required");
    }
  }
  public record Statistics(long features,long coordinates,long parts,long rings,long serializedFeatures,
                           long projectedCommands,long wrappedCommands,long importedCommands,long wrapAdjustedEdges,
                           long journalBytes,String journalPayloadSha256,String journalSha256,
                           long indexBytes,String indexPayloadSha256,String indexSha256,long finalSerializerCounter,
                           int maximumFeatureCoordinates,int maximumFeatureCommands) {}
  private record IndexEntry(long rawSequence,long queueNumber,int segment,long serializerSequence,
                            long unsignedHilbertIndex,long worldRecordOffset) {}
  private static void sha(String value){if(value==null||!value.matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Exact lowercase SHA256 required");}
  private static void enabled(){if(!Boolean.getBoolean(ENABLE_PROPERTY)||!Boolean.getBoolean(RawWaterWorldCommandsV1.ENABLE_PROPERTY))throw new IllegalStateException("Whole world-command journal is default-off");}
  private static void text(DataOutputStream out,String value)throws IOException {
    byte[] raw=value.getBytes(StandardCharsets.UTF_8);if(raw.length>16384)throw new IOException("Source UTF8 carrier budget exceeded");out.writeInt(raw.length);out.write(raw);
  }
  private static final class Sink extends OutputStream {
    private final FileChannel channel;private final OutputStream output;private final MessageDigest payload,whole;
    private final long maximum;private long bytes;private boolean payloadEnabled=true,finished,closed;
    private String payloadSha,wholeSha;
    Sink(Path path,long maximum)throws Exception {
      this.maximum=maximum;payload=MessageDigest.getInstance("SHA-256");whole=MessageDigest.getInstance("SHA-256");
      channel=FileChannel.open(path,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);output=new BufferedOutputStream(Channels.newOutputStream(channel),1024*1024);
    }
    private void budget(int count)throws IOException {if(closed||finished||count<0||bytes>maximum-count)throw new IOException("Whole journal byte budget/state exceeded");}
    @Override public void write(int value)throws IOException {budget(1);output.write(value);whole.update((byte)value);if(payloadEnabled)payload.update((byte)value);bytes++;}
    @Override public void write(byte[] raw,int offset,int count)throws IOException {Objects.checkFromIndexSize(offset,count,raw.length);budget(count);output.write(raw,offset,count);whole.update(raw,offset,count);if(payloadEnabled)payload.update(raw,offset,count);bytes+=count;}
    void finish()throws Exception {
      if(finished||closed)throw new IOException("Journal footer must finish once");byte[] digest=payload.digest();payloadSha=HexFormat.of().formatHex(digest);payloadEnabled=false;write(digest);output.flush();channel.force(true);wholeSha=HexFormat.of().formatHex(whole.digest());finished=true;
    }
    @Override public void close()throws IOException {if(!closed){closed=true;try{output.flush();channel.force(true);}finally{output.close();}}}
  }
  public static final class Writer implements RawWaterSourceReadStreamV1.Visitor,
      RawWaterFamilySourceReadStreamV1.Visitor,AutoCloseable {
    private final Path root;private final Binding binding;private final Limits limits;private final Sink journal;
    private final DataOutputStream out;private final RawWaterWorldCommandsV1.QueueSequences queues;
    private final ArrayList<IndexEntry> index;private final boolean[] emitted;private final long[] keys,offsets;
    private int queued,maximumCoordinates,maximumCommands;private long features,coordinates,parts,rings,serialized,projected,wrapped,imported,adjusted;
    private boolean begun,completed,closed;private Statistics statistics;
    public Writer(Path ownedRoot,Binding binding,Limits limits)throws Exception {
      enabled();this.binding=Objects.requireNonNull(binding);this.limits=Objects.requireNonNull(limits);
      root=ownedRoot.toRealPath();if(!Files.isDirectory(root)||binding.features>limits.maximumIndexEntries||
          Math.multiplyExact(binding.features,128)>limits.maximumIndexHeapBytes)throw new IllegalArgumentException("Admitted finite index heap/owned output root required");
      if(Files.exists(root.resolve("world-commands.bin"))||Files.exists(root.resolve("world-source-order.bin")))throw new IOException("Fresh exact world/index destinations required");
      queues=new RawWaterWorldCommandsV1.QueueSequences(binding.originalCpus,binding.features,binding.originalInitialSequence);
      int queue=Math.min(Math.addExact(Math.multiplyExact(binding.originalCpus,500),1),Math.toIntExact(binding.features));
      emitted=new boolean[queue];keys=new long[queue];offsets=new long[queue];index=new ArrayList<>(Math.toIntExact(binding.features));
      journal=new Sink(root.resolve("world-commands.bin"),limits.maximumJournalBytes);out=new DataOutputStream(journal);
    }
    private void header(Family family,String fgb,long n,long points,long p,long r)throws Exception {
      enabled();if(begun||completed||closed||family!=binding.family||!fgb.equals(binding.fgbSha256)||
          n!=binding.features||points!=binding.coordinates||p!=binding.parts||r!=binding.rings)throw new IOException("Exact complete original family header required before world publication");
      begun=true;out.write("RBTWW001".getBytes(StandardCharsets.US_ASCII));out.writeInt(1);out.writeByte(family.code);
      for(String hash:List.of(binding.typedSourceSha256,binding.fgbSha256,binding.originalConfiguration.originalCommandSha256(),binding.originalConfiguration.originalSourceSha256()))out.write(HexFormat.of().parseHex(hash));
      out.writeLong(n);out.writeLong(points);out.writeLong(p);out.writeLong(r);out.writeInt(binding.originalCpus);out.writeLong(binding.originalInitialSequence);
      out.writeInt(binding.originalConfiguration.geometryScale());out.writeBoolean(binding.originalConfiguration.detectWrap());out.writeBoolean(binding.originalConfiguration.useSourceWinding());out.writeBoolean(binding.originalConfiguration.reverseSourceWinding());
    }
    @Override public void begin(RawWaterSourceReadStreamV1.Header value)throws Exception {header(Family.INLAND,value.fgbSha256(),value.features(),value.coordinates(),value.parts(),value.rings());}
    @Override public void begin(RawWaterFamilySourceReadStreamV1.Header value)throws Exception {header(Family.valueOf(value.family().name()),value.fgbSha256(),value.features(),value.coordinates(),value.parts(),value.rings());}
    private static void commands(DataOutputStream target,List<Command> commands)throws Exception {
      target.writeInt(commands.size());byte[] bytes=new byte[18*2048];var buffer=ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN);
      for(var command:commands) {
        if(buffer.remaining()<18){target.write(bytes,0,buffer.position());buffer.clear();}
        buffer.put((byte)command.operation()).put((byte)command.necessary()).putLong(command.x()).putLong(command.y());
      }
      target.write(bytes,0,buffer.position());
    }
    private void feature(long sequence,long originalOffset,int originalBytes,boolean propertiesPresent,
                         byte[] properties,List<Attribute> attributes,List<PolygonPart> geometry)throws Exception {
      enabled();if(!begun||completed||closed||sequence!=features||features>=binding.features||properties.length>65536||
          attributes.size()!=binding.family.names.size())throw new IOException("Exact whole source row/schema/publication state required");
      for(int i=0;i<attributes.size();i++)if(!attributes.get(i).name().equals(binding.family.names.get(i)))throw new IOException("Original typed property order differs");
      var prepared=RawWaterWorldCommandsV1.prepare(geometry,binding.originalConfiguration);
      long added=Math.addExact(Math.addExact(prepared.projected().size(),prepared.wrapped().size()),prepared.imported().size());
      if(Math.addExact(Math.addExact(projected,wrapped),Math.addExact(imported,added))>limits.maximumCommandsAcrossPhases)throw new IOException("Complete world phase command budget exceeded");
      offsets[queued]=journal.bytes;keys[queued]=prepared.unsignedHilbertIndex();emitted[queued]=prepared.serialized();queued++;
      out.writeLong(sequence);out.writeLong(originalOffset);out.writeInt(originalBytes);out.writeBoolean(propertiesPresent);out.writeInt(properties.length);out.write(properties);out.writeInt(attributes.size());
      for(var attribute:attributes) {
        text(out,attribute.name());out.writeByte(attribute.carrier().ordinal());
        switch(attribute.carrier()){case STRING->text(out,(String)attribute.value());case INT32->out.writeInt((Integer)attribute.value());case BOOL->out.writeBoolean((Boolean)attribute.value());}
      }
      out.writeInt(geometry.size());long featureRings=0;
      for(var part:geometry){out.writeInt(part.rings().size());featureRings+=part.rings().size();for(var ring:part.rings())out.writeInt(ring.positions().size());}
      commands(out,prepared.projected());commands(out,prepared.wrapped());commands(out,prepared.imported());
      var bounds=prepared.originalSerializerBounds();out.writeLong(bounds.minX());out.writeLong(bounds.minY());out.writeLong(bounds.maxX());out.writeLong(bounds.maxY());
      out.writeLong(prepared.sourceCoordinates());out.writeLong(prepared.wrapAdjustedEdges());out.writeLong(prepared.unsignedHilbertIndex());out.writeBoolean(prepared.serialized());
      features++;coordinates=Math.addExact(coordinates,prepared.sourceCoordinates());parts=Math.addExact(parts,geometry.size());rings=Math.addExact(rings,featureRings);
      projected=Math.addExact(projected,prepared.projected().size());wrapped=Math.addExact(wrapped,prepared.wrapped().size());imported=Math.addExact(imported,prepared.imported().size());adjusted=Math.addExact(adjusted,prepared.wrapAdjustedEdges());
      maximumCoordinates=Math.max(maximumCoordinates,Math.toIntExact(prepared.sourceCoordinates()));maximumCommands=Math.max(maximumCommands,Math.max(prepared.projected().size(),Math.max(prepared.wrapped().size(),prepared.imported().size())));
      if(coordinates>binding.coordinates||parts>binding.parts||rings>binding.rings)throw new IOException("Whole world/source count conservation exceeded");
      if(queued==queues.nextQueueSize())flushQueue();
    }
    private void flushQueue()throws Exception {
      if(queued!=queues.nextQueueSize())throw new IOException("Only complete original FGB queues may be assigned");
      var assigned=queues.assign(Arrays.copyOf(emitted,queued));
      for(int i=0;i<assigned.size();i++)if(assigned.get(i).emitted()) {
        if(index.size()>=limits.maximumIndexEntries)throw new IOException("Admitted finite source index exceeded");
        var source=assigned.get(i);index.add(new IndexEntry(source.rawReadSequence(),source.queueNumber(),source.segment(),source.serializerSequence(),keys[i],offsets[i]));serialized++;
      }
      queued=0;
    }
    @Override public void feature(RawWaterSourceReadStreamV1.Row row)throws Exception {
      if(binding.family!=Family.INLAND)throw new IOException("Inland source row cannot enter another family");
      feature(row.location().readSequence(),row.location().originalFgbByteOffset(),row.location().originalFgbBufferBytes(),true,row.originalPropertyBytes(),row.feature().attributes(),row.feature().parts());
    }
    @Override public void feature(RawWaterFamilySourceReadStreamV1.Row row)throws Exception {
      if(binding.family!=Family.valueOf(row.feature().family().name()))throw new IOException("Actual source row family differs");
      feature(row.location().readSequence(),row.location().originalFgbByteOffset(),row.location().originalFgbBufferBytes(),row.originalPropertyVectorPresent(),row.originalPropertyBytes(),row.feature().attributes(),row.feature().parts());
    }
    private static int compare(IndexEntry a,IndexEntry b) {int value=Long.compareUnsigned(a.unsignedHilbertIndex,b.unsignedHilbertIndex);return value!=0?value:Long.compare(a.serializerSequence,b.serializerSequence);}
    private void complete(long sourceFeatures,long sourceCoordinates,long sourceParts,long sourceRings)throws Exception {
      enabled();if(!begun||completed||closed||features!=binding.features||coordinates!=binding.coordinates||parts!=binding.parts||rings!=binding.rings||
          features!=sourceFeatures||coordinates!=sourceCoordinates||parts!=sourceParts||rings!=sourceRings||queued!=0)throw new IOException("Complete source and every queue must conserve all counts before publication");
      long finalCounter=queues.finish();journal.finish();index.sort(Writer::compare);
      for(int i=1;i<index.size();i++)if(compare(index.get(i-1),index.get(i))==0)throw new IOException("Ambiguous original index/serializer tie; no invented ordinal tie permitted");
      try(var sink=new Sink(root.resolve("world-source-order.bin"),limits.maximumIndexBytes)) {
        var target=new DataOutputStream(sink);target.write("RBTWI001".getBytes(StandardCharsets.US_ASCII));target.writeInt(1);target.writeByte(binding.family.code);target.write(HexFormat.of().parseHex(journal.wholeSha));target.writeLong(features);target.writeLong(serialized);target.writeLong(finalCounter);
        for(var entry:index){target.writeLong(entry.rawSequence);target.writeLong(entry.queueNumber);target.writeInt(entry.segment);target.writeLong(entry.serializerSequence);target.writeLong(entry.unsignedHilbertIndex);target.writeLong(entry.worldRecordOffset);}
        sink.finish();statistics=new Statistics(features,coordinates,parts,rings,serialized,projected,wrapped,imported,adjusted,journal.bytes,journal.payloadSha,journal.wholeSha,sink.bytes,sink.payloadSha,sink.wholeSha,finalCounter,maximumCoordinates,maximumCommands);
      }
      completed=true;
    }
    @Override public void complete(RawWaterSourceReadStreamV1.Totals totals)throws Exception {complete(totals.features(),totals.coordinates(),totals.parts(),totals.rings());}
    @Override public void complete(RawWaterFamilySourceReadStreamV1.Totals totals)throws Exception {complete(totals.features(),totals.coordinates(),totals.parts(),totals.rings());}
    public Statistics statistics() {if(!completed)throw new IllegalStateException("World journal is not complete");return statistics;}
    @Override public void close()throws IOException {
      if(!closed){closed=true;journal.close();if(!completed)throw new IOException("Incomplete world journal retained for the owned failure workflow");}
    }
  }
}
