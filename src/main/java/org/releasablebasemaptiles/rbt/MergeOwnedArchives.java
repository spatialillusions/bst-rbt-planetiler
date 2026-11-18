package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.*;
import com.google.protobuf.CodedInputStream;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.sql.*;
import java.util.*;
import java.util.zip.*;

/** Streaming disjoint-layer merge. Feature messages are retained byte-for-byte. */
public final class MergeOwnedArchives {
  private static final ObjectMapper JSON=new ObjectMapper();
  private static final int MAX_BYTES=128*1024*1024;
  private static final String QUERY="SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row";
  private MergeOwnedArchives() {}
  private record Layer(String name,byte[] payload,int features) {}
  private record Tile(int z,int x,int y,byte[] data) implements Comparable<Tile> {
    public int compareTo(Tile other){int value=Integer.compare(z,other.z);if(value==0)value=Integer.compare(x,other.x);return value==0?Integer.compare(y,other.y):value;}
    void validate() throws IOException {if(z<0||z>13||x<0||y<0||x>=(1<<z)||y>=(1<<z))throw new IOException("Invalid source tile address");}
  }

  public static void main(String[] arguments) throws Exception {
    if(arguments.length!=2||!arguments[0].equals("--request"))throw new IllegalArgumentException("Usage: merge --request OWNED_PLAN.json");
    System.out.println(JSON.writeValueAsString(merge(JSON.readTree(Path.of(arguments[1]).toFile()))));
  }

  static List<Layer> layers(byte[] stored,int zoom,Set<String> allowed) throws IOException {
    if(stored.length>MAX_BYTES)throw new IOException("Compressed tile exceeds byte budget");
    byte[] raw=stored;
    if(stored.length>=2&&(stored[0]&255)==31&&(stored[1]&255)==139)try(var input=new GZIPInputStream(new ByteArrayInputStream(stored))){raw=input.readNBytes(MAX_BYTES+1);}
    if(raw.length>MAX_BYTES)throw new IOException("Decoded tile exceeds byte budget");
    var tile=CodedInputStream.newInstance(raw);var result=new ArrayList<Layer>();var names=new HashSet<String>();
    while(!tile.isAtEnd()) {
      if(tile.readTag()!=26)throw new IOException("Unsupported top-level MVT field");
      byte[] payload=tile.readByteArray();var layer=CodedInputStream.newInstance(payload);
      String name=null;Integer extent=null,version=null;int features=0;
      while(!layer.isAtEnd()) {
        int tag=layer.readTag(),field=tag>>>3,wire=tag&7;
        if(!Set.of(0,1,2,5).contains(wire)||field==0)throw new IOException("Unsupported MVT wire type");
        if(field==1){if(wire!=2||name!=null)throw new IOException("Invalid duplicate layer name");name=layer.readStringRequireUtf8();}
        else if(field==5){if(wire!=0||extent!=null)throw new IOException("Invalid MVT extent");extent=layer.readUInt32();}
        else if(field==15){if(wire!=0||version!=null)throw new IOException("Invalid MVT version");version=layer.readUInt32();}
        else {if(field==2){if(wire!=2)throw new IOException("Invalid MVT feature wire");features++;}if(!layer.skipField(tag))throw new IOException("Truncated MVT field");}
      }
      if(name==null||name.isEmpty()||!Objects.equals(version,2)||!Objects.equals(extent,zoom==13?16384:4096)||!names.add(name)||!allowed.contains(name))throw new IOException("Unexpected layer ownership, extent or version");
      result.add(new Layer(name,payload,features));
    }
    return result;
  }

  private static byte[] combine(List<Layer> layers) throws IOException {
    layers.sort(Comparator.comparing(Layer::name));var names=new HashSet<String>();
    var raw=new ByteArrayOutputStream();
    for(var layer:layers) {
      if(!names.add(layer.name()))throw new IOException("Overlapping layer ownership within merged tile");
      raw.write(26);int size=layer.payload().length;
      do{int low=size&127;size>>>=7;raw.write(low|(size==0?0:128));}while(size!=0);
      raw.write(layer.payload());if(raw.size()>MAX_BYTES)throw new IOException("Merged tile exceeds byte budget");
    }
    var stored=new ByteArrayOutputStream();try(var gzip=new GZIPOutputStream(stored)){gzip.write(raw.toByteArray());}
    if(stored.size()>MAX_BYTES)throw new IOException("Merged gzip tile exceeds byte budget");return stored.toByteArray();
  }

  private static final class Source implements AutoCloseable {
    final Path path;final Set<String> allowed;final Connection db;final Statement statement;final ResultSet rows;final long expected;
    long count;Tile tile,previous;
    Source(JsonNode source,Path root) throws Exception {
      path=owned(root,Path.of(source.path("archive").asText()),true);
      for(String suffix:List.of("-wal","-journal"))if(Files.exists(Path.of(path+suffix)))throw new IOException("Source archive has a live/recovery journal");
      allowed=new HashSet<>();source.path("layers").forEach(value->allowed.add(value.asText()));expected=source.path("expectedTiles").asLong(-1);
      db=DriverManager.getConnection("jdbc:sqlite:"+path.toUri()+"?mode=ro");
      try {
      try(var sql=db.createStatement()){sql.execute("PRAGMA query_only=ON");sql.execute("PRAGMA cache_size=-2048");
        try(var plan=sql.executeQuery("EXPLAIN QUERY PLAN "+QUERY)){while(plan.next())if(plan.getString("detail").toUpperCase(Locale.ROOT).contains("TEMP B-TREE"))throw new IOException("Source needs an indexed coordinate scan");}}
      statement=db.createStatement();rows=statement.executeQuery(QUERY);next();
      } catch(Exception failure) { db.close(); throw failure; }
    }
    void next() throws Exception {
      if(!rows.next()){tile=null;return;}
      tile=new Tile(rows.getInt(1),rows.getInt(2),rows.getInt(3),rows.getBytes(4));tile.validate();
      if(previous!=null&&previous.compareTo(tile)>=0)throw new IOException("Duplicate/unsorted tile coordinate");previous=tile;
    }
    public void close() throws SQLException {try{rows.close();statement.close();}finally{db.close();}}
  }

  private static Path owned(Path root,Path path,boolean exists) throws IOException {
    path=path.toAbsolutePath().normalize();
    Path ancestor=path;
    while(!Files.exists(ancestor,LinkOption.NOFOLLOW_LINKS))ancestor=ancestor.getParent();
    path=ancestor.toRealPath().resolve(ancestor.relativize(path));
    if(!path.startsWith(root)||path.equals(root))throw new IOException("Archive path escapes owned root");
    for(Path current=path;current!=null;current=current.getParent())if(Files.exists(current,LinkOption.NOFOLLOW_LINKS)&&!current.toRealPath().equals(current))throw new IOException("Archive path traverses alias");
    if(exists&&!Files.isRegularFile(path)||!exists&&Files.exists(path,LinkOption.NOFOLLOW_LINKS))throw new IOException("Fresh output or existing regular source required");return path;
  }

  private static void count(List<Layer> layers,Tile tile,Map<String,long[]> counts,Map<String,MessageDigest> hashes) throws Exception {
    for(var layer:layers) {
      long[] count=counts.computeIfAbsent(layer.name(),ignored->new long[2]);count[0]++;count[1]+=layer.features();
      if(hashes!=null){var hash=hashes.get(layer.name());if(hash==null){hash=MessageDigest.getInstance("SHA-256");hashes.put(layer.name(),hash);}
        byte[] name=layer.name().getBytes(StandardCharsets.UTF_8);hash.update(ByteBuffer.allocate(24).putInt(tile.z()).putInt(tile.x()).putInt(tile.y()).putInt(name.length).putLong(layer.payload().length).array());hash.update(name);hash.update(layer.payload());}
    }
  }

  public static Map<String,Object> merge(JsonNode plan) throws Exception {
    if(!plan.path("schema").asText().equals("bst.rbt.owned-layer-merge/v1"))throw new IOException("Owned merge plan required");
    if(!plan.path("sources").isArray() || plan.path("sources").size()<2 || plan.path("sources").size()>64 ||
       !Set.of("routine","deep").contains(plan.path("verificationMode").asText("routine")) ||
       plan.path("maximumOutputBytes").asLong()<4096)throw new IOException("Invalid merge mode or size budget");
    Path root=Path.of(plan.path("ownedRoot").asText()).toRealPath();
    Path output=Path.of(plan.path("output").asText()).toAbsolutePath().normalize(),report=Path.of(plan.path("report").asText()).toAbsolutePath().normalize();
    if(!output.startsWith(root)||!report.startsWith(root)) {
      root=Path.of(plan.path("ownedRoot").asText()).toAbsolutePath().normalize();
      if(!output.startsWith(root)||!report.startsWith(root))throw new IOException("Owned merge outputs required");
      output=root.toRealPath().resolve(root.relativize(output));report=root.toRealPath().resolve(root.relativize(report));root=root.toRealPath();
    }
    String digest=SourceAcquisitionSupport.fingerprint(plan);
    Path recovery=org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.child(root,"merge-recovery/"+digest);
    Files.createDirectories(recovery);
    var sources=new ArrayList<Map<String,Object>>();
    for(var source:plan.path("sources")){Path path=owned(root,Path.of(source.path("archive").asText()),true);sources.add(Map.of("path",path.toString(),"identity",SourceAcquisitionSupport.identity(path)));}
    var binding=JSON.valueToTree(Map.of("plan",plan,"inputs",sources,"code",SourceAcquisitionSupport.codeIdentity(MergeOwnedArchives.class)));
    try(var lock=new org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.Locked(Path.of(output+".merge.lock"))) {
      Path bound=recovery.resolve("binding.json"),pending=recovery.resolve("pending.json");
      if(Files.exists(bound)) {
        if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(binding,JSON.readTree(bound.toFile())))throw new IOException("Merge inputs/runtime changed; use fresh merge output");
      }else org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.publish(bound,binding);
      Path stagedOutput=recovery.resolve("output.mbtiles"),stagedReport=recovery.resolve("report.json");
      JsonNode accepted;
      if(Files.exists(pending))accepted=JSON.readTree(pending.toFile());
      else {
        if(Files.exists(output)||Files.exists(report))throw new IOException("Unowned merge output already exists");
        for(Path file:List.of(stagedOutput,Path.of(stagedOutput+"-journal"),Path.of(stagedOutput+"-wal"),Path.of(stagedOutput+"-shm"),stagedReport)) {
          if(Files.exists(file,LinkOption.NOFOLLOW_LINKS)) {
            if(Files.isSymbolicLink(file)||!file.toRealPath().getParent().equals(recovery))throw new IOException("Unfinished merge file escapes recovery root");
            Files.writeString(recovery.resolve("retired.jsonl"),JSON.writeValueAsString(Map.of("path",file.toString(),"bytes",Files.size(file),"reason","closed incomplete merge attempt"))+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            Files.delete(file);
          }
        }
        var staged=((com.fasterxml.jackson.databind.node.ObjectNode)plan).deepCopy();
        staged.put("output",stagedOutput.toString());staged.put("report",stagedReport.toString());
        Map<String,Object> result=execute(staged);
        for(int i=0;i<sources.size();i++)if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(JSON.valueToTree(sources.get(i).get("identity")),JSON.valueToTree(SourceAcquisitionSupport.identity(Path.of(sources.get(i).get("path").toString())))))throw new IOException("Merge source changed");
        accepted=JSON.valueToTree(Map.of("result",result,"outputIdentity",SourceAcquisitionSupport.identity(stagedOutput),"reportIdentity",SourceAcquisitionSupport.identity(stagedReport)));
        org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.publish(pending,accepted);
      }
      promote(stagedOutput,output,accepted.path("outputIdentity"));promote(stagedReport,report,accepted.path("reportIdentity"));
      @SuppressWarnings("unchecked") Map<String,Object> result=JSON.convertValue(accepted.path("result"),Map.class);
      return result;
    }
  }

  private static void promote(Path staging,Path destination,JsonNode identity) throws Exception {
    Path actual=Files.exists(destination)?destination:staging;
    if(!org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.same(identity,JSON.valueToTree(SourceAcquisitionSupport.identity(actual))))throw new IOException("Merge publication identity differs");
    if(!actual.equals(destination)){Files.createDirectories(destination.getParent());Files.move(staging,destination,StandardCopyOption.ATOMIC_MOVE);}
  }

  private static Map<String,Object> execute(JsonNode plan) throws Exception {
    if(!plan.path("schema").asText().equals("bst.rbt.owned-layer-merge/v1"))throw new IOException("Owned merge plan required");
    Path root=Path.of(plan.path("ownedRoot").asText()).toRealPath();Path output=owned(root,Path.of(plan.path("output").asText()),false),report=owned(root,Path.of(plan.path("report").asText()),false);
    int sourceCount=plan.path("sources").size();long maximum=plan.path("maximumOutputBytes").asLong();
    String mode=plan.path("verificationMode").asText("routine");boolean deep=mode.equals("deep");
    if(!Set.of("routine","deep").contains(mode)||sourceCount<2||sourceCount>64||maximum<4096)throw new IOException("Invalid merge mode or size budget");
    Files.createDirectories(output.getParent());Files.createDirectories(report.getParent());
    var sources=new ArrayList<Source>();var owners=new HashSet<String>();
    var counts=new TreeMap<String,long[]>();Map<String,MessageDigest> hashes=deep?new TreeMap<>():null;
    var conserved=new TreeMap<String,String>();
    long tiles=0,copied=0,combined=0;
    Class.forName("org.sqlite.JDBC");
    try {
      for(var source:plan.path("sources")){var selected=new Source(source,root);sources.add(selected);if(selected.allowed.isEmpty())throw new IOException("Declared layer owners required");for(String name:selected.allowed)if(name.equals("contours")||!owners.add(name))throw new IOException("Overlapping/excluded layer owner");}
      try(var db=DriverManager.getConnection("jdbc:sqlite:"+output);var sql=db.createStatement()) {
        sql.execute("PRAGMA page_size=4096");sql.execute("PRAGMA journal_mode=DELETE");sql.execute("PRAGMA synchronous=FULL");sql.execute("PRAGMA cache_size=-8192");sql.execute("PRAGMA max_page_count="+maximum/4096);
        sql.execute("CREATE TABLE metadata(name TEXT PRIMARY KEY,value TEXT NOT NULL)");sql.execute("CREATE TABLE tiles(zoom_level INTEGER NOT NULL,tile_column INTEGER NOT NULL,tile_row INTEGER NOT NULL,tile_data BLOB NOT NULL,PRIMARY KEY(zoom_level,tile_column,tile_row)) WITHOUT ROWID");db.setAutoCommit(false);
        try(var insert=db.prepareStatement("INSERT INTO tiles VALUES(?,?,?,?)")) {
          while(true) {
            Tile first=null;for(var source:sources)if(source.tile!=null&&(first==null||source.tile.compareTo(first)<0))first=source.tile;if(first==null)break;
            var group=new ArrayList<Source>();var layers=new ArrayList<Layer>();
            for(var source:sources)if(source.tile!=null&&source.tile.compareTo(first)==0){var parsed=layers(source.tile.data(),first.z(),source.allowed);count(parsed,first,counts,hashes);layers.addAll(parsed);group.add(source);source.count++;}
            byte[] data=group.size()==1?group.getFirst().tile.data():combine(layers);
            insert.setInt(1,first.z());insert.setInt(2,first.x());insert.setInt(3,first.y());insert.setBytes(4,data);insert.executeUpdate();tiles++;
            if(group.size()==1)copied++;else combined++;
            for(var source:group)source.next();
            if(tiles%500==0){db.commit();if(tiles%10000==0)System.out.println("Merged tiles="+tiles);}
          }
        }
        if(tiles==0)throw new IOException("No source tiles to merge");
        for(var source:sources)if(source.expected>=0&&source.count!=source.expected)throw new IOException("Source tile count differs from family QA");
        try(var insert=db.prepareStatement("INSERT INTO metadata VALUES(?,?)")){var fields=plan.path("metadata").fields();while(fields.hasNext()){var field=fields.next();insert.setString(1,field.getKey());insert.setString(2,field.getValue().isTextual()?field.getValue().asText():JSON.writeValueAsString(field.getValue()));insert.executeUpdate();}}
        db.commit();
        if(deep) {
          try(var check=sql.executeQuery("PRAGMA quick_check")){if(!check.next()||!check.getString(1).equals("ok"))throw new IOException("Merged database integrity failed");}
          var actual=new TreeMap<String,MessageDigest>();var actualCounts=new TreeMap<String,long[]>();long checked=0;
          try(var rows=sql.executeQuery(QUERY)){while(rows.next()){var tile=new Tile(rows.getInt(1),rows.getInt(2),rows.getInt(3),rows.getBytes(4));count(layers(tile.data(),tile.z(),owners),tile,actualCounts,actual);checked++;}}
          if(checked!=tiles||!counts.keySet().equals(actualCounts.keySet())||!hashes.keySet().equals(actual.keySet()))throw new IOException("Merged conservation inventory differs");
          for(String name:counts.keySet()) {
            byte[] expected=hashes.get(name).digest();
            if(!Arrays.equals(counts.get(name),actualCounts.get(name))||!Arrays.equals(expected,actual.get(name).digest()))throw new IOException("Stored layer payload conservation differs");
            conserved.put(name,HexFormat.of().formatHex(expected));
          }
        }
      }
      var result=new LinkedHashMap<String,Object>();result.put("status","pass");result.put("verificationMode",mode);result.put("parityAccepted",false);result.put("tiles",tiles);result.put("copiedTiles",copied);result.put("combinedTiles",combined);
      var layerCounts=new TreeMap<String,Object>();for(var entry:counts.entrySet())layerCounts.put(entry.getKey(),Map.of("tiles",entry.getValue()[0],"features",entry.getValue()[1]));result.put("layerCounts",layerCounts);
      result.put("sourceCount",sources.size());result.put("completedSources",sources.size());result.put("sources",sources.stream().map(source->Map.of("archive",source.path.toString(),"tiles",source.count,"complete",true)).toList());
      result.put("coverage",Map.of("inlineSourcePayloadValidation",true,"mergeCounters",true,"fullStoredPayloadConservation",deep,"wholeDatabaseIntegrity",deep));
      if(deep)result.put("layerPayloadSha256",conserved);
      Files.writeString(report,JSON.writeValueAsString(result)+"\n",StandardOpenOption.CREATE_NEW);return result;
    } finally {for(var source:sources)source.close();}
  }
}
