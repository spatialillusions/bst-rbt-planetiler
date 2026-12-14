package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.geo.TileCoord;
import com.onthegomap.planetiler.reader.SourceFeature;
import com.onthegomap.planetiler.render.FeatureRenderer;
import com.onthegomap.planetiler.render.RenderedFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/** Parallel finish-hook clipping/simplification with disk-backed, ordered encoder commits.
 * The pinned SDK gives finish() one thread-confined renderer/encoder. Independent
 * renderers run in workers; the original encoder/writer is used only by the caller.
 */
public final class ParallelFinishRenderer implements Consumer<FeatureCollector.Feature>,AutoCloseable {
  // Exact old renderer, military rectangle-clipping and layer-scoped grid hooks
  // (isolated javac and normal Maven debug metadata). Private field and
  // method signatures are independently byte-compared; both must also pass the
  // command/carrier/order spool control and full real-data integration suite.
  private static final Set<String> PINS=Set.of("76545fa55bd86d7644cbc051c37ec93f500052b4bd669ecae97beb7d6d87b2a6",
    "bc4b08a60b223584a16d5844e0cd4831a3cdec1534bcc31972ef877623f83d1f",
    "409e6fd5ae51ba541f237408e16d595cdeaaf3ca718d5f23be6bca015642d95d",
    "5806563c07d3ef2c219f7f198acb5ef3e1310ee25cc57cdf71b2d5f41ec605e1",
    "4cb096f3cb42444d2a034273d377ff550cb5057d617f1cc01c81915c097b15bf",
    // d88cf89 renderer overlay with the military clipping size fallback, compiled by Maven on JDK 25.0.4.1.
    "b1746dc6ccc427c6c7b663b1ffd6a4ad9a371ab799486548cd27f03c5604d6c8");
  private static final long SPOOL_LIMIT=1024L*1024*1024;
  private static final System.Logger LOGGER=System.getLogger(ParallelFinishRenderer.class.getName());
  private final Consumer<FeatureCollector.Feature> serial;
  private final Consumer<RenderedFeature> destination;
  private final PlanetilerConfig config;
  private final Stats stats;
  private final String rendererClassSha256;
  private final Path root;
  private final OrderedWorkQueue<RenderSpool> work;
  private final long vertexBudget;
  private final AtomicLong memoryReserved=new AtomicLong();
  private final long memoryBudget=memoryBudget();
  private long memoryBatches,diskBatches;
  private final AtomicLong bytes=new AtomicLong(),peakBytes=new AtomicLong();
  private final Set<SourceFeature> inFlight=Collections.newSetFromMap(new IdentityHashMap<>());
  private final Set<SourceFeature> batchSources=Collections.newSetFromMap(new IdentityHashMap<>());
  private List<FeatureCollector.Feature> batch=new ArrayList<>();
  private SourceFeature current;
  private int sourceFeatures;
  private long vertices;
  private long replayNanos,replayedFeatures;
  private long budgetBatchFlushes, oversizedSerialFeatures;
  private boolean complete;
  private static long memoryBudget() {
    long mib=Long.getLong("rbt.finish_render_memory_mib",64L);
    if(mib<0||mib>256)throw new IllegalArgumentException("Finish render memory must be 0..256 MiB");
    return mib*1024*1024;
  }

  @SuppressWarnings("unchecked")
  public ParallelFinishRenderer(Consumer<FeatureCollector.Feature> serial,int threads,long vertexBudget,Path directory) throws Exception {
    this.serial=serial;
    this.vertexBudget=vertexBudget;
    if(memoryBudget<0||memoryBudget>256L*1024*1024)throw new IllegalArgumentException("Finish render memory must be 0..256 MiB");
    if(threads==1 || !(serial instanceof FeatureRenderer)) {
      destination=null;config=null;stats=null;rendererClassSha256=null;root=null;work=null;return;
    }
    // Reflection is limited to this exact, locally patched SDK class. Fail closed
    // on upgrades instead of assuming private encoder/writer fields are compatible.
    try(var input=FeatureRenderer.class.getResourceAsStream("FeatureRenderer.class")) {
      rendererClassSha256=input==null?null:HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.readAllBytes()));
      if(rendererClassSha256==null||!PINS.contains(rendererClassSha256))
        throw new IllegalStateException("Unqualified SDK renderer; revalidate the finish-render adapter before upgrading");
    }
    java.lang.reflect.Field c=FeatureRenderer.class.getDeclaredField("config"),s=FeatureRenderer.class.getDeclaredField("stats"),d=FeatureRenderer.class.getDeclaredField("consumer");
    c.setAccessible(true);s.setAccessible(true);d.setAccessible(true);
    config=(PlanetilerConfig)c.get(serial);stats=(Stats)s.get(serial);destination=(Consumer<RenderedFeature>)d.get(serial);
    Path generated=org.releasablebasemaptiles.rbt.GeneratedPaths.canonical(Path.of("test-output"));root=org.releasablebasemaptiles.rbt.GeneratedPaths.canonical(directory);
    if(!root.startsWith(generated)||Files.exists(root))throw new IllegalArgumentException("Use fresh generated finish-render spool");
    Files.createDirectories(root);if(!root.toRealPath().startsWith(generated.toRealPath()))throw new IOException("Finish spool escapes generated output");
    work=new OrderedWorkQueue<>("finish-render",threads,vertexBudget);
  }
  @Override public void accept(FeatureCollector.Feature feature) {
    if(work==null){serial.accept(feature);return;}
    try {
      long featureVertices = Math.max(1, feature.getGeometry().getNumPoints());
      if (featureVertices > vertexBudget) {
        flush();
        work.drain();
        long count = ++oversizedSerialFeatures;
        if (count <= 10 || Long.bitCount(count) == 1) {
          LOGGER.log(System.Logger.Level.WARNING, "Deferred " + feature.getLayer() + " feature has " +
            featureVertices + " vertices above the " + vertexBudget +
            "-vertex parallel render queue limit. Rendering on the caller thread (warning " + count + ").");
        }
        serial.accept(feature);
        return;
      }
      if (vertices > vertexBudget - featureVertices) {
        flush();
        budgetBatchFlushes++;
      }
      if(feature.source()!=current) {
        if(batch.size()>=128 || vertices>=65_536)flush();
        // A nonconsecutive appearance must not race another batch's lazy source caches.
        if(inFlight.contains(feature.source())){flush();work.drain();}
        current=feature.source();sourceFeatures=0;batchSources.add(current);
      }
      if(++sourceFeatures>256)throw new IllegalStateException("Too many rendered layers for one source");
      vertices+=featureVertices;batch.add(feature);
    } catch(Exception error){throw new IllegalStateException("Parallel finish rendering failed",error);}
  }
  private void flush() throws Exception {
    if(batch.isEmpty())return;
    var features=List.copyOf(batch);var sources=List.copyOf(batchSources);inFlight.addAll(sources);
    work.submit(Math.max(1,vertices),()->render(features),file->{try{replay(file);}finally{inFlight.removeAll(sources);}});
    batch=new ArrayList<>();batchSources.clear();current=null;vertices=0;sourceFeatures=0;
  }
  private RenderSpool render(List<FeatureCollector.Feature> features) throws Exception {
    var spool=new RenderSpool(root,memoryReserved,memoryBudget,2*1024*1024);
    try(var raw=spool;var quota=new FilterOutputStream(raw) {
      @Override public void write(byte[] b,int offset,int length) throws IOException {
        long total=bytes.addAndGet(length);peakBytes.accumulateAndGet(total,Math::max);
        if(total>SPOOL_LIMIT){bytes.addAndGet(-length);throw new IOException("Finish-render spool exceeds 1-GiB shared budget");}
        try{out.write(b,offset,length);}catch(IOException error){bytes.addAndGet(-length);throw error;}
      }
      @Override public void write(int b) throws IOException {write(new byte[]{(byte)b},0,1);}
    };var output=new DataOutputStream(new BufferedOutputStream(quota));
        var renderer=new FeatureRenderer(config,rendered->{try{write(output,rendered);}catch(IOException error){throw new UncheckedIOException(error);}},stats)) {
      for(var feature:features)renderer.accept(feature);output.writeInt(-1);
    } catch(Exception | Error error) {try{spool.release();}catch(Exception cleanup){error.addSuppressed(cleanup);}throw error;}
    return spool;
  }
  private static void text(DataOutputStream out,String text) throws IOException {byte[] value=text.getBytes(StandardCharsets.UTF_8);out.writeInt(value.length);out.write(value);}
  private static String text(DataInputStream in) throws IOException {int n=in.readInt();if(n<0||n>16*1024*1024)throw new IOException("Invalid spool string length");byte[] raw=in.readNBytes(n);if(raw.length!=n)throw new EOFException();return new String(raw,StandardCharsets.UTF_8);}
  private static void write(DataOutputStream out,RenderedFeature rendered) throws IOException {
    var f=rendered.vectorTileFeature();out.writeInt(rendered.tile().z());out.writeInt(rendered.tile().x());out.writeInt(rendered.tile().y());out.writeInt(rendered.sortKey());
    out.writeBoolean(rendered.group().isPresent());if(rendered.group().isPresent()){out.writeLong(rendered.group().get().group());out.writeInt(rendered.group().get().limit());}
    text(out,f.layer());out.writeLong(f.id());out.writeLong(f.group());text(out,f.geometry().geomType().name());out.writeInt(f.geometry().scale());
    int[] commands=f.geometry().commands();out.writeInt(commands.length);for(int command:commands)out.writeInt(command);
    out.writeInt(f.tags().size());for(var attr:f.tags().entrySet()) {
      text(out,attr.getKey());Object v=attr.getValue();
      if(v==null)out.writeByte(0);
      else if(v instanceof String s){out.writeByte(1);text(out,s);}
      else if(v instanceof Boolean b){out.writeByte(2);out.writeBoolean(b);}
      else if(v instanceof Long n){out.writeByte(3);out.writeLong(n);}
      else if(v instanceof Integer n){out.writeByte(4);out.writeInt(n);}
      else if(v instanceof Float n){out.writeByte(5);out.writeInt(Float.floatToRawIntBits(n));}
      else if(v instanceof Double n){out.writeByte(6);out.writeLong(Double.doubleToRawLongBits(n));}
      else if(v instanceof Short n){out.writeByte(7);out.writeShort(n);}
      else if(v instanceof Byte n){out.writeByte(8);out.writeByte(n);}
      else throw new IOException("Unsupported rendered attribute type: "+v.getClass());
    }
  }
  private void replay(RenderSpool spool) throws Exception {
    long length=spool.length(),started=System.nanoTime();
    if(spool.onDisk())diskBatches++;else memoryBatches++;
    try(var input=new DataInputStream(new BufferedInputStream(spool.input()))) {
      while(true) {
        int z=input.readInt();if(z==-1){if(input.read()!=-1)throw new IOException("Spool suffix");break;}
        int x=input.readInt(),y=input.readInt(),sort=input.readInt();
        Optional<RenderedFeature.Group> group=input.readBoolean()?Optional.of(new RenderedFeature.Group(input.readLong(),input.readInt())):Optional.empty();
        String layer=text(input);long id=input.readLong(),featureGroup=input.readLong();var kind=GeometryType.valueOf(text(input));int scale=input.readInt(),n=input.readInt();
        if(n<0||n>32*1024*1024)throw new IOException("Invalid spool geometry length");int[] commands=new int[n];for(int i=0;i<n;i++)commands[i]=input.readInt();
        int count=input.readInt();if(count<0||count>1024)throw new IOException("Invalid spool attribute count");var attrs=new LinkedHashMap<String,Object>();
        for(int i=0;i<count;i++) {
          String key=text(input);Object value=switch(input.readByte()) {
            case 0->null;case 1->text(input);case 2->input.readBoolean();case 3->input.readLong();case 4->input.readInt();
            case 5->Float.intBitsToFloat(input.readInt());case 6->Double.longBitsToDouble(input.readLong());case 7->input.readShort();case 8->input.readByte();
            default->throw new IOException("Unknown spool scalar type");
          };attrs.put(key,value);
        }
        destination.accept(new RenderedFeature(TileCoord.ofXYZ(x,y,z),new VectorTile.Feature(layer,id,new VectorTile.VectorGeometry(commands,kind,scale),attrs,featureGroup),sort,group));
        replayedFeatures++;
      }
    } finally {spool.release();bytes.addAndGet(-length);replayNanos+=System.nanoTime()-started;}
  }
  public void flushPending() throws Exception {if(work!=null){flush();work.drain();}}
  public void drain() throws Exception {flushPending();complete=true;}
  public Map<String,Object> diagnostics() {
    if(work==null)return Map.of("mode","serial-or-collector-test");
    var result=new LinkedHashMap<String,Object>();result.put("mode","parallel-pinned-sdk");result.put("rendererClassSha256",rendererClassSha256);result.put("workers",work.diagnostics());
    result.put("peakSpoolBytes",peakBytes.get());result.put("maximumSpoolBytes",SPOOL_LIMIT);result.put("targetBatchFeatures",128);result.put("targetBatchVertices",65_536);result.put("replayedFeatures",replayedFeatures);result.put("orderedReplaySeconds",replayNanos/1e9);
    result.put("vertexBudgetBatchFlushes",budgetBatchFlushes);result.put("oversizedSerialFeatures",oversizedSerialFeatures);
    result.put("memoryBudgetBytes",memoryBudget);result.put("memoryBatches",memoryBatches);result.put("diskBatches",diskBatches);result.put("reservedMemoryBytes",memoryReserved.get());return result;
  }
  @Override public void close() throws Exception {if(work!=null){work.close();if(complete&&bytes.get()!=0)throw new IOException("Finish spool was not fully drained");}}
}
