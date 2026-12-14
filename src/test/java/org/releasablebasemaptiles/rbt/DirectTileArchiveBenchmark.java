package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.archive.TileArchiveMetadata;
import com.onthegomap.planetiler.archive.TileArchiveMetadata.TileArchiveMetadataJson;
import com.onthegomap.planetiler.archive.TileCompression;
import com.onthegomap.planetiler.archive.TileEncodingResult;
import com.onthegomap.planetiler.archive.TileFormat;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.TileOrder;
import com.onthegomap.planetiler.util.LayerAttrStats.VectorLayer;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.Envelope;

/** Exact stored-payload writer qualification. First argument is a qualified RBT direct PMTiles archive. */
public final class DirectTileArchiveBenchmark {
  private static final ObjectMapper JSON=com.onthegomap.planetiler.archive.TileArchiveMetadataDeSer.newBaseBuilder().build();
  public static void main(String[] args) throws Exception {
    if (args.length!=2) throw new IllegalArgumentException("Expected qualified archive and fresh owned benchmark root");
    Path source=Path.of(args[0]).toRealPath(), root=Files.createDirectory(Path.of(args[1]).toAbsolutePath());
    var contract=new LayerContract(Path.of("config/layer-contract.json"));
    for (boolean repeatHeavy : List.of(false,true)) {
      var rows=new ArrayList<Sample>();
      for (int pair=0;pair<6;pair++) {
        Sample baseline=null,cached=null;
        for (boolean cache : pair%2==0?List.of(false,true):List.of(true,false)) {
          Path output=root.resolve("writer.pmtiles");
          var sample=trial(source,output,cache,repeatHeavy);
          if (pair==0 && cache) {
            var layers=Set.of(sample.layers().split(","));
            var qa=DirectPmtilesValidation.scanStandalone(output,layers,contract);
            if (!"pass".equals(qa.get("status"))) throw new IllegalStateException("Writer benchmark output failed deep tile audit");
          }
          Files.delete(output);
          if (cache) cached=sample; else baseline=sample;
          if (pair>0) rows.add(sample);
        }
        if (!baseline.sha256().equals(cached.sha256()) || baseline.addressed()!=cached.addressed() ||
            baseline.distinct()!=cached.distinct() || baseline.entries()!=cached.entries())
          throw new IllegalStateException("Exact archive parity failed");
      }
      System.out.println(JSON.writeValueAsString(Map.of("repeatHeavy",repeatHeavy,"source",source.toString(),"trials",rows)));
    }
  }

  private record Sample(boolean cache,double wallSeconds,double threadCpuSeconds,String sha256,String layers,long addressed,
      long distinct,long entries,long cacheHits,long indexLookups,long peakCacheBytes) {}

  private static Sample trial(Path source,Path output,boolean useCache,boolean repeatHeavy) throws Exception {
    var bean=ManagementFactory.getThreadMXBean();
    if (!bean.isCurrentThreadCpuTimeSupported()) throw new IllegalStateException("Thread CPU accounting unavailable");
    long wall=System.nanoTime(), cpu=bean.getCurrentThreadCpuTime();
    Map<String,Object> receipt;
    String layers;
    try (var binding=DirectTileArchive.benchmarkBinding(output,512L<<20,useCache?DirectTileArchive.REPEAT_CACHE_BYTES:0);
         var reader=new DirectPmtilesReader(source)) {
      layers=reader.metadata.path("rbt:implemented_layers").asText();
      try (var archive=DirectTileArchive.openIfBound(binding.candidate(),PlanetilerConfig.defaults())) {
        archive.initialize();
        try (var writer=archive.newTileWriter()) {
          var perZoom=new int[14];
          reader.visit((id,data)->{
            var input=TileOrder.HILBERT.decode(id);
            if (!repeatHeavy) writer.write(new TileEncodingResult(input,data,OptionalLong.empty()));
            else if (input.z()>=8 && data.length<=64<<10) {
              int zoom=input.z(), repeat=6;
              long first=((1L<<(2*zoom))-1)/3;
              for (int i=0;i<repeat&&perZoom[zoom]<(1<<(2*zoom));i++)
                writer.write(new TileEncodingResult(TileOrder.HILBERT.decode(first+perZoom[zoom]++),data,OptionalLong.empty()));
            }
          });
        }
        archive.finish(metadata(reader));
      }
      receipt=binding.receipt();
      binding.publish(binding.verifiedIdentity());
    }
    return new Sample(useCache,(System.nanoTime()-wall)/1e9,(bean.getCurrentThreadCpuTime()-cpu)/1e9,
      RenderCheckpoint.hash(output),layers,number(receipt,"addressedTiles"),number(receipt,"tileContents"),
      number(receipt,"tileEntries"),number(receipt,"repeatCacheHits"),number(receipt,"indexLookups"),number(receipt,"repeatCachePeakPayloadBytes"));
  }

  private static long number(Map<String,Object> receipt,String field) {
    return ((Number)receipt.get(field)).longValue();
  }

  private static TileArchiveMetadata metadata(DirectPmtilesReader reader) {
    var source=reader.metadata;
    var vectorLayers=JSON.convertValue(source.path("vector_layers"),new TypeReference<List<VectorLayer>>() {});
    var extra=new TreeMap<String,String>();
    for (var item:source.properties()) if (item.getKey().startsWith("rbt:") && item.getValue().isTextual())
      extra.put(item.getKey(),item.getValue().asText());
    return new TileArchiveMetadata(source.path("name").asText(),source.path("description").asText(),
      source.path("attribution").asText(),source.path("version").asText(),source.path("type").asText(),TileFormat.MVT,
      new Envelope(reader.bounds[0]/1e7,reader.bounds[2]/1e7,reader.bounds[1]/1e7,reader.bounds[3]/1e7),
      new Coordinate(reader.center[0]/1e7,reader.center[1]/1e7,reader.centerZoom),
      reader.minZoom,reader.maxZoom,new TileArchiveMetadataJson(vectorLayers),extra,TileCompression.GZIP);
  }
}
