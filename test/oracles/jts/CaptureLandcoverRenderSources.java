import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.*;
import com.onthegomap.planetiler.config.*;
import com.onthegomap.planetiler.reader.*;
import com.onthegomap.planetiler.reader.osm.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import org.locationtech.jts.io.WKBWriter;
import org.releasablebasemaptiles.rbt.*;
import org.releasablebasemaptiles.rbt.geometry.*;

class CaptureLandcoverRenderSources {
 static String sha(Path path)throws Exception {var digest=java.security.MessageDigest.getInstance("SHA-256");try(var stream=Files.newInputStream(path)){byte[] block=new byte[1024*1024];int count;while((count=stream.read(block))!=-1)digest.update(block,0,count);}return HexFormat.of().formatHex(digest.digest());}
 public static void main(String[] args)throws Exception {
  Path work=Path.of(args[0]).toAbsolutePath().normalize();
  Path input=args.length>1?Path.of(args[1]):Path.of("src/test/resources/fixtures/landcover-stockholm-neighborhood.osm.pbf");
  Path artifact=Path.of(RbtProfile.class.getProtectionDomain().getCodeSource().getLocation().toURI());
  if(!Files.isRegularFile(artifact)||Files.size(input)>16*1024*1024)throw new IllegalArgumentException("Run with a frozen profile jar and a bounded local input");
  String beforeInput=sha(input),beforeArtifact=sha(artifact);
  if(!work.startsWith(Path.of("test-output").toAbsolutePath().normalize())||Files.exists(work))throw new IllegalArgumentException("Use fresh generated work");Files.createDirectory(work);
  for(var setting:Map.of("rbt.node_coordinates","imposm","rbt.multipolygon_segments","imposm","rbt.polygon_grid","tippecanoe","rbt.point_grid","tippecanoe","rbt.tiny_polygon_reduction","landcover","rbt.landcover_simplifier","postgis").entrySet())System.setProperty(setting.getKey(),setting.getValue());
  System.setProperty("rbt.geometry_repair_directory",work.resolve("native-repairs").toString());
  System.setProperty("rbt.landcover_union_helper_sha256",sha(Path.of("scripts/landcover-union-worker.py")));
  System.setProperty("rbt.landcover_memory_helper_sha256",sha(Path.of("scripts/lib/native_memory.py")));
  LandcoverSourceRepair.reset();com.onthegomap.planetiler.RbtMultipolygonAudit.configure(Map.of());
  var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm"),"upstream"),Set.of("landcover_polygon","landcover_label"));
  profile.setOutputZoomRange(4,13);profile.enableGeometryJoins(work.resolve("joins.sqlite"),100000,2000000,false,"geos");
  var records=new ArrayList<Map<String,Object>>();long[] bytes={0};
  Consumer<FeatureCollector.Feature> capture=feature->{synchronized(records){
   String wkb=HexFormat.of().formatHex(new WKBWriter(2).write(feature.getGeometry()));bytes[0]+=wkb.length();
   if(records.size()>=10000||bytes[0]>32*1024*1024)throw new IllegalStateException("Capture budget exceeded");
   records.add(Map.of("layer",feature.getLayer(),"minimumZoom",feature.getMinZoom(),"maximumZoom",feature.getMaxZoom(),"attributes",new TreeMap<>(feature.getAttrsAtZoom(feature.getMinZoom())),"worldWkbHex",wkb,"orderingId",Long.toUnsignedString(feature.getId())));
  }};
  var wrapper=new Profile(){
   public void processFeature(SourceFeature source,FeatureCollector collector){profile.processFeature(source,collector);for(var feature:collector)capture.accept(feature);}
   public List<OsmRelationInfo> preprocessOsmRelation(OsmElement.Relation relation){return profile.preprocessOsmRelation(relation);}
   public void finish(String source,FeatureCollector.Factory collectors,Consumer<FeatureCollector.Feature> next){profile.finish(source,collectors,feature->{capture.accept(feature);next.accept(feature);});}
   public List<VectorTile.Feature> postProcessLayerFeatures(String layer,int zoom,List<VectorTile.Feature> features)throws com.onthegomap.planetiler.geo.GeometryException{return profile.postProcessLayerFeatures(layer,zoom,features);}
   public Map<String,List<VectorTile.Feature>> postProcessTileFeatures(com.onthegomap.planetiler.geo.TileCoord tile,Map<String,List<VectorTile.Feature>> layers)throws com.onthegomap.planetiler.geo.GeometryException{return profile.postProcessTileFeatures(tile,layers);}
   public String name(){return profile.name();}public String version(){return profile.version();}public String attribution(){return profile.attribution();}public Map<String,String> extraArchiveMetadata(){return profile.extraArchiveMetadata();}
  };
  var arguments=Arguments.fromArgs("--threads=4","--bounds=world","--minzoom=4","--maxzoom=13","--tmpdir="+work.resolve("planetiler"));
  var planetiler=Planetiler.create(arguments).setProfile(wrapper);profile.setStats(planetiler.stats());
  try{planetiler.addOsmSource("osm",input).setOutput(work.resolve("captured.mbtiles")).run();}
  finally{try{profile.closeLookups();}finally{LandcoverSourceRepair.close();}}
  if(profile.processingFailures()!=0)throw new IllegalStateException("Profile failures");
  if(!sha(input).equals(beforeInput)||!sha(artifact).equals(beforeArtifact))throw new IllegalStateException("Frozen diagnostic input/profile changed");
  new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(work.resolve("sources.json").toFile(),Map.of("scope","diagnostic-profile-wrapper-before-rendering","profileSha256",beforeArtifact,"inputSha256",beforeInput,"sources",records,"dataErrors",planetiler.stats().dataErrors()));
  System.out.println("CAPTURED "+records.size()+" GEOMETRY_HEX_BYTES "+bytes[0]);
 }
}
