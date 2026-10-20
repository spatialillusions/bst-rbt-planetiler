package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;

import com.onthegomap.planetiler.FeatureCollector;
import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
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

class PrecisionTest {
  private static Coordinate at(double x, double y, int zoom) {
    return new Coordinate(0.5 + x / (256 * (1 << zoom)), 0.5 + y / (256 * (1 << zoom)));
  }

  private static List<RenderedFeature> render(Geometry worldGeometry, int zoom, String kind) {
    var config = PlanetilerConfig.from(Arguments.of("maxzoom", 13, "minzoom", 0));
    var stats = Stats.inMemory();
    var source = SimpleFeature.fromWorldGeometry(worldGeometry, 1);
    var collector = new FeatureCollector.Factory(config, stats).get(source);
    var feature = switch (kind) {
      case "point" -> collector.point("test");
      case "line" -> collector.line("test");
      default -> collector.polygon("test");
    };
    feature.setZoomRange(zoom, zoom).setBufferPixels(0).setMinPixelSize(0)
      .setMinPixelSizeAtMaxZoom(0).setPixelTolerance(0).setPixelToleranceAtMaxZoom(0);
    var result = new ArrayList<RenderedFeature>();
    try (var renderer = new FeatureRenderer(config, result::add, stats)) { renderer.accept(feature); }
    return result;
  }

  @Test void precisionScheduleMatchesReference() {
    for (int z = 0; z <= 12; z++) assertEquals(0, RbtPrecision.outputScale(z));
    assertEquals(2, RbtPrecision.outputScale(13));
  }

  @Test void maxZoomPointRetainsSub4096Coordinates() throws Exception {
    var source = GeoUtils.JTS_FACTORY.createPoint(at(10.02, 10.02, 13));
    var rendered = render(source, 13, "point");
    assertEquals(1, rendered.size());
    var geometry = rendered.getFirst().vectorTileFeature().geometry();
    assertEquals(2, geometry.scale());
    assertEquals(10.015625, geometry.decode().getCoordinate().x, 1e-9);
    var tile = new VectorTile(2).addLayerFeatures("test", List.of(rendered.getFirst().vectorTileFeature()));
    assertEquals(16384, tile.toProto().getLayers(0).getExtent());
    var decoded = VectorTile.decode(tile.encode()).getFirst().geometry();
    assertEquals(geometry.decode(), decoded.decode());
  }

  @Test void lowerZoomPointUsesReference4096Precision() throws Exception {
    var rendered = render(GeoUtils.JTS_FACTORY.createPoint(at(10.02, 10.02, 12)), 12, "point");
    assertEquals(10, rendered.getFirst().vectorTileFeature().geometry().decode().getCoordinate().x, 1e-9);
  }

  @Test void tinyMaximumZoomPolygonSurvivesPrecisionRepair() throws Exception {
    var polygon = GeoUtils.JTS_FACTORY.createPolygon(new Coordinate[]{
      at(10.007, 10.007, 13), at(10.025, 10.007, 13), at(10.025, 10.025, 13),
      at(10.007, 10.025, 13), at(10.007, 10.007, 13)
    });
    var rendered = render(polygon, 13, "polygon");
    assertEquals(1, rendered.size(), "A 4096-grid repair would collapse this polygon");
    var geom = rendered.getFirst().vectorTileFeature().geometry();
    assertEquals(2, geom.scale());
    assertTrue(geom.decode().isValid());
    assertTrue(geom.decode().getArea() > 0);
  }

  @Test void rescalingPreservesFillAndGeographicLocation() throws Exception {
    var original = VectorTile.encodeFill(4);
    var higher = original.rescale(2);
    assertEquals(original.decode(), higher.decode());
    assertArrayEquals(original.commands(), higher.rescale(0).commands());
    assertThrows(IllegalStateException.class, () -> new VectorTile(2).addLayerFeatures("test",
      List.of(new VectorTile.Feature("test", 1, original, java.util.Map.of()))).encode());
  }
}
