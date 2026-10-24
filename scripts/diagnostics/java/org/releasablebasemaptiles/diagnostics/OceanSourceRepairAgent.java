package org.releasablebasemaptiles.diagnostics;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.instrument.*;
import java.lang.classfile.*;
import java.lang.classfile.instruction.*;
import java.lang.constant.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.nio.file.*;

/** Diagnostic wrapper at the exact pinned SDK renderer repair call. */
public final class OceanSourceRepairAgent {
 private static final String RENDERER="com/onthegomap/planetiler/render/FeatureRenderer",GEO="com/onthegomap/planetiler/geo/GeoUtils";
 public static void premain(String configuration,Instrumentation instrumentation)throws Exception{
  var config=new ObjectMapper().readTree(Path.of(configuration).toFile());
  String rendererSha=config.path("expectedRendererClassSha256").asText(),geoSha=config.path("expectedGeoUtilsClassSha256").asText();
  instrumentation.addTransformer(new ClassFileTransformer(){
   @Override public byte[] transform(ClassLoader loader,String name,Class<?> redefined,ProtectionDomain domain,byte[] bytes){
    if(!name.equals(RENDERER)&&!name.equals(GEO))return null;
    try{
     String before=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
     if(!before.equals(name.equals(RENDERER)?rendererSha:geoSha))throw new IllegalArgumentException("Unexpected pinned SDK class: "+name);
     var cf=ClassFile.of();var model=cf.parse(bytes);var sites=new AtomicInteger();byte[] result;
     if(name.equals(RENDERER)){
      var methods=model.methods().stream().filter(m->m.methodName().equalsString("writeTileFeatures")).toList();
      if(methods.size()!=1||!methods.getFirst().methodType().stringValue().startsWith("(IJLcom/onthegomap/planetiler/FeatureCollector$Feature;"))throw new IllegalArgumentException("Unexpected renderer method signature");
      int found=-1;boolean cast=false;
      for(var element:methods.getFirst().code().orElseThrow()){
       if(element instanceof TypeCheckInstruction check&&check.type().name().equalsString("com/onthegomap/planetiler/geo/TileCoord")){cast=true;continue;}
       if(cast&&element instanceof StoreInstruction store){if(found!=-1)throw new IllegalArgumentException("Ambiguous tile local");found=store.slot();cast=false;}
      }
      if(found<0)throw new IllegalArgumentException("Cannot identify tile local");final int tileSlot=found;
      result=cf.transformClass(model,ClassTransform.transformingMethodBodies(m->m.methodName().equalsString("writeTileFeatures"),(builder,element)->{
       if(element instanceof InvokeInstruction invoke&&invoke.owner().name().equalsString(GEO)&&invoke.name().equalsString("snapAndFixPolygon")&&invoke.type().equalsString("(Lorg/locationtech/jts/geom/Geometry;Lorg/locationtech/jts/geom/PrecisionModel;Lcom/onthegomap/planetiler/stats/Stats;Ljava/lang/String;)Lorg/locationtech/jts/geom/Geometry;")){
        sites.incrementAndGet();builder.aload(4).aload(tileSlot).invokestatic(ClassDesc.of("org.releasablebasemaptiles.diagnostics.OceanSourceRepairTrace"),"snap",MethodTypeDesc.ofDescriptor("(Lorg/locationtech/jts/geom/Geometry;Lorg/locationtech/jts/geom/PrecisionModel;Lcom/onthegomap/planetiler/stats/Stats;Ljava/lang/String;Lcom/onthegomap/planetiler/FeatureCollector$Feature;Lcom/onthegomap/planetiler/geo/TileCoord;)Lorg/locationtech/jts/geom/Geometry;"));
       }else builder.with(element);
      }));
      if(sites.get()!=1)throw new IllegalArgumentException("Expected exactly one renderer repair call site");
     }else{
      result=cf.transformClass(model,ClassTransform.transformingMethodBodies(m->m.methodName().equalsString("snapAndFixPolygon")&&m.methodType().equalsString("(Lorg/locationtech/jts/geom/Geometry;Lorg/locationtech/jts/geom/PrecisionModel;Lcom/onthegomap/planetiler/stats/Stats;Ljava/lang/String;)Lorg/locationtech/jts/geom/Geometry;"),(builder,element)->{
       if(element instanceof InvokeInstruction invoke&&invoke.owner().name().equalsString("com/onthegomap/planetiler/stats/Stats")&&invoke.name().equalsString("dataError")&&invoke.type().equalsString("(Ljava/lang/String;)V")){
        sites.incrementAndGet();builder.invokestatic(ClassDesc.of("org.releasablebasemaptiles.diagnostics.OceanSourceRepairTrace"),"dataError",MethodTypeDesc.ofDescriptor("(Lcom/onthegomap/planetiler/stats/Stats;Ljava/lang/String;)V"));
       }else builder.with(element);
      }));
      if(sites.get()!=4)throw new IllegalArgumentException("Expected exactly four SDK repair branch markers: "+sites.get());
     }
     OceanSourceRepairTrace.transformed(name.equals(RENDERER)?"renderer":"geo",before,result,sites.get());return result;
    }catch(Throwable error){OceanSourceRepairTrace.instrumentationFailure(error);return null;}
   }
  });
  OceanSourceRepairTrace.configure(config);
  OceanTileTraceAgent.premain(configuration,instrumentation);
  Runtime.getRuntime().addShutdownHook(new Thread(OceanSourceRepairTrace::finish,"source-repair-trace-report"));
 }
}
