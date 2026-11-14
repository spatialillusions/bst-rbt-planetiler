package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LayerContract {
  public record Layer(String id, String geometry, int minzoom, int maxzoom,
                      Map<String, String> attributes, Object zoomFilter, String tileFlags) {
    public boolean visible(Map<String, Object> attrs, int zoom) {
      return zoom >= minzoom && zoom <= maxzoom && ZoomFilter.matches(zoomFilter, attrs, zoom);
    }
  }

  private final Map<String, Layer> layers = new LinkedHashMap<>();

  @SuppressWarnings("unchecked")
  public LayerContract(Path path) throws IOException {
    Map<String, Object> root = new ObjectMapper().readValue(path.toFile(), Map.class);
    for (Map<String, Object> row : (List<Map<String, Object>>) root.get("layers")) {
      Map<String, String> fields = new LinkedHashMap<>();
      for (Map<String, Object> attr : (List<Map<String, Object>>) row.get("attributes")) fields.put(attr.get("name").toString(), attr.get("type").toString());
      Layer layer = new Layer(row.get("id").toString(), row.get("geometry").toString(), ((Number) row.get("minzoom")).intValue(), ((Number) row.get("maxzoom")).intValue(), fields, row.get("zoomFilter"), row.getOrDefault("tileFlags", "").toString());
      if (layers.put(layer.id(), layer) != null) throw new IllegalArgumentException("Duplicate output layer " + layer.id());
    }
    int version = ((Number)root.getOrDefault("formatVersion", 1)).intValue();
    int expected = version == 1 ? 59 : version == 2 ? 63 : -1;
    if (layers.size() != expected || layers.containsKey("contours")) throw new IllegalArgumentException("Invalid RBT contract layer inventory");
  }

  public Layer layer(String id) {
    Layer layer = layers.get(id);
    if (layer == null) throw new IllegalArgumentException("Unknown output layer " + id);
    return layer;
  }

  public Map<String, Layer> layers() { return Map.copyOf(layers); }
}
