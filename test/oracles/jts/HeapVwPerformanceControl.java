import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.JTSVersion;
import org.locationtech.jts.io.WKBWriter;
import org.locationtech.jts.simplify.*;
public class HeapVwPerformanceControl {
 static Geometry input(int n){var points=new Coordinate[n];for(int i=0;i<n;i++)points[i]=new Coordinate(i,0);return new GeometryFactory().createLineString(points);}
 static Geometry original(Geometry g){var s=new VWSimplifier(g);s.setEnsureValid(false);s.setDistanceTolerance(1);return s.getResultGeometry();}
 static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
 public static void main(String[] args)throws Exception{
  var target=Path.of(args[0]);if(Files.exists(target))throw new IllegalArgumentException("fresh report required");var results=new ArrayList<Map<String,Object>>();
  for(int i=0;i<10;i++){original(input(500));RbtHeapVW.simplifyRaw(input(500),1);}
  for(int n:new int[]{10_000,20_000,40_000,1_000_000}){
   var geometry=input(n);byte[] expected=new WKBWriter().write(new GeometryFactory().createLineString(new Coordinate[]{new Coordinate(0,0),new Coordinate(n-1,0)}));
   for(String mode:(n==1_000_000?new String[]{"heap"}:new String[]{"jts","heap"})){
    long cpu=ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime(),start=System.nanoTime();var result=mode.equals("jts")?original(geometry):RbtHeapVW.simplifyRaw(geometry,1);long elapsed=System.nanoTime()-start;cpu=ManagementFactory.getThreadMXBean().getCurrentThreadCpuTime()-cpu;
    byte[] bytes=new WKBWriter().write(result);if(!Arrays.equals(expected,bytes))throw new AssertionError("endpoint geometry differs");
    results.add(Map.of("inputCoordinates",n,"mode",mode,"elapsedNanoseconds",elapsed,"threadCpuNanoseconds",cpu,"outputCoordinates",result.getNumPoints(),"outputWkbSha256",sha(bytes)));
   }
  }
  new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(target.toFile(),Map.of("status","pass","parityAccepted",false,"scope","Synthetic collinear worst-case simplification kernel only, warmed, concurrent primary jobs; not ABT or end-to-end performance.","jtsVersion",JTSVersion.CURRENT_VERSION.toString(),"results",results));
 }
}
