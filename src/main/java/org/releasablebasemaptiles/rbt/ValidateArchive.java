package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import vector_tile.VectorTileProto;

/** Read-only full-archive schema/extent/geometry audit, independent of screenshot sampling. */
public final class ValidateArchive {
  private ValidateArchive() {}
  static final class Audit {
    long tiles,features,errors;
    final Map<String,Long> layers=new java.util.TreeMap<>(),categories=new java.util.TreeMap<>(),errorsByLayer=new java.util.TreeMap<>();
    final java.util.List<Map<String,Object>> examples=new java.util.ArrayList<>();
    private record Example(long z,long x,long tms,long sequence,Map<String,Object> value) {}
    private final java.util.List<Example> orderedExamples=new java.util.ArrayList<>();
    private long[] tileOrder;
    void error(String category,int zoom,int x,int y,String layer,String detail) {
      errors++;categories.merge(category,1L,Long::sum);
      errorsByLayer.merge(layer+":"+category,1L,Long::sum);
      if(examples.size()<50){
        var value=Map.<String,Object>of("category",category,"xyz",java.util.List.of(zoom,x,y),"layer",layer,"detail",detail);examples.add(value);
        orderedExamples.add(new Example(tileOrder==null?zoom:tileOrder[0],tileOrder==null?x:tileOrder[1],tileOrder==null?(1<<zoom)-y-1:tileOrder[2],tileOrder==null?0:tileOrder[3],value));
      }
    }
    void merge(Audit other) {
      tiles+=other.tiles;features+=other.features;errors+=other.errors;
      other.layers.forEach((key,value)->layers.merge(key,value,Long::sum));
      other.categories.forEach((key,value)->categories.merge(key,value,Long::sum));
      other.errorsByLayer.forEach((key,value)->errorsByLayer.merge(key,value,Long::sum));
      // Physical SQLite scans avoid random row lookups through the coordinate
      // index. Retain exactly the coordinate-ordered scan's first 50 errors.
      if(!other.orderedExamples.isEmpty()){
        orderedExamples.addAll(other.orderedExamples);
        orderedExamples.sort(java.util.Comparator.comparingLong(Example::z).thenComparingLong(Example::x).thenComparingLong(Example::tms).thenComparingLong(Example::sequence));
        if(orderedExamples.size()>50)orderedExamples.subList(50,orderedExamples.size()).clear();
        examples.clear();for(var example:orderedExamples)examples.add(example.value);
      }
    }
  }
  static void inspectTile(byte[] compressed,int zoom,int x,int y,LayerContract contract,Audit audit) throws Exception {
    audit.tiles++;byte[] data=compressed;
    if(data.length>=2 && (data[0]&255)==0x1f && (data[1]&255)==0x8b)try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))){data=gzip.readAllBytes();}
    var encoded=VectorTileProto.Tile.parseFrom(data);
    for(var layer:encoded.getLayersList())if(!layer.getName().equals("contours") && layer.getExtent()!=(zoom==13?16384:4096))audit.error("extent",zoom,x,y,layer.getName(),"extent="+layer.getExtent());
    for(var feature:VectorTile.decode(data)) {
      if(feature.layer().equals("contours"))continue;
      audit.features++;audit.layers.merge(feature.layer(),1L,Long::sum);
      LayerContract.Layer layer;
      try { layer=contract.layer(feature.layer()); }
      catch(IllegalArgumentException e){audit.error("unknown-layer",zoom,x,y,feature.layer(),e.getMessage());continue;}
      try {
        var geometry=feature.geometry().decode();
        if(geometry.isEmpty())audit.error("empty-geometry",zoom,x,y,feature.layer(),geometry.getGeometryType());
        String expected=layer.geometry();int dimension=expected.equals("point")?0:expected.equals("linestring")?1:2;
        if(geometry.getDimension()!=dimension)audit.error("geometry-type",zoom,x,y,feature.layer(),geometry.getGeometryType());
        if(dimension==2 && !geometry.isEmpty()) {
          var validity=new org.locationtech.jts.operation.valid.IsValidOp(geometry);
          if(!validity.isValid())audit.error("invalid-polygon",zoom,x,y,feature.layer(),validity.getValidationError().toString());
        }
        for(var entry:feature.tags().entrySet()) {
          String type=layer.attributes().get(entry.getKey());Object value=entry.getValue();
          if(type==null){audit.error("unknown-attribute",zoom,x,y,feature.layer(),entry.getKey());continue;}
          boolean valid=switch(type){
            case "string"->value instanceof String;
            case "bool","boolean"->value instanceof Boolean;
            case "float","double"->value instanceof Number n && Double.isFinite(n.doubleValue());
            case "int","integer"->value instanceof Number n && Double.isFinite(n.doubleValue()) && n.doubleValue()==Math.rint(n.doubleValue());
            default->false;
          };
          if(!valid)audit.error("attribute-type",zoom,x,y,feature.layer(),entry.getKey()+"="+value+" expected "+type);
        }
      } catch(Exception e){audit.error("decode-geometry",zoom,x,y,feature.layer(),e.toString());}
    }
  }
  public static Map<String,Object> scan(Path archive,LayerContract contract) throws Exception {
    return scan(archive,contract,false);
  }
  private static void verifyEmptyBuildingShard(Path archive) throws Exception {
    var state=new ObjectMapper().readTree(Path.of(archive+".build.json").toFile());
    String expected=System.getProperty("rbt.profile.sha256","");
    if(!expected.matches("[0-9a-f]{64}")||!expected.equals(state.path("profileArtifactSha256").asText())||!state.path("status").asText().equals("partial-development")||!state.path("processingFailures").isNumber()||state.path("processingFailures").asLong()!=0||!state.path("osmPbfSourceRead").isBoolean()||state.path("osmPbfSourceRead").asBoolean())throw new IllegalArgumentException("Empty shard needs successful building-only generation from the frozen validator artifact");
    for(String field:java.util.List.of("failureExamples","diagnosedSourceGeometryFailures","partialSourceGeometryAudit"))if(!state.path(field).isArray()||!state.path(field).isEmpty())throw new IllegalArgumentException("Empty shard has missing/nonempty source diagnostics: "+field);
    if(!state.path("sdkGeometryFailureCount").isNumber()||state.path("sdkGeometryFailureCount").asLong()!=0)throw new IllegalArgumentException("Empty shard needs zero SDK geometry losses");
    var selected=state.path("buildingSelection");var selection=BuildingSelection.load(Path.of(selected.path("path").asText()));
    if(!selection.sha256().equals(selected.path("sha256").asText()))throw new IllegalArgumentException("Empty shard selection changed");
    var properties=new java.util.Properties();properties.setProperty("open_mode","1");
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive.toAbsolutePath(),properties);var query=connection.createStatement();var rows=query.executeQuery("SELECT name,value FROM metadata WHERE name IN ('rbt:building_owned_shard','rbt:implemented_layers')")) {
      var values=new java.util.HashMap<String,String>();while(rows.next())values.put(rows.getString(1),rows.getString(2));
      if(!"true".equals(values.get("rbt:building_owned_shard"))||!"building_polygon".equals(values.get("rbt:implemented_layers")))throw new IllegalArgumentException("Empty archive is not marked as an owned building shard");
    }
  }
  public static Map<String,Object> scan(Path archive,LayerContract contract,boolean allowEmptyBuildingShard) throws Exception {
    return scan(archive,contract,allowEmptyBuildingShard,Math.min(8,Runtime.getRuntime().availableProcessors()));
  }
  public static Map<String,Object> scan(Path archive,LayerContract contract,boolean allowEmptyBuildingShard,int threads) throws Exception {
    return scan(archive,contract,allowEmptyBuildingShard,threads,"physical");
  }
  public static Map<String,Object> scan(Path archive,LayerContract contract,boolean allowEmptyBuildingShard,int threads,String scanOrder) throws Exception {
    if(!Files.isRegularFile(archive))throw new IllegalArgumentException("Archive does not exist: "+archive);
    if(!Set.of("physical","coordinate").contains(scanOrder))throw new IllegalArgumentException("Unknown archive scan order");
    var audit=new Audit();var properties=new java.util.Properties();properties.setProperty("open_mode","1");
    Map<String,Object> workers;
    String readQuery="SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles"+(scanOrder.equals("physical")?" NOT INDEXED":" ORDER BY zoom_level,tile_column,tile_row");
    try(var work=new org.releasablebasemaptiles.rbt.geometry.CompletionWorkQueue<Audit>("archive-validation",threads,8L*1024*1024);
        var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive.toAbsolutePath(),properties);var query=connection.createStatement();var rows=query.executeQuery(readQuery)) {
      try(var settings=connection.createStatement()){settings.execute("PRAGMA cache_size=-4096");}
      long sequence=0;while(rows.next()) {
        int z=rows.getInt(1),x=rows.getInt(2),tms=rows.getInt(3),y=(1<<z)-tms-1;
        long[] tileOrder={rows.getLong(1),rows.getLong(2),rows.getLong(3),sequence++};
        byte[] bytes=rows.getBytes(4);
        work.submit(Math.max(1,Math.min(bytes==null?1:bytes.length,8L*1024*1024)),()->{
          var item=new Audit();
          item.tileOrder=tileOrder;
          if(z<0 || z>13 || x<0 || x>=(1<<z) || y<0 || y>=(1<<z))item.error("tile-address",z,x,y,"","Out of RBT XYZ range");
          else try{inspectTile(bytes,z,x,y,contract,item);}catch(Exception e){item.error("decode-tile",z,x,y,"",e.toString());}return item;
        },item->{audit.merge(item);if(audit.tiles%10000==0)System.out.println("Validated tiles="+audit.tiles+", features="+audit.features+", errors="+audit.errors);});
      }
      work.drain();workers=work.diagnostics();
    }
    boolean emptyOwned=false;
    if(allowEmptyBuildingShard && audit.tiles==0 && audit.errors==0) {
      try {verifyEmptyBuildingShard(archive);emptyOwned=true;}
      catch(Exception e){audit.error("empty-shard-proof",0,0,0,"building_polygon",e.toString());}
    }
    var report=new LinkedHashMap<String,Object>();report.put("status",audit.errors==0 && audit.tiles>0?"pass":emptyOwned?"pass-empty-owned-building-shard":"fail");report.put("emptyOwnedBuildingShard",emptyOwned);report.put("parityAccepted",false);report.put("archive",archive.toAbsolutePath().toString());report.put("archiveBytes",Files.size(archive));report.put("tiles",audit.tiles);report.put("features",audit.features);report.put("errors",audit.errors);report.put("layers",audit.layers);report.put("categories",audit.categories);report.put("errorsByLayer",audit.errorsByLayer);report.put("examples",audit.examples);report.put("workers",workers);report.put("scanOrder",scanOrder);report.put("completedUtc",java.time.Instant.now().toString());report.put("limitations",java.util.List.of("Decoded tile schema/extent/geometry audit only; source coverage, seams, labels and visual parity require separate checks.","Polygon validity uses JTS; equivalence to reference GEOS/Clipper repairs remains separate."));return report;
  }
  public static void main(String[] args) throws Exception {
    if(args.length<2)throw new IllegalArgumentException("Usage: ValidateArchive INPUT.mbtiles OUTPUT.json [--allow-empty-owned-building-shard] [--threads N] [--scan-order physical|coordinate]");
    boolean allowEmpty=false;int threads=Math.min(8,Runtime.getRuntime().availableProcessors());String scanOrder="physical";
    for(int i=2;i<args.length;i++) {
      if(args[i].equals("--allow-empty-owned-building-shard"))allowEmpty=true;
      else if(args[i].equals("--threads")&&i+1<args.length)threads=Integer.parseInt(args[++i]);
      else if(args[i].equals("--scan-order")&&i+1<args.length)scanOrder=args[++i];
      else throw new IllegalArgumentException("Unknown validation option: "+args[i]);
    }
    Path output=Path.of(args[1]).toAbsolutePath().normalize(),root=Path.of("test-output").toAbsolutePath().normalize();
    if(!output.startsWith(root))throw new IllegalArgumentException("Validation reports must be under test-output");
    Files.createDirectories(output.getParent());if(!output.getParent().toRealPath().startsWith(root.toRealPath()))throw new IllegalArgumentException("Report directory escapes test-output");
    var report=scan(Path.of(args[0]),new LayerContract(Path.of("config/layer-contract.json")),allowEmpty,threads,scanOrder);
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);System.out.println("Archive validation "+report.get("status")+": "+report.get("tiles")+" tiles, "+report.get("features")+" features, "+report.get("errors")+" errors; "+output);
    if(!report.get("status").equals("pass") && !report.get("status").equals("pass-empty-owned-building-shard"))throw new IllegalStateException("Archive validation failed; inspect "+output);
  }
}
