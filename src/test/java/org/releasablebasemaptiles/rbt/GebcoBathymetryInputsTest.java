package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onthegomap.planetiler.config.Arguments;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.locationtech.jts.geom.Envelope;

class GebcoBathymetryInputsTest {
  @TempDir Path root;
  private static final ObjectMapper JSON=new ObjectMapper();
  private record Fixture(Path manifest,Path qualification) {}
  private static String sha(Path path) throws Exception {return org.releasablebasemaptiles.rbt.acquisition.ReceiptFiles.sha(path);}

  private Fixture fixture() throws Exception {
    return fixture(root);
  }

  private Fixture fixture(Path directory) throws Exception {
    // These are synthetic identity-only fixtures, never registered as actual
    // GeoPackage inputs or published as qualified production artifacts.
    Files.createDirectories(directory);
    ObjectNode manifest=JSON.createObjectNode().put("schema","bst.gebco-bathymetry/v1").put("status","candidate")
      .put("coverage","global").put("fingerprint","synthetic-test").put("attribution","GEBCO; Natural Earth; OSM").put("doi","test");
    var recipe=manifest.putObject("recipe");recipe.putObject("source").put("sha256","synthetic-archive-pin");
    var masks=recipe.putObject("masks");masks.putObject("low").put("layer","ne_50m_ocean").put("sha256","synthetic-low-mask");
    masks.putObject("high").put("layer","water_polygons").put("sha256","synthetic-high-mask");
    var outputs=manifest.putArray("outputs");
    for(int z=0;z<=8;z++) {
      Path tier=directory.resolve("z"+z+".gpkg");Files.writeString(tier,"synthetic identity fixture "+z);
      outputs.addObject().put("zoom",z).put("path",tier.getFileName().toString()).put("bytes",Files.size(tier)).put("sha256",sha(tier));
    }
    var docs=manifest.putArray("documentation");
    for(String name:java.util.List.of("GEBCO_Grid_documentation.pdf","GEBCO_Grid_terms_of_use.pdf")) {
      Path path=directory.resolve(name);Files.writeString(path,"synthetic identity fixture only: "+name);
      docs.addObject().put("path",name).put("bytes",Files.size(path)).put("sha256",sha(path));
    }
    Path manifestPath=directory.resolve("manifest.json");JSON.writeValue(manifestPath.toFile(),manifest);
    Path evidence=directory.resolve("proof.json");Files.writeString(evidence,"{\"syntheticEvidenceOnly\":true}");
    ObjectNode qualification=JSON.createObjectNode().put("schema","bst.gebco-bathymetry-qualification/v1").put("status","qualified")
      .put("manifestSha256",sha(manifestPath)).put("recipeFingerprint","synthetic-test")
      .put("encoderImplementationSha256",GebcoBathymetryMain.implementationIdentity());
    var checks=qualification.putObject("checks");
    for(String check:java.util.List.of("globalInventory","integerCoverage","seams","tileSizes","browserReview"))
      checks.putObject(check).put("status","passed").putObject("evidence").put("path","proof.json").put("bytes",Files.size(evidence)).put("sha256",sha(evidence));
    Path qualificationPath=directory.resolve("qualification.json");JSON.writeValue(qualificationPath.toFile(),qualification);
    return new Fixture(manifestPath,qualificationPath);
  }

  @Test void explicitQualifiedBindingRoutesOneTierAndConditionalAttribution() throws Exception {
    var f=fixture();
    var profile=new RbtProfile(new LayerContract(Path.of("config/layer-contract.json")),
      new OsmMappings(Path.of("vendor/rbt-schema/import/osm"),"reference-2026-09"),Set.of("bathymetry_polygon"));
    assertFalse(profile.attribution().contains("GEBCO"));
    try(var inputs=new GebcoBathymetryInputs(f.manifest,f.qualification)) {
      profile.bindGebco(inputs);assertTrue(profile.attribution().contains("GEBCO"));
      var source=com.onthegomap.planetiler.reader.SimpleFeature.create(new org.locationtech.jts.io.WKTReader().read(
        "POLYGON((-10 -10,10 -10,10 10,-10 10,-10 -10))"),Map.of("depth",1000,"depth_max",2000),"gebco_bathymetry_z2","bathymetry_polygon",1);
      var factory=new com.onthegomap.planetiler.FeatureCollector.Factory(com.onthegomap.planetiler.config.PlanetilerConfig.defaults(),
        com.onthegomap.planetiler.stats.Stats.inMemory());
      var collector=factory.get(source);profile.processFeature(source,collector);
      var feature=collector.iterator().next();assertEquals(2,feature.getMinZoom());assertEquals(2,feature.getMaxZoom());
      assertEquals(1000,feature.getAttrsAtZoom(2).get("depth"));
      assertEquals(0,profile.processingFailures());profile.verifyGebco();
      assertTrue(profile.extraArchiveMetadata().containsKey("rbt:bathymetry_qualification_sha256"));
    } finally {profile.closeLookups();}
  }

  @Test void candidateOrChangedEvidenceCannotEnterNormalBuild() throws Exception {
    var f=fixture();Files.writeString(root.resolve("proof.json"),"changed");
    assertThrows(IllegalArgumentException.class,()->new GebcoBathymetryInputs(f.manifest,f.qualification));
  }

  @Test void unapprovedStatusAndChangedEncoderAreRejected() throws Exception {
    var f=fixture();var state=(ObjectNode)JSON.readTree(f.qualification.toFile());
    state.put("status","candidate");JSON.writeValue(f.qualification.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->new GebcoBathymetryInputs(f.manifest,f.qualification));
    state.put("status","qualified").put("encoderImplementationSha256","incorrect");JSON.writeValue(f.qualification.toFile(),state);
    assertThrows(IllegalArgumentException.class,()->new GebcoBathymetryInputs(f.manifest,f.qualification));
  }

  @Test void changedTierIsRejectedAndNoDefaultBindingIsImplicit() throws Exception {
    var f=fixture();Files.writeString(root.resolve("z8.gpkg"),"changed");
    assertThrows(IllegalArgumentException.class,()->new GebcoBathymetryInputs(f.manifest,f.qualification));
    assertFalse(GebcoBathymetryInputs.requested(com.onthegomap.planetiler.config.Arguments.of(Map.of())));
  }

  @Test void portableApprovedSelectorSupportsAutoStrictAndExplicitRollback() throws Exception {
    var f=fixture();var selector=writeSelector(f);
    var raw=com.onthegomap.planetiler.config.Arguments.of("gebco_selector",selector.toString());
    var selected=GebcoBathymetryInputs.resolveSelection(raw,true);assertTrue(GebcoBathymetryInputs.requested(selected));
    try(var binding=GebcoBathymetryInputs.open(selected)) {assertEquals(sha(selector),binding.provenance.get("selectionSha256"));}
    var rollback=com.onthegomap.planetiler.config.Arguments.of("bathymetry_source","natural-earth").orElse(raw);
    assertFalse(GebcoBathymetryInputs.requested(GebcoBathymetryInputs.resolveSelection(rollback,true)));
    var absent=com.onthegomap.planetiler.config.Arguments.of("gebco_selector",root.resolve("absent.json").toString());
    assertFalse(GebcoBathymetryInputs.requested(GebcoBathymetryInputs.resolveSelection(absent,true)));
    var strict=com.onthegomap.planetiler.config.Arguments.of("bathymetry_source","gebco").orElse(absent);
    assertThrows(IllegalArgumentException.class,()->GebcoBathymetryInputs.resolveSelection(strict,true));
    var changed=(ObjectNode)JSON.readTree(f.qualification.toFile());changed.put("syntheticRevision",2);JSON.writeValue(f.qualification.toFile(),changed);
    var raced=assertThrows(IllegalArgumentException.class,()->GebcoBathymetryInputs.open(selected));
    assertTrue(raced.getMessage().contains("Selected GEBCO qualification changed after resolution"));
    Files.writeString(selector,"changed");
    assertThrows(IllegalArgumentException.class,()->GebcoBathymetryInputs.open(selected));
  }

  @Test void publicBathymetryPlanResolvesNaturalEarthOrAnApprovedSelector() throws Exception {
    Path context=Files.createDirectory(root.toRealPath().resolve("ctx"));
    Path abt=Files.createDirectories(context.resolve("test-data/prepared/adapters/abt220")).resolve("prepared.json");
    Path bathymetry=Files.writeString(abt.resolveSibling("natural-earth.gpkg"),"ABT identity fixture");
    var abtReceipt=JSON.createObjectNode().put("status","complete").put("schema","bst.abt220.prepared/v1")
      .put("upstream_commit",PrepareAbtAuxiliary.UPSTREAM);
    var outputs=abtReceipt.putArray("outputs");
    outputs.addObject().put("layer","bathymetry_polygon").put("path",bathymetry.toString())
      .put("bytes",Files.size(bathymetry)).put("sha256",sha(bathymetry));
    outputs.addObject().put("layer","builtup_polygon");
    outputs.addObject().put("layer","landcover_small_polygon");
    JSON.writeValue(abt.toFile(),abtReceipt);
    var request=JSON.createObjectNode();
    var inputs=new LinkedHashSet<Path>();
    var naturalEarth=publicArguments(request,context,inputs);
    assertTrue(naturalEarth.contains("--bathymetry-source=natural-earth"));
    assertEquals(Set.of(abt,bathymetry),inputs);

    var installed=fixture(context.resolve("test-data/prepared/auxiliary/gebco_bathymetry"));
    addSupplementalQualificationEvidence(installed);
    Path defaultSelector=writeSelector(installed);
    inputs.clear();
    var automatic=publicArguments(request,context,inputs);
    assertTrue(automatic.contains("--bathymetry-source=gebco"));
    assertTrue(automatic.contains("--gebco-selection-file="+defaultSelector));
    assertTrue(automatic.contains("--gebco-selection-sha256="+sha(defaultSelector)));
    assertEquals(expectedInputs(installed,defaultSelector),inputs);
    Path landcover=Files.writeString(abt.resolveSibling("landcover.gpkg"),"land-cover identity fixture");
    ((ObjectNode)outputs.get(2)).put("path",landcover.toString()).put("bytes",Files.size(landcover))
      .put("sha256",sha(landcover));
    JSON.writeValue(abt.toFile(),abtReceipt);
    Files.delete(bathymetry);
    inputs.clear();
    PublicRenderInputs.select(request,context,context.resolve("coverage.osm.pbf"),"unused","unused",
      Set.of("bathymetry_polygon","landcover_small_polygon"),new Envelope(-2,2,-2,2),2,3,false,"strict","upstream",inputs);
    var combined=new LinkedHashSet<>(expectedInputs(installed,defaultSelector));
    combined.addAll(List.of(abt,landcover));
    assertEquals(combined,inputs);
    for (int zoom=0;zoom<=8;zoom++) {
      assertFalse(Files.exists(defaultSelector.resolveSibling("z"+zoom+".gpkg.identity.json")),"Planning must stay read-only");
    }

    Path explicit=writeSelector(fixture(root.toRealPath().resolve("other-gebco")));
    request.putObject("auxiliary").put("bathymetrySelection",explicit.toString());
    inputs.clear();
    assertTrue(publicArguments(request,context,inputs).contains("--gebco-selection-file="+explicit));
    assertTrue(inputs.contains(explicit));
    assertFalse(inputs.contains(defaultSelector));
    Files.delete(explicit);
    assertThrows(Exception.class,()->publicArguments(request,context,new LinkedHashSet<>()));
  }

  @Test void publicPlanAndWorkerRejectChangedQualifiedFilesAndSelector() throws Exception {
    Path context=root.toRealPath();
    var f=fixture(context.resolve("gebco"));
    addSupplementalQualificationEvidence(f);
    Path selector=writeSelector(f);
    var request=JSON.createObjectNode();
    request.putObject("auxiliary").put("bathymetrySelection",selector.toString());
    var frozen=publicArguments(request,context,new LinkedHashSet<>());
    for (Path changed : List.of(f.qualification,selector.resolveSibling("proof.json"),selector.resolveSibling("encoder-equivalence.json"),
      selector.resolveSibling("GEBCO_Grid_terms_of_use.pdf"),selector.resolveSibling("z8.gpkg"))) {
      byte[] original=Files.readAllBytes(changed);
      byte[] different=original.clone();
      different[different.length-1]^=1;
      Files.write(changed,different);
      try {
        assertThrows(Exception.class,()->publicArguments(request,context,new LinkedHashSet<>()),changed.toString());
      } finally { Files.write(changed,original); }
    }
    var approved=(ObjectNode)JSON.readTree(selector.toFile());
    approved.put("revision",2);
    JSON.writeValue(selector.toFile(),approved);
    assertNotEquals(frozen,publicArguments(request,context,new LinkedHashSet<>()));
    var worker=Arguments.fromArgsOrConfigFile(frozen.toArray(String[]::new));
    var error=assertThrows(IllegalArgumentException.class,()->GebcoBathymetryInputs.open(
      GebcoBathymetryInputs.resolveSelection(worker,true)));
    assertTrue(error.getMessage().contains("GEBCO selector changed during binding"));
  }

  private static List<String> publicArguments(ObjectNode request,Path context,Set<Path> inputs) throws Exception {
    return PublicRenderInputs.select(request,context,context.resolve("coverage.osm.pbf"),"unused","unused",
      Set.of("bathymetry_polygon"),new Envelope(-2,2,-2,2),2,3,false,"strict","upstream",inputs);
  }

  private static Set<Path> expectedInputs(Fixture f,Path selector) {
    var expected=new LinkedHashSet<>(List.of(selector,f.manifest,f.qualification));
    for (String name : List.of("proof.json","GEBCO_Grid_documentation.pdf","GEBCO_Grid_terms_of_use.pdf",
      "maplibre-ring-budget.json","encoder-equivalence.json")) {
      expected.add(selector.resolveSibling(name));
    }
    for (int zoom=0;zoom<=8;zoom++) expected.add(selector.resolveSibling("z"+zoom+".gpkg"));
    return expected;
  }

  private static void addSupplementalQualificationEvidence(Fixture f) throws Exception {
    var qualification=(ObjectNode)JSON.readTree(f.qualification.toFile());
    for (var entry : Map.of("rendererRingBudget","maplibre-ring-budget.json","encoderEquivalence","encoder-equivalence.json").entrySet()) {
      Path evidence=Files.writeString(f.qualification.resolveSibling(entry.getValue()),"{\"syntheticEvidenceOnly\":true}");
      qualification.putObject(entry.getKey()).put("path",entry.getValue()).put("bytes",Files.size(evidence)).put("sha256",sha(evidence));
    }
    JSON.writeValue(f.qualification.toFile(),qualification);
  }

  private static Path writeSelector(Fixture f) throws Exception {
    Path selector=f.manifest.resolveSibling("selected.source.json");
    var state=JSON.createObjectNode().put("schema","bst.gebco-bathymetry-selection/v1").put("status","approved");
    state.putObject("manifest").put("path",f.manifest.getFileName().toString()).put("bytes",Files.size(f.manifest)).put("sha256",sha(f.manifest));
    state.putObject("qualification").put("path",f.qualification.getFileName().toString()).put("bytes",Files.size(f.qualification)).put("sha256",sha(f.qualification));
    JSON.writeValue(selector.toFile(),state);
    return selector;
  }

  @Test void staticBuildUsesRegionalTiersAndVerifiesOptionalOsmCoverage() throws Exception {
    Path python=Path.of(org.releasablebasemaptiles.rbt.geometry.NativePolygonRepair.defaultPython());
    org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(python),"Installed qualified GIS Python required for actual GeoPackage fixture");
    var f=fixture();
    String create="""
      from pathlib import Path
      import sys
      from osgeo import ogr,osr
      ogr.UseExceptions()
      root=Path(sys.argv[1]);srs=osr.SpatialReference();srs.ImportFromEPSG(4326)
      srs.SetAxisMappingStrategy(osr.OAMS_TRADITIONAL_GIS_ORDER)
      for z in range(9):
          path=root/f'z{z}.gpkg';path.unlink()
          ds=ogr.GetDriverByName('GPKG').CreateDataSource(str(path))
          layer=ds.CreateLayer('bathymetry_polygon',srs,ogr.wkbPolygon)
          for name in ('depth','depth_max'):layer.CreateField(ogr.FieldDefn(name,ogr.OFTInteger))
          feature=ogr.Feature(layer.GetLayerDefn());feature.SetField('depth',1000);feature.SetField('depth_max',2000)
          feature.SetGeometry(ogr.CreateGeometryFromWkt('POLYGON((-10 -10,10 -10,10 10,-10 10,-10 -10))'))
          layer.CreateFeature(feature);feature=None;layer=None;ds=None
      """;
    var process=new ProcessBuilder(python.toString(),"-B","-c",create,root.toString()).redirectErrorStream(true).start();
    String log=new String(process.getInputStream().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
    assertEquals(0,process.waitFor(),log);
    var manifest=(ObjectNode)JSON.readTree(f.manifest.toFile());
    for(var row:manifest.path("outputs")) {
      Path path=root.resolve(row.path("path").asText());((ObjectNode)row).put("bytes",Files.size(path)).put("sha256",sha(path));
    }
    JSON.writeValue(f.manifest.toFile(),manifest);
    var qualification=(ObjectNode)JSON.readTree(f.qualification.toFile());qualification.put("manifestSha256",sha(f.manifest));
    JSON.writeValue(f.qualification.toFile(),qualification);
    Path output=root.resolve("regional.mbtiles");
    List<String> base=List.of("--layers=bathymetry_polygon","--gebco-manifest="+f.manifest,"--gebco-qualification="+f.qualification,
      "--bounds=-2,-2,2,2","--minzoom=2","--maxzoom=3","--threads=2");
    staticBuild(base,output,"--osm-path="+root.resolve("deliberately-absent.osm.pbf"));
    var receipt=JSON.readTree(Path.of(output+".build.json").toFile());
    assertFalse(receipt.path("osmPbfSourceRead").asBoolean(true));
    assertEquals("qualified-static-GEBCO-artifact",receipt.path("inputKind").asText());
    assertEquals(1,receipt.path("auxiliaryInputs").size());assertEquals("gebco_bathymetry",receipt.path("auxiliaryInputs").get(0).path("id").asText());
    assertEquals(2026,receipt.path("bathymetry").path("epoch").asInt());
    assertEquals("synthetic-low-mask",receipt.path("bathymetry").path("oceanMaskPins").path("low").path("sha256").asText());
    assertEquals("synthetic-high-mask",receipt.path("bathymetry").path("oceanMaskPins").path("high").path("sha256").asText());
    assertTrue(receipt.path("bathymetry").path("limitations").asText().contains("not for navigation"));
    try(var connection=java.sql.DriverManager.getConnection("jdbc:sqlite:"+output)) {
      try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT value FROM metadata WHERE name='rbt:bathymetry_source_doi'")) {
        assertTrue(rows.next());assertEquals("10.5285/4f68d5c7-45eb-f999-e063-7086abc036fa",rows.getString(1));
      }
      try(var statement=connection.createStatement();var rows=statement.executeQuery("SELECT zoom_level,count(*) FROM tiles GROUP BY zoom_level ORDER BY zoom_level")) {
        assertTrue(rows.next());assertEquals(2,rows.getInt(1));assertEquals(4,rows.getInt(2));
        assertTrue(rows.next());assertEquals(3,rows.getInt(1));assertEquals(4,rows.getInt(2));assertFalse(rows.next());
      }
    }

    Path coverage=Files.copy(Path.of("src/test/resources/fixtures/complete-river.osm.pbf"),root.resolve("coverage.osm.pbf"));
    Path sourceReceipt=root.resolve("portable-osm.source.json");
    String coverageSha=sha(coverage);
    var portable=JSON.createObjectNode().put("schema","bst.rbt.osm-import/v1").put("status","complete")
      .put("path",coverage.toString()).put("bytes",Files.size(coverage)).put("sha256",coverageSha);
    portable.putObject("validation").put("full_parse",true);
    portable.putObject("import").put("scope","regional");
    var identity=JSON.valueToTree(SourceAcquisitionSupport.identity(coverage));
    portable.set("source_stamp",identity);
    portable.set("fileIdentity",identity);
    JSON.writeValue(sourceReceipt.toFile(),portable);
    String coverageArgument="--osm-path="+coverage, receiptArgument="--osm-receipt="+sourceReceipt;
    Path coverageOutput=root.resolve("regional-with-coverage.mbtiles");
    staticBuild(base,coverageOutput,coverageArgument,receiptArgument);
    var coverageBuild=JSON.readTree(Path.of(coverageOutput+".build.json").toFile());
    assertFalse(coverageBuild.path("osmPbfSourceRead").asBoolean(true));
    assertEquals("qualified-static-GEBCO-artifact",coverageBuild.path("inputKind").asText());
    assertTrue(Files.isSameFile(f.manifest,Path.of(coverageBuild.path("input").asText())));
    assertEquals(coverageSha,coverageBuild.path("inputProvenance").path("sha256").asText());
    Path rejectedOutput=root.resolve("rejected.mbtiles");
    var missingPath=assertThrows(IllegalArgumentException.class,()->staticBuild(base,rejectedOutput,receiptArgument));
    assertTrue(missingPath.getMessage().contains("explicit --osm-path"));
    portable.put("status","candidate");
    JSON.writeValue(sourceReceipt.toFile(),portable);
    var invalid=assertThrows(IllegalArgumentException.class,()->staticBuild(base,rejectedOutput,coverageArgument,receiptArgument));
    assertTrue(invalid.getMessage().contains("Explicit OSM receipt differs"));
    portable.put("status","complete");
    JSON.writeValue(sourceReceipt.toFile(),portable);
    Files.write(coverage,new byte[]{0},java.nio.file.StandardOpenOption.APPEND);
    var changed=assertThrows(IllegalArgumentException.class,()->staticBuild(base,rejectedOutput,coverageArgument,receiptArgument));
    assertTrue(changed.getMessage().contains("Explicit OSM receipt differs"));
    assertFalse(Files.exists(rejectedOutput));
  }

  private static void staticBuild(List<String> base,Path output,String... inputs) throws Exception {
    var arguments=new ArrayList<>(base);
    arguments.addAll(List.of(inputs));
    arguments.add("--output="+output.toString().replace('\\','/'));
    arguments.add("--tmpdir="+output.resolveSibling(output.getFileName()+".work"));
    RbtMain.main(arguments.toArray(String[]::new));
  }
}
