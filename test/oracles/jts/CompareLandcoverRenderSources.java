import com.fasterxml.jackson.databind.*;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.*;
import java.util.*;
import org.locationtech.jts.geom.*;
import org.locationtech.jts.io.*;
import org.releasablebasemaptiles.rbt.Values;
import org.releasablebasemaptiles.rbt.geometry.*;

class CompareLandcoverRenderSources {
 static String attrs(Map<String,Object> attrs){var result=new TreeMap<String,Object>();attrs.forEach((key,value)->{if(value!=null)result.put(key,value instanceof Number n?Double.toHexString(n.doubleValue()):value);});return result.toString();}
 public static void main(String[] args)throws Exception {
  if(args.length!=3)throw new IllegalArgumentException("Provide original execution receipt, captured sources JSON and fresh generated output JSON");
  Path original=Path.of(args[0]),capture=Path.of(args[1]),output=Path.of(args[2]).toAbsolutePath().normalize();
  if(Files.size(original)>64*1024*1024||Files.size(capture)>64*1024*1024||Files.exists(output)||!output.startsWith(Path.of("test-output").toAbsolutePath().normalize()))throw new IllegalArgumentException("Diagnostic input/output budget or fresh generated path check failed");
  var json=new ObjectMapper();var nativeData=json.readTree(original.toFile());var captured=json.readTree(capture.toFile());var wkb=new WKBReader();
  if(!nativeData.path("inputSha256").asText().equals(captured.path("inputSha256").asText())||!nativeData.path("privateDatabaseStopped").asBoolean())throw new IllegalArgumentException("Original and captured input/cleanup proofs differ");
  record Actual(JsonNode data,Geometry shape){}
  var byAttrs=new HashMap<String,List<Actual>>();
  for(var row:captured.path("sources")){Map<String,Object> properties=json.convertValue(row.path("attributes"),new com.fasterxml.jackson.core.type.TypeReference<Map<String,Object>>(){});byAttrs.computeIfAbsent(row.path("layer").asText()+attrs(properties),ignored->new ArrayList<>()).add(new Actual(row,wkb.read(WKBReader.hexToBytes(row.path("worldWkbHex").asText()))));}
  var differences=new ArrayList<Map<String,Object>>();int total=0,matched=0,keys=0;
  for(String layer:List.of("landcover_polygon","landcover_label"))for(var row:nativeData.path("cartographicRows").path(layer)) {
   var properties=new TreeMap<String,Object>();for(var field:Map.of("subclass","subclass","leaf_type","leafType","leaf_cycle","leafCycle","intermittent","intermittent","name","name").entrySet())if(row.hasNonNull(field.getValue()))properties.put(field.getKey(),row.path(field.getValue()).asText());
   double area=Float.intBitsToFloat(Integer.parseUnsignedInt(row.path("areaFloat32Hex").asText(),16));
   properties.put("area",layer.endsWith("label")?area:Values.tileInteger(area));properties.put("z_level",row.path("zoom").asInt());
   Geometry expected=GeoUtils.latLonToWorldCoords(wkb.read(WKBReader.hexToBytes(row.path("ewkbHex").asText())));var choices=byAttrs.getOrDefault(layer+attrs(properties),List.of());total++;
   Actual found=null;for(var choice:choices)if(expected.norm().equalsExact(choice.shape.norm(),1e-12)){found=choice;break;}
   if(found==null){differences.add(Map.of("reason","no-source-match","layer",layer,"properties",properties,"nativePoints",expected.getNumPoints(),"candidatePointCounts",choices.stream().map(a->a.shape.getNumPoints()).toList()));continue;}
   matched++;long key=layer.endsWith("label")?TippecanoePointGrid.orderingId(expected):TippecanoePolygonImport.orderingId(expected);
   boolean same=Long.toUnsignedString(key).equals(found.data.path("orderingId").asText());if(same)keys++;
   if(!same){var difference=new LinkedHashMap<String,Object>();difference.put("reason","import-key");difference.put("layer",layer);difference.put("properties",properties);difference.put("nativeReprojectedKey",Long.toUnsignedString(key));difference.put("candidateKey",found.data.path("orderingId").asText());difference.put("nativeWorldWkbHex",HexFormat.of().formatHex(new WKBWriter().write(expected)));difference.put("candidateWorldWkbHex",found.data.path("worldWkbHex").asText());differences.add(difference);}
  }
  json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(),Map.of("scope","diagnostic-source-geometry-and-java-import-key","worldCoordinateTolerance",1e-12,"total",total,"matched",matched,"matchingKeys",keys,"differences",differences));
  System.out.println("TOTAL "+total+" GEOMETRIES "+matched+" KEYS "+keys);for(var row:differences)System.out.println(json.writeValueAsString(row.entrySet().stream().filter(e->!e.getKey().endsWith("WkbHex")).collect(java.util.stream.Collectors.toMap(Map.Entry::getKey,Map.Entry::getValue))));
 }
}
