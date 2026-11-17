package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.geometry.*;

/** Small explicit fresh-install qualification through the actual native worker entrypoints. */
public final class CheckRuntime {
  private CheckRuntime() {}
  public static void main(String[] arguments) throws Exception {
    if(arguments.length!=0)throw new IllegalArgumentException("Usage: doctor");
    Path root=Path.of("test-output/runtime-check",UUID.randomUUID().toString());Files.createDirectories(root);
    var saved=new HashMap<String,String>();
    for(String key:List.of("rbt.geometry_repair_directory","rbt.military_cleaner","rbt.geometry_native_workers"))saved.put(key,System.getProperty(key));
    System.setProperty("rbt.geometry_repair_directory",root.toString());System.setProperty("rbt.military_cleaner","wagyu");System.setProperty("rbt.geometry_native_workers","1");
    NativeGeometryWorkers.reset();var reader=new WKTReader();
    var left=reader.read("POLYGON((0 0,2 0,2 2,0 2,0 0))");
    var right=reader.read("POLYGON((1 0,3 0,3 2,1 2,1 0))");
    try {
      var union=NativeGeometryWorkers.apply("union",List.of(left,right),"runtime-union",2000000);
      if(union.getArea()!=6)throw new IllegalStateException("Native union qualification differs");
      var repaired=NativeGeometryWorkers.apply("make-valid",List.of(reader.read("POLYGON((0 0,2 2,0 2,2 0,0 0))")),"runtime-make-valid",2000000);
      if(!repaired.isValid()||repaired.getArea()!=2)throw new IllegalStateException("Native MakeValid qualification differs");
      var cleaned=NativeGeometryWorkers.apply("wagyu-clean",List.of(left),"runtime-wagyu",2000000);
      if(cleaned.getArea()!=4)throw new IllegalStateException("Native Wagyu qualification differs");
      try(var water=new NativeWaterUnion(root.resolve("water"),2000000)) {
        if(water.union(List.of(left,right),1).getArea()!=6)throw new IllegalStateException("Native whole-water qualification differs");
      }
      var stats=com.onthegomap.planetiler.stats.Stats.inMemory();
      var normalized=NativePolygonRepair.repair(left,new PrecisionModel(16),2000000,stats);
      if(normalized.getArea()!=4)throw new IllegalStateException("Native OGR repair qualification differs");
      NativeGeometryWorkers.close();
      var mapper=new ObjectMapper();
      RegionalRbtControl.verifyNativeWorkers(mapper.valueToTree(NativeGeometryWorkers.diagnostics()),root.toRealPath(),new HashSet<>());
      try(var files=Files.walk(root)) {
        for(Path file:files.filter(path->Set.of("worker.json","stdout.json").contains(path.getFileName().toString())).toList()) {
          RegionalRbtControl.verifyNativeWorkers(mapper.readTree(file.toFile()),root.toRealPath(),new HashSet<>());
        }
      }
      var result=Map.of("status","pass","backend","java-ffm/v1","evidence",root.toAbsolutePath().toString(),"workers",NativeGeometryWorkers.diagnostics());
      String json=new ObjectMapper().writeValueAsString(result);Files.writeString(root.resolve("result.json"),json+"\n");System.out.println(json);
    }finally {
      NativeGeometryWorkers.close();
      for(var entry:saved.entrySet())if(entry.getValue()==null)System.clearProperty(entry.getKey());else System.setProperty(entry.getKey(),entry.getValue());
    }
  }
}
