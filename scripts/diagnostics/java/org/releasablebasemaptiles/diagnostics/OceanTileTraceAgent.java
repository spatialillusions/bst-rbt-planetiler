package org.releasablebasemaptiles.diagnostics;
import java.lang.instrument.*;
import java.lang.classfile.*;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.*;
import java.security.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Diagnostic-only agent: observes exact pinned tile-context and layer callbacks. */
public final class OceanTileTraceAgent {
 public static void premain(String configuration,Instrumentation instrumentation) throws Exception {
  OceanTileTraceCapture.configure(java.nio.file.Path.of(configuration));
  instrumentation.addTransformer(new ClassFileTransformer(){
   @Override public byte[] transform(ClassLoader loader,String name,Class<?> redefined,ProtectionDomain domain,byte[] bytes) {
    if(!name.equals("org/releasablebasemaptiles/rbt/RbtProfile"))return null;
    try {
     String before=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
     if(!before.equals(OceanTileTraceCapture.expectedClassSha()))throw new IllegalArgumentException("Unexpected profile class bytes");
     var tileMethods=new AtomicInteger();var layerMethods=new AtomicInteger();
     var tileTransform=new CodeTransform(){
      @Override public void atStart(CodeBuilder builder){builder.aload(1).invokestatic(ClassDesc.of("org.releasablebasemaptiles.diagnostics.OceanTileTraceCapture"),"tile",MethodTypeDesc.ofDescriptor("(Lcom/onthegomap/planetiler/geo/TileCoord;)V"));}
      @Override public void accept(CodeBuilder builder,CodeElement element){builder.with(element);}
     };
     var layerTransform=new CodeTransform(){
      @Override public void atStart(CodeBuilder builder){call(builder.aload(3),"pre");}
      @Override public void accept(CodeBuilder builder,CodeElement element){
       if(element instanceof ReturnInstruction instruction&&instruction.opcode()==Opcode.ARETURN)call(builder.dup(),"post");
       builder.with(element);
      }
      private void call(CodeBuilder builder,String stage){
       builder.aload(1).iload(2).ldc(stage).invokestatic(ClassDesc.of("org.releasablebasemaptiles.diagnostics.OceanTileTraceCapture"),"layer",
        MethodTypeDesc.ofDescriptor("(Ljava/util/List;Ljava/lang/String;ILjava/lang/String;)V"));
      }
     };
     var cf=ClassFile.of();
     byte[] first=cf.transformClass(cf.parse(bytes),ClassTransform.transformingMethodBodies(method->{
      boolean match=method.methodName().equalsString("postProcessTileFeatures")&&method.methodType().equalsString("(Lcom/onthegomap/planetiler/geo/TileCoord;Ljava/util/Map;)Ljava/util/Map;");
      if(match)tileMethods.incrementAndGet();return match;
     },tileTransform));
     byte[] result=cf.transformClass(cf.parse(first),ClassTransform.transformingMethodBodies(method->{
      boolean match=method.methodName().equalsString("postProcessLayerFeatures")&&method.methodType().equalsString("(Ljava/lang/String;ILjava/util/List;)Ljava/util/List;");
      if(match)layerMethods.incrementAndGet();return match;
     },layerTransform));
     if(tileMethods.get()!=1||layerMethods.get()!=1)throw new IllegalStateException("Expected exactly one tile context method and one layer-processing method");
     OceanTileTraceCapture.transformed(before,result);return result;
    }catch(Throwable error){OceanTileTraceCapture.instrumentationFailure(error);return null;}
   }
  });
  Runtime.getRuntime().addShutdownHook(new Thread(OceanTileTraceCapture::finish,"tile-trace-report"));
 }
}
