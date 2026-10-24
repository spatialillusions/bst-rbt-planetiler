package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.io.WKTReader;
import org.releasablebasemaptiles.rbt.layers.AirportRules;
import org.releasablebasemaptiles.rbt.sources.AirportData;

class ParallelDeferredJoinsTest {
 @TempDir Path temporary;
 private final WKTReader reader=new WKTReader();
 private long nextId;
 private SimpleFeature feature(String geometry,Map<String,Object> tags) throws Exception {
  return SimpleFeature.create(reader.read(geometry),tags,"osm","",++nextId);
 }
 private List<SimpleFeature> inputs() throws Exception {
  var rows=new ArrayList<SimpleFeature>();
  for(int i=0;i<24;i++){
   double x=-30+i;String polygon="POLYGON(("+x+" 10,"+(x+.01)+" 10,"+(x+.01)+" 10.01,"+x+" 10.01,"+x+" 10))";
   rows.add(feature(polygon,Map.of("landuse","cemetery","name","Global shared name")));
   rows.add(feature(polygon,Map.of("landuse","port","name","Port "+i)));
   rows.add(feature(polygon,Map.of("landuse","port","name","Duplicate "+i)));
   rows.add(feature(polygon,Map.of("place","island","name","Island "+i)));
   rows.add(feature("POINT("+(x+.005)+" 10.005)",Map.of("place","island","name","Different local name")));
   rows.add(feature("POINT("+(x+.005)+" 10.005)",Map.of("place","island","name","Different","name:en","Unique "+i)));
   rows.add(feature(polygon,Map.of("aeroway","aerodrome","icao","AIR"+i)));
   rows.add(feature("LINESTRING("+x+" 10.005,"+(x+.01)+" 10.005)",Map.of("aeroway","runway","surface","asphalt")));
  }
  // Cross the ordered 512-row materialization barrier and retain each dependency phase.
  for(int i=0;i<530;i++){
   double x=10+i*.01;
   rows.add(feature("POLYGON(("+x+" 20,"+(x+.001)+" 20,"+(x+.001)+" 20.0001,"+x+" 20.0001,"+x+" 20))",Map.of("waterway","dam","name","Dam "+i)));
   rows.add(feature("LINESTRING("+x+" 20.00005,"+(x+.001)+" 20.00005)",Map.of("highway","service","surface","asphalt")));
   rows.add(feature("LINESTRING("+x+" 20.00005,"+(x+.001)+" 20.00005)",Map.of("waterway","dam","name","Area echo "+i)));
  }
  return rows;
 }
 private record Run(List<FeatureCollector.Feature> features,Map<String,Object> diagnostics){}
 private Run run(int threads,List<SimpleFeature> inputs,AirportData airports) throws Exception {
  var layers=Set.of("cemetery_polygon","cemetery_label","port_polygon","port_label","place_labels","airport_label","heliport_point","dam_polygon","dam_line","dam_label");
  var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),layers);
  profile.enableGeometryJoins(temporary.resolve("joins-"+threads+".sqlite"),100_000,100_000,false,"jts",threads,threads);
  profile.setAirportData(airports,new AirportRules(Path.of("config/runway-surfaces.json")),100_000);
  var factory=new FeatureCollector.Factory(PlanetilerConfig.defaults(),Stats.inMemory());var output=new ArrayList<FeatureCollector.Feature>();
  for(var input:inputs){var features=factory.get(input);profile.processFeature(input,features);features.forEach(output::add);}
  profile.finish("osm",factory,output::add);assertEquals(0,profile.processingFailures());return new Run(output,profile.deferredDiagnostics());
 }
 @Test void everyOrderedFeatureMatchesAcrossWorkerCountsIncludingDamCommitWindows() throws Exception {
  var csv=new StringBuilder("id,ident,type,name,latitude_deg,longitude_deg,elevation_ft,gps_code,iata_code,local_code\n");
  for(int i=0;i<24;i++)csv.append(i+",A"+i+",small_airport,Airport "+i+",10.005,"+(-30+i+.005)+",50,AIR"+i+",,\n");
  var file=temporary.resolve("airports.csv");Files.writeString(file,csv);var airports=AirportData.load(file,null);var inputs=inputs();
  var serial=run(1,inputs,airports);var parallel=run(4,inputs,airports);
  assertEquals(serial.features.size(),parallel.features.size());assertTrue(serial.features.size()>1200);
  for(int i=0;i<serial.features.size();i++){
   var expected=serial.features.get(i);var actual=parallel.features.get(i);
   assertEquals(expected.getLayer(),actual.getLayer(),"layer "+i);assertEquals(expected.getGeometry(),actual.getGeometry(),"geometry "+i);
   assertEquals(expected.getMinZoom(),actual.getMinZoom());assertEquals(expected.getMaxZoom(),actual.getMaxZoom());
   for(int z=0;z<=13;z++)assertEquals(expected.getAttrsAtZoom(z),actual.getAttrsAtZoom(z),"attributes "+i+" z"+z);
  }
  for(String stage:List.of("cemeteries","ports","islands")){
   var workers=(Map<?,?>)((Map<?,?>)parallel.diagnostics.get(stage)).get("workers");
   assertTrue(((Number)workers.get("peakActiveWorkers")).intValue()>1,stage);assertEquals(workers.get("submitted"),workers.get("completed"));
  }
  var dams=(Map<?,?>)parallel.diagnostics.get("dams");assertEquals(530L,dams.get("polygonRows"));assertEquals(530L,dams.get("suppressedAreaEchoes"));
  assertEquals(530L,dams.get("labelRows"));assertEquals(24L,((Map<?,?>)parallel.diagnostics.get("airports")).get("osmMatchTuples"));
 }
}
