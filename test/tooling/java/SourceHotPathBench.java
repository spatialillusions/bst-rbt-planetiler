import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.RbtNodeCoordinates;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import org.locationtech.jts.geom.*;
import org.releasablebasemaptiles.rbt.geometry.SpatialStore;
import org.releasablebasemaptiles.rbt.geometry.DamDependencyIndex;

/** Bounded hot-path controls. Full-profile regional acceptance is a separate gate. */
public class SourceHotPathBench {
  static final ObjectMapper JSON=new ObjectMapper();
  public static void main(String[] args) throws Exception {
    Path output=Path.of(args[0]);String operation=args[1];int count=Integer.parseInt(args[2]);
    System.setProperty("rbt.node_coordinates","imposm");
    AutoCloseable mode=()->{};boolean bound=false;
    try { mode=(AutoCloseable)RbtNodeCoordinates.class.getMethod("bind",String.class).invoke(null,"imposm");bound=true; }
    catch(NoSuchMethodException expected) {} // Frozen production control has property lookup per vertex.
    var report=new LinkedHashMap<String,Object>();report.put("operation",operation);report.put("count",count);report.put("boundMode",bound);
    try(var binding=mode) {
      if(operation.equals("coordinates")) {
        long[] nodes=new long[65536];for(int i=0;i<nodes.length;i++)nodes[i]=RbtNodeCoordinates.encode(10+(i%1000)*.01,55+(i%1400)*.01);
        try(var pool=Executors.newFixedThreadPool(2)) {
          var trials=new ArrayList<Map<String,Object>>();
          for(int trial=0;trial<5;trial++) {
            long started=System.nanoTime();var futures=new ArrayList<Future<Long>>();
            for(int worker=0;worker<2;worker++)futures.add(pool.submit(()->{
              long digest=0;
              for(int i=0;i<count;i++) {long n=nodes[i&(nodes.length-1)];digest=Long.rotateLeft(digest,1)^Double.doubleToLongBits(GeoUtils.decodeWorldX(n))^Double.doubleToLongBits(GeoUtils.decodeWorldY(n));}
              return digest;
            }));
            long a=futures.get(0).get(),b=futures.get(1).get();if(a!=b)throw new AssertionError("Thread decoder mismatch");
            trials.add(Map.of("seconds",(System.nanoTime()-started)/1e9,"digest",Long.toUnsignedString(a)));
          }
          report.put("trials",trials);
        }
      } else if(operation.equals("store")) {
        var factory=new GeometryFactory();Coordinate[] coords=new Coordinate[17];
        for(int i=0;i<16;i++)coords[i]=new Coordinate(18+Math.cos(i*Math.PI/8)*.001,59+Math.sin(i*Math.PI/8)*.001);coords[16]=new Coordinate(coords[0]);
        var shape=factory.createPolygon(coords);var attrs=new TreeMap<String,Object>();attrs.put("name","source-store-control");attrs.put("area",5292.174f);attrs.put("class","water");
        Path database=output.resolveSibling("store.sqlite");long start=System.nanoTime();double ingestion;
        try(var store=new SpatialStore(database)) {
          for(int i=0;i<count;i++)store.add("water",i,attrs,shape);
          ingestion=(System.nanoTime()-start)/1e9;
          var connection=store.connection();long records,indices;String digest;
          var hash=java.security.MessageDigest.getInstance("SHA-256");
          try(var sql=connection.createStatement();var rows=sql.executeQuery("SELECT f.source_id,f.attrs,f.geom,b.xmin,b.xmax,b.ymin,b.ymax FROM features f JOIN bounds b USING(fid) ORDER BY f.source_id")) {
            records=0;
            while(rows.next()) {
              records++;hash.update(Long.toString(rows.getLong(1)).getBytes(java.nio.charset.StandardCharsets.UTF_8));hash.update(rows.getString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));hash.update(rows.getBytes(3));
              for(int i=4;i<=7;i++)hash.update(Double.toHexString(rows.getDouble(i)).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
          }
          try(var sql=connection.createStatement();var rows=sql.executeQuery("SELECT count(*) FROM bounds")){rows.next();indices=rows.getLong(1);}
          if(records!=count||indices!=count)throw new AssertionError("Source/index conservation failed");
          report.put("records",records);report.put("digest",HexFormat.of().formatHex(hash.digest()));report.put("ingestionSeconds",ingestion);
        }
        report.put("totalIncludingIndexReadAndCloseSeconds",(System.nanoTime()-start)/1e9);report.put("databaseBytes",java.nio.file.Files.size(database));
      } else if(operation.equals("dam")) {
        Path index=Path.of(args[3]);
        @SuppressWarnings("unchecked") Map<String,String> identity=JSON.convertValue(JSON.readTree(Path.of(index+".source.json").toFile()).path("identity"),Map.class);
        var points=new ArrayList<Geometry>();var factory=new GeometryFactory();
        try(var db=java.sql.DriverManager.getConnection("jdbc:sqlite:"+index.toUri()+"?mode=ro");var sql=db.createStatement();var rows=sql.executeQuery("SELECT xmin,xmax,ymin,ymax FROM bounds ORDER BY id LIMIT 1024")) {
          while(rows.next())points.add(factory.createPoint(new Coordinate((rows.getDouble(1)+rows.getDouble(2))/2,(rows.getDouble(3)+rows.getDouble(4))/2)));
        }
        if(points.isEmpty())throw new AssertionError("No real dam-envelope test points");
        try(var context=DamDependencyIndex.open(index,identity);var pool=Executors.newFixedThreadPool(2)) {
          var trials=new ArrayList<Map<String,Object>>();
          for(int trial=0;trial<3;trial++) {
            long started=System.nanoTime();var futures=new ArrayList<Future<Long>>();
            for(int worker=0;worker<2;worker++)futures.add(pool.submit(()->{
              long digest=0;
              for(int i=0;i<count;i++)digest=Long.rotateLeft(digest,1)^(context.mightAffect((i&1)==0?"water":"road",points.get(i%points.size()))?1:0);
              return digest;
            }));
            long a=futures.get(0).get(),b=futures.get(1).get();if(a!=b)throw new AssertionError("Dam predicate thread mismatch");
            trials.add(Map.of("seconds",(System.nanoTime()-started)/1e9,"digest",Long.toUnsignedString(a)));
          }
          report.put("trials",trials);report.put("diagnostics",context.diagnostics());
        }
      } else throw new IllegalArgumentException(operation);
    }
    JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);
  }
}
