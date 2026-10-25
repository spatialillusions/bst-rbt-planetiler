package org.releasablebasemaptiles.diagnostics;
import java.util.*;
import java.nio.file.*;
import com.onthegomap.planetiler.*;
import com.onthegomap.planetiler.geo.TileCoord;
import org.releasablebasemaptiles.rbt.*;
import org.locationtech.jts.io.WKTReader;
public class OceanTileTraceSmoke {
 public static void main(String[] args)throws Exception{
  String layer=Arrays.stream(args).filter(a->a.startsWith("--layer=")).map(a->a.substring(8)).findFirst().orElse("ocean_polygon");
  if(!Set.of("ocean_polygon","builtup_polygon").contains(layer))throw new IllegalArgumentException("Unsupported smoke layer");
  var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),new OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of(layer));
  profile.setStats(com.onthegomap.planetiler.stats.Stats.inMemory());
  var tags=Map.<String,Object>of("class",layer.equals("ocean_polygon")?"ocean":"ne");
  var feature=new VectorTile.Feature(layer,1,VectorTile.encodeGeometry(new WKTReader().read("POLYGON((0 0,10 0,10 10,0 10,0 0))"),0),tags);
  var second=new VectorTile.Feature(layer,2,VectorTile.encodeGeometry(new WKTReader().read("POLYGON((5 0,15 0,15 10,5 10,5 0))"),0),tags);
  profile.postProcessTileFeatures(TileCoord.ofXYZ(17,9,5),Map.of(layer,List.of(feature,second)));
  var result=profile.postProcessLayerFeatures(layer,5,new ArrayList<>(List.of(feature,second)));
  if(result.size()!=1||!result.getFirst().geometry().decode().isValid()||Math.abs(result.getFirst().geometry().decode().getArea()-150)>1e-9)throw new IllegalStateException("Smoke did not exercise the overlapping-polygon repair");
  System.out.println("SMOKE "+result.getFirst().id()+" "+Arrays.toString(result.getFirst().geometry().commands())+" "+new TreeMap<>(result.getFirst().tags()));profile.closeLookups();
  if(args.length>0&&args[0].equals("--renderer")) {
   var config=com.onthegomap.planetiler.config.PlanetilerConfig.from(com.onthegomap.planetiler.config.Arguments.of("minzoom",5,"maxzoom",5));
   var stats=com.onthegomap.planetiler.stats.Stats.inMemory();
   var geometry=new org.locationtech.jts.geom.util.AffineTransformation(1d/8192,0,17d/32,0,1d/8192,9d/32).transform(new WKTReader().read("POLYGON((10 10,20 10,20 20,10 20,10 10))"));
   var source=com.onthegomap.planetiler.reader.SimpleFeature.fromWorldGeometry(geometry,1234);
   var collector=new FeatureCollector.Factory(config,stats).get(source);
   var input=collector.polygon("ocean_polygon").setId(0).setZoomRange(5,5).setBufferPixels(0).setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0).setPixelTolerance(0).setPixelToleranceAtMaxZoom(0);
   var rendered=new ArrayList<com.onthegomap.planetiler.render.RenderedFeature>();
   try(var renderer=new com.onthegomap.planetiler.render.FeatureRenderer(config,rendered::add,stats)){renderer.accept(input);}
   if(rendered.size()!=1)throw new IllegalStateException("Source smoke must render exactly one selected tile");
   System.out.println("SOURCE_SMOKE "+rendered.getFirst().tile()+" "+Arrays.toString(rendered.getFirst().vectorTileFeature().geometry().commands()));
  }
 }
}
