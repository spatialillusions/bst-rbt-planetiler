package org.releasablebasemaptiles.rbt.geometry;

import com.onthegomap.planetiler.RbtPrecision;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.geo.GeometryType;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.Polygonal;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.TopologyException;
import org.locationtech.jts.operation.overlayng.OverlayGraphMode;
import org.locationtech.jts.operation.overlayng.UnaryUnionNG;

/** Combine equal-attribute parts and repair overlap at the exact output grid, like tile-side coalescing. */
public final class PolygonCoalescer {
  private static final org.slf4j.Logger LOGGER = org.slf4j.LoggerFactory.getLogger(PolygonCoalescer.class);
  private static final AtomicLong UNIFORM_REPAIRS = new AtomicLong();
  private PolygonCoalescer() {}
  public static List<VectorTile.Feature> coalesce(List<VectorTile.Feature> features, int zoom) {
    return coalesce(features,zoom,com.onthegomap.planetiler.stats.Stats.inMemory(),2_000_000);
  }
  public static List<VectorTile.Feature> coalesce(List<VectorTile.Feature> features,int zoom,com.onthegomap.planetiler.stats.Stats stats,int maximumRepairVertices) {
    var groups = new ArrayList<List<VectorTile.Feature>>();
    var ordinaryGroups = new LinkedHashMap<Map<String,Object>, List<VectorTile.Feature>>();
    boolean nativeOrder=!features.isEmpty()&&CemeteryTinyPolygons.usesImportOrder(features.getFirst().layer());
    var input=nativeOrder?features.stream().sorted((a,b)->Long.compareUnsigned(a.id(),b.id())).toList():features;
    for (var feature : input) {
      if (feature.geometry().isEmpty()) continue;
      if (feature.geometry().geomType() != GeometryType.POLYGON) throw new IllegalArgumentException("Polygon coalescer received " + feature.geometry().geomType() + " with " + feature.geometry().commands().length + " commands: " + java.util.Arrays.toString(java.util.Arrays.copyOf(feature.geometry().commands(),Math.min(30,feature.geometry().commands().length))));
      if(nativeOrder) {
        // Original --coalesce joins adjacent equal rows unless --reorder is also selected.
        if(groups.isEmpty()||!groups.getLast().getFirst().tags().equals(feature.tags()))groups.add(new ArrayList<>());
        groups.getLast().add(feature);
      } else ordinaryGroups.computeIfAbsent(feature.tags(), key -> new ArrayList<>()).add(feature);
    }
    if(!nativeOrder)groups.addAll(ordinaryGroups.values());
    var result = new ArrayList<VectorTile.Feature>();
    for (var group : groups) {
      int scale=RbtPrecision.outputScale(zoom);
      VectorTile.VectorGeometry encoded;
      if(group.size()==1)encoded=group.getFirst().geometry().rescale(scale);
      else {
        var merger=VectorTile.newMerger(GeometryType.POLYGON,scale);
        Comparator<VectorTile.Feature> order=Comparator.comparingInt(f->f.geometry().hilbertIndex());
        if(Boolean.getBoolean("rbt.canonical_polygon_repair"))order=order.thenComparing(f->f.geometry().commands(),java.util.Arrays::compare);
        group.stream().sorted(order).map(VectorTile.Feature::geometry).forEachOrdered(merger);
        encoded=merger.finish();
      }
      try {
        if(encoded.isEmpty())continue;
        var feature = group.getFirst();
        long id = nativeOrder ? 0 : feature.id();
        // Original tile.cpp repeats cleanup only when multiple features were
        // actually coalesced; a singleton already passed per-feature cleanup.
        if(group.size()>1&&NativeWagyu.enabled(group.getFirst().layer())) {
          try {
            var raw = encoded.decodeSignedArea();
            int nativeMaximum = Math.min(maximumRepairVertices, 2_000_000);
            if (raw.getNumPoints() > nativeMaximum) {
              recover(raw, feature, id, zoom, nativeMaximum, stats, result);
              continue;
            }
            org.locationtech.jts.geom.Geometry cleaned;
            try { cleaned=NativeWagyu.clean(raw,zoom,"military-coalesced-z"+zoom,maximumRepairVertices); }
            catch (NativeLandcoverUnion.OutputBudgetExceeded excess) {
              TilePolygonRecovery.warn(feature, zoom, stats, "coalesce", excess.getMessage());
              result.addAll(TilePolygonRecovery.recover(raw, feature, id, zoom, nativeMaximum, stats, "coalesce"));
              continue;
            }
            if(cleaned.isEmpty()) {
              stats.dataError("coalesce_empty_after_native_cleanup");
              continue;
            }
            encoded=VectorTile.encodeGeometry(cleaned,scale);
          } catch(Exception failure) {throw new IllegalStateException("Original military coalescing failed",failure);}
        }
        var geometry=encoded.decode();
        if(geometry.isEmpty())continue;
        if (geometry.getNumPoints() > maximumRepairVertices) {
          recover(geometry, feature, id, zoom, maximumRepairVertices, stats, result);
          continue;
        }
        if(!geometry.isValid()) {
          var precision=new org.locationtech.jts.geom.PrecisionModel(16<<scale);
          org.locationtech.jts.geom.Geometry united;
          try { united=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(geometry,precision); }
          catch(org.locationtech.jts.geom.TopologyException e) {
            // An invalid collection can have valid individual polygons yet fail
            // the fixed-grid union. Repair the complete collection first, then
            // repeat on the same output grid; never skip the failed features.
            Geometry fixed = null;
            try {
              fixed = org.locationtech.jts.geom.util.GeometryFixer.fix(geometry);
              united = fixed.getNumPoints() > maximumRepairVertices ? fixed : UnaryUnionNG.union(fixed, precision);
            } catch (TopologyException gridFailure) {
              // An explicitly selected native fallback owns its historical exact
              // geometry when the legacy fixer produced input for it. The scoped
              // built-up retry recovers the default path (or a failed fixer),
              // without replacing that caller-selected GEOS repair policy.
              united = fixed != null && Boolean.getBoolean("rbt.native_polygon_repair") ? null :
                retryBuiltupWithUniformKeys(geometry, precision, feature, zoom, stats, gridFailure);
              if (united == null) {
                if (fixed == null || !Boolean.getBoolean("rbt.native_polygon_repair")) throw gridFailure;
                try { united = NativePolygonRepair.repair(geometry, precision, maximumRepairVertices, stats); }
                catch (NativeLandcoverUnion.OutputBudgetExceeded excess) {
                  TilePolygonRecovery.warn(feature, zoom, stats, "coalesce", excess.getMessage());
                  result.addAll(TilePolygonRecovery.recover(fixed, feature, id, zoom,
                    maximumRepairVertices, stats, "coalesce"));
                  continue;
                }
                catch(java.io.IOException ioFailure){throw new IllegalStateException("Native polygon repair failed",ioFailure);}
                catch(InterruptedException interruptFailure){Thread.currentThread().interrupt();throw new IllegalStateException("Native polygon repair interrupted",interruptFailure);}
              }
            }
            stats.dataError("coalesce_union_topology_repair");
          }
          if(!united.isValid())united=org.locationtech.jts.geom.util.GeometryFixer.fix(united);
          if (united.getNumPoints() > maximumRepairVertices) {
            recover(united, feature, id, zoom, maximumRepairVertices, stats, result);
            continue;
          }
          // SDK helper orients shells clockwise in Cartesian coordinates. Reverse
          // afterwards for the MVT Y-down winding, retaining the full z13 grid.
          united=com.onthegomap.planetiler.geo.GeoUtils.snapAndFixPolygon(united,precision,stats,"coalesce").reverse();
          // A valid repair can collapse every component at the output grid.
          // The SDK encoder rejects empty JTS geometries instead of emitting
          // empty commands; omit only the successfully computed empty result.
          if(united.isEmpty()) {
            stats.dataError("coalesce_empty_after_repair");
            continue;
          }
          if(!(united instanceof org.locationtech.jts.geom.Polygonal))throw new IllegalStateException("Polygon coalescing repair changed dimension");
          if (united.getNumPoints() > maximumRepairVertices) {
            recover(united, feature, id, zoom, maximumRepairVertices, stats, result);
            continue;
          }
          encoded=VectorTile.encodeGeometry(united,scale);
          if(!encoded.decode().isValid())throw new IllegalStateException("Polygon coalescing remains invalid after repair");
          stats.dataError("coalesce_union_repair");
        }
        if(!encoded.isEmpty())result.add(nativeOrder?group.getFirst().copyWithIdAndGeometry(0,encoded):group.getFirst().copyWithNewGeometry(encoded));
      } catch(com.onthegomap.planetiler.geo.GeometryException | org.locationtech.jts.geom.TopologyException | IllegalArgumentException e){
        String evidence="not captured";
        try { evidence=captureFailure(group,zoom); } catch(java.io.IOException capture){e.addSuppressed(capture);}
        throw new IllegalArgumentException("Cannot decode/repair coalesced polygons; reproducer="+evidence,e);
      }
    }
    return result;
  }

  private static Geometry retryBuiltupWithUniformKeys(Geometry geometry, PrecisionModel precision,
      VectorTile.Feature feature, int zoom, com.onthegomap.planetiler.stats.Stats stats, TopologyException legacyFailure) {
    if (!feature.layer().equals("builtup_polygon") || OverlayGraphMode.usesUniformKeys()) return null;
    Geometry repaired;
    try {
      repaired = OverlayGraphMode.withUniformKeys(() -> UnaryUnionNG.union(geometry, precision));
      if (repaired.isEmpty() || !(repaired instanceof Polygonal) || !repaired.isValid()) {
        legacyFailure.addSuppressed(new TopologyException("Uniform graph keys produced no valid polygon area"));
        return null;
      }
    } catch (TopologyException uniformFailure) {
      legacyFailure.addSuppressed(uniformFailure);
      return null;
    }
    stats.dataError("coalesce_uniform_topology_retry");
    long count = UNIFORM_REPAIRS.incrementAndGet();
    if (count <= 20 || Long.bitCount(count) == 1) {
      LOGGER.warn("Built-up polygon z{} feature {} recovered with uniform graph keys after a topology failure: {}",
        zoom, Long.toUnsignedString(feature.id()), legacyFailure.getMessage());
    }
    return repaired;
  }

  private static void recover(org.locationtech.jts.geom.Geometry geometry, VectorTile.Feature feature, long id,
      int zoom, int maximum, com.onthegomap.planetiler.stats.Stats stats, List<VectorTile.Feature> result)
      throws com.onthegomap.planetiler.geo.GeometryException {
    TilePolygonRecovery.warn(feature, zoom, geometry.getNumPoints(), maximum, stats, "coalesce");
    result.addAll(TilePolygonRecovery.recover(geometry, feature, id, zoom, maximum, stats, "coalesce"));
  }
  private static String captureFailure(List<VectorTile.Feature> group,int zoom) throws java.io.IOException {
    long commands=group.stream().mapToLong(f->f.geometry().commands().length).sum();
    if(commands>4_000_000)return "not captured: encoded-command evidence budget exceeded";
    var generated=java.nio.file.Path.of("test-output").toAbsolutePath().normalize();
    java.nio.file.Files.createDirectories(generated);
    var directory=generated.resolve("geometry-failures");java.nio.file.Files.createDirectories(directory);
    if(!directory.toRealPath().startsWith(generated.toRealPath()))throw new java.io.IOException("Geometry evidence directory escapes generated output");
    var rows=group.stream().map(f->Map.<String,Object>of("layer",f.layer(),"id",f.id(),"geometryType",f.geometry().geomType().name(),"scale",f.geometry().scale(),"commands",f.geometry().commands(),"attributes",f.tags())).toList();
    var report=Map.of("formatVersion",1,"zoom",zoom,"features",rows,"canonicalRepair",Boolean.getBoolean("rbt.canonical_polygon_repair"),"profileArtifactSha256",System.getProperty("rbt.profile.sha256","in-process-test-classpath"),"attribution","Derived source geometry; retain candidate input source licenses and attribution.");
    var file=directory.resolve("coalesce-z"+zoom+"-"+java.util.UUID.randomUUID()+".json.gz");
    try(var gzip=new java.util.zip.GZIPOutputStream(java.nio.file.Files.newOutputStream(file,java.nio.file.StandardOpenOption.CREATE_NEW))){new com.fasterxml.jackson.databind.ObjectMapper().writeValue(gzip,report);}
    return file.toString();
  }
}
