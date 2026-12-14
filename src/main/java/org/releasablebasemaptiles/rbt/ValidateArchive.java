package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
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
      mergeCounts(other);
      // Physical SQLite scans avoid random row lookups through the coordinate
      // index. Retain exactly the coordinate-ordered scan's first 50 errors.
      if(!other.orderedExamples.isEmpty()){
        orderedExamples.addAll(other.orderedExamples);
        orderedExamples.sort(java.util.Comparator.comparingLong(Example::z).thenComparingLong(Example::x).thenComparingLong(Example::tms).thenComparingLong(Example::sequence));
        if(orderedExamples.size()>50)orderedExamples.subList(50,orderedExamples.size()).clear();
        examples.clear();for(var example:orderedExamples)examples.add(example.value);
      }
    }
    void mergeTraversal(Audit other) {
      mergeCounts(other);
      examples.addAll(other.examples.subList(0, Math.min(50 - examples.size(), other.examples.size())));
    }
    private void mergeCounts(Audit other) {
      tiles+=other.tiles;features+=other.features;errors+=other.errors;
      other.layers.forEach((key,value)->layers.merge(key,value,Long::sum));
      other.categories.forEach((key,value)->categories.merge(key,value,Long::sum));
      other.errorsByLayer.forEach((key,value)->errorsByLayer.merge(key,value,Long::sum));
    }
  }
  static void inspectTile(byte[] compressed,int zoom,int x,int y,LayerContract contract,Audit audit) throws Exception {
    byte[] data=compressed;
    if(data.length>=2 && (data[0]&255)==0x1f && (data[1]&255)==0x8b)try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))){data=gzip.readAllBytes();}
    inspectDecodedTile(data,zoom,x,y,contract,audit,null);
  }
  static void inspectDecodedTile(byte[] data,int zoom,int x,int y,LayerContract contract,Audit audit,
    Set<String> declaredLayers) throws Exception {
    audit.tiles++;
    var encoded=VectorTileProto.Tile.parseFrom(data);
    for(var layer:encoded.getLayersList()) {
      if(declaredLayers!=null && !declaredLayers.contains(layer.getName())) {
        audit.error("undeclared-layer",zoom,x,y,layer.getName(),"Layer missing from PMTiles vector_layers metadata");
      }
      if(!layer.getName().equals("contours") && layer.getExtent()!=(zoom==13?16384:4096)) {
        audit.error("extent",zoom,x,y,layer.getName(),"extent="+layer.getExtent());
      }
    }
    for(var feature:VectorTile.decodeParsed(encoded)) {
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
    return scan(archive,contract,allowEmptyBuildingShard,threads,scanOrder,null);
  }
  static Map<String,Object> scan(Path archive,LayerContract contract,boolean allowEmptyBuildingShard,int threads,String scanOrder,Set<String> mergedLayers) throws Exception {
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
      if(mergedLayers!=null) {
        try(var metadata=connection.createStatement();var row=metadata.executeQuery("SELECT substr(value,1,131073) FROM metadata WHERE name='json'")) {
          if(!row.next())throw new IOException("Vector-layer schema metadata required");
          String json=row.getString(1);
          if(json==null||json.length()>131072||row.next())throw new IOException("Invalid merged schema metadata");
          var declared=vectorLayerIds(new ObjectMapper().readTree(json).path("vector_layers"),mergedLayers);
          requireVectorLayers(declared,audit.layers.keySet());
        }
      }
    }
    boolean emptyOwned=false;
    if(allowEmptyBuildingShard && audit.tiles==0 && audit.errors==0) {
      try {verifyEmptyBuildingShard(archive);emptyOwned=true;}
      catch(Exception e){audit.error("empty-shard-proof",0,0,0,"building_polygon",e.toString());}
    }
    var report=new LinkedHashMap<String,Object>();report.put("status",audit.errors==0 && audit.tiles>0?"pass":emptyOwned?"pass-empty-owned-building-shard":"fail");report.put("emptyOwnedBuildingShard",emptyOwned);report.put("parityAccepted",false);report.put("archive",archive.toAbsolutePath().toString());report.put("archiveBytes",Files.size(archive));report.put("tiles",audit.tiles);report.put("features",audit.features);report.put("errors",audit.errors);report.put("layers",audit.layers);report.put("categories",audit.categories);report.put("errorsByLayer",audit.errorsByLayer);report.put("examples",audit.examples);report.put("workers",workers);report.put("scanOrder",scanOrder);report.put("completedUtc",java.time.Instant.now().toString());report.put("limitations",java.util.List.of("Decoded tile schema/extent/geometry audit only; source coverage, seams, labels and visual parity require separate checks.","Polygon validity uses JTS; equivalence to reference GEOS/Clipper repairs remains separate."));return report;
  }
  private static void verifyCompletionCounters(com.fasterxml.jackson.databind.JsonNode node) {
    if(node.isObject()) {
      if(node.has("submitted")||node.has("completed")) {
        if(!node.path("submitted").isIntegralNumber()||!node.path("completed").isIntegralNumber()||node.path("submitted").asLong()<0||node.path("submitted").asLong()!=node.path("completed").asLong())throw new IllegalArgumentException("Incomplete producer worker/join accounting");
      }
      node.forEach(ValidateArchive::verifyCompletionCounters);
    } else if(node.isArray())node.forEach(ValidateArchive::verifyCompletionCounters);
  }
  static Set<String> vectorLayerIds(JsonNode vectorLayers,Set<String> allowed) throws IOException {
    if(!vectorLayers.isArray())throw new IOException("Vector-layer schema metadata required");
    Set<String> declared=new HashSet<>();
    for(var layer:vectorLayers){
      String id=layer.path("id").asText();
      if(!allowed.contains(id)||!declared.add(id))throw new IOException("Unknown/duplicate vector layer metadata: "+id);
    }
    return declared;
  }
  static void requireVectorLayers(Set<String> declared,Set<String> observed) throws IOException {
    Set<String> missing=new java.util.TreeSet<>(observed);
    missing.removeAll(declared);
    if(!missing.isEmpty())throw new IOException("Vector-layer schema metadata missing emitted layers: "+missing);
  }
  static void requireMergeVectorLayers(Set<String> declared,JsonNode proof) throws IOException {
    JsonNode layerCounts=proof.path("layerCounts");
    if(!layerCounts.isObject())throw new IOException("Merged layer count inventory required");
    Set<String> observed=new HashSet<>();
    for(var entry:layerCounts.properties()){
      JsonNode features=entry.getValue().path("features");
      if(!features.isIntegralNumber()||!features.canConvertToLong()||features.longValue()<0)throw new IOException("Invalid merged feature count for "+entry.getKey());
      if(features.longValue()>0)observed.add(entry.getKey());
    }
    requireVectorLayers(declared,observed);
  }
  static void verifyProducerCompletion(JsonNode proof,Path archive,Set<String> allowed,boolean allowNgaPartial) throws IOException {
    boolean partial=allowNgaPartial&&proof.path("status").asText().equals("partial-nga-outage")
        &&proof.path("ngaAffectedLayers").isObject()&&!proof.path("ngaAffectedLayers").isEmpty();
    if(!(proof.path("status").asText().equals("partial-development")||partial)||!proof.path("completedUtc").isTextual()||
        !proof.path("processingFailures").isIntegralNumber()||proof.path("processingFailures").asLong()!=0||
        !proof.path("sdkGeometryFailureCount").isIntegralNumber()||proof.path("sdkGeometryFailureCount").asLong()!=0||
        !proof.path("failureExamples").isArray()||!proof.path("failureExamples").isEmpty()||
        proof.path("outputBytes").asLong(-1)!=Files.size(archive)||
        !Path.of(proof.path("output").asText()).toAbsolutePath().normalize().equals(archive.toAbsolutePath().normalize()))
      throw new IllegalArgumentException("Producer failed or completion/output accounting differs");
    var selected=new HashSet<String>();proof.path("enabledLayers").forEach(node->selected.add(node.asText()));
    if(!selected.equals(allowed))throw new IllegalArgumentException("Producer layer selection differs");
    if(!proof.path("deferredGeometry").isObject())throw new IllegalArgumentException("Producer join completion accounting required");
    verifyCompletionCounters(proof.path("deferredGeometry"));
  }
  /** Bounded schema and representative zoom checks for a closed producer output. */
  public static Map<String,Object> routine(Path archive,LayerContract contract,Set<String> allowed,
      Path completion,String scope,boolean merged) throws Exception {
    return routine(archive,contract,allowed,completion,scope,merged,false);
  }
  static Map<String,Object> routine(Path archive,LayerContract contract,Set<String> allowed,
      Path completion,String scope,boolean merged,boolean allowNgaPartial) throws Exception {
    if(!Files.isRegularFile(archive)||Files.size(archive)<512)throw new IllegalArgumentException("Closed MBTiles file required");
    if(!Set.of("regional","planet").contains(scope)||allowed.isEmpty()||!contract.layers().keySet().containsAll(allowed))throw new IllegalArgumentException("Explicit source scope and known layer ownership required");
    for(String suffix:java.util.List.of("-wal","-journal"))if(Files.exists(Path.of(archive+suffix)))throw new IllegalArgumentException("Archive has an active/recovery journal");
    if(!Files.isRegularFile(completion)||Files.size(completion)>16*1024*1024)throw new IllegalArgumentException("Bounded producer completion required");
    var proof=new ObjectMapper().readTree(completion.toFile());
    if(merged) {
      if(!proof.path("status").asText().equals("pass")||!proof.path("verificationMode").asText().equals("routine")||
          !proof.path("sourceCount").isIntegralNumber()||proof.path("sourceCount").asInt()<2||
          proof.path("completedSources").asInt(-1)!=proof.path("sourceCount").asInt()||proof.path("tiles").asLong(0)<=0||
          proof.path("copiedTiles").asLong(-1)<0||proof.path("combinedTiles").asLong(-1)<0||
          proof.path("tiles").asLong()!=proof.path("copiedTiles").asLong()+proof.path("combinedTiles").asLong())throw new IllegalArgumentException("Incomplete merge accounting");
    } else verifyProducerCompletion(proof,archive,allowed,allowNgaPartial);
    var before=Files.readAttributes(archive,java.nio.file.attribute.BasicFileAttributes.class);
    var audit=new Audit();var metadata=new LinkedHashMap<String,String>();
    var properties=new java.util.Properties();properties.setProperty("open_mode","1");
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+archive.toAbsolutePath(),properties)) {
      try(var settings=connection.createStatement()){settings.execute("PRAGMA query_only=ON");settings.execute("PRAGMA cache_size=-4096");}
      // The VM budget also bounds unsuccessful index seeks and malformed schemas.
      long deadline=System.nanoTime()+30_000_000_000L;
      org.sqlite.ProgressHandler.setHandler(connection,1000,new org.sqlite.ProgressHandler(){
        int remaining=10000;
        @Override protected int progress(){return --remaining<=0||System.nanoTime()>deadline?1:0;}
      });
      try(var query=connection.createStatement();var rows=query.executeQuery("SELECT substr(name,1,257),substr(value,1,131073) FROM metadata LIMIT 257")) {
        while(rows.next()) {
          String name=rows.getString(1),value=rows.getString(2);
          if(metadata.size()>=256||name==null||value==null||name.length()>256||value.length()>131072||metadata.put(name,value)!=null)throw new IllegalArgumentException("Invalid or oversized MBTiles metadata");
        }
      }
      if(!"pbf".equals(metadata.get("format")))throw new IllegalArgumentException("Vector PBF metadata required");
      int min=Integer.parseInt(metadata.get("minzoom")),max=Integer.parseInt(metadata.get("maxzoom"));
      if(min<0||max>13||min>max)throw new IllegalArgumentException("Invalid zoom metadata");
      var bounds=metadata.getOrDefault("bounds","").split(",");
      if(bounds.length!=4)throw new IllegalArgumentException("Bounds metadata required");
      double[] b=java.util.Arrays.stream(bounds).mapToDouble(Double::parseDouble).toArray();
      if(java.util.Arrays.stream(b).anyMatch(v->!Double.isFinite(v))||b[0]<-180||b[2]>180||b[1]<-90||b[3]>90||b[0]>=b[2]||b[1]>=b[3])throw new IllegalArgumentException("Invalid geographic bounds");
      if(!new java.util.HashSet<>(java.util.Arrays.asList(metadata.getOrDefault("rbt:implemented_layers","").split(","))).equals(allowed))throw new IllegalArgumentException("Metadata layer ownership differs");
      var vectorLayers=new ObjectMapper().readTree(metadata.getOrDefault("json","{}")).path("vector_layers");
      var declared=vectorLayerIds(vectorLayers,allowed);
      if(merged)requireMergeVectorLayers(declared,proof);
      if(merged&&!metadata.getOrDefault("rbt:source_scope","").equals(scope.equals("planet")?"Full verified planet and complete global ranks; no geographic crop":"Reference-complete buffered regional context; not global ranks"))throw new IllegalArgumentException("Merged source scope differs");
      for(int z=min;z<=max;z++)for(String order:java.util.List.of("ASC","DESC")) {
        String sql="SELECT tile_column,tile_row,length(tile_data),substr(tile_data,1,8388609) FROM tiles WHERE zoom_level=? ORDER BY tile_column "+order+",tile_row "+order+" LIMIT 1";
        try(var query=connection.prepareStatement(sql)) {
          query.setInt(1,z);
          try(var rows=query.executeQuery()) {
            if(!rows.next())continue;
            int x=rows.getInt(1),tms=rows.getInt(2);long bytes=rows.getLong(3);
            if(x<0||x>=(1<<z)||tms<0||tms>=(1<<z)||bytes<=0||bytes>8*1024*1024)throw new IllegalArgumentException("Invalid/oversized sampled tile");
            byte[] data=rows.getBytes(4);
            if(data.length>=2&&(data[0]&255)==31&&(data[1]&255)==139)try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(data))) {
              data=gzip.readNBytes(16*1024*1024+1);if(data.length>16*1024*1024)throw new IllegalArgumentException("Oversized decoded sample");
            }
            inspectTile(data,z,x,(1<<z)-tms-1,contract,audit);
          }
        }
      }
      if(merged)requireVectorLayers(declared,audit.layers.keySet());
    }
    if(!allowed.containsAll(audit.layers.keySet()))throw new IllegalArgumentException("Sample contains an unowned layer");
    var after=Files.readAttributes(archive,java.nio.file.attribute.BasicFileAttributes.class);
    if(before.size()!=after.size()||!before.lastModifiedTime().equals(after.lastModifiedTime())||!java.util.Objects.equals(before.fileKey(),after.fileKey()))throw new IllegalArgumentException("Archive changed during routine validation");
    var report=new LinkedHashMap<String,Object>();
    report.put("status",audit.errors==0&&(!merged||audit.tiles>0)?"pass":"fail");report.put("verificationMode","routine");
    report.put("archive",archive.toAbsolutePath().toString());report.put("archiveBytes",Files.size(archive));
    report.put("tiles",merged?proof.path("tiles").asLong():null);report.put("sampledTiles",audit.tiles);report.put("sampledFeatures",audit.features);
    report.put("errors",audit.errors);report.put("layers",audit.layers);report.put("categories",audit.categories);report.put("examples",audit.examples);
    report.put("coverage",Map.of("metadata",true,"producerCompletion",true,"sourceScope",scope,"maximumSamples",28,"maximumCompressedSampleBytes",8*1024*1024,"maximumDecodedSampleBytes",16*1024*1024,"fullTileDecode",false,"fullArchiveHash",false));
    report.put("completedUtc",java.time.Instant.now().toString());return report;
  }
  public static void main(String[] args) throws Exception {
    if(args.length<2)throw new IllegalArgumentException("Usage: ValidateArchive INPUT.mbtiles|INPUT.pmtiles OUTPUT.json [--mode routine|deep] [--scope regional|planet --layers CSV --producer-build BUILD.json | --merge-report MERGE.json] [--allow-nga-partial] [--allow-empty-owned-building-shard] [--threads N] [--scan-order physical|coordinate]");
    boolean allowEmpty=false,allowNgaPartial=false;Integer requestedThreads=null;String scanOrder="physical",mode="routine",scope="regional";Path completion=null;boolean merged=false;Set<String> allowed=null;
    for(int i=2;i<args.length;i++) {
      if(args[i].equals("--allow-empty-owned-building-shard"))allowEmpty=true;
      else if(args[i].equals("--allow-nga-partial"))allowNgaPartial=true;
      else if(args[i].equals("--threads")&&i+1<args.length)requestedThreads=Integer.parseInt(args[++i]);
      else if(args[i].equals("--scan-order")&&i+1<args.length)scanOrder=args[++i];
      else if(args[i].equals("--mode")&&i+1<args.length)mode=args[++i];
      else if(args[i].equals("--scope")&&i+1<args.length)scope=args[++i];
      else if(args[i].equals("--layers")&&i+1<args.length)allowed=Set.of(args[++i].split(","));
      else if(args[i].equals("--producer-build")&&i+1<args.length)completion=Path.of(args[++i]);
      else if(args[i].equals("--merge-report")&&i+1<args.length){completion=Path.of(args[++i]);merged=true;}
      else throw new IllegalArgumentException("Unknown validation option: "+args[i]);
    }
    Path output=GeneratedPaths.canonical(Path.of(args[1])),root=GeneratedPaths.canonical(Path.of("test-output"));
    if(!output.startsWith(root))throw new IllegalArgumentException("Validation reports must be under test-output");
    Files.createDirectories(output.getParent());if(!output.getParent().toRealPath().startsWith(root.toRealPath()))throw new IllegalArgumentException("Report directory escapes test-output");
    if(!Set.of("routine","deep").contains(mode))throw new IllegalArgumentException("Unknown validation mode");
    if((mode.equals("routine")||merged)&&(completion==null||allowed==null||allowEmpty))throw new IllegalArgumentException("Routine or merged validation requires layer ownership and a producer/merge completion receipt");
    var contract=new LayerContract(Path.of("config/layer-contract.json"));
    boolean pmtiles=args[0].toLowerCase(java.util.Locale.ROOT).endsWith(".pmtiles");
    if(pmtiles && allowEmpty)throw new IllegalArgumentException("Empty building shard validation requires MBTiles");
    if(pmtiles && completion!=null && allowed==null)throw new IllegalArgumentException("PMTiles completion validation requires explicit layer ownership");
    Path archive=Path.of(args[0]);
    int threads=verificationThreads(pmtiles,scope,mode,requestedThreads);
    var report=pmtiles
      ? completion==null ? DirectPmtilesValidation.scanStandalone(archive,allowed,contract,threads)
        : merged ? DirectPmtilesValidation.verify(archive,completion,allowed,scope,mode,contract,threads)
        : DirectPmtilesValidation.verifyProducer(archive,completion,allowed,scope,mode,contract,allowNgaPartial,null,null,null,threads)
      : mode.equals("deep") ? scan(archive,contract,allowEmpty,threads,scanOrder,merged?allowed:null)
        : routine(archive,contract,allowed,completion,scope,merged,allowNgaPartial);
    if(!pmtiles && mode.equals("deep")){report.put("verificationMode","deep");report.put("coverage",Map.of("fullTileDecode",true,"fullArchiveHash",false));}
    new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);
    System.out.println("Archive validation "+report.get("status")+" ("+mode+") "+
        (mode.equals("routine")?report.get("sampledTiles")+" sampled tiles, "+report.get("sampledFeatures")+" sampled features":report.get("tiles")+" tiles, "+report.get("features")+" features")+
        ", "+report.get("errors")+" errors; "+output);
    if(!report.get("status").equals("pass") && !report.get("status").equals("pass-empty-owned-building-shard"))throw new IllegalStateException("Archive validation failed; inspect "+output);
  }

  static int verificationThreads(boolean pmtiles,String scope,String mode,Integer requestedThreads) {
    if(requestedThreads!=null)return requestedThreads;
    return pmtiles?DirectPmtilesValidation.defaultWorkers(scope,mode):Math.min(8,Runtime.getRuntime().availableProcessors());
  }
}
