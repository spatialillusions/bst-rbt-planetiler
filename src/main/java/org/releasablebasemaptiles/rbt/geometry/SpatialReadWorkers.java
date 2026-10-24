package org.releasablebasemaptiles.rbt.geometry;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.io.WKBReader;

/** Stage-local readers. Writers must commit before tasks start and wait for their drain before writing. */
public final class SpatialReadWorkers implements AutoCloseable {
  private final ConcurrentLinkedQueue<Reader> opened = new ConcurrentLinkedQueue<>();
  private final ThreadLocal<Reader> local;
  public SpatialReadWorkers(Path database) {
    local=ThreadLocal.withInitial(()->{
      try {var reader=new Reader(database);opened.add(reader);return reader;}
      catch(Exception error){throw new IllegalStateException("Cannot open spatial worker",error);}
    });
  }
  public Reader get(){return local.get();}
  public Map<String,Object> diagnostics(){
    return Map.of("connections",opened.size(),"sqliteCacheKiBPerWorker",4096,
      "geometryCacheVertexBudgetPerWorker",1_000_000,"geometryCacheEntryBudgetPerWorker",16_384,
      "cacheHits",opened.stream().mapToLong(r->r.hits).sum(),"cacheMisses",opened.stream().mapToLong(r->r.misses).sum());
  }
  @Override public void close() throws Exception {
    Exception failure=null;
    for(var reader:opened)try{reader.close();}catch(Exception error){if(failure==null)failure=error;else failure.addSuppressed(error);}
    if(failure!=null)throw failure;
  }
  public static final class Reader implements AutoCloseable {
    public final Connection connection;
    public final WKBReader wkb=new WKBReader();
    public final ObjectMapper json=new ObjectMapper();
    private final Map<String,PreparedStatement> statements=new LinkedHashMap<>();
    private final LinkedHashMap<Long,Geometry> cache=new LinkedHashMap<>(128,.75f,true);
    private int coordinates;
    private long hits,misses;
    private Reader(Path path) throws Exception {
      connection=DriverManager.getConnection("jdbc:sqlite:"+path.toAbsolutePath().toUri()+"?mode=ro");
      try(var sql=connection.createStatement()){
        sql.execute("PRAGMA query_only=ON");sql.execute("PRAGMA cache_size=-4096");
        sql.execute("PRAGMA mmap_size=0");sql.execute("PRAGMA temp_store=FILE");
      }catch(Exception error){connection.close();throw error;}
    }
    public PreparedStatement statement(String sql) throws Exception {
      var result=statements.get(sql);
      if(result==null){if(statements.size()>=16)throw new IllegalStateException("Spatial worker statement budget exceeded");result=connection.prepareStatement(sql);statements.put(sql,result);}
      return result;
    }
    @SuppressWarnings("unchecked") public Map<String,Object> attrs(String text) throws Exception {return json.readValue(text,Map.class);}
    /** Cached geometries are read-only. FIDs belong to one immutable features snapshot for this stage. */
    public Geometry geometry(ResultSet row,int idColumn,int geometryColumn) throws Exception {
      long id=row.getLong(idColumn);var result=cache.get(id);
      if(result!=null){hits++;return result;}
      misses++;result=wkb.read(row.getBytes(geometryColumn));int vertices=result.getNumPoints();
      while(!cache.isEmpty()&&(coordinates+vertices>1_000_000||cache.size()>=16_384)){
        var iterator=cache.entrySet().iterator();coordinates-=iterator.next().getValue().getNumPoints();iterator.remove();
      }
      if(vertices<=1_000_000){cache.put(id,result);coordinates+=vertices;}return result;
    }
    @Override public void close() throws Exception {try{for(var statement:statements.values())statement.close();}finally{connection.close();}}
  }
}
