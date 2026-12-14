package org.releasablebasemaptiles.rbt.geometry;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeoUtils;
import com.onthegomap.planetiler.reader.SimpleFeature;
import com.onthegomap.planetiler.render.FeatureRenderer;
import com.onthegomap.planetiler.render.RenderedFeature;
import com.onthegomap.planetiler.stats.Stats;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Geometry;

class CemeteryTinyPolygonsTest {
  @Test void oversizedReducedFeatureRetainsCoverageAndAttributes() throws Exception {
    int zoom = 9;
    var geometry = new org.locationtech.jts.io.WKTReader().read(
      "POLYGON ((1 1,13 1,13 13,1 13,1 1),(4 4,4 10,10 10,10 4,4 4))");
    var encoded = com.onthegomap.planetiler.VectorTile.encodeGeometry(geometry, CemeteryTinyPolygons.scale(zoom));
    var raw = new com.onthegomap.planetiler.VectorTile.Feature("cemetery_polygon", 8, encoded, java.util.Map.of("area", 108));
    var stats = Stats.inMemory();
    var output = CemeteryTinyPolygons.process(List.of(raw), zoom, stats, 5, 0);
    assertTrue(output.size() > 1);
    var decoded = new ArrayList<Geometry>();
    for (var part : output) {
      assertEquals(raw.tags(), part.tags());
      var shape = part.geometry().decode();
      assertTrue(shape.isValid());
      assertTrue(shape.getNumPoints() <= 5);
      decoded.add(shape);
    }
    assertEquals(108, org.locationtech.jts.operation.union.UnaryUnionOp.union(decoded).getArea());
    assertTrue(stats.dataErrors().containsKey("tiny_cemetery_oversized_recovered"));
  }

  @Test void sdkQuantizedPolygonHasNoCommandsAndMustNotBreakTheTileAccumulator() throws Exception {
    String previous=System.getProperty("rbt.tiny_polygon_reduction");
    try {
      System.setProperty("rbt.tiny_polygon_reduction","cemeteries");
      // Exercise the actual SDK command encoder, with a valid nonempty input
      // smaller than the intermediate precision. This is an encoder component
      // reproducer, not a claim that the full clipping stage emitted this ring.
      var polygon=GeoUtils.JTS_FACTORY.createPolygon(new Coordinate[]{new Coordinate(1,1),new Coordinate(1.00000001,1),new Coordinate(1.00000001,1.00000001),new Coordinate(1,1.00000001),new Coordinate(1,1)});
      assertFalse(polygon.isEmpty());assertTrue(polygon.isValid());
      var empty=new com.onthegomap.planetiler.VectorTile.Feature("cemetery_polygon",0,com.onthegomap.planetiler.VectorTile.encodeGeometry(polygon,CemeteryTinyPolygons.scale(9)),java.util.Map.of("area",1));
      assertEquals(0,empty.geometry().commands().length);
      assertTrue(empty.geometry().decodeSignedArea().isEmpty());
      assertEquals("GeometryCollection",empty.geometry().decodeSignedArea().getGeometryType());
      // The separately captured original C++ empty-feature control emits no
      // commands and leaves the running tiny-polygon area unchanged.
      var raw=new ArrayList<com.onthegomap.planetiler.VectorTile.Feature>();
      for(int marker=2;marker<=258;marker++)raw.add(render(rectangle(1000.25,1000.25,.125,9),9,marker,0).getFirst().vectorTileFeature());
      var expected=CemeteryTinyPolygons.process(raw,9,Stats.inMemory(),100000,.0625);
      assertEquals(1,expected.size());
      raw.addFirst(empty);
      long before=CemeteryTinyPolygons.diagnostics().getOrDefault("emptyCommandTileFeatures",0L);
      var actual=CemeteryTinyPolygons.process(raw,9,Stats.inMemory(),100000,.0625);
      assertEquals(expected,actual,"An empty command stream cannot alter valid rings or the cross-feature area accumulator");
      assertEquals(before+1,CemeteryTinyPolygons.diagnostics().get("emptyCommandTileFeatures"));
      assertThrows(IllegalArgumentException.class,()->CemeteryTinyPolygons.process(List.of(empty.copyWithNewGeometry(empty.geometry().rescale(0))),9,Stats.inMemory(),100000,.0625));
      var point=com.onthegomap.planetiler.VectorTile.encodeGeometry(GeoUtils.JTS_FACTORY.createPoint(new Coordinate(1,1)),CemeteryTinyPolygons.scale(9));
      assertThrows(IllegalArgumentException.class,()->CemeteryTinyPolygons.process(List.of(empty.copyWithNewGeometry(point)),9,Stats.inMemory(),100000,.0625),"Nonempty unsupported geometry must still fail");
    } finally {if(previous==null)System.clearProperty("rbt.tiny_polygon_reduction");else System.setProperty("rbt.tiny_polygon_reduction",previous);}
  }
  @Test void landcoverModeUsesItsOwnZoomRangeAndDoesNotEnableOtherLayers() {
    String previous=System.getProperty("rbt.tiny_polygon_reduction");
    try {
      System.setProperty("rbt.tiny_polygon_reduction","landcover");
      assertTrue(CemeteryTinyPolygons.enabled("landcover_polygon",4));assertTrue(CemeteryTinyPolygons.enabled("landcover_polygon",12));
      assertFalse(CemeteryTinyPolygons.enabled("landcover_polygon",3));assertFalse(CemeteryTinyPolygons.enabled("landcover_polygon",13));
      assertFalse(CemeteryTinyPolygons.enabled("cemetery_polygon",9));assertFalse(CemeteryTinyPolygons.enabled("landcover_label",9));
      assertEquals(16,CemeteryTinyPolygons.scale(4));assertEquals(8,CemeteryTinyPolygons.scale(12));
    } finally {if(previous==null)System.clearProperty("rbt.tiny_polygon_reduction");else System.setProperty("rbt.tiny_polygon_reduction",previous);}
  }
  private static Geometry rectangle(double x,double y,double width,int zoom) {
    var coordinates=new Coordinate[]{at(x,y,zoom),at(x+width,y,zoom),at(x+width,y+width,zoom),at(x,y+width,zoom),at(x,y,zoom)};
    return GeoUtils.JTS_FACTORY.createPolygon(coordinates);
  }
  private static Coordinate at(double x,double y,int zoom) { return new Coordinate(.5+x/(4096*(1<<zoom)),.5+y/(4096*(1<<zoom))); }
  private static List<RenderedFeature> render(Geometry world,int zoom,int marker,double tolerance) {
    var config=PlanetilerConfig.from(Arguments.of("maxzoom",13,"minzoom",0));var stats=Stats.inMemory();
    var source=SimpleFeature.fromWorldGeometry(world,marker);var collector=new FeatureCollector.Factory(config,stats).get(source);
    var feature=collector.polygon("cemetery_polygon").setZoomRange(zoom,zoom).setBufferPixels(0).setMinPixelSize(0).setMinPixelSizeAtMaxZoom(0).setPixelTolerance(tolerance).setPixelToleranceAtMaxZoom(tolerance).setAttr("subclass","cemetery").setAttr("area",marker).setId(0);
    var output=new ArrayList<RenderedFeature>();try(var renderer=new FeatureRenderer(config,output::add,stats)){renderer.accept(feature);}return output;
  }
  @Test void subOutputGridAreasReachTheSharedAccumulatorBeforeSimplificationAndQuantization() throws Exception {
    String previous=System.getProperty("rbt.tiny_polygon_reduction");
    try {
      System.setProperty("rbt.tiny_polygon_reduction","cemeteries");
      var world=rectangle(1000.25,1000.25,.125,9);var raw=new ArrayList<com.onthegomap.planetiler.VectorTile.Feature>();
      for(int marker=1;marker<=257;marker++) {
        var rendered=render(world,9,marker,999);assertEquals(1,rendered.size());
        var feature=rendered.getFirst().vectorTileFeature();assertEquals(11,feature.geometry().scale());raw.add(feature);
      }
      var output=CemeteryTinyPolygons.process(raw,9,Stats.inMemory(),100000,.0625);
      // Each original ring is 1/64 of a 4096-grid unit squared: 256 reach
      // equality, and only the 257th crosses the four-unit square threshold.
      assertEquals(1,output.size());assertEquals(257,output.getFirst().tags().get("area"));assertEquals(0,output.getFirst().id());
      assertEquals(0,output.getFirst().geometry().scale());assertTrue(output.getFirst().geometry().decode().isValid());
      assertEquals(4,output.getFirst().geometry().decode().getArea()*256,1e-10);
      assertTrue(org.locationtech.jts.algorithm.Orientation.isCCW(((org.locationtech.jts.geom.Polygon)output.getFirst().geometry().decode().getGeometryN(0)).getExteriorRing().getCoordinateSequence()));
    } finally {if(previous==null)System.clearProperty("rbt.tiny_polygon_reduction");else System.setProperty("rbt.tiny_polygon_reduction",previous);}
  }
  @Test void maximumZoomAndOtherLayersKeepTheOrdinaryPrecisionPath() {
    String previous=System.getProperty("rbt.tiny_polygon_reduction");
    try {
      var world=rectangle(1000.25,1000.25,.25,13);
      System.setProperty("rbt.tiny_polygon_reduction","off");var ordinary=render(world,13,1,0).getFirst().vectorTileFeature();
      System.setProperty("rbt.tiny_polygon_reduction","cemeteries");var pilot=render(world,13,1,0).getFirst().vectorTileFeature();
      assertArrayEquals(ordinary.geometry().commands(),pilot.geometry().commands());assertEquals(ordinary.id(),pilot.id());assertEquals(2,pilot.geometry().scale());
      assertFalse(CemeteryTinyPolygons.enabled("cemetery_label",9));assertFalse(CemeteryTinyPolygons.enabled("landcover_polygon",9));assertFalse(CemeteryTinyPolygons.enabled("cemetery_polygon",13));
    } finally {if(previous==null)System.clearProperty("rbt.tiny_polygon_reduction");else System.setProperty("rbt.tiny_polygon_reduction",previous);}
  }
  @Test void filledInteriorTilesRetainRawPrecisionAndCanBeReducedBackToTheFinalGrid() throws Exception {
    String previous=System.getProperty("rbt.tiny_polygon_reduction");
    try {
      System.setProperty("rbt.tiny_polygon_reduction","cemeteries");var rendered=render(rectangle(1000,1000,4096*3,9),9,1,0);
      assertTrue(rendered.stream().allMatch(f->f.vectorTileFeature().geometry().scale()==11));
      var fill=rendered.stream().map(RenderedFeature::vectorTileFeature).filter(f->{try{return f.geometry().decode().getArea()==256*256;}catch(Exception e){throw new RuntimeException(e);}}).findFirst().orElseThrow();
      var output=CemeteryTinyPolygons.process(List.of(fill),9,Stats.inMemory(),100000,.0625);
      assertEquals(1,output.size());assertEquals(256*256,output.getFirst().geometry().decode().getArea());assertEquals(0,output.getFirst().geometry().scale());
    } finally {if(previous==null)System.clearProperty("rbt.tiny_polygon_reduction");else System.setProperty("rbt.tiny_polygon_reduction",previous);}
  }
  @Test void snappingUpdatesPackedCoordinateSequencesWithoutMutatingSharedSourceGeometry() {
    var factory=new org.locationtech.jts.geom.GeometryFactory(new org.locationtech.jts.geom.PrecisionModel(),0,org.locationtech.jts.geom.impl.PackedCoordinateSequenceFactory.DOUBLE_FACTORY);
    var source=factory.createPolygon(new Coordinate[]{new Coordinate(1.0000000001,1.0000000001),new Coordinate(2.0000000001,1.0000000001),new Coordinate(2.0000000001,2.0000000001),new Coordinate(1.0000000001,2.0000000001),new Coordinate(1.0000000001,1.0000000001)});
    var snapped=CemeteryTinyPolygons.sourceGeometry(source,9);
    assertEquals(1,snapped.getEnvelopeInternal().getMinX());assertEquals(1,snapped.getEnvelopeInternal().getMinY());
    assertEquals(1.0000000001,source.getEnvelopeInternal().getMinX());
  }
}
