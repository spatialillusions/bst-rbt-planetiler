package org.releasablebasemaptiles.rbt;

import static org.junit.jupiter.api.Assertions.*;
import com.onthegomap.planetiler.VectorTile;
import java.util.ArrayList;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.io.WKTReader;

class GebcoBathymetryTest {
  @org.junit.jupiter.api.io.TempDir java.nio.file.Path temporary;
  @Test void fourHomogeneousShardsDissolveWithoutArtificialContourEdges() throws Exception {
    var features=new ArrayList<VectorTile.Feature>(); var reader=new WKTReader();
    for(int y=0;y<2;y++)for(int x=0;x<2;x++) {
      String polygon="POLYGON((%d %d,%d %d,%d %d,%d %d,%d %d))".formatted(
        x*32,y*32,(x+1)*32,y*32,(x+1)*32,(y+1)*32,x*32,(y+1)*32,x*32,y*32);
      features.add(new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(reader.read(polygon)),Map.of("depth",1000,"depth_max",2000)));
    }
    var output=GebcoBathymetryMain.dissolve(features,8);
    assertEquals(1,output.size()); var geometry=output.getFirst().geometry().decode();
    assertTrue(geometry.isValid()); assertEquals(4096,geometry.getArea());
    assertEquals(256,geometry.getBoundary().getLength());
    assertFalse(geometry.getBoundary().covers(reader.read("POINT(32 32)")));
  }
  @Test void dissolvePreservesDistinctDepthOwnershipAtSharedBoundary() throws Exception {
    var reader=new WKTReader();
    var left=new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(reader.read("POLYGON((0 0,32 0,32 64,0 64,0 0))")),Map.of("depth",200,"depth_max",1000));
    var right=new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(reader.read("POLYGON((32 0,64 0,64 64,32 64,32 0))")),Map.of("depth",1000,"depth_max",2000));
    var output=GebcoBathymetryMain.dissolve(java.util.List.of(left,right),8);
    assertEquals(2,output.size());
    var a=output.get(0).geometry().decode();var b=output.get(1).geometry().decode();
    assertEquals(0,a.intersection(b).getArea());assertEquals(4096,a.union(b).getArea());
    assertEquals(64,a.getBoundary().intersection(b.getBoundary()).getLength());
  }

  @Test void sdkSwallowedPostProcessFailureCannotReceiveCandidateStatus() throws Exception {
    var delegate=new GebcoBathymetryMain.BathymetryProfile(Map.of("gebco",0));
    var malformed=new VectorTile.Feature("bathymetry_polygon",0,
      VectorTile.encodeGeometry(new WKTReader().read("POINT(1 1)")),Map.of("depth",1000,"depth_max",2000));
    var profile=new com.onthegomap.planetiler.Profile() {
      @Override public void processFeature(com.onthegomap.planetiler.reader.SourceFeature source,com.onthegomap.planetiler.FeatureCollector collector) {
        delegate.processFeature(source,collector);
      }
      @Override public Map<String,java.util.List<VectorTile.Feature>> postProcessTileFeatures(com.onthegomap.planetiler.geo.TileCoord tile,Map<String,java.util.List<VectorTile.Feature>> features) {
        return delegate.postProcessTileFeatures(tile,Map.of("bathymetry_polygon",java.util.List.of(malformed)));
      }
    };
    var input=temporary.resolve("input.geojson");
    java.nio.file.Files.writeString(input,"""
      {"type":"Feature","properties":{"depth":1000,"depth_max":2000},"geometry":{"type":"Polygon","coordinates":[[[-20,-20],[20,-20],[20,20],[-20,20],[-20,-20]]]}}
      """);
    var builder=com.onthegomap.planetiler.Planetiler.create(com.onthegomap.planetiler.config.Arguments.fromArgs(
      "--threads=2","--minzoom=0","--maxzoom=0","--tmpdir="+temporary.resolve("scratch")))
      .setProfile(profile).addGeoJsonSource("gebco",input).setOutput(temporary.resolve("candidate.mbtiles"));
    builder.run();
    assertTrue(delegate.processingFailures.sum()>0);
    assertEquals("rejected-processing-failures",GebcoBathymetryMain.qualificationStatus(delegate,
      SdkGeometryLosses.from(builder.stats().dataErrors(),Map.of())));
  }

  @Test void absoluteForwardSlashOutputOverridesSdkDriveLetterUriAmbiguity() {
    var output=temporary.resolve("absolute output.mbtiles").toAbsolutePath();
    String input=output.toString().replace('\\','/');
    var args=GebcoBathymetryMain.withLocalOutput(com.onthegomap.planetiler.config.Arguments.of("output",input),output);
    var config=com.onthegomap.planetiler.archive.TileArchiveConfig.from(args.getString("output","",null));
    assertEquals(output,config.getLocalPath());
  }

  @Test void jointFacesRemoveQuantizedClassOverlapDeterministically() throws Exception {
    var reader=new WKTReader();
    var shallow=new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(reader.read("POLYGON((0 0,32 0,32.0625 32,32 64,0 64,0 0))")),Map.of("depth",200,"depth_max",1000));
    var deep=new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(reader.read("POLYGON((32 0,64 0,64 64,32 64,32 0))")),Map.of("depth",1000,"depth_max",2000));
    var output=GebcoBathymetryMain.dissolve(java.util.List.of(deep,shallow),8);
    var reversed=GebcoBathymetryMain.dissolve(java.util.List.of(shallow,deep),8);
    assertEquals(2,output.size());
    var a=output.get(0).geometry().decode();var b=output.get(1).geometry().decode();
    assertEquals(0,a.intersection(b).getArea());assertEquals(4096,a.union(b).getArea());
    assertTrue(a.covers(reader.read("POINT(32.03125 32)")));
    for(int i=0;i<output.size();i++)assertArrayEquals(output.get(i).geometry().commands(),reversed.get(i).geometry().commands());
  }

  @Test void jointPartitionDoesNotFillAnUnownedHole() throws Exception {
    var polygon=new WKTReader().read("POLYGON((0 0,64 0,64 64,0 64,0 0),(16 16,16 32,32 32,32 16,16 16))");
    var feature=new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(polygon),Map.of("depth",1000,"depth_max",2000));
    var output=GebcoBathymetryMain.dissolve(java.util.List.of(feature),8);
    var geometry=output.getFirst().geometry().decode();
    assertEquals(3840,geometry.getArea());assertFalse(geometry.covers(new WKTReader().read("POINT(24 24)")));
  }

  @Test void globalClipPlaneNodesAreIdenticalInEitherEdgeDirection() {
    long units=4096*4;
    var a=new org.locationtech.jts.geom.Coordinate(-100d/units,103d/units);
    var b=new org.locationtech.jts.geom.Coordinate(17000d/units,12961d/units);
    var forward=GebcoTileLattice.nodeCoordinates(new org.locationtech.jts.geom.Coordinate[]{a,b},units,false);
    var reverse=GebcoTileLattice.nodeCoordinates(new org.locationtech.jts.geom.Coordinate[]{b,a},units,false);
    assertEquals(forward.length,reverse.length);assertTrue(forward.length>10);
    for(int i=0;i<forward.length;i++)assertEquals(forward[i],reverse[reverse.length-1-i]);
    for(var point:forward) { assertEquals(Math.rint(point.x*units),point.x*units);assertEquals(Math.rint(point.y*units),point.y*units); }
  }

  @Test void simultaneousClipPlaneCrossingsAndCollapsedRingsAreHandled() {
    long units=8192;
    var result=GebcoTileLattice.nodeCoordinates(new org.locationtech.jts.geom.Coordinate[]{
      new org.locationtech.jts.geom.Coordinate(0,0),new org.locationtech.jts.geom.Coordinate(1,1)},units,false);
    for(int i=1;i<result.length;i++)assertNotEquals(result[i-1],result[i]);
    var tiny=GebcoTileLattice.nodeCoordinates(new org.locationtech.jts.geom.Coordinate[]{
      new org.locationtech.jts.geom.Coordinate(0,0),new org.locationtech.jts.geom.Coordinate(.1/units,0),
      new org.locationtech.jts.geom.Coordinate(0,.1/units),new org.locationtech.jts.geom.Coordinate(0,0)},units,true);
    assertEquals(0,tiny.length);
    assertEquals(GebcoTileLattice.interpolate(10,9,6,12),GebcoTileLattice.interpolate(19,-9,-6,-12));
  }

  @Test void actualWorldAndSixReducedIntegerFixturesPreservePhysicalSupportedUnion() throws Exception {
    byte[] bytes;
    try(var stream=new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(
        java.nio.file.Path.of("src/test/resources/fixtures/gebco-z0-input.pbf.gz")))) {bytes=stream.readAllBytes();}
    verifyPhysicalPartition(VectorTile.decode(bytes));
    var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(java.nio.file.Path.of(
      "src/test/resources/fixtures/gebco-z0-integer-partition.json").toFile());
    for(String name:java.util.List.of("crop-0","crop-1","crop-3","crop-4","crop-5","crop-6")) {
      var features=new ArrayList<VectorTile.Feature>();
      var rows=json.path(name).path("bands").fields();
      while(rows.hasNext()) {
        var row=rows.next();int depth=Integer.parseInt(row.getKey());
        var geometry=new org.locationtech.jts.io.WKBReader().read(java.util.HexFormat.of().parseHex(row.getValue().asText()));
        geometry=org.locationtech.jts.geom.util.AffineTransformation.scaleInstance(1d/16,1d/16).transform(geometry);
        geometry=geometry.norm().reverse();
        features.add(new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(geometry),Map.of("depth",depth,"depth_max",depth==200?1000:depth+1000)));
      }
      verifyPhysicalPartition(features);
    }
  }

  @Test void actualLegalMultiSectorContactsHaveExactCertificate() throws Exception {
    for(int xy:new int[]{0,1}) {
      byte[] bytes;
      try(var stream=new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(java.nio.file.Path.of(
          "src/test/resources/fixtures/gebco-hard-z1-"+xy+"-"+xy+"-input.pbf.gz")))) {bytes=stream.readAllBytes();}
      var input=VectorTile.decode(bytes);var grouped=new java.util.TreeMap<Integer,java.util.List<org.locationtech.jts.geom.Geometry>>();
      var translate=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(xy*256d,xy*256d);
      for(var feature:input)grouped.computeIfAbsent(((Number)feature.tags().get("depth")).intValue(),ignored->new ArrayList<>()).add(translate.transform(feature.geometry().decode()));
      var grid=new org.locationtech.jts.geom.PrecisionModel(16);
      var bands=grouped.values().stream().map(rows->org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(rows,grid)).toList();
      var support=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(bands,grid);
      var result=new ArrayList<org.locationtech.jts.geom.Geometry>();
      for(var feature:GebcoBathymetryMain.partitionAtTile(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(xy,xy,1),input))result.add(translate.transform(feature.geometry().decode()));
      assertTrue(GebcoBathymetryMain.exactSharedBoundaryCertificate(result,support,16));
    }
  }

  @Test void actualHighSupportCorrectionMustRetainIntegerVertices() throws Exception {
    byte[] bytes;
    try(var stream=new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(java.nio.file.Path.of(
        "src/test/resources/fixtures/gebco-high-z8-17-132-input.pbf.gz")))) {bytes=stream.readAllBytes();}
    var input=VectorTile.decode(bytes);
    var output=GebcoBathymetryMain.partitionAtTile(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(17,132,8),input);
    var translation=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(17*256d,132*256d);
    var grouped=new java.util.TreeMap<Integer,java.util.List<org.locationtech.jts.geom.Geometry>>();
    for(var feature:input)grouped.computeIfAbsent(((Number)feature.tags().get("depth")).intValue(),k->new ArrayList<>()).add(translation.transform(feature.geometry().decode()));
    var bands=grouped.values().stream().map(rows->org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(rows,new org.locationtech.jts.geom.PrecisionModel(16))).toList();
    var support=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(bands,new org.locationtech.jts.geom.PrecisionModel(16));
    var actual=new ArrayList<org.locationtech.jts.geom.Geometry>();for(var feature:output)actual.add(translation.transform(feature.geometry().decode()));
    assertTrue(GebcoBathymetryMain.exactSharedBoundaryCertificate(actual,support,16));
    var profile=new GebcoBathymetryMain.BathymetryProfile(java.util.Map.of());
    profile.postProcessTileFeatures(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(17,132,8),java.util.Map.of("bathymetry_polygon",input));
    var evidence=profile.reconciliationSamples.peek();
    var junction=(java.util.Map<?,?>)evidence.get("constrainedSupportJunctions");
    assertEquals(1,((Number)junction.get("count")).intValue());
    assertEquals(0,((Number)junction.get("canonicalSupportXorMvt")).intValue());
    assertTrue(((Number)junction.get("maximumDisplacementMvt")).doubleValue()<.062);
    assertEquals(0,profile.processingFailures.sum());
  }

  @Test void constrainedJunctionRejectsBeyondHotpixelOrUnrelatedRoundedVertex() throws Exception {
    var reader=new WKTReader();var support=reader.read("POLYGON((0 0,4 0,0 4,0 0))");
    var near=reader.read("POLYGON((3 0,12 1,12 0,3 0))");
    assertEquals(new org.locationtech.jts.geom.Coordinate(4,0),GebcoBathymetryMain.constrainedSupportEndpoint(support,java.util.List.of(near),new org.locationtech.jts.geom.Coordinate(3.9,.1),1));
    var beyond=reader.read("POLYGON((1 0,5 1,5 0,1 0))");
    assertThrows(IllegalArgumentException.class,()->GebcoBathymetryMain.constrainedSupportEndpoint(support,java.util.List.of(beyond),new org.locationtech.jts.geom.Coordinate(3.4,.6),1));
    var middle=reader.read("POLYGON((0 1,7 4,7 0,0 1))");
    assertThrows(IllegalArgumentException.class,()->GebcoBathymetryMain.constrainedSupportEndpoint(support,java.util.List.of(middle),new org.locationtech.jts.geom.Coordinate(2.1,1.9),1));
    assertThrows(IllegalArgumentException.class,()->GebcoBathymetryMain.constrainedSupportEndpoint(support,java.util.List.of(near),new org.locationtech.jts.geom.Coordinate(3.9,.11),1));
  }

  @Test void actualIntegerPortrayalIsInwardAndLocksEveryHighBuffer() throws Exception {
    try(var zip=new java.util.zip.ZipFile("src/test/resources/fixtures/gebco-integer-portrayal-cases.zip");
        var proof=new java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(temporary.resolve("gebco-v7-real-portrayal.zip")))) {
      var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(zip.getInputStream(zip.getEntry("cases.json")));
      for(var row:json.path("high")) {
        byte[] bytes;try(var stream=new java.util.zip.GZIPInputStream(zip.getInputStream(zip.getEntry(row.path("path").asText())))) {bytes=stream.readAllBytes();}
        var input=VectorTile.decode(bytes);var events=new ArrayList<java.util.Map<String,Object>>();
        var result=GebcoTilePortrayal.apply(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(row.path("x").asInt(),row.path("y").asInt(),row.path("z").asInt()),input,events::add);
        assertFalse(events.isEmpty(),row.toString());
        var tile=new VectorTile().addLayerFeatures("bathymetry_polygon",result).encode();
        var packed=new java.io.ByteArrayOutputStream();try(var gzip=new java.util.zip.GZIPOutputStream(packed)) {gzip.write(tile);}
        proof.putNextEntry(new java.util.zip.ZipEntry(row.path("path").asText()));proof.write(packed.toByteArray());proof.closeEntry();
        for(var feature:result) {
          var g=feature.geometry().decode();assertTrue(g.isValid());
          for(var c:g.getCoordinates()) {assertEquals(Math.rint(c.x*16),c.x*16);assertEquals(Math.rint(c.y*16),c.y*16);}
        }
      }
      byte[] bytes;try(var stream=new java.util.zip.GZIPInputStream(zip.getInputStream(zip.getEntry("0-0-0.pbf.gz")))) {bytes=stream.readAllBytes();}
      var input=VectorTile.decode(bytes);var events=new ArrayList<java.util.Map<String,Object>>();
      var result=GebcoTilePortrayal.periodicCore(input,events::add);
      assertEquals(0,((Number)events.getFirst().get("ownedCoreXorMvtArea")).intValue());
      assertEquals(0,((Number)events.getFirst().get("fullPeriodicStripXorMvtArea")).intValue());
      assertEquals(input.size(),result.size());
      var tile=new VectorTile().addLayerFeatures("bathymetry_polygon",result).encode();var packed=new java.io.ByteArrayOutputStream();
      try(var gzip=new java.util.zip.GZIPOutputStream(packed)) {gzip.write(tile);}
      proof.putNextEntry(new java.util.zip.ZipEntry("0-0-0.pbf.gz"));proof.write(packed.toByteArray());proof.closeEntry();
    }
  }

  @Test void portrayalRejectsFractionalPeriodicCutsAndKeepsSharedVertices() throws Exception {
    var fractional=new WKTReader().read("POLYGON((0 0,256 0,256 255.9375,0 0))");
    var feature=new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(fractional.norm().reverse()),java.util.Map.of("depth",1000,"depth_max",2000));
    assertThrows(IllegalArgumentException.class,()->GebcoTilePortrayal.periodicCore(java.util.List.of(feature),m->{}));
    try(var zip=new java.util.zip.ZipFile("src/test/resources/fixtures/gebco-integer-portrayal-cases.zip")) {
      byte[] bytes;try(var stream=new java.util.zip.GZIPInputStream(zip.getInputStream(zip.getEntry("7-37-84.pbf.gz")))) {bytes=stream.readAllBytes();}
      for(var f:VectorTile.decode(bytes))if(((Number)f.tags().get("depth")).intValue()==200) {
        var geometry=f.geometry().decode();var parts=new ArrayList<org.locationtech.jts.geom.Geometry>();
        for(int i=0;i<geometry.getNumGeometries();i++)parts.add(geometry.getGeometryN(i));
        for(var value:parts) {
          var polygon=(org.locationtech.jts.geom.Polygon)value;
          var locked=new java.util.HashSet<GebcoTilePortrayal.Point>();
          for(var c:polygon.getCoordinates())locked.add(new GebcoTilePortrayal.Point(Math.round(c.x*16),Math.round(c.y*16)));
          assertEquals(polygon,GebcoTilePortrayal.reduce(polygon,locked));
        }
      }
    }
  }

  @Test void inwardEarsKeepAnUnknownHoleBesideTheShore() {
    var factory=new org.locationtech.jts.geom.GeometryFactory();var points=new ArrayList<org.locationtech.jts.geom.Coordinate>();
    for(int i=0;i<600;i++) {
      var c=new org.locationtech.jts.geom.Coordinate(Math.round(2048+1800*Math.cos(i*2*Math.PI/600))/16d,Math.round(2048+1800*Math.sin(i*2*Math.PI/600))/16d);
      if(points.isEmpty()||!points.getLast().equals2D(c))points.add(c);
    }
    points.add(points.getFirst().copy());
    var hole=factory.createLinearRing(new org.locationtech.jts.geom.Coordinate[]{
      new org.locationtech.jts.geom.Coordinate(2047d/16,3845d/16),new org.locationtech.jts.geom.Coordinate(2047d/16,3847d/16),
      new org.locationtech.jts.geom.Coordinate(2049d/16,3847d/16),new org.locationtech.jts.geom.Coordinate(2049d/16,3845d/16),new org.locationtech.jts.geom.Coordinate(2047d/16,3845d/16)});
    var source=factory.createPolygon(factory.createLinearRing(points.toArray(org.locationtech.jts.geom.Coordinate[]::new)),new org.locationtech.jts.geom.LinearRing[]{hole});
    assertTrue(source.isValid());var result=GebcoTilePortrayal.reduce(source,java.util.Set.of());
    assertTrue(result.isValid());assertEquals(1,result.getNumInteriorRing());
    assertEquals(0,result.difference(source).getArea());
    assertFalse(result.covers(factory.createPoint(new org.locationtech.jts.geom.Coordinate(2048d/16,3846d/16))));
  }

  @Test void implementationIdentityBindsActualGeometryOverridesAndGuardsNewOverrides() throws Exception {
    var bound=GebcoBathymetryMain.implementationClasses();
    for(var overlay:java.util.List.of(VectorTile.class,com.onthegomap.planetiler.collection.FeatureGroup.class,
        com.onthegomap.planetiler.geo.GeoUtils.class,com.onthegomap.planetiler.render.FeatureRenderer.class))
      for(var member:overlay.getNestMembers())assertTrue(bound.contains(member),member.getName());
    var directory=java.nio.file.Path.of(GebcoBathymetryMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
    assertTrue(java.nio.file.Files.isDirectory(directory));var prefix=directory.resolve("com/onthegomap/planetiler");
    var own=new java.util.TreeSet<String>();
    try(var files=java.nio.file.Files.walk(prefix)) {
      files.filter(p->p.toString().endsWith(".class")&&!p.getFileName().toString().contains("$")).forEach(p->{
        var name=prefix.relativize(p).toString().replace('\\','/');
        if(!name.startsWith("reader/osm/"))own.add(name);
      });
    }
    // Keep an explicit inventory. A new overlay must be classified even if
    // it lives in an existing SDK package.
    assertEquals(new java.util.TreeSet<>(java.util.List.of("RbtPrecision.class","RbtNodeCoordinates.class","RbtMultipolygonAudit.class",
      "VectorTile.class","archive/TileArchives.class","archive/TileArchiveWriter.class","collection/FeatureGroup.class",
      "geo/GeoUtils.class","render/FeatureRenderer.class")),own);
    for(var archiveHook:java.util.List.of(com.onthegomap.planetiler.archive.TileArchives.class,
        com.onthegomap.planetiler.archive.TileArchiveWriter.class))
      for(var member:archiveHook.getNestMembers())assertFalse(bound.contains(member),member.getName());
  }

  @Test void unboundGebcoArchiveUsesTheSdkWriter() throws Exception {
    // The static GEBCO encoder does not install an RbtMain archive binding.
    // The managed checkpoint hook and archive factory must leave this path alone.
    var output=temporary.resolve("unbound.pmtiles");
    var config=com.onthegomap.planetiler.config.PlanetilerConfig.defaults();
    try(var archive=com.onthegomap.planetiler.archive.TileArchives.newWriter(output.toUri().toString(),config)) {
      assertInstanceOf(com.onthegomap.planetiler.pmtiles.WriteablePmtiles.class,archive);
      DirectTileArchive.sealBeforeEncoding(archive);
    }
  }

  @Test void exactCertificateRejectsCrossingsHangingNodesContainmentAndOverlap() throws Exception {
    var reader=new WKTReader();
    var a=reader.read("POLYGON((0 0,10 0,10 10,0 10,0 0))");
    for(String wkt:java.util.List.of(
        "POLYGON((5 -2,12 5,5 12,-2 5,5 -2))",
        "POLYGON((2 2,8 2,8 8,2 8,2 2))",
        "POLYGON((5 0,15 0,15 10,5 10,5 0))",
        "POLYGON((10 2,14 2,14 8,10 8,10 2))",
        "POLYGON((10 0,20 0,20 10,10 10,10 5,10 0))")) {
      var b=reader.read(wkt);var values=java.util.List.of(a,b);
      var support=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(values,new org.locationtech.jts.geom.PrecisionModel());
      assertFalse(GebcoBathymetryMain.exactSharedBoundaryCertificate(values,support,1),wkt);
    }
    var neighbor=reader.read("POLYGON((10 0,20 0,20 10,10 10,10 0))");
    var legal=java.util.List.of(a,neighbor);
    assertTrue(GebcoBathymetryMain.exactSharedBoundaryCertificate(legal,a.union(neighbor),1));
  }

  private static void verifyPhysicalPartition(java.util.List<VectorTile.Feature> input) throws Exception {
    var grouped=new java.util.TreeMap<Integer,java.util.List<org.locationtech.jts.geom.Geometry>>();
    for(var feature:input)grouped.computeIfAbsent(((Number)feature.tags().get("depth")).intValue(),ignored->new ArrayList<>()).add(feature.geometry().decode());
    var grid=new org.locationtech.jts.geom.PrecisionModel(16);
    var bands=grouped.values().stream().map(rows->org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(rows,grid)).toList();
    var expected=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(bands,grid);
    var output=GebcoBathymetryMain.dissolve(input,0);var decoded=new ArrayList<org.locationtech.jts.geom.Geometry>();
    for(var feature:output) {
      var geometry=feature.geometry().decode();decoded.add(geometry);
      for(var coordinate:geometry.getCoordinates()) {assertEquals(Math.rint(coordinate.x*16),coordinate.x*16);assertEquals(Math.rint(coordinate.y*16),coordinate.y*16);}
    }
    var actual=org.locationtech.jts.operation.overlayng.UnaryUnionNG.union(decoded,new org.locationtech.jts.geom.PrecisionModel());
    assertEquals(0,org.locationtech.jts.operation.overlayng.OverlayNG.overlay(expected,actual,
      org.locationtech.jts.operation.overlayng.OverlayNG.SYMDIFFERENCE,new org.locationtech.jts.geom.PrecisionModel()).getArea());
    assertTrue(org.locationtech.jts.coverage.CoverageValidator.isValid(decoded.toArray(org.locationtech.jts.geom.Geometry[]::new)));
  }

  @Test void realCompactPartitionIsInvariantAcrossNeighborStoredBufferOrigins() throws Exception {
    var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(java.nio.file.Path.of(
      "src/test/resources/fixtures/gebco-z0-integer-partition.json").toFile()).path("crop-1").path("bands");
    for(var pair:java.util.List.of(new int[][]{{2174,-1779,0,0},{-1922,-1779,1,0}},new int[][]{{-1312,1707,0,0},{-1312,-2389,0,1}})) {
    java.util.Map<Integer,org.locationtech.jts.geom.Geometry> baseline=null;
    for(int[] offset:pair) {
      var features=new ArrayList<VectorTile.Feature>();var entries=json.fields();
      while(entries.hasNext()) {
        var entry=entries.next();int depth=Integer.parseInt(entry.getKey());
        var geometry=new org.locationtech.jts.io.WKBReader().read(java.util.HexFormat.of().parseHex(entry.getValue().asText()));
        geometry=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(offset[0],offset[1]).transform(geometry);
        geometry=sourcePreNodeAndClip(geometry,1,offset[2],offset[3]);
        features.add(new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(geometry),Map.of("depth",depth,"depth_max",depth==200?1000:depth+1000)));
      }
      var current=new java.util.TreeMap<Integer,org.locationtech.jts.geom.Geometry>();
      for(var feature:GebcoBathymetryMain.partitionAtTile(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(offset[2],offset[3],1),features))current.put(((Number)feature.tags().get("depth")).intValue(),
        org.locationtech.jts.geom.util.AffineTransformation.translationInstance(-offset[0]/16d,-offset[1]/16d).transform(feature.geometry().decode()));
      if(baseline==null)baseline=current;
      else for(var entry:baseline.entrySet())assertEquals(0,org.locationtech.jts.operation.overlayng.OverlayNG.overlay(entry.getValue(),current.get(entry.getKey()),
        org.locationtech.jts.operation.overlayng.OverlayNG.SYMDIFFERENCE,new org.locationtech.jts.geom.PrecisionModel()).getArea(),java.util.Arrays.toString(offset));
    }
    }
  }

  @Test void realCompactPartitionHasSameOwnershipAtPeriodicDatelineOrigins() throws Exception {
    var json=new com.fasterxml.jackson.databind.ObjectMapper().readTree(java.nio.file.Path.of(
      "src/test/resources/fixtures/gebco-z0-integer-partition.json").toFile()).path("crop-1").path("bands");
    for(int zoom:new int[]{0,1,2,4,8}) {
    java.util.Map<Integer,org.locationtech.jts.geom.Geometry> baseline=null;
    for(int[] offset:java.util.List.of(new int[]{-1922,-1779,0},new int[]{2174,-1779,(1<<zoom)-1})) {
      var features=new ArrayList<VectorTile.Feature>();var entries=json.fields();
      while(entries.hasNext()) {
        var entry=entries.next();int depth=Integer.parseInt(entry.getKey());
        var geometry=new org.locationtech.jts.io.WKBReader().read(java.util.HexFormat.of().parseHex(entry.getValue().asText()));
        geometry=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(offset[0],offset[1]).transform(geometry);
        geometry=sourcePreNodeAndClip(geometry,zoom,offset[2],0);
        features.add(new VectorTile.Feature("bathymetry_polygon",0,VectorTile.encodeGeometry(geometry),Map.of("depth",depth,"depth_max",depth==200?1000:depth+1000)));
      }
      var current=new java.util.TreeMap<Integer,org.locationtech.jts.geom.Geometry>();
      for(var feature:GebcoBathymetryMain.partitionAtTile(com.onthegomap.planetiler.geo.TileCoord.ofXYZ(offset[2],0,zoom),features))current.put(((Number)feature.tags().get("depth")).intValue(),
        org.locationtech.jts.geom.util.AffineTransformation.translationInstance(-offset[0]/16d,-offset[1]/16d).transform(feature.geometry().decode()));
      if(baseline==null)baseline=current;
      else for(var entry:baseline.entrySet())assertEquals(0,org.locationtech.jts.operation.overlayng.OverlayNG.overlay(entry.getValue(),current.get(entry.getKey()),
        org.locationtech.jts.operation.overlayng.OverlayNG.SYMDIFFERENCE,new org.locationtech.jts.geom.PrecisionModel()).getArea(),"zoom="+zoom);
    }
    }
  }

  private static org.locationtech.jts.geom.Geometry sourcePreNodeAndClip(org.locationtech.jts.geom.Geometry rawLocal,int zoom,int tileX,int tileY) {
    double period=4096L<<zoom;
    var world=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(tileX*4096d,tileY*4096d).transform(rawLocal);
    world=org.locationtech.jts.geom.util.AffineTransformation.scaleInstance(1/period,1/period).transform(world);
    world=GebcoTileLattice.node(world,zoom);
    var local=org.locationtech.jts.geom.util.AffineTransformation.scaleInstance(period/16,period/16).transform(world);
    local=org.locationtech.jts.geom.util.AffineTransformation.translationInstance(-tileX*256d,-tileY*256d).transform(local);
    var bounds=local.getFactory().toGeometry(new org.locationtech.jts.geom.Envelope(-5,261,-5,261));
    local=org.locationtech.jts.operation.overlayng.OverlayNG.overlay(local,bounds,
      org.locationtech.jts.operation.overlayng.OverlayNG.INTERSECTION,new org.locationtech.jts.geom.PrecisionModel());
    return local.norm().reverse();
  }
}
