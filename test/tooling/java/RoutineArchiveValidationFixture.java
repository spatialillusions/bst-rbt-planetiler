package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Tiny fixture executable for a validator overlay compiled against the pinned profile. */
public final class RoutineArchiveValidationFixture {
  public static void main(String[] args) throws Exception {
    Path root=Path.of(args[0]),archive=root.resolve("routine.mbtiles"),proof=root.resolve("build.json");
    Files.createDirectories(root);
    var tile=new VectorTile();
    var polygon=new org.locationtech.jts.io.WKTReader().read("POLYGON((10 10,12 10,12 12,10 10))");
    tile.addLayerFeatures("park_polygon",List.of(new VectorTile.Feature("park_polygon",0,VectorTile.encodeGeometry(polygon),Map.of("name","fixture"))));
    try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive);var sql=db.createStatement()) {
      sql.execute("CREATE TABLE tiles(zoom_level INTEGER,tile_column INTEGER,tile_row INTEGER,tile_data BLOB,PRIMARY KEY(zoom_level,tile_column,tile_row))");
      sql.execute("CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT)");
      try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(7,?,0,?)")) {
        for(int x=0;x<40;x++){insert.setInt(1,x);insert.setBytes(2,x==20?new byte[]{31,-117,0}:tile.encode());insert.executeUpdate();}
      }
      try(var insert=db.prepareStatement("INSERT INTO metadata VALUES(?,?)")) {
        for(var row:Map.of("format","pbf","minzoom","7","maxzoom","7","bounds","10,50,20,60","rbt:implemented_layers","park_polygon","json","{\"vector_layers\":[{\"id\":\"park_polygon\"}]} ").entrySet()) {
          insert.setString(1,row.getKey());insert.setString(2,row.getValue());insert.executeUpdate();
        }
      }
    }
    var completion=new LinkedHashMap<String,Object>();
    completion.put("status","partial-development");completion.put("completedUtc","2026-11-14T00:00:00Z");
    completion.put("processingFailures",0);completion.put("sdkGeometryFailureCount",0);completion.put("failureExamples",List.of());
    completion.put("deferredGeometry",Map.of("finishRendering",Map.of("workers",Map.of("submitted",3,"completed",3))));
    completion.put("output",archive.toAbsolutePath().toString());completion.put("outputBytes",Files.size(archive));completion.put("enabledLayers",List.of("park_polygon"));
    var json=new ObjectMapper();json.writeValue(proof.toFile(),completion);
    var contract=new LayerContract(Path.of("config/layer-contract.json"));
    var routine=ValidateArchive.routine(archive,contract,Set.of("park_polygon"),proof,"regional",false);
    if(!routine.get("status").equals("pass")||!routine.get("sampledTiles").equals(2L)||routine.get("tiles")!=null)throw new AssertionError(routine);
    var deep=ValidateArchive.scan(archive,contract,false,1);
    if(!deep.get("status").equals("fail")||!deep.get("tiles").equals(40L))throw new AssertionError(deep);
    completion.put("processingFailures",1);json.writeValue(proof.toFile(),completion);
    try{ValidateArchive.routine(archive,contract,Set.of("park_polygon"),proof,"regional",false);throw new AssertionError("Fatal producer loss accepted");}
    catch(IllegalArgumentException expected) { }
    completion.put("processingFailures",0);completion.put("deferredGeometry",Map.of("finishRendering",Map.of("workers",Map.of("submitted",3,"completed",2))));json.writeValue(proof.toFile(),completion);
    try{ValidateArchive.routine(archive,contract,Set.of("park_polygon"),proof,"regional",false);throw new AssertionError("Incomplete joins accepted");}
    catch(IllegalArgumentException expected) { }
    completion.put("deferredGeometry",Map.of());json.writeValue(proof.toFile(),completion);
    Path empty=root.resolve("empty-family.mbtiles"),emptyProof=root.resolve("empty-build.json");Files.copy(archive,empty);
    try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+empty);var sql=db.createStatement()){sql.execute("DELETE FROM tiles");}
    var emptyCompletion=new LinkedHashMap<>(completion);emptyCompletion.put("output",empty.toAbsolutePath().toString());emptyCompletion.put("outputBytes",Files.size(empty));json.writeValue(emptyProof.toFile(),emptyCompletion);
    var emptyReport=ValidateArchive.routine(empty,contract,Set.of("park_polygon"),emptyProof,"regional",false);
    if(!emptyReport.get("status").equals("pass")||!emptyReport.get("sampledTiles").equals(0L))throw new AssertionError(emptyReport);
    System.out.println("routine/deep bounded-sample and fatal producer fixture passed");
  }
}
