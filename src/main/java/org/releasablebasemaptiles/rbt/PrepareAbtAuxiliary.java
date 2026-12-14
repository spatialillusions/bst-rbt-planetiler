package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.*;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.*;
import org.releasablebasemaptiles.rbt.geometry.*;

/** Fresh/resumable ABT auxiliary preparation with a single SQLite writer and ordered workers. */
public final class PrepareAbtAuxiliary {
  private static final ObjectMapper JSON = new ObjectMapper();
  static final String UPSTREAM = "9f1f2a3e90176be19f5b8acc398a1123bb140654";
  private static final int INGEST_CHECKPOINT_ROWS = 1000;
  private static final int COMPONENT_CHECKPOINT_UPDATES = 128;
  private static final long COMPONENT_CHECKPOINT_BYTES = 32L << 20;
  private final int maximum, capacity;
  private final Path root;
  private final Connection db;
  private final Statements statements;
  private final GdalVectorIo gdal;
  private final ThreadLocal<AbtGeometry> kernels;
  private final WKBReader reader = new WKBReader();
  private final WKBWriter writer = new WKBWriter(2, ByteOrderValues.LITTLE_ENDIAN);
  private final GeometryFactory factory = new GeometryFactory();
  private long lastProgress;
  private int componentUpdates;
  private long componentBytes;

  private PrepareAbtAuxiliary(Path root, Connection db, Path nativeConfig, int maximum, int capacity) throws Exception {
    this.root=root; this.db=db; this.maximum=maximum; this.capacity=capacity;
    statements=new Statements(db);
    gdal=new GdalVectorIo(nativeConfig);
    kernels=ThreadLocal.withInitial(() -> { try { return new AbtGeometry(maximum); } catch (Exception error) { throw new IllegalStateException(error); } });
  }

  public static void main(String[] arguments) throws Exception {
    String defaultConfig = System.getProperty("rbt.geodesic_config", "dist/native/native-geodesic-windows.json");
    if(arguments.length>0&&arguments[0].equals("--context")) {
      var options=new HashMap<String,String>();
      for(int i=0;i<arguments.length;i+=2){if(i+1==arguments.length||options.put(arguments[i],arguments[i+1])!=null)throw new IllegalArgumentException("Unique auxiliary options required");}
      Path context=Path.of(options.get("--context")).toRealPath();
      int maximum=Integer.parseInt(options.getOrDefault("--max-component-vertices","2000000"));
      int workers=Integer.parseInt(options.getOrDefault("--workers","1"));
      Path requestOutput = options.containsKey("--request-output") ? Path.of(options.get("--request-output"))
        : context.resolve("test-output/abt-auxiliary-request.json");
      boolean naturalEarth = naturalEarthBathymetry(context, options.getOrDefault("--bathymetry-source", "auto"));
      Path request=fromContext(context,Path.of(options.get("--extract")),maximum,workers,
        Long.parseLong(options.getOrDefault("--max-in-flight-bytes",Long.toString(workers*2L*1024*1024*1024))),
        requestOutput, naturalEarth);
      prepare(request,Path.of(options.getOrDefault("--gdal-config",defaultConfig)));return;
    }
    if ((arguments.length != 2 && arguments.length != 4) || !arguments[0].equals("--request") ||
        arguments.length == 4 && !arguments[2].equals("--gdal-config")) {
      throw new IllegalArgumentException("Usage: prepare-auxiliary --request REQUEST.json [--gdal-config NATIVE.json]");
    }
    prepare(Path.of(arguments[1]), Path.of(arguments.length == 4 ? arguments[3] : defaultConfig));
  }

  public static Path fromContext(Path context,Path extract,int maximum,int workers,long bytes) throws Exception {
    return fromContext(context, extract, maximum, workers, bytes, context.resolve("test-output/abt-auxiliary-request.json"),
      naturalEarthBathymetry(context, "auto"));
  }

  static boolean naturalEarthBathymetry(Path context, String mode) {
    return switch (mode) {
      case "auto" -> Files.notExists(context.resolve(GebcoBathymetryInputs.DEFAULT_SELECTOR), LinkOption.NOFOLLOW_LINKS);
      case "natural-earth" -> true;
      case "gebco" -> false;
      default -> throw new IllegalArgumentException("Bathymetry source must be auto, natural-earth, or gebco");
    };
  }

  private static Path fromContext(Path context,Path extract,int maximum,int workers,long bytes, Path requestOutput,
      boolean naturalEarth) throws Exception {
    var extraction=JSON.readTree(Path.of(extract+".source.json").toFile());
    var known=new HashMap<Path,String>();
    known.put(extract.toRealPath(),extraction.path("sha256").asText());
    var request=JSON.createObjectNode().put("schema","bst.abt220.auxiliary-request/v1")
      .put("output",context.resolve("test-data/prepared/adapters/abt220").toString()).put("max_component_vertices",maximum)
      .put("workers",workers).put("max_in_flight_bytes",bytes);
    var pins=request.putArray("inputs");var seen=new HashSet<Path>();
    addPin(pins,seen,known,"overture_extract",extract);addPin(pins,seen,known,"overture_extract_receipt",Path.of(extract+".source.json"));
    if(naturalEarth) {
      Path receipt=context.resolve("test-data/prepared/auxiliary/ne_bathymetry/prepared.json");
      var bathymetry=JSON.readTree(receipt.toFile());
      if(!bathymetry.path("status").asText().equals("complete"))throw new IOException("Completed bathymetry source required");
      for(var member:bathymetry.path("members")){Path path=Path.of(member.path("path").asText());if(!path.isAbsolute())path=context.resolve(path);known.put(path.toRealPath(),member.path("sha256").asText());}
      addPin(pins,seen,known,"bathymetry_receipt",receipt);
      var bands=request.putArray("bathymetry");
      for(var layer:bathymetry.path("validations")) {
        String logical=layer.path("logicalLayer").asText();int depth=Integer.parseInt(logical.substring(logical.lastIndexOf('_')+1));
        Path path=Path.of(layer.path("path").asText());if(!path.isAbsolute())path=context.resolve(path);
        String role=addPin(pins,seen,known,"band-"+depth,path);
        var band=bands.addObject().put("role",role).put("depth",depth);
        if(layer.hasNonNull("sourceLayer"))band.put("layer",layer.path("sourceLayer").asText());
        if(path.toString().toLowerCase(Locale.ROOT).endsWith(".shp"))for(String suffix:List.of(".shx",".dbf",".prj"))addPin(pins,seen,known,role+suffix,path.resolveSibling(path.getFileName().toString().replaceFirst("(?i)\\.shp$",suffix)));
      }
    } else {
      request.put("include_natural_earth_bathymetry", false);
    }
    Path output = requestOutput.toAbsolutePath().normalize();
    Files.createDirectories(output.getParent());
    org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.child(output.getParent().toRealPath(), output.getFileName().toString());
    if(Files.exists(output)){if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(request,JSON.readTree(output.toFile())))throw new IOException("Auxiliary context request changed; use fresh context");}
    else atomic(output,request);
    return output;
  }

  private static String addPin(com.fasterxml.jackson.databind.node.ArrayNode pins,Set<Path> seen,Map<Path,String> known,String role,Path path) throws Exception {
    path=path.toRealPath();if(!seen.add(path)){for(var pin:pins)if(pin.path("path").asText().equals(path.toString()))return pin.path("role").asText();throw new IOException("Missing shared source role");}
    String hash=known.get(path);if(hash==null||!hash.matches("[a-f0-9]{64}"))hash=NativePolygonRepair.sha(path);
    pins.addObject().put("role",role).put("path",path.toString()).put("bytes",Files.size(path)).put("sha256",hash)
      .set("fileIdentity",JSON.valueToTree(SourceAcquisitionSupport.identity(path)));
    return role;
  }

  public static void prepare(Path requestFile, Path nativeConfig) throws Exception {
    var request=JSON.readTree(requestFile.toFile());
    if(!request.path("schema").asText().equals("bst.abt220.auxiliary-request/v1")) throw new IOException("Versioned auxiliary request required");
    JsonNode includeBathymetry = request.path("include_natural_earth_bathymetry");
    if(!includeBathymetry.isMissingNode() && !includeBathymetry.isBoolean())
      throw new IOException("include_natural_earth_bathymetry must be a boolean");
    boolean naturalEarth = includeBathymetry.asBoolean(true);
    if(!naturalEarth && request.has("bathymetry")) throw new IOException("Land-only preparation cannot contain bathymetry bands");
    int maximum=request.path("max_component_vertices").asInt(), workers=request.path("workers").asInt(1);
    long inFlight=request.path("max_in_flight_bytes").asLong(workers*2L*1024*1024*1024);
    if(maximum<1024 || maximum>2_000_000 || workers<1 || workers>8 || inFlight<maximum*256L) throw new IOException("Invalid auxiliary geometry concurrency/budget");
    Path root=Path.of(request.path("output").asText()).toAbsolutePath().normalize();
    if(root.equals(root.getRoot())) throw new IOException("Owned auxiliary output required");
    Files.createDirectories(root);
    if(!root.toRealPath().equals(root)) throw new IOException("Auxiliary output traverses an alias");
    if(!Files.exists(root.resolve("request.json")))try(var files=Files.list(root)) {
      if(files.anyMatch(path->!path.getFileName().toString().equals("producer.lock")))throw new IOException("Fresh auxiliary output or matching recovery request required");
    }
    String binding=NativePolygonRepair.sha(requestFile);
    try(var channel=FileChannel.open(root.resolve("producer.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.tryLock()) {
      if(lock==null) throw new IOException("Auxiliary preparation is already running");
      Path bound=root.resolve("request.json");
      if(Files.exists(bound)) {
        if(!binding.equals(NativePolygonRepair.sha(bound))) throw new IOException("Auxiliary request changed; use fresh output");
      } else Files.copy(requestFile,bound);
      var software=Map.of("classes",SourceAcquisitionSupport.codeIdentity(PrepareAbtAuxiliary.class,Statements.class,AbtGeometry.class,AbtGeometry.MeasuredPolygon.class,GdalVectorIo.class),
        "nativeWorkers",JavaWorkerRuntime.codeSha(),"gdalConfiguration",NativePolygonRepair.sha(nativeConfig),
        "preparationGeosConfiguration",NativePolygonRepair.sha(Path.of(System.getProperty("rbt.preparation_geos_config","dist/native/abt-geos.json"))));
      Path softwareFile=root.resolve("software.json");
      if(Files.exists(softwareFile)) {
        if(!JSON.valueToTree(software).equals(JSON.readTree(softwareFile.toFile())))throw new IOException("Auxiliary implementation/runtime changed; use fresh output");
      }else atomic(softwareFile,software);
      var paths=new HashMap<String,Path>(); var identities=new HashMap<Path,BasicFileAttributes>();
      var guards=new ArrayList<SourceAcquisitionSupport.SourceGuard>();
      try(AutoCloseable closure=()->{for(var guard:guards)guard.close();}) {
      for(var item:request.path("inputs")) {
        String role=item.path("role").asText();
        if(!naturalEarth && !Set.of("overture_extract", "overture_extract_receipt").contains(role))
          throw new IOException("Unexpected input for land-only preparation: "+role);
        Path path=Path.of(item.path("path").asText()).toRealPath();
        guards.add(new SourceAcquisitionSupport.SourceGuard(path));
        if(paths.put(role,path)!=null || Files.size(path)!=item.path("bytes").asLong() || !SourceAcquisitionSupport.verifiedDigest(path,item).equals(item.path("sha256").asText())) throw new IOException("Auxiliary source identity differs");
        identities.put(path,Files.readAttributes(path,BasicFileAttributes.class));
      }
      Path extract=Objects.requireNonNull(paths.get("overture_extract"));
      var extraction=JSON.readTree(paths.get("overture_extract_receipt").toFile());
      if(!extraction.path("status").asText().equals("complete") || !extraction.path("product").asText().equals("base/land_cover") || !extraction.path("upstreamCommit").asText().equals(UPSTREAM)) throw new IOException("Fresh compatible land-cover extraction required");
      if(naturalEarth && (!paths.containsKey("bathymetry_receipt") ||
          !JSON.readTree(paths.get("bathymetry_receipt").toFile()).path("status").asText().equals("complete")))
        throw new IOException("Completed bathymetry receipt required");
      Path accepted=root.resolve("prepared.json");
      if(Files.exists(accepted)) {
        var previous=JSON.readTree(accepted.toFile());
        if(!previous.path("status").asText().equals("complete")||!previous.path("schema").asText().equals("bst.abt220.prepared/v1"))
          throw new IOException("Incomplete auxiliary receipt");
        var layers = new HashSet<String>();
        for(var output:previous.path("outputs")) if(!layers.add(output.path("layer").asText()))
          throw new IOException("Duplicate accepted auxiliary output");
        if(!AbtAuxiliaryOutputs.validInventory(layers,naturalEarth) || naturalEarth!=layers.contains(AbtAuxiliaryOutputs.BATHYMETRY))
          throw new IOException("Incomplete auxiliary receipt");
        for(var output:previous.path("outputs")) {
          Path path=Path.of(output.path("path").asText());
          try(var guard=new SourceAcquisitionSupport.SourceGuard(path)) {
            if(Files.size(path)!=output.path("bytes").asLong()||!SourceAcquisitionSupport.verifiedDigest(path,output).equals(output.path("sha256").asText())) throw new IOException("Accepted auxiliary output changed");
          }
        }
        System.out.println("REUSE complete auxiliary preparation "+accepted); return;
      }
      Class.forName("org.sqlite.JDBC");
      try(var connection=DriverManager.getConnection("jdbc:sqlite:"+root.resolve("urban-components.sqlite"));var area=new NativeGeodesicArea()) {
        var producer=new PrepareAbtAuxiliary(root,connection,nativeConfig,maximum,Math.min(workers,(int)(inFlight/(maximum*256L))));
        try(producer.gdal;producer.statements;var executor=Executors.newFixedThreadPool(Math.min(workers,(int)(inFlight/(maximum*256L))))) {
          producer.initialize(); producer.ingest(extract,executor,area); producer.components(executor);
          var outputs=new ArrayList<Map<String,Object>>();
          outputs.add(producer.builtup()); outputs.add(producer.smallcover(extract));
          if(naturalEarth) outputs.add(producer.bathymetry(request.path("bathymetry"),paths));
          for(var entry:identities.entrySet()) {
            var after=Files.readAttributes(entry.getKey(),BasicFileAttributes.class);var before=entry.getValue();
            if(before.size()!=after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime()) || !Objects.equals(before.fileKey(),after.fileKey())) throw new IOException("Auxiliary input changed during processing");
          }
          var result=new LinkedHashMap<String,Object>();
          result.put("schema","bst.abt220.prepared/v1");result.put("status","complete");result.put("upstream_commit",UPSTREAM);
          result.put("inputs",request.path("inputs"));result.put("outputs",outputs);result.put("implementation","java-gdal-geos/v1");
          if ("regional".equals(extraction.path("scope").asText()) || extraction.has("region_bounds")) {
            result.put("scope", "regional");
            if (extraction.has("coverageEvidence")) result.put("coverageEvidence", extraction.path("coverageEvidence"));
            if (extraction.has("processingBounds")) result.put("processingBounds", extraction.path("processingBounds"));
            if (extraction.has("region_bounds")) result.put("region_bounds", extraction.path("region_bounds"));
          }
          result.put("preparedUtc",Instant.now().toString());result.put("parameters",Map.of("max_component_vertices",maximum,"workers",workers,"max_in_flight_bytes",inFlight));
          atomic(accepted,result); System.out.println("COMPLETE auxiliary preparation "+accepted);
        }
      }
      }
    }
  }

  private void initialize() throws SQLException {
    try(var sql=db.createStatement()) {
      sql.execute("PRAGMA cache_size=-32768");sql.execute("PRAGMA temp_store=FILE");
      sql.execute("CREATE TABLE IF NOT EXISTS metadata(key TEXT PRIMARY KEY,value INTEGER NOT NULL)");
      sql.execute("CREATE TABLE IF NOT EXISTS features(id INTEGER PRIMARY KEY,g BLOB NOT NULL,seen INTEGER NOT NULL DEFAULT 0)");
      sql.execute("CREATE VIRTUAL TABLE IF NOT EXISTS bounds USING rtree(id,xmin,xmax,ymin,ymax)");
      sql.execute("CREATE INDEX IF NOT EXISTS unseen_features ON features(id) WHERE seen=0");
      sql.execute("CREATE TABLE IF NOT EXISTS components(id INTEGER PRIMARY KEY,done INTEGER NOT NULL DEFAULT 0)");
      sql.execute("CREATE TABLE IF NOT EXISTS members(component INTEGER NOT NULL,ordinal INTEGER NOT NULL,feature INTEGER NOT NULL,PRIMARY KEY(component,ordinal))");
      sql.execute("CREATE TABLE IF NOT EXISTS results(component INTEGER NOT NULL,ordinal INTEGER NOT NULL,g BLOB NOT NULL,area REAL NOT NULL,PRIMARY KEY(component,ordinal))");
    }
    db.setAutoCommit(false);
  }

  private long metadata(String key) throws SQLException {
    var query=statements.get("SELECT value FROM metadata WHERE key=?");
    query.setString(1,key);
    try(var row=query.executeQuery()) { return row.next()?row.getLong(1):0; }
  }

  private void metadata(String key,long value) throws SQLException {
    var insert=statements.get("INSERT OR REPLACE INTO metadata VALUES(?,?)");
    insert.setString(1,key);insert.setLong(2,value);insert.executeUpdate();
  }

  private void progress(String phase,long value) {
    long now=System.nanoTime();
    if(now-lastProgress>=30_000_000_000L) {System.out.println("ABT "+phase+" "+value+" "+Instant.now());lastProgress=now;}
  }

  private void ingest(Path extract,ExecutorService executor,NativeGeodesicArea area) throws Exception {
    if(metadata("ingest_complete")==1)return;
    long resume=metadata("processed_rows");long[] row={0};var pending=new ArrayDeque<Future<Geometry>>();
    try {
      gdal.read(extract,null,feature->{
        long index=++row[0];if(index<=resume)return;
        try {
          var attrs=feature.properties();
          if("urban".equals(attrs.get("subtype")) && attrs.get("min_zoom") instanceof Number zoom &&
              zoom.intValue()==8 && feature.wkb()!=null) {
            pending.addLast(executor.submit(()->{
              Geometry source=new WKBReader().read(feature.wkb());kernels.get().checked(source);
              return kernels.get().urbanOpen(source,area);
            }));
            if(pending.size()>=capacity)store(pending.removeFirst().get());
          }
          if(index%INGEST_CHECKPOINT_ROWS==0) {
            // Advance the resume cursor only after every geometry through this row is stored.
            while(!pending.isEmpty())store(pending.removeFirst().get());
            metadata("processed_rows",index);
            db.commit();
          }
          progress("ingest",index);
        }catch(Exception error){throw new IllegalStateException(error);}
      });
      while(!pending.isEmpty())store(pending.removeFirst().get());
      metadata("processed_rows",row[0]);
      metadata("ingest_complete",1);db.commit();System.out.println("ABT ingest complete rows="+row[0]);
    }catch(Exception error){for(var task:pending)task.cancel(true);db.rollback();throw error;}
  }

  private void store(Geometry geometry) throws Exception {
    if(geometry!=null&&!geometry.isEmpty())add(geometry);
  }

  private void add(Geometry geometry) throws Exception {
    insertShape(statements,geometry);
  }

  private void insertShape(Statements owner,Geometry geometry) throws SQLException {
    var insert=owner.get("INSERT INTO features(g) VALUES(?)",Statement.RETURN_GENERATED_KEYS);
    long id;
    try {
      insert.setBytes(1,writer.write(geometry));
      insert.executeUpdate();
      try(var key=insert.getGeneratedKeys()) { key.next();id=key.getLong(1); }
    } finally { insert.clearParameters(); }
    var box=geometry.getEnvelopeInternal();
    var bounds=owner.get("INSERT INTO bounds VALUES(?,?,?,?,?)");
    bounds.setLong(1,id);
    bounds.setDouble(2,box.getMinX());bounds.setDouble(3,box.getMaxX());
    bounds.setDouble(4,box.getMinY());bounds.setDouble(5,box.getMaxY());
    bounds.executeUpdate();
  }

  private List<Long> overlap(Geometry geometry) throws SQLException {
    var result=new ArrayList<Long>();
    var query=statements.get("SELECT f.id FROM bounds b JOIN features f ON b.id=f.id WHERE b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? AND f.seen=0 ORDER BY f.id");
    bindBox(query,geometry.getEnvelopeInternal());
    try(var rows=query.executeQuery()){while(rows.next())result.add(rows.getLong(1));}
    return result;
  }

  private static void bindBox(PreparedStatement query,Envelope box) throws SQLException {
    query.setDouble(1,box.getMaxX());query.setDouble(2,box.getMinX());
    query.setDouble(3,box.getMaxY());query.setDouble(4,box.getMinY());
  }

  private Geometry feature(long id) throws Exception {
    var query=statements.get("SELECT g FROM features WHERE id=?");
    query.setLong(1,id);
    try(var row=query.executeQuery()) {
      if(!row.next())throw new IOException("Missing component member");
      return reader.read(row.getBytes(1));
    }
  }

  private void seen(long id) throws SQLException {
    var update=statements.get("UPDATE features SET seen=1 WHERE id=?");
    update.setLong(1,id);update.executeUpdate();
  }

  private Long discover() throws Exception {
    long seed,id;
    try(var row=statements.get("SELECT id FROM features WHERE seen=0 ORDER BY id LIMIT 1").executeQuery()){if(!row.next())return null;seed=row.getLong(1);}
    var component=statements.get("INSERT INTO components DEFAULT VALUES",Statement.RETURN_GENERATED_KEYS);
    component.executeUpdate();
    try(var key=component.getGeneratedKeys()){key.next();id=key.getLong(1);}
    var member=statements.get("INSERT INTO members VALUES(?,?,?)");
    var queue=new PriorityQueue<Long>();queue.add(seed);seen(seed);long vertices=0,bytes=0;int ordinal=0;
    while(!queue.isEmpty()) {
      long current=queue.remove();Geometry shape=feature(current);vertices+=shape.getNumPoints();bytes+=writer.write(shape).length;
      if(vertices>maximum || bytes>maximum*64L)throw new IOException("Whole urban cluster exceeds admitted geometry budget");
      member.setLong(1,id);member.setInt(2,ordinal++);member.setLong(3,current);member.executeUpdate();
      for(long neighbor:overlap(shape))if(kernels.get().intersects(shape,feature(neighbor))){seen(neighbor);queue.add(neighbor);}
    }
    checkpointComponent(bytes);progress("components-discovered",id);return id;
  }

  private record Part(byte[] wkb,double area) {}
  private record Component(long id,List<Part> parts) {}

  private Future<Component> submit(long id,ExecutorService executor) throws Exception {
    var input=new ArrayList<byte[]>();
    var query=statements.get("SELECT f.g FROM members m JOIN features f ON f.id=m.feature WHERE m.component=? ORDER BY m.ordinal");
    query.setLong(1,id);
    try(var rows=query.executeQuery()){while(rows.next())input.add(rows.getBytes(1));}
    return executor.submit(()->{
      var kernel=kernels.get();var shapes=new ArrayList<Geometry>();var reader=new WKBReader();var writer=new WKBWriter(2,ByteOrderValues.LITTLE_ENDIAN);
      for(var raw:input)shapes.add(reader.read(raw));var parts=new ArrayList<Part>();long bytes=0;
      for(var measured:kernel.measuredUrbanComponent(shapes)) {
        byte[] raw=writer.write(AbtGeometry.project(measured.polygon(),true));bytes+=raw.length;
        if(bytes>maximum*64L)throw new IOException("Component output exceeds byte budget");parts.add(new Part(raw,measured.area()));
      }
      return new Component(id,parts);
    });
  }

  private void components(ExecutorService executor) throws Exception {
    var pending=new ArrayDeque<Future<Component>>();var recovering=new ArrayList<Long>();
    try(var sql=db.createStatement();var rows=sql.executeQuery("SELECT id FROM components WHERE done=0 ORDER BY id")){while(rows.next())recovering.add(rows.getLong(1));}
    try {
      for(long id:recovering){pending.addLast(submit(id,executor));if(pending.size()>=capacity)accept(pending.removeFirst().get());}
      Long id;while((id=discover())!=null){pending.addLast(submit(id,executor));if(pending.size()>=capacity)accept(pending.removeFirst().get());}
      while(!pending.isEmpty())accept(pending.removeFirst().get());
      db.commit();
    }catch(Exception error){for(var task:pending)task.cancel(true);db.rollback();throw error;}
  }

  private void accept(Component result) throws Exception {
    int ordinal=0;long bytes=0;
    var insert=statements.get("INSERT INTO results VALUES(?,?,?,?)");
    try {
      for(var part:result.parts()) {
        bytes+=part.wkb().length;
        insert.setLong(1,result.id());insert.setInt(2,ordinal++);
        insert.setBytes(3,part.wkb());insert.setDouble(4,part.area());
        insert.executeUpdate();
      }
    } finally { insert.clearParameters(); }
    var update=statements.get("UPDATE components SET done=1 WHERE id=?");
    update.setLong(1,result.id());update.executeUpdate();
    checkpointComponent(bytes);progress("components-completed",result.id());
  }

  private void checkpointComponent(long bytes) throws SQLException {
    componentUpdates++;
    componentBytes+=bytes;
    if(componentUpdates>=COMPONENT_CHECKPOINT_UPDATES || componentBytes>=COMPONENT_CHECKPOINT_BYTES) {
      db.commit();
      componentUpdates=0;
      componentBytes=0;
    }
  }

  private Map<String,Object> builtup() throws Exception {
    Path path=fresh("builtup_polygon");
    try(var output=gdal.create(path,"builtup_polygon",List.of(new GdalVectorIo.Field("class",4),new GdalVectorIo.Field("subclass",4),new GdalVectorIo.Field("area",2)),3);
        var sql=db.createStatement();var rows=sql.executeQuery("SELECT g,area FROM results ORDER BY component,ordinal")) {
      while(rows.next())output.write(new GdalVectorIo.Feature(Map.of("class","overture","subclass","urban","area",rows.getDouble(2)),rows.getBytes(1)));
    }
    return output("builtup_polygon",path);
  }

  private Map<String,Object> smallcover(Path extract) throws Exception {
    Path path=fresh("landcover_small_polygon");
    var urban=new MaskIndex(root.resolve("urban-mask.sqlite"));var cities=new MaskIndex(root.resolve("builtup-mask.sqlite"));
    try(urban;cities;var output=gdal.create(path,"landcover_small_polygon",List.of(new GdalVectorIo.Field("subclass",4),new GdalVectorIo.Field("z_level",0)),3)) {
      gdal.read(extract,null,row->{try{var maximum=row.properties().get("max_zoom");if("urban".equals(row.properties().get("subtype"))&&maximum instanceof Number zoom&&zoom.intValue()<=7&&row.wkb()!=null)urban.add(reader.read(row.wkb()));}catch(Exception error){throw new IllegalStateException(error);}});
      gdal.read(root.resolve("builtup_polygon.gpkg"),null,row->{try{cities.add(reader.read(row.wkb()));}catch(Exception error){throw new IllegalStateException(error);}});
      gdal.read(extract,null,row->{try{
        var attrs=row.properties();var value=attrs.get("max_zoom");
        if(!(value instanceof Number zoom)||zoom.intValue()>7||"urban".equals(attrs.get("subtype"))||row.wkb()==null)return;
        var kernel=kernels.get();String subclass=Objects.equals(attrs.get("subtype"),"snow")?"ice":Objects.toString(attrs.get("subtype"),null);
        for(var band:AbtGeometry.polygons(kernel.makeValid(kernel.checked(reader.read(row.wkb()))))) {
          Geometry cut=kernel.union(cities.intersecting(band,kernel));
          for(var part:AbtGeometry.polygons(cut.isEmpty()?band:kernel.difference(band,cut))) {
            double area=kernel.screenArea(part);
            if (area<smallcoverThreshold(7)) continue;
            var holes=new ArrayList<LinearRing>();var masked=new ArrayList<Boolean>();var holeArea=new ArrayList<Double>();
            for(int i=0;i<part.getNumInteriorRing();i++) {
              var ring=(LinearRing)part.getInteriorRingN(i);var hole=factory.createPolygon(ring);
              Geometry point=kernel.pointOnSurface(hole);
              boolean retain=urban.intersectsPoint(point,kernel)||cities.intersectsPoint(point,kernel);holes.add(ring);masked.add(retain);holeArea.add(retain?0:kernel.screenArea(hole));
            }
            for(int z=4;z<=7;z++) {
              double threshold=smallcoverThreshold(z);if(area<threshold)continue;
              var retained=new ArrayList<LinearRing>();for(int i=0;i<holes.size();i++)if(masked.get(i)||holeArea.get(i)>=threshold)retained.add(holes.get(i));
              var attributes=new LinkedHashMap<String,Object>();attributes.put("subclass",subclass);attributes.put("z_level",z);
              output.write(new GdalVectorIo.Feature(attributes,writer.write(factory.createPolygon((LinearRing)part.getExteriorRing(),retained.toArray(LinearRing[]::new)))));
            }
          }
        }
      }catch(Exception error){throw new IllegalStateException(error);}});
    }
    return output("landcover_small_polygon",path);
  }

  static double smallcoverThreshold(int zoom) {
    return Math.pow(3*2*Math.PI*AbtGeometry.RADIUS/(256*Math.pow(2,zoom)),2);
  }

  private Map<String,Object> bathymetry(JsonNode bands,Map<String,Path> paths) throws Exception {
    var selected=new TreeMap<Integer,JsonNode>();for(var band:bands)if(selected.put(band.path("depth").asInt(),band)!=null)throw new IOException("Duplicate bathymetry depth");
    if(!selected.keySet().equals(new TreeSet<>(Arrays.stream(AbtGeometry.DEPTHS).boxed().toList())))throw new IOException("All eleven bathymetry depths required");
    Path path=fresh("bathymetry_polygon");var kernel=kernels.get();Geometry cumulative=null;Integer previous=null;
    try(var output=gdal.create(path,"bathymetry_polygon",List.of(new GdalVectorIo.Field("depth",0),new GdalVectorIo.Field("depth_max",0)),3)) {
      for(var entry:selected.descendingMap().entrySet()) {
        var shapes=new ArrayList<Geometry>();var band=entry.getValue();long[] vertices={0};
        gdal.read(paths.get(band.path("role").asText()),band.hasNonNull("layer")?band.path("layer").asText():null,row->{try{
          if(!(row.properties().get("depth") instanceof Number depth)||depth.intValue()!=entry.getKey())throw new IOException("Bathymetry depth differs from source inventory");
          if(row.wkb()!=null){Geometry shape=kernel.makeValid(reader.read(row.wkb()));vertices[0]+=shape.getNumPoints();if(vertices[0]>maximum)throw new IOException("Bathymetry union input exceeds vertex budget");shapes.add(shape);}
        }catch(Exception error){throw new IllegalStateException(error);}});
        Geometry source=kernel.union(shapes), next=cumulative==null?source:kernel.union(List.of(source,cumulative));
        Geometry difference=cumulative==null?next:kernel.difference(next,cumulative);
        for(var shape:kernel.subdivide(kernel.makeValid(difference),1024)) {
          var attributes=new LinkedHashMap<String,Object>();attributes.put("depth",entry.getKey());attributes.put("depth_max",previous);
          output.write(new GdalVectorIo.Feature(attributes,writer.write(shape)));
        }
        cumulative=next;previous=entry.getKey();
      }
    }
    return output("bathymetry_polygon",path);
  }

  private Path fresh(String layer) throws IOException {
    Path finalPath=root.resolve(layer+".gpkg"),partial=root.resolve(layer+".partial.gpkg");
    // These are owned unfinished exports. Components and source bindings remain recoverable.
    for(Path path:List.of(finalPath,partial))if(Files.exists(path,LinkOption.NOFOLLOW_LINKS)) {
      if(Files.isSymbolicLink(path)||!path.toRealPath().getParent().equals(root))throw new IOException("Export path traverses alias");Files.delete(path);
    }
    return partial;
  }

  private Map<String,Object> output(String layer,Path partial) throws Exception {
    Path path=root.resolve(layer+".gpkg");Files.move(partial,path,StandardCopyOption.ATOMIC_MOVE);
    return Map.of("layer",layer,"path",path.toString(),"bytes",Files.size(path),"sha256",NativePolygonRepair.sha(path),"rows",gdal.inspect(path,layer).path("featureCount").asLong(),"fileIdentity",SourceAcquisitionSupport.identity(path));
  }

  private static void atomic(Path path,Object state) throws IOException {
    Path partial=path.resolveSibling(path.getFileName()+".partial");Files.writeString(partial,JSON.writeValueAsString(state)+"\n");Files.move(partial,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
  }

  static final class Statements implements AutoCloseable {
    private final Connection connection;
    private final Map<String,PreparedStatement> statements=new LinkedHashMap<>();
    Statements(Connection connection) { this.connection=connection; }
    PreparedStatement get(String sql) throws SQLException { return get(sql,Statement.NO_GENERATED_KEYS); }
    PreparedStatement get(String sql,int generatedKeys) throws SQLException {
      var statement=statements.get(sql);
      if (statement==null) {
        if (statements.size()>=16) throw new SQLException("ABT prepared statement budget exceeded");
        statement=generatedKeys==Statement.NO_GENERATED_KEYS?connection.prepareStatement(sql):connection.prepareStatement(sql,generatedKeys);
        statements.put(sql,statement);
      }
      statement.clearParameters();
      return statement;
    }
    @Override public void close() throws SQLException {
      SQLException failure=null;
      for (var statement : statements.values()) {
        try { statement.close(); }
        catch (SQLException error) {
          if (failure==null) failure=error;
          else failure.addSuppressed(error);
        }
      }
      if (failure!=null) throw failure;
    }
  }

  private final class MaskIndex implements AutoCloseable {
    private final Connection connection;
    private final Statements statements;
    MaskIndex(Path path) throws SQLException,IOException {
      Files.deleteIfExists(path);connection=DriverManager.getConnection("jdbc:sqlite:"+path);
      try(var sql=connection.createStatement()){sql.execute("PRAGMA cache_size=-32768");sql.execute("CREATE TABLE features(id INTEGER PRIMARY KEY,g BLOB NOT NULL)");sql.execute("CREATE VIRTUAL TABLE bounds USING rtree(id,xmin,xmax,ymin,ymax)");}
      connection.setAutoCommit(false);
      statements=new Statements(connection);
    }
    void add(Geometry geometry) throws Exception {
      if(!geometry.isEmpty())insertShape(statements,geometry);
    }
    List<Geometry> intersecting(Geometry geometry,AbtGeometry kernel) throws Exception {
      var result=new ArrayList<Geometry>();long vertices=0;
      var query=candidates(geometry.getEnvelopeInternal());
      try(var rows=query.executeQuery()) {
        while(rows.next()) {
          Geometry shape=reader.read(rows.getBytes(1));
          if(kernel.intersects(shape,geometry)) {
            vertices+=shape.getNumPoints();
            if(vertices>maximum)throw new IOException("Mask union exceeds vertex budget");
            result.add(shape);
          }
        }
      }
      return result;
    }
    boolean intersectsPoint(Geometry point,AbtGeometry kernel) throws Exception {
      var query=candidates(point.getEnvelopeInternal());
      try(var rows=query.executeQuery()) {
        while(rows.next())if(kernel.intersects(reader.read(rows.getBytes(1)),point))return true;
      }
      return false;
    }
    private PreparedStatement candidates(Envelope box) throws SQLException {
      var query=statements.get("SELECT f.g FROM bounds b JOIN features f ON b.id=f.id WHERE b.xmin<=? AND b.xmax>=? AND b.ymin<=? AND b.ymax>=? ORDER BY f.id");
      bindBox(query,box);
      return query;
    }
    @Override public void close() throws SQLException {
      try(connection;statements) { connection.commit(); }
    }
  }
}
