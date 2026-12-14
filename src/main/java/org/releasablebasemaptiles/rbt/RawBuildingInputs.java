package org.releasablebasemaptiles.rbt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.geo.GeoUtils;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.locationtech.jts.geom.Envelope;

/** Verified raw GeoParquet registration, avoiding a second planet-sized building copy. */
public final class RawBuildingInputs {
  private RawBuildingInputs() {}
  public record Selection(List<Path> paths, Map<String,Object> provenance) {}
  private static String sha(Path path) throws Exception {
    try(var input=Files.newInputStream(path)) {
      var digest=MessageDigest.getInstance("SHA-256");
      byte[] buffer=new byte[1024*1024];int count;
      while((count=input.read(buffer))>=0)digest.update(buffer,0,count);
      return HexFormat.of().formatHex(digest.digest());
    }
  }
  public static Selection load(Path manifest,Envelope requested,Path root) throws Exception {
    var json=new ObjectMapper();var state=json.readTree(manifest.toFile());
    if (ImportOvertureBuildings.SCHEMA.equals(state.path("schema").asText())) {
      return ImportOvertureBuildings.load(manifest, state, requested);
    }
    if(!state.path("status").asText().equals("complete") || !state.path("id").asText().equals("overture-raw-inputs") || state.path("formatVersion").asInt()!=1)
      throw new IllegalArgumentException("Prepare a complete version-1 raw Overture manifest first");
    Path catalog=root.resolve("config/auxiliary-sources.json");
    if(!sha(catalog).equals(state.path("pins").path("catalogSha256").asText()))throw new IllegalArgumentException("Raw Overture catalog changed");
    var bounds=state.path("processingBounds");
    if(bounds.size()!=4)throw new IllegalArgumentException("Raw Overture scope needs four coordinates");
    double west=bounds.get(0).asDouble(Double.NaN),south=bounds.get(1).asDouble(Double.NaN),east=bounds.get(2).asDouble(Double.NaN),north=bounds.get(3).asDouble(Double.NaN);
    if(!Double.isFinite(west)||!Double.isFinite(south)||!Double.isFinite(east)||!Double.isFinite(north)||west>=east||south>=north||west< -180||east>180||south< -90||north>90)
      throw new IllegalArgumentException("Invalid raw Overture coverage bounds");
    if(!new Envelope(west,east,south,north).covers(requested))throw new IllegalArgumentException("Raw Overture selection does not cover requested build bounds");
    var frozen=json.readTree(catalog.toFile());
    if(!frozen.path("overtureRelease").asText().equals(state.path("overtureRelease").asText()))throw new IllegalArgumentException("Raw Overture release differs from catalog");
    var entries=new LinkedHashMap<String,com.fasterxml.jackson.databind.JsonNode>();
    for(var entry:frozen.path("entries"))if(entry.path("format").asText().equals("geoparquet") && entry.path("product").asText("buildings/building").equals("buildings/building"))entries.put(entry.path("id").asText(),entry);
    var paths=new ArrayList<Path>();var files=new ArrayList<Map<String,Object>>();var ids=new java.util.HashSet<String>();long total=0;
    Path overtureRoot=state.hasNonNull("store") ? Path.of(state.path("store").asText()).toRealPath() : root.resolve("test-data/overture").toRealPath();
    for(var file:state.path("files")) {
      String id=file.path("id").asText();var entry=entries.get(id);
      if(entry==null || !ids.add(id))throw new IllegalArgumentException("Unknown/duplicate raw Overture catalog member: "+id);
      Path relative=Path.of(entry.path("path").asText());
      if(relative.isAbsolute()||!relative.startsWith("overture")||
          java.util.stream.StreamSupport.stream(relative.spliterator(),false).anyMatch(part->part.toString().equals("..")))
        throw new IllegalArgumentException("Raw Overture catalog path escapes its shared root: "+id);
      Path expected=overtureRoot.resolve(relative.subpath(1,relative.getNameCount())).toRealPath();
      Path path=Path.of(file.path("path").asText()).toRealPath();
      if(!path.startsWith(overtureRoot)||!path.equals(expected))throw new IllegalArgumentException("Raw Overture member path differs from catalog: "+id);
      if(!file.path("sha256").asText().matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Raw Overture member needs verified SHA: "+id);
      Path download=Path.of(path+".source.json");var source=json.readTree(download.toFile());
      if(!source.path("status").asText().equals("complete")||!source.path("url").asText().equals(entry.path("url").asText())||!source.path("sha256").asText().equals(file.path("sha256").asText())||!sha(download).equals(file.path("downloadManifestSha256").asText()))
        throw new IllegalArgumentException("Raw Overture download provenance changed: "+id);
      long size=file.path("bytes").asLong(-1),mtime=file.path("mtimeNs").asLong(-1);
      if(size!=entry.path("expectedBytes").asLong(-2)||size!=source.path("bytes").asLong(-3)||Files.size(path)!=size||Files.getLastModifiedTime(path).to(java.util.concurrent.TimeUnit.NANOSECONDS)!=mtime)
        throw new IllegalArgumentException("Raw Overture member changed: "+id);
      paths.add(path);total=Math.addExact(total,size);
      files.add(Map.of("id",id,"path",path.toString(),"bytes",size,"mtimeNs",mtime,"sha256",file.path("sha256").asText(),"downloadManifest",download.toString(),"downloadManifestSha256",file.path("downloadManifestSha256").asText()));
    }
    if(paths.isEmpty()||total!=state.path("bytes").asLong(-1))throw new IllegalArgumentException("Empty/inconsistent raw Overture input set");
    if(state.path("scope").asText().equals("global") && (!ids.equals(entries.keySet())||west!= -180||east!=180||south!= -90||north!=90))throw new IllegalArgumentException("Global raw Overture selection must include every catalog member and world bounds");
    var description=new LinkedHashMap<String,Object>();description.put("id","overture_buildings");description.put("mode","raw");
    description.put("provenanceFile",manifest.toAbsolutePath().toString());description.put("provenanceSha256",sha(manifest));description.put("bytes",total);
    description.put("catalogPath",catalog.toAbsolutePath().toString());description.put("catalogSha256",sha(catalog));description.put("overtureRelease",state.path("overtureRelease").asText());description.put("files",List.copyOf(files));
    description.put("verification","Full SHA at preparation; size/mtime and download provenance checked at registration and completion. Restored timestamps are outside drift detection.");
    return new Selection(List.copyOf(paths),description);
  }
  public static Selection load(Arguments args) throws Exception {
    String value=args.getString("buildings_manifest","Verified raw Overture manifest","");
    if(value.isEmpty())throw new IllegalArgumentException("Raw building mode requires --buildings-manifest");
    Envelope requested=args.bounds("bounds","Bounds covered by raw Overture selection");
    requested=requested==null?new Envelope(GeoUtils.WORLD_LAT_LON_BOUNDS):new Envelope(requested);
    String selection=args.getString("building_selection_file","Owned-building source rectangles","");
    BuildingSelection exact=selection.isEmpty()?null:BuildingSelection.load(Path.of(selection));
    if(exact!=null)requested.expandToInclude(exact.geometry().getEnvelopeInternal());
    var verified=load(Path.of(value),requested,Path.of("").toAbsolutePath());
    return exact==null?verified:pruneToSourceSelection(verified,exact);
  }
  /** Use the same SDK metadata predicates as the actual reader, separately for
   * disjoint physical source rectangles. An envelope spanning the dateline
   * otherwise reads every mainland object in its latitude band. False positives
   * remain possible; only file-bbox-excluded or empty files can be omitted.
   * Do not use zero filtered row counts: missing row-level bbox values must
   * not be interpreted as proof that the whole file has no geometry. */
  public static Selection pruneToSourceSelection(Selection verified,BuildingSelection selection) {
    var retained=new ArrayList<Path>();long metadataTests=0;
    for(var path:verified.paths()) {
      boolean possible=false;
      for(int part=0;part<selection.geometry().getNumGeometries();part++) {
        var box=selection.geometry().getGeometryN(part).getEnvelopeInternal();metadataTests++;
        var input=new com.onthegomap.planetiler.reader.parquet.ParquetInputFile("overture",null,path,null,new com.onthegomap.planetiler.config.Bounds(box),null,null);
        if(input.getBlockCount()>0){possible=true;break;}
      }
      if(possible)retained.add(path);
    }
    var provenance=new LinkedHashMap<String,Object>(verified.provenance());
    provenance.put("selectionPruning",Map.of("method","Pinned SDK GeoParquet file-bbox/empty-file test per physical source rectangle; row-level counts never prove exclusion","candidateFiles",verified.paths().size(),"retainedFiles",retained.size(),"metadataTests",metadataTests,"selectionSha256",selection.sha256(),"retainedPaths",retained.stream().map(Path::toString).toList()));
    // Keep ALL verified members in provenance for complete-source/drift checks.
    return new Selection(List.copyOf(retained),provenance);
  }
  @SuppressWarnings("unchecked")
  public static void verifyUnchanged(List<Map<String,Object>> inputs) throws Exception {
    for (var input : inputs) if (ImportOvertureBuildings.MODE.equals(input.get("mode"))) {
      ImportOvertureBuildings.verifyUnchanged(input);
    }
    for(var input:inputs)if("raw".equals(input.get("mode")) && "overture_buildings".equals(input.get("id"))) {
      if(!sha(Path.of(input.get("provenanceFile").toString())).equals(input.get("provenanceSha256")))throw new IllegalArgumentException("Raw Overture manifest changed during build");
      if(!sha(Path.of(input.get("catalogPath").toString())).equals(input.get("catalogSha256")))throw new IllegalArgumentException("Raw Overture catalog changed during build");
      for(var file:(List<Map<String,Object>>)input.get("files")) {
        Path path=Path.of(file.get("path").toString());
        if(Files.size(path)!=((Number)file.get("bytes")).longValue()||Files.getLastModifiedTime(path).to(java.util.concurrent.TimeUnit.NANOSECONDS)!=((Number)file.get("mtimeNs")).longValue()||!sha(Path.of(file.get("downloadManifest").toString())).equals(file.get("downloadManifestSha256")))
          throw new IllegalArgumentException("Raw Overture input changed during build: "+path);
      }
    }
  }
}
