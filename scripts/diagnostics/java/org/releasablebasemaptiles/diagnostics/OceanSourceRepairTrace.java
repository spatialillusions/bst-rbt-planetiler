package org.releasablebasemaptiles.diagnostics;
import com.fasterxml.jackson.databind.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.geo.*;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.*;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPOutputStream;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.WKBWriter;

/** Observe source-attributed geometry before/after the original unmodified repair. */
public final class OceanSourceRepairTrace {
 private static Path root;private static Set<String> selected;
 private static final AtomicLong ids=new AtomicLong(),frames=new AtomicLong(),reserved=new AtomicLong(),failures=new AtomicLong();
 private static volatile boolean rendererMatched,geoMatched;
 private static final ThreadLocal<Token> active=new ThreadLocal<>();
 private static final class Token {final Map<String,Object> data=new LinkedHashMap<>();final List<String> branches=new ArrayList<>();final long id;Token(long id){this.id=id;}}
 public static void configure(JsonNode config)throws Exception{
  root=Path.of(config.path("sourceDirectory").asText()).toAbsolutePath().normalize();var generated=Path.of("test-output").toAbsolutePath().normalize();
  if(root.equals(generated)||!root.startsWith(generated)||Files.exists(root))throw new IOException("Use fresh generated source capture directory");
  Files.createDirectories(root.getParent());if(!root.getParent().toRealPath().startsWith(generated.toRealPath()))throw new IOException("Source capture parent escapes generated output");Files.createDirectory(root);
  var keys=new HashSet<String>();for(var tile:config.path("tiles"))keys.add(tile.get(0).intValue()+"-"+tile.get(1).intValue()+"-"+tile.get(2).intValue());if(keys.isEmpty()||keys.size()>32)throw new IOException("Select 1..32 tiles");selected=Set.copyOf(keys);
 }
 public static void transformed(String kind,String before,byte[] after,int sites)throws Exception{
  if(root==null)throw new IllegalStateException("SDK trace class loaded before configuration");
  new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(root.resolve(kind+"-instrumentation.json").toFile(),Map.of("status","matched-exact-sdk-class","beforeSha256",before,"afterSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(after)),"sites",sites));
  Files.write(root.resolve(kind+".instrumented.class"),after,StandardOpenOption.CREATE_NEW);if(kind.equals("renderer"))rendererMatched=true;else geoMatched=true;
 }
 public static void instrumentationFailure(Throwable error){failures.incrementAndGet();error.printStackTrace();}
 public static void dataError(Stats stats,String key){Token token=active.get();if(token!=null)token.branches.add(key);stats.dataError(key);}
 public static Geometry snap(Geometry input,PrecisionModel precision,Stats stats,String stage,FeatureCollector.Feature feature,TileCoord tile)throws GeometryException{
  String key=tile.z()+"-"+tile.x()+"-"+tile.y();
  if(!feature.getLayer().equals("ocean_polygon")||!selected.contains(key))return GeoUtils.snapAndFixPolygon(input,precision,stats,stage);
  long id=ids.incrementAndGet();if(id>4096)throw new IllegalStateException("Source trace call budget exceeded");Token token=new Token(id);
  token.data.put("xyz",List.of(tile.z(),tile.x(),tile.y()));token.data.put("source",feature.source().getSource());token.data.put("sourceLayer",feature.source().getSourceLayer());token.data.put("sourceId",Long.toString(feature.source().id()));token.data.put("featureId",Long.toString(feature.getId()));token.data.put("requestedPrecisionScale",precision.getScale());token.data.put("stage",stage);token.data.put("thread",Thread.currentThread().getName());
  try{
   token.data.put("pre",snapshot(id,"pre",input));active.set(token);
   Geometry result=GeoUtils.snapAndFixPolygon(input,precision,stats,stage);
   token.data.put("post",snapshot(id,"post",result));token.data.put("repairBranches",List.copyOf(token.branches));
   token.data.put("inputAfterSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(new WKBWriter(2).write(input))));
   token.data.put("inputCacheAfter",cacheAudit(input));
   new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(root.resolve(String.format("call-%06d.json",id)).toFile(),token.data);return result;
  }catch(IOException|NoSuchAlgorithmException error){failures.incrementAndGet();throw new IllegalStateException("Source repair trace IO failed",error);}
  catch(GeometryException|RuntimeException error){failures.incrementAndGet();throw error;}
  finally{active.remove();}
 }
 private static Map<String,Object> snapshot(long id,String stage,Geometry geometry)throws IOException{
  if(geometry.getNumPoints()>2_000_000)throw new IOException("Source snapshot vertex budget exceeded");
  byte[] raw=new WKBWriter(2).write(geometry);long quota=raw.length+raw.length/100+1024;
  if(quota>64L*1024*1024)throw new IOException("Source snapshot frame budget exceeded");
  if(reserved.addAndGet(quota)>256L*1024*1024){reserved.addAndGet(-quota);throw new IOException("Source snapshot total budget exceeded");}
  Path file=root.resolve(String.format("call-%06d-%s.wkb.gz",id,stage));
  try(var output=new GZIPOutputStream(Files.newOutputStream(file,StandardOpenOption.CREATE_NEW))){output.write(raw);}
  long compressed=Files.size(file);if(compressed>quota)throw new IOException("Source compression reservation exceeded");reserved.addAndGet(compressed-quota);frames.incrementAndGet();
  try{return Map.of("path",file.toString(),"sha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)),"vertices",geometry.getNumPoints(),"geometryType",geometry.getGeometryType(),"srid",geometry.getSRID(),"factoryPrecisionScale",geometry.getFactory().getPrecisionModel().getScale(),"bytes",raw.length,"wkbDimension",2,"coordinateCaches",cacheAudit(geometry));}
  catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
 }
 private static Map<String,Object> cacheAudit(Geometry geometry){
  var classes=new TreeMap<String,Integer>();var examples=new ArrayList<Map<String,Object>>();long[] counts=new long[4];
  try{
   var field=org.locationtech.jts.geom.impl.PackedCoordinateSequence.class.getDeclaredField("coordRef");field.setAccessible(true);
   geometry.apply(new CoordinateSequenceFilter(){
    public void filter(CoordinateSequence sequence,int index){
     if(index!=0)return;counts[0]++;classes.merge(sequence.getClass().getName(),1,Integer::sum);
     if(!(sequence instanceof org.locationtech.jts.geom.impl.PackedCoordinateSequence))return;
     try{
      var reference=(java.lang.ref.SoftReference<?>)field.get(sequence);var cached=reference==null?null:(Coordinate[])reference.get();if(cached==null)return;counts[1]++;
      if(cached.length!=sequence.size()){counts[2]++;if(examples.size()<8)examples.add(Map.of("kind","length","cached",cached.length,"raw",sequence.size()));}
      for(int i=0;i<Math.min(cached.length,sequence.size());i++)if(Double.doubleToRawLongBits(cached[i].x)!=Double.doubleToRawLongBits(sequence.getX(i))||Double.doubleToRawLongBits(cached[i].y)!=Double.doubleToRawLongBits(sequence.getY(i))){
       counts[3]++;if(examples.size()<8)examples.add(Map.of("kind","coordinate","index",i,"cachedX",cached[i].x,"cachedY",cached[i].y,"rawX",sequence.getX(i),"rawY",sequence.getY(i)));
      }
     }catch(IllegalAccessException error){throw new IllegalStateException(error);}
    }
    public boolean isDone(){return false;}public boolean isGeometryChanged(){return false;}
   });
  }catch(ReflectiveOperationException error){throw new IllegalStateException("Cannot audit the pinned JTS packed-coordinate cache",error);}
  return Map.of("sequences",counts[0],"cachedSequences",counts[1],"staleLengthSequences",counts[2],"staleCoordinateValues",counts[3],"sequenceClasses",classes,"examples",examples,"scope","Reads existing SoftReference caches without populating or changing them; never retains coordinate arrays in the report");
 }
 public static void finish(){
  try{new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(root.resolve("summary.json").toFile(),Map.of("status",rendererMatched&&geoMatched&&ids.get()>0&&frames.get()==2*ids.get()&&failures.get()==0?"complete":"failed-or-incomplete","rendererMatched",rendererMatched,"geoMatched",geoMatched,"sourceCalls",ids.get(),"frames",frames.get(),"compressedBytes",reserved.get(),"failures",failures.get(),"scope","Source-attributed 2D WKB and original SDK repair branch observations; runtime instrumentation has timing/allocation effects"));}
  catch(Exception error){error.printStackTrace();}
 }
}
