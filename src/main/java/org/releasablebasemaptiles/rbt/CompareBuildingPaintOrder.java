package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.VectorTile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.io.WKBWriter;

/** Diagnostic for current locked styles: can reordered different-colour buildings touch? */
public final class CompareBuildingPaintOrder {
  private CompareBuildingPaintOrder() {}
  private static final ObjectMapper JSON=new ObjectMapper();
  private static final java.util.Set<String> FIELDS=java.util.Set.of("area","height","subtype","class","has_parts");
  private record Indexed(int reference,int candidate,int paint,Geometry geometry) {}
  private static int paint(VectorTile.Feature f) {
    if(!FIELDS.containsAll(f.tags().keySet()))throw new IllegalArgumentException("Paint audit does not support extra building fields/labels: "+f.tags().keySet());
    if("building:part".equals(f.tags().get("class")))return -1;
    return switch(String.valueOf(f.tags().get("subtype"))){case "education"->1;case "medical"->2;default->0;};
  }
  private static Geometry geometry(VectorTile.Feature f) throws Exception {
    var g=f.geometry().decode();if(g.getDimension()!=2||!g.isValid())throw new IllegalArgumentException("Paint audit requires valid building polygons");return g;
  }
  private static String key(VectorTile.Feature f,Geometry g) throws Exception {
    var digest=MessageDigest.getInstance("SHA-256");digest.update(new WKBWriter().write(g.norm()));digest.update(JSON.writeValueAsBytes(new java.util.TreeMap<>(f.tags())));
    return f.id()+":"+HexFormat.of().formatHex(digest.digest());
  }
  public static Map<String,Object> inspect(List<VectorTile.Feature> left,List<VectorTile.Feature> right) throws Exception {
    if(left.size()!=right.size())throw new IllegalArgumentException("Different building counts; resolve semantic differences first");
    var positions=new HashMap<String,ArrayDeque<Integer>>();
    long rightVertices=0;
    for(int i=0;i<right.size();i++) {var shape=geometry(right.get(i));rightVertices+=shape.getNumPoints();if(rightVertices>2_000_000)throw new IllegalArgumentException("Paint audit exceeds per-tile two-million-vertex budget");positions.computeIfAbsent(key(right.get(i),shape),ignored->new ArrayDeque<>()).add(i);}
    var indexed=new ArrayList<Indexed>();var tree=new STRtree();long vertices=0;
    for(int i=0;i<left.size();i++) {
      var f=left.get(i);var shape=geometry(f);vertices+=shape.getNumPoints();
      if(vertices>2_000_000)throw new IllegalArgumentException("Paint audit exceeds per-tile two-million-vertex budget");
      var queue=positions.get(key(f,shape));if(queue==null||queue.isEmpty())throw new IllegalArgumentException("Different building attributes/paths; resolve semantic differences first");
      var row=new Indexed(i,queue.removeFirst(),paint(f),shape);indexed.add(row);tree.insert(shape.getEnvelopeInternal(),row);
    }
    tree.build();long moved=0,contacts=0;var examples=new ArrayList<Map<String,Object>>();var tested=new HashSet<Long>();
    for(var a:indexed) {
      if(a.reference==a.candidate||a.paint<0)continue;moved++;
      for(Object item:tree.query(a.geometry.getEnvelopeInternal())) {
        var b=(Indexed)item;if(b.paint<0||a.paint==b.paint||a.reference==b.reference)continue;
        if(Integer.compare(a.reference,b.reference)==Integer.compare(a.candidate,b.candidate))continue;
        long pair=((long)Math.min(a.reference,b.reference)<<32)|(Math.max(a.reference,b.reference)&0xffffffffL);
        if(!tested.add(pair)||!a.geometry.intersects(b.geometry))continue;
        contacts++;
        if(examples.size()<20)examples.add(Map.of("referencePositions",List.of(a.reference,b.reference),"candidatePositions",List.of(a.candidate,b.candidate),"paintGroups",List.of(a.paint,b.paint),"boundsA",BuildingShardPlan.coordinates(a.geometry.getEnvelopeInternal()),"boundsB",BuildingShardPlan.coordinates(b.geometry.getEnvelopeInternal())));
      }
    }
    return Map.of("features",left.size(),"movedVisibleFeatures",moved,"invertedDifferentPaintContacts",contacts,"examples",examples);
  }
  private static List<VectorTile.Feature> decode(byte[] bytes) throws Exception {
    if(bytes.length>=2&&(bytes[0]&255)==31&&(bytes[1]&255)==139)try(var gzip=new java.util.zip.GZIPInputStream(new java.io.ByteArrayInputStream(bytes))){bytes=gzip.readAllBytes();}
    return VectorTile.decode(bytes).stream().filter(f->f.layer().equals("building_polygon")).toList();
  }
  private static String sha(Path path) throws Exception {
    try(var input=Files.newInputStream(path)){var digest=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[1024*1024];int n;while((n=input.read(buffer))>=0)digest.update(buffer,0,n);return HexFormat.of().formatHex(digest.digest());}
  }
  public static void main(String[] args) throws Exception {
    if(args.length!=3)throw new IllegalArgumentException("Usage: CompareBuildingPaintOrder REFERENCE.mbtiles CANDIDATE.mbtiles REPORT.json");
    Path reference=Path.of(args[0]),candidate=Path.of(args[1]),output=Path.of(args[2]).toAbsolutePath().normalize(),root=Path.of("test-output").toAbsolutePath().normalize();
    if(!output.startsWith(root))throw new IllegalArgumentException("Report must be under test-output");Files.createDirectories(output.getParent());
    if(!output.getParent().toRealPath().startsWith(root.toRealPath())||Files.exists(output))throw new IllegalArgumentException("Choose a fresh generated report path");
    Path lock=Path.of("config/building-paint-order-style-lock.json");var pins=JSON.readTree(lock.toFile());
    for(var fields=pins.path("styles").fields();fields.hasNext();) {var style=fields.next();if(!sha(Path.of("test-data/tileserver-gl/styles",style.getKey(),"style.json")).equals(style.getValue().asText()))throw new IllegalArgumentException("Building style changed; reevaluate paint groups: "+style.getKey());}
    long leftSize=Files.size(reference),rightSize=Files.size(candidate),leftTime=Files.getLastModifiedTime(reference).toMillis(),rightTime=Files.getLastModifiedTime(candidate).toMillis();
    var properties=new java.util.Properties();properties.setProperty("open_mode","1");long tiles=0,different=0,contacts=0,features=0;var examples=new ArrayList<Map<String,Object>>();
    try(var left=java.sql.DriverManager.getConnection("jdbc:sqlite:"+reference.toAbsolutePath(),properties);var right=java.sql.DriverManager.getConnection("jdbc:sqlite:"+candidate.toAbsolutePath(),properties);var sql=left.createStatement();var rows=sql.executeQuery("SELECT zoom_level,tile_column,tile_row,tile_data FROM tiles ORDER BY zoom_level,tile_column,tile_row");var query=right.prepareStatement("SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=?")) {
      try(var count=right.createStatement();var r=count.executeQuery("SELECT count(*) FROM tiles")){if(!r.next())throw new IllegalArgumentException("Missing candidate tile count");features=r.getLong(1);}
      while(rows.next()) {
        int z=rows.getInt(1),x=rows.getInt(2),t=rows.getInt(3);tiles++;query.setInt(1,z);query.setInt(2,x);query.setInt(3,t);
        byte[] a=rows.getBytes(4),b;try(var r=query.executeQuery()){if(!r.next())throw new IllegalArgumentException("Candidate tile missing");b=r.getBytes(1);}
        if(java.util.Arrays.equals(a,b))continue;different++;
        var result=inspect(decode(a),decode(b));contacts+=((Number)result.get("invertedDifferentPaintContacts")).longValue();
        if(((Number)result.get("invertedDifferentPaintContacts")).longValue()>0 && examples.size()<20)examples.add(Map.of("xyz",List.of(z,x,(1<<z)-t-1),"audit",result));
      }
      if(tiles!=features)throw new IllegalArgumentException("Different archive tile sets");
    }
    if(Files.size(reference)!=leftSize||Files.size(candidate)!=rightSize||Files.getLastModifiedTime(reference).toMillis()!=leftTime||Files.getLastModifiedTime(candidate).toMillis()!=rightTime)throw new IllegalArgumentException("Archive changed during paint audit");
    var report=new LinkedHashMap<String,Object>();report.put("parityAccepted",false);report.put("tiles",tiles);report.put("differentTileBytes",different);report.put("invertedDifferentPaintContacts",contacts);report.put("examples",examples);report.put("referenceSha256",sha(reference));report.put("candidateSha256",sha(candidate));report.put("styleLockSha256",sha(lock));report.put("limitations",List.of("Diagnostic for the locked five styles and known building fields; not a raster or reference-equivalence proof.","Counts touching as well as overlapping polygons conservatively; same-paint antialias/triangle raster differences still require renders.","Building label names are absent from the layer contract; new fields or style changes reject this audit."));
    JSON.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);System.out.println("Paint order audit: "+contacts+" different-paint contacts in "+different+" changed tiles");
  }
}
