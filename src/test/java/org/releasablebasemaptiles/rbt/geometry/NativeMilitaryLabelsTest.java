package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.geo.TileCoord;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.render.FeatureRenderer;
import com.onthegomap.planetiler.stats.Stats;
import java.nio.file.Path;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;

class NativeMilitaryLabelsTest {
  @Test void actualFeatureGroupFloatWideningIsReversedBeforeFinalMilitaryEncoding() throws Exception {
    withMode(()->{
      var row=java.util.stream.StreamSupport.stream(new ObjectMapper().readTree(FIXTURE.toFile()).path("points").spliterator(),false).filter(p->p.path("name").asText().equals("NG Volkstone")).findFirst().orElseThrow();
      var p=row.path("point4326");var world=GeoUtils.latLonToWorldCoords(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(p.get(0).asDouble(),p.get(1).asDouble())));var tile=TileCoord.ofXYZ(2283,3117,13);
      var pixel=GeoUtils.JTS_FACTORY.createPoint(new Coordinate((world.getCoordinate().x*8192-tile.x())*256,(world.getCoordinate().y*8192-tile.y())*256));
      var tags=new LinkedHashMap<String,Object>(NativeMilitaryLabels.metadata(world,row.path("preparedSourceFid").asLong()));tags.put("area",NativeMilitaryLabels.area(row.path("area").asDouble()));tags.put("sitename",row.path("name").asText());
      assertInstanceOf(Float.class,tags.get("area"));
      var profile=new com.onthegomap.planetiler.Profile() {
        @Override public void processFeature(com.onthegomap.planetiler.reader.SourceFeature input,FeatureCollector collector) {}
        @Override public Map<String,List<VectorTile.Feature>> postProcessTileFeatures(TileCoord coordinate,Map<String,List<VectorTile.Feature>> layers) {
          assertInstanceOf(Double.class,layers.get(LAYER).getFirst().tags().get("area"),"Actual pinned MessagePack decoder must reproduce the diagnosed widening");
          return Map.of(LAYER,NativeMilitaryLabels.sortAndFilter(layers.get(LAYER),coordinate));
        }
      };
      var config=PlanetilerConfig.from(Arguments.of("minzoom",13,"maxzoom",13));var stats=Stats.inMemory();
      var group=com.onthegomap.planetiler.collection.FeatureGroup.newInMemoryFeatureGroup(com.onthegomap.planetiler.geo.TileOrder.TMS,profile,config,stats);
      try(var encoder=group.newRenderedFeatureEncoder();var writer=group.writerForThread()) {
        var geometry=VectorTile.encodeGeometry(TippecanoePointGrid.tileGeometry(pixel,13),2);
        writer.accept(encoder.apply(new com.onthegomap.planetiler.render.RenderedFeature(tile,new VectorTile.Feature(LAYER,TippecanoePointGrid.orderingId(world),geometry,tags),0,Optional.empty())));
      }
      var output=group.iterator().next().getVectorTile().toProto().getLayers(0);
      assertTrue(output.getValuesList().stream().anyMatch(v->v.hasFloatValue()&&v.getFloatValue()==row.path("area").asDouble()));
      assertTrue(output.getValuesList().stream().noneMatch(v->v.hasDoubleValue()));
      assertEquals(Set.of("area","sitename"),Set.copyOf(output.getKeysList()));
    });
  }
  @Test void actualFinishHookAppendsSourcelessGuantanamoAndStripsItsTransportFields() throws Exception {
    withMode(()->{
      for(String order:List.of("tippecanoe","planetiler")) {
      var profile=new org.releasablebasemaptiles.rbt.RbtProfile(new org.releasablebasemaptiles.rbt.LayerContract(Path.of("config/layer-contract.json")),new org.releasablebasemaptiles.rbt.OsmMappings(Path.of("vendor/rbt-schema/import/osm")),Set.of(LAYER));
      profile.setPointOrder(order);profile.setLineOrder("planetiler");
      var config=PlanetilerConfig.from(Arguments.of("minzoom",9,"maxzoom",13));var stats=Stats.inMemory();var captured=new ArrayList<FeatureCollector.Feature>();
      profile.finish("disdi",new FeatureCollector.Factory(config,stats),captured::add);assertEquals(1,captured.size());
      var row=java.util.stream.StreamSupport.stream(new ObjectMapper().readTree(FIXTURE.toFile()).path("points").spliterator(),false).filter(p->p.path("name").asText().equals("US Naval Base Guantanamo Bay")).findFirst().orElseThrow();
      assertEquals(row.path("area").asLong(),captured.getFirst().getAttrsAtZoom(10).get("area"));
      assertTrue(captured.getFirst().getAttrsAtZoom(10).containsValue(Long.MAX_VALUE));
      var rendered=new ArrayList<com.onthegomap.planetiler.render.RenderedFeature>();
      try(var renderer=new FeatureRenderer(config,r->{if(r.tile().z()==10)rendered.add(r);},stats)){renderer.accept(captured.getFirst());}
      assertFalse(rendered.isEmpty());
      for(var r:rendered) {
        var result=profile.postProcessTileFeatures(r.tile(),Map.of(LAYER,List.of(r.vectorTileFeature()))).get(LAYER);
        assertEquals(1,result.size());assertEquals(Set.of("area","sitename"),result.getFirst().tags().keySet());assertEquals(0,result.getFirst().id());
        var values=new VectorTile().addLayerFeatures(LAYER,result).toProto().getLayers(0).getValuesList();assertTrue(values.stream().anyMatch(v->v.hasIntValue()&&v.getIntValue()==row.path("area").asLong()));
      }
      }
    });
  }
  private static final String LAYER="us_military_installations_label";
  private static final Path FIXTURE=Path.of("src/test/resources/fixtures/military-labels-original.json");
  private static void withMode(Checked action) throws Exception {
    var saved=new HashMap<String,String>();for(var key:List.of("rbt.military_labels","rbt.point_grid"))saved.put(key,System.getProperty(key));
    try {System.setProperty("rbt.military_labels","tippecanoe");System.setProperty("rbt.point_grid","tippecanoe");action.run();}
    finally {saved.forEach((key,value)->{if(value==null)System.clearProperty(key);else System.setProperty(key,value);});}
  }
  private interface Checked {void run() throws Exception;}

  @Test void sourceRealAreasChooseExactlyTheOriginalLosslessCarrier() throws Exception {
    var fixture=new ObjectMapper().readTree(FIXTURE.toFile());
    for(var row:fixture.path("points")) {
      double area=row.path("area").asDouble();var number=NativeMilitaryLabels.area(area);
      assertEquals(area,number.doubleValue());if(area==Math.rint(area))assertInstanceOf(Long.class,number);else assertInstanceOf(Float.class,number);
    }
    assertThrows(IllegalArgumentException.class,()->NativeMilitaryLabels.area(Double.NaN));
    assertThrows(IllegalArgumentException.class,()->NativeMilitaryLabels.area(-1));
    assertThrows(IllegalArgumentException.class,()->NativeMilitaryLabels.area(Double.POSITIVE_INFINITY));
  }
  @Test void originalIntegerAndFloatWireFieldsAreScopedToTheSelectedLayerAndMode() throws Exception {
    withMode(()->{
      var geometry=VectorTile.encodeGeometry(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(1,1)));
      var features=List.of(new VectorTile.Feature(LAYER,0,geometry,Map.of("area",NativeMilitaryLabels.area(57265044))),new VectorTile.Feature(LAYER,0,geometry,Map.of("area",NativeMilitaryLabels.area(3427530.25))));
      var values=new VectorTile().addLayerFeatures(LAYER,features).toProto().getLayers(0).getValuesList();
      assertTrue(values.stream().anyMatch(v->v.hasIntValue()&&v.getIntValue()==57265044));
      assertTrue(values.stream().anyMatch(v->v.hasFloatValue()&&v.getFloatValue()==3427530.25f));
      assertFalse(values.stream().anyMatch(v->v.hasSintValue()||v.hasDoubleValue()));
      var ordinary=new VectorTile().addLayerFeatures("landcover_label",List.of(new VectorTile.Feature("landcover_label",0,geometry,Map.of("area",57265044L)))).toProto().getLayers(0).getValues(0);
      assertTrue(ordinary.hasSintValue());System.setProperty("rbt.military_labels","planetiler");
      assertTrue(new VectorTile().addLayerFeatures(LAYER,List.of(features.getFirst())).toProto().getLayers(0).getValues(0).hasSintValue());
    });
  }
  @Test void actualJimCreekPointIsExcludedBeforeItsOutsideCoordinateRoundsOntoTheBuffer() throws Exception {
    withMode(()->{
      var fixture=new ObjectMapper().readTree(FIXTURE.toFile());var row=java.util.stream.StreamSupport.stream(fixture.path("points").spliterator(),false).filter(r->r.path("name").asText().equals("Jim Creek")).findFirst().orElseThrow();
      var p=row.path("point4326");var source=SimpleFeature.fromLatLonGeometry(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(p.get(0).asDouble(),p.get(1).asDouble())));
      var config=PlanetilerConfig.from(Arguments.of("minzoom",13,"maxzoom",13));var stats=Stats.inMemory();var collector=new FeatureCollector.Factory(config,stats).get(source);
      var feature=collector.point(LAYER).setZoomRange(13,13).setBufferPixels(5).setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0);
      NativeMilitaryLabels.metadata(feature.getGeometry()).forEach(feature::setAttr);feature.setAttr("sitename","Jim Creek");
      var tile=TileCoord.ofXYZ(1321,2841,13);var emitted=new ArrayList<VectorTile.Feature>();
      try(var renderer=new FeatureRenderer(config,r->{if(r.tile().equals(tile))emitted.add(r.vectorTileFeature());},stats)){renderer.accept(feature);}
      assertEquals(1,emitted.size(),"The fixture must exercise the SDK's rounded-buffer inclusion");
      assertEquals(-5,emitted.getFirst().geometry().decode().getCoordinate().y);
      assertTrue(NativeMilitaryLabels.filter(emitted,tile).isEmpty());
      var original=VectorTile.decode(Base64.getDecoder().decode(fixture.path("tiles").get(0).path("originalUncompressedTileBase64").asText()));
      assertTrue(original.stream().noneMatch(f->f.layer().equals(LAYER)&&"Jim Creek".equals(f.tags().get("sitename"))));
    });
  }
  @Test void exactOriginalBoundaryIsInclusiveAndAllPrivateMetadataIsRemoved() throws Exception {
    withMode(()->{
      var tile=TileCoord.ofXYZ(1321,2841,13);double width=1L<<19;
      var world=GeoUtils.JTS_FACTORY.createPoint(new Coordinate((1321*width+100)/0x1.0p32,(2841*width-10240)/0x1.0p32));
      var tags=new LinkedHashMap<String,Object>(NativeMilitaryLabels.metadata(world));tags.put("sitename","boundary");
      var geometry=VectorTile.encodeGeometry(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(0,-5)),2);
      var result=NativeMilitaryLabels.filter(List.of(new VectorTile.Feature(LAYER,123,geometry,tags)),tile);
      assertEquals(1,result.size());assertEquals(Map.of("sitename","boundary"),result.getFirst().tags());assertEquals(123,result.getFirst().id());
      assertEquals(4,tags.size(),"Input metadata must not be mutated");
      assertThrows(IllegalArgumentException.class,()->NativeMilitaryLabels.filter(result,tile));
    });
  }
  @Test void actualCoincidentImportKeysKeepOriginalSourceOrderInsteadOfAttributeOrder() throws Exception {
    withMode(()->{
      var fixture=new ObjectMapper().readTree(FIXTURE.toFile());var features=new ArrayList<VectorTile.Feature>();
      for(var row:fixture.path("points"))if(Set.of("Volk ANGB","Hardwood Range").contains(row.path("name").asText())) {
        var p=row.path("point4326");var world=GeoUtils.latLonToWorldCoords(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(p.get(0).asDouble(),p.get(1).asDouble())));
        var tags=new LinkedHashMap<String,Object>(NativeMilitaryLabels.metadata(world,row.path("preparedSourceFid").asLong()));tags.put("sitename",row.path("name").asText());tags.put("area",NativeMilitaryLabels.area(row.path("area").asDouble()));
        features.add(new VectorTile.Feature(LAYER,TippecanoePointGrid.orderingId(world),VectorTile.encodeGeometry(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(1,1)),2),tags));
      }
      assertEquals(2,features.size());assertEquals(features.getFirst().id(),features.getLast().id());
      var result=NativeMilitaryLabels.sortAndFilter(features.reversed(),TileCoord.ofXYZ(2046,2971,13));
      var original=VectorTile.decode(Base64.getDecoder().decode(fixture.path("tiles").get(1).path("originalUncompressedTileBase64").asText())).stream().filter(f->f.layer().equals(LAYER)).map(f->f.tags().get("sitename")).toList();
      assertEquals(List.of("Volk ANGB","Hardwood Range"),original);assertEquals(original,result.stream().map(f->f.tags().get("sitename")).toList());
      assertTrue(result.stream().allMatch(f->f.id()==0&&f.tags().size()==2));
    });
  }
}
