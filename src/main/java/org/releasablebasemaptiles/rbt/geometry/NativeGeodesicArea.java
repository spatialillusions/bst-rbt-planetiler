package org.releasablebasemaptiles.rbt.geometry;

import static java.lang.foreign.ValueLayout.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.LineString;
import org.locationtech.jts.geom.Polygon;

/** Small pinned PROJ C binding, used only for optional raw-building source areas. */
public final class NativeGeodesicArea implements AutoCloseable {
  private final Arena libraryArena=Arena.ofShared();
  private final MemorySegment geodesic;
  private final MethodHandle polygonArea;
  private final Path config=Path.of(System.getProperty("rbt.geodesic_config",System.getenv().getOrDefault("RBT_GEODESIC_CONFIG","dist/native/native-geodesic-windows.json")));
  private final Path library,header;
  private final String configSha,librarySha,headerSha;
  public NativeGeodesicArea() throws Exception {
    try {
      if(!System.getProperty("os.name").startsWith("Windows") || !java.util.Set.of("amd64","x86_64").contains(System.getProperty("os.arch")))throw new IllegalArgumentException("Native building area currently requires the pinned Windows x86_64 PROJ environment");
      var pin=new ObjectMapper().readTree(config.toFile());
      if(!pin.path("platform").asText().equals("windows-x86_64")||pin.path("geodGeodesicBytes").asInt()!=408)throw new IllegalArgumentException("Unsupported geodesic ABI pin");
      library=Path.of(pin.path("library").asText()).toAbsolutePath();header=Path.of(pin.path("header").asText()).toAbsolutePath();
      configSha=sha(config);librarySha=pin.path("librarySha256").asText();headerSha=pin.path("headerSha256").asText();
      verifyUnchanged();
      var symbols=SymbolLookup.libraryLookup(library,libraryArena);var linker=Linker.nativeLinker();
      var initialize=linker.downcallHandle(symbols.find("geod_init").orElseThrow(),FunctionDescriptor.ofVoid(ADDRESS,JAVA_DOUBLE,JAVA_DOUBLE));
      polygonArea=linker.downcallHandle(symbols.find("geod_polygonarea").orElseThrow(),FunctionDescriptor.ofVoid(ADDRESS,ADDRESS,ADDRESS,JAVA_INT,ADDRESS,ADDRESS));
      geodesic=libraryArena.allocate(408,8);
      initialize.invokeExact(geodesic,6378137d,1d/298.257223563d);
    } catch(Throwable error) {
      libraryArena.close();
      if(error instanceof Exception exception)throw exception;
      if(error instanceof Error fatal)throw fatal;
      throw new IllegalStateException(error);
    }
  }
  private static String sha(Path path) throws Exception {
    try(var stream=Files.newInputStream(path)){return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(stream.readAllBytes()));}
  }
  public void verifyUnchanged() throws Exception {
    if(!sha(config).equals(configSha)||!sha(library).equals(librarySha)||!sha(header).equals(headerSha))throw new IllegalArgumentException("Pinned native geodesic code/header changed");
  }
  public Map<String,Object> provenance(){return Map.of("mode","proj","platform","windows-x86_64","library",library.toString(),"librarySha256",librarySha,"headerSha256",headerSha,"pinSha256",configSha,"maximumGeometryVertices",2_000_000);}
  public double area(Geometry geometry) {
    if(geometry.getNumPoints()>2_000_000)throw new IllegalArgumentException("Native building area exceeds two-million-vertex budget");
    try(var arena=Arena.ofConfined()) {
      double result=area(geometry,arena);
      if(!Double.isFinite(result))throw new IllegalArgumentException("Native building area is nonfinite");
      return result;
    }
  }
  private double area(Geometry geometry,Arena arena) {
    if(geometry.isEmpty())return 0;
    if(geometry instanceof Polygon polygon) {
      double result=ring(polygon.getExteriorRing(),arena);
      for(int i=0;i<polygon.getNumInteriorRing();i++)result-=ring(polygon.getInteriorRingN(i),arena);
      return result;
    }
    double result=0;
    for(int i=0;i<geometry.getNumGeometries();i++) {
      var child=geometry.getGeometryN(i);
      // DuckDB ST_Area_Spheroid contributes zero for non-polygon parts.
      if(child==geometry)return 0;
      result+=area(child,arena);
    }
    return result;
  }
  private double ring(LineString ring,Arena arena) {
    int count=ring.getNumPoints()-1;
    if(count<3)return 0;
    var latitude=arena.allocate((long)count*8,8);var longitude=arena.allocate((long)count*8,8);var output=arena.allocate(JAVA_DOUBLE);
    var coordinates=ring.getCoordinateSequence();
    for(int i=0;i<count;i++) {
      double x=coordinates.getX(i),y=coordinates.getY(i);
      if(!Double.isFinite(x)||!Double.isFinite(y)||y< -90||y>90)throw new IllegalArgumentException("Invalid WGS84 building coordinate");
      latitude.setAtIndex(JAVA_DOUBLE,i,y);longitude.setAtIndex(JAVA_DOUBLE,i,x);
    }
    try {polygonArea.invokeExact(geodesic,latitude,longitude,count,output,MemorySegment.NULL);}
    catch(Throwable error){throw new IllegalStateException("Native geodesic area invocation failed",error);}
    return Math.abs(output.get(JAVA_DOUBLE,0));
  }
  @Override public void close(){libraryArena.close();}
}
