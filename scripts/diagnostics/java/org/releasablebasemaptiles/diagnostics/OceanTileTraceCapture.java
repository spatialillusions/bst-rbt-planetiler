package org.releasablebasemaptiles.diagnostics;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.TileCoord;
import java.nio.file.*;
import java.io.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.zip.GZIPOutputStream;

/** Captures bounded raw commands and scalar types; never decodes/mutates geometry. */
public final class OceanTileTraceCapture {
 private static Path root;private static String expected;private static Set<String> tiles;
 private static String selectedLayer="ocean_polygon";
 private static int maximumFeatures=4096;
 private static final AtomicLong maximumObservedFeatures=new AtomicLong();
 private static final AtomicLong bytes=new AtomicLong(),records=new AtomicLong(),failures=new AtomicLong();
 private static volatile boolean matched;
 private static final ThreadLocal<TileCoord> context=new ThreadLocal<>();
 public static void tile(TileCoord tile){context.set(tile);}
 public static void layer(List<VectorTile.Feature> features,String layer,int zoom,String stage){
  if(!layer.equals(selectedLayer))return;
  TileCoord tile=context.get();if(tile==null||tile.z()!=zoom)throw new IllegalStateException("Missing/mismatched diagnostic tile context");
  if(!tiles.contains(tile.z()+"-"+tile.x()+"-"+tile.y()))return;
  capture(features==null?null:Map.of(selectedLayer,features),tile,stage);
 }
 public static String expectedClassSha(){return expected;}
 public static void configure(Path file) throws Exception {
  var config=new ObjectMapper().readTree(file.toFile());
  selectedLayer=config.path("layer").asText("ocean_polygon");
  if(!Set.of("ocean_polygon","builtup_polygon").contains(selectedLayer))throw new IOException("Unsupported diagnostic layer");
  maximumFeatures=config.path("maximumFeatures").asInt(4096);
  if(maximumFeatures<1||maximumFeatures>65536||selectedLayer.equals("ocean_polygon")&&maximumFeatures>4096)throw new IOException("Invalid layer capture feature budget");
  root=TraceOutputPaths.createFresh(config.path("directory").asText());expected=config.path("expectedProfileClassSha256").asText();
  if(!expected.matches("[0-9a-f]{64}"))throw new IOException("Pin expected profile class");
  var selected=new HashSet<String>();
  for(var row:config.path("tiles")){
   int z=row.get(0).intValue(),x=row.get(1).intValue(),y=row.get(2).intValue();
   if(z<0||z>13||x<0||y<0||x>=(1<<z)||y>=(1<<z)||!selected.add(z+"-"+x+"-"+y))throw new IOException("Invalid/duplicate tile");
  }
  if(selected.isEmpty()||selected.size()>32)throw new IOException("Select 1..32 tiles");tiles=Set.copyOf(selected);
 }
 public static void transformed(String before,byte[] transformed) throws Exception {
  new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(root.resolve("instrumentation.json").toFile(),Map.of("status","matched-exact-profile-class","beforeSha256",before,"afterSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(transformed)),"method","tile context plus postProcessLayerFeatures","changes","raw pre/return-value observation only"));
  Files.write(root.resolve("RbtProfile.instrumented.class"),transformed,StandardOpenOption.CREATE_NEW);matched=true;
 }
 public static void instrumentationFailure(Throwable error){failures.incrementAndGet();error.printStackTrace();}
 public static void capture(Map<String,List<VectorTile.Feature>> layers,TileCoord tile,String stage){
  String key=tile.z()+"-"+tile.x()+"-"+tile.y();if(!tiles.contains(key))return;
  try {
   if(!stage.equals("pre")&&!stage.equals("post"))throw new IOException("Invalid trace stage");
   var features=layers==null?List.<VectorTile.Feature>of():layers.getOrDefault(selectedLayer,List.of());
   maximumObservedFeatures.accumulateAndGet(features.size(),Math::max);
   if(features.size()>maximumFeatures)throw new IOException("Trace feature budget exceeded");
   long commands=0;var rows=new ArrayList<Map<String,Object>>();
   for(var feature:features){
    commands+=feature.geometry().commands().length;if(commands>4_000_000)throw new IOException("Trace command budget exceeded");
    if(feature.tags().size()>128)throw new IOException("Trace field budget exceeded");
    var carriers=new LinkedHashMap<String,String>();feature.tags().forEach((name,value)->carriers.put(name,value==null?"null":value.getClass().getName()));
    var row=new LinkedHashMap<String,Object>();row.put("idSignedDecimal",Long.toString(feature.id()));row.put("idUnsignedDecimal",Long.toUnsignedString(feature.id()));
    row.put("scale",feature.geometry().scale());row.put("geometryType",feature.geometry().geomType().name());row.put("commands",feature.geometry().commands().clone());row.put("tags",new LinkedHashMap<>(feature.tags()));row.put("tagCarriers",carriers);rows.add(row);
   }
   var document=Map.of("formatVersion",1,"xyz",List.of(tile.z(),tile.x(),tile.y()),"stage",stage,"returnedNull",layers==null,"features",rows,"thread",Thread.currentThread().getName(),"diagnosticOnly",true);
   Path output=root.resolve(key+"-"+stage+".json.gz");
   try(var raw=Files.newOutputStream(output,StandardOpenOption.CREATE_NEW);var bounded=new FilterOutputStream(raw){
    long frame;
    @Override public void write(byte[] data,int offset,int length)throws IOException{
     frame+=length;long total=bytes.addAndGet(length);
     if(frame>64L*1024*1024||total>256L*1024*1024)throw new IOException("Trace compressed-byte budget exceeded");
     out.write(data,offset,length);
    }
    @Override public void write(int value)throws IOException{write(new byte[]{(byte)value},0,1);}
   };var gzip=new GZIPOutputStream(bounded)){new ObjectMapper().writeValue(gzip,document);}
   records.incrementAndGet();
  }catch(Exception error){failures.incrementAndGet();throw new IllegalStateException("Diagnostic tile capture failed",error);}
 }
 public static void finish(){
  try{new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(root.resolve("summary.json").toFile(),Map.of("status",matched&&failures.get()==0&&records.get()==tiles.size()*2?"complete":"failed-or-incomplete","instrumentationMatched",matched,"records",records.get(),"expectedRecords",tiles.size()*2,"compressedBytes",bytes.get(),"failures",failures.get(),"observedLayer",selectedLayer,"maximumFeatures",maximumFeatures,"maximumObservedFeatures",maximumObservedFeatures.get(),"scope","Diagnostic runtime instrumentation; frozen production artifact is not modified; observer timing/allocation effects are possible"));}
  catch(Exception error){error.printStackTrace();}
 }
}
