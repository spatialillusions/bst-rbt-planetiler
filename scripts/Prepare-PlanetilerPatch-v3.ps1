param([string]$OutputDirectory)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$manifest = Get-Content -LiteralPath "$repo/vendor/planetiler-provenance.json" -Raw | ConvertFrom-Json
$base = "$repo/vendor/planetiler"
$out = "$repo/target/generated-sources/planetiler-overlay"
if ($OutputDirectory) {
    $aliasRoot = [IO.Path]::GetFullPath("$repo/test-output").TrimEnd('\')
    $aliasItem = Get-Item -LiteralPath $aliasRoot
    $dataRoot = if ($aliasItem.Target) { [IO.Path]::GetFullPath(@($aliasItem.Target)[0]).TrimEnd('\') } else { $aliasRoot }
    $out = [IO.Path]::GetFullPath($OutputDirectory)
    if ($out.StartsWith($aliasRoot+'\',[StringComparison]::OrdinalIgnoreCase)) { $out = $dataRoot + $out.Substring($aliasRoot.Length) }
    if (-not $out.StartsWith($dataRoot+'\',[StringComparison]::OrdinalIgnoreCase) -or (Test-Path -LiteralPath $out)) { throw 'Custom overlay output must be fresh beneath test-output' }
    $ancestor = [IO.Path]::GetDirectoryName($out)
    while ($ancestor -and -not $ancestor.Equals($dataRoot,[StringComparison]::OrdinalIgnoreCase)) {
        if ((Test-Path -LiteralPath $ancestor) -and ((Get-Item -LiteralPath $ancestor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw 'Custom overlay output has an unexpected junction ancestor' }
        $ancestor = [IO.Path]::GetDirectoryName($ancestor)
    }
}

function Replace-ExactlyOnce([string]$Text, [string]$Old, [string]$New) {
    $Old = $Old.Replace("`r`n", "`n"); $New = $New.Replace("`r`n", "`n")
    if ([regex]::Matches($Text, [regex]::Escape($Old)).Count -ne 1) { throw "Patch context not unique/found: $Old" }
    return $Text.Replace($Old, $New)
}

foreach ($file in $manifest.files) {
    $source = Join-Path $base $file.path
    if ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant() -ne $file.sha256) { throw "Upstream source changed: $($file.path)" }
    if ($file.path -notlike '*.java') { continue }
    $text = [IO.File]::ReadAllText($source).Replace("`r`n", "`n")
    if ($file.path -like '*/VectorTile.java') {
        $text = Replace-ExactlyOnce $text '          case Long longValue -> tileValue.setSintValue(longValue);' @'
          case Long longValue -> {
            if (org.releasablebasemaptiles.rbt.geometry.NativeMilitaryLabels.enabled(layerName) && longValue >= 0)
              tileValue.setIntValue(longValue);
            else tileValue.setSintValue(longValue);
          }
'@
        $text = Replace-ExactlyOnce $text '  private static Geometry decodeCommands(GeometryType geomType, int[] commands, double SCALE) throws GeometryException {' @'
  private static Geometry decodeCommands(GeometryType geomType, int[] commands, double SCALE) throws GeometryException {
    return decodeCommands(geomType, commands, SCALE, false);
  }

  private static Geometry decodeCommands(GeometryType geomType, int[] commands, double SCALE, boolean signedWinding) throws GeometryException {
'@
        $text = Replace-ExactlyOnce $text '            boolean ccw = Orientation.isCCW(coordSeq);' '            boolean ccw = signedWinding ? org.locationtech.jts.algorithm.Area.ofRingSigned(coordSeq) < 0 : Orientation.isCCW(coordSeq);'
        $text = Replace-ExactlyOnce $text '  private static final double SIZE = 256d;' @'
  private static final double SIZE = 256d;
  private final int outputScale;

  public VectorTile() { this(0); }

  public VectorTile(int outputScale) {
    if (outputScale < 0 || outputScale > 4) throw new IllegalArgumentException("Invalid output scale");
    this.outputScale = outputScale;
  }
'@
        $text = Replace-ExactlyOnce $text '.setExtent(EXTENT)' '.setExtent(EXTENT << outputScale)'
        $text = Replace-ExactlyOnce $text '        assert layer.getExtent() == 4096;' @'
        int layerScale = Integer.numberOfTrailingZeros(layer.getExtent()) - 12;
        if (layerScale < 0 || layer.getExtent() != (4096 << layerScale)) {
          throw new IllegalArgumentException("Unsupported tile extent " + layer.getExtent());
        }
'@
        $text = Replace-ExactlyOnce $text 'new VectorGeometry(Ints.toArray(feature.getGeometryList()), GeometryType.valueOf(feature.getType()), 0)' 'new VectorGeometry(Ints.toArray(feature.getGeometryList()), GeometryType.valueOf(feature.getType()), layerScale)'
        $decode = [regex]::Match($text, '(?s)  public static List<Feature> decode\(byte\[\] encoded\) \{\n    try \{\n      VectorTileProto\.Tile tile = VectorTileProto\.Tile\.parseFrom\(encoded\);\n(.*?)    \} catch \(InvalidProtocolBufferException e\) \{\n      throw new IllegalStateException\(e\);\n    \}\n  \}')
        if (!$decode.Success) { throw 'Pinned VectorTile.decode body not found' }
        $decodeBody = [regex]::Replace($decode.Groups[1].Value, '(?m)^  ', '')
        $decodeStart = @"
  public static List<Feature> decode(byte[] encoded) {
    try {
      return decodeParsed(VectorTileProto.Tile.parseFrom(encoded));
    } catch (InvalidProtocolBufferException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Decodes features from an already parsed vector tile protobuf. */
  public static List<Feature> decodeParsed(VectorTileProto.Tile tile) {
"@
        $text = Replace-ExactlyOnce $text $decode.Value ($decodeStart + [char]10 + $decodeBody + '  }')
        $text = Replace-ExactlyOnce $text '        VectorTileProto.Tile.Feature.Builder featureBuilder = VectorTileProto.Tile.Feature.newBuilder()' @'
        if (feature.geometry().scale() != outputScale) {
          throw new IllegalStateException("Geometry scale differs from layer extent");
        }
        VectorTileProto.Tile.Feature.Builder featureBuilder = VectorTileProto.Tile.Feature.newBuilder()
'@
        $text = Replace-ExactlyOnce $text '    public VectorGeometry unscale() {' @'
    /** Interpret intermediate raw polygon rings by the native signed-area rule.
     * Ordinary decode() keeps upstream orientation and assertion behavior.
     */
    public Geometry decodeSignedArea() throws GeometryException {
      return decodeCommands(geomType, commands, (EXTENT << scale) / SIZE, true);
    }

    /** Rescale commands without interpreting them as a different geographic extent. */
    public VectorGeometry rescale(int targetScale) {
      if (targetScale < 0 || targetScale > 17) throw new IllegalArgumentException("Invalid target scale");
      return scale == targetScale ? this : new VectorGeometry(
        VectorTile.unscale(commands, scale - targetScale, geomType), geomType, targetScale);
    }

    public VectorGeometry unscale() {
'@
        $text = Replace-ExactlyOnce $text '    return new VectorGeometryMerger(geometryType);' '    return new VectorGeometryMerger(geometryType, 0);'
        $text = Replace-ExactlyOnce $text '  public static class VectorGeometryMerger implements Consumer<VectorGeometry> {' @'
  /** Explicit precision for RBT coalescing; ordinary upstream callers retain scale zero. */
  public static VectorGeometryMerger newMerger(GeometryType geometryType, int scale) {
    return new VectorGeometryMerger(geometryType, scale);
  }

  public static class VectorGeometryMerger implements Consumer<VectorGeometry> {
    private final int mergeScale;
'@
        $text = Replace-ExactlyOnce $text '    private VectorGeometryMerger(GeometryType geometryType) {' @'
    private VectorGeometryMerger(GeometryType geometryType, int scale) {
      if (scale < 0 || scale > 17) throw new IllegalArgumentException("Invalid merger scale");
      this.mergeScale = scale;
'@
        $text = Replace-ExactlyOnce $text '      var commands = vectorGeometry.unscale().commands();' '      var commands = vectorGeometry.rescale(mergeScale).commands();'
        $text = Replace-ExactlyOnce $text '      return new VectorGeometry(result.toArray(), geometryType, 0);' '      return new VectorGeometry(result.toArray(), geometryType, mergeScale);'
    } elseif ($file.path -like '*/TileArchives.java') {
        $text = Replace-ExactlyOnce $text '      case PMTILES -> WriteablePmtiles.newWriteToFile(archive.getLocalPath());' @'
      case PMTILES -> {
        var direct = org.releasablebasemaptiles.rbt.DirectTileArchive.openIfBound(archive.getLocalPath(), config);
        yield direct == null ? WriteablePmtiles.newWriteToFile(archive.getLocalPath()) : direct;
      }
'@
    } elseif ($file.path -like '*/TileArchiveWriter.java') {
        $text = Replace-ExactlyOnce $text '    var timer = stats.startStage("archive");' @'
    org.releasablebasemaptiles.rbt.DirectTileArchive.sealBeforeEncoding(output);
    var timer = stats.startStage("archive");
'@
    } elseif ($file.path -like '*/FeatureRenderer.java') {
        $text = Replace-ExactlyOnce $text 'VectorTile.encodeGeometry(geom, scale),' 'VectorTile.encodeGeometry(geom, Math.max(scale, RbtPrecision.outputScale(tile.z()))),'
    }
    # FeatureRenderer has no Profile import: add the precision import next to VectorTile instead.
    if ($file.path -like '*/FeatureRenderer.java') {
        $text = Replace-ExactlyOnce $text 'import com.onthegomap.planetiler.VectorTile;' "import com.onthegomap.planetiler.VectorTile;`nimport com.onthegomap.planetiler.RbtPrecision;"
        $text = Replace-ExactlyOnce $text '          geom = GeoUtils.snapAndFixPolygon(geom, stats, "render");' @'
          if (org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.enabled(feature.getLayer(),zoom)) {
            geom = org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.clipOrFallback(
              militaryClipper,geom,tile,feature.getBufferPixelsAtZoom(zoom),feature.getLayer());
            scale = org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.scale(zoom);
          } else {
            if (org.releasablebasemaptiles.rbt.geometry.TippecanoePolygonGrid.enabled(feature.getLayer()))
              geom = org.releasablebasemaptiles.rbt.geometry.TippecanoePolygonGrid.tileGeometry(geom,zoom);
            geom = GeoUtils.snapAndFixPolygon(geom,
              new org.locationtech.jts.geom.PrecisionModel(16 << RbtPrecision.outputScale(zoom)), stats, "render");
          }
'@
        $text = Replace-ExactlyOnce $text '          geom = geom.reverse();' '          if (!org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.enabled(feature.getLayer(),zoom)) geom = geom.reverse();'
        $text = Replace-ExactlyOnce $text @'
    int emitted = 0;
    for (var entry : sliced.getTileData().entrySet()) {
'@ @'
    var militaryClipper = org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.enabled(feature.getLayer()) ?
      org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.fromSourceOrNull(feature.source(),zoom) : null;
    int emitted = 0;
    for (var entry : sliced.getTileData().entrySet()) {
'@
        $text = Replace-ExactlyOnce $text '    GeometryPipeline pipeline = feature.getScaledGeometryTransformAtZoom(zoom);' @'
    GeometryPipeline pipeline = feature.getScaledGeometryTransformAtZoom(zoom);
    if (feature.isPolygon() && org.releasablebasemaptiles.rbt.geometry.TippecanoePolygonGrid.enabled(feature.getLayer()) &&
      !org.releasablebasemaptiles.rbt.geometry.MilitaryPolygonClipper.skipGridImport(feature.getLayer(),geom))
      geom = org.releasablebasemaptiles.rbt.geometry.TippecanoePolygonGrid.sourceGeometry(geom,zoom);
    if (geom instanceof org.locationtech.jts.geom.Puntal && org.releasablebasemaptiles.rbt.geometry.TippecanoePointGrid.enabled(feature.getLayer()))
      geom = org.releasablebasemaptiles.rbt.geometry.TippecanoePointGrid.sourceGeometry(geom,zoom);
'@
        $text = Replace-ExactlyOnce $text @'
    TileCoord tile, Geometry geom, RenderedFeature.Group groupInfo, int scale) {
    consumer.accept(new RenderedFeature(
'@ @'
    TileCoord tile, Geometry geom, RenderedFeature.Group groupInfo, int scale) {
    if (geom instanceof org.locationtech.jts.geom.Puntal && org.releasablebasemaptiles.rbt.geometry.TippecanoePointGrid.enabled(feature.getLayer()))
      geom = org.releasablebasemaptiles.rbt.geometry.TippecanoePointGrid.tileGeometry(geom,tile.z());
    consumer.accept(new RenderedFeature(
'@
        $text = Replace-ExactlyOnce $text '    if (pipeline != null) {' @'
    if (org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.enabled(feature.getLayer(),zoom)) {
      if (pipeline != null) throw new IllegalArgumentException("Custom geometry transforms are unsupported in the raw cemetery pilot");
      geom = org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.sourceGeometry(geom,zoom,feature.getLayer());
    } else if (pipeline != null) {
'@
        $text = Replace-ExactlyOnce $text @'
        id,
        VectorTile.encodeGeometry
'@ @'
        org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.orderingId(feature.getGeometry(),feature.getLayer(),tile.z(),id),
        VectorTile.encodeGeometry
'@
        $text = Replace-ExactlyOnce $text @'
      id,
      VectorTile.encodeFill(feature.getBufferPixelsAtZoom(zoom)),
'@ @'
      org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.orderingId(feature.getGeometry(),feature.getLayer(),zoom,id),
      org.releasablebasemaptiles.rbt.geometry.CemeteryTinyPolygons.fill(feature.getBufferPixelsAtZoom(zoom),feature.getLayer(),zoom),
'@
    } elseif ($file.path -like '*/GeoUtils.java') {
        $text = Replace-ExactlyOnce $text @'
    try {
      Geometry naiveSnap = new PointwiseRounder(tilePrecision).transform(geom);
'@ @'
    try {
      // Canonicalize a copy: tiled coordinate sequences can share source storage.
      // Equivalent ring/component permutations must enter repair in one order.
      if (Boolean.getBoolean("rbt.canonical_polygon_repair")) geom = geom.norm();
      Geometry naiveSnap = new PointwiseRounder(tilePrecision).transform(geom);
'@
        $text = Replace-ExactlyOnce $text '      if (naiveSnap.isValid()) {' @'
      // A collapsed exterior with a surviving inner ring can be a valid LINESTRING.
      // Polygon repair must retain its dimension; use the robust reducer otherwise.
      if (naiveSnap.isValid() && (naiveSnap.isEmpty() || naiveSnap instanceof org.locationtech.jts.geom.Polygonal)) {
'@
        $text = Replace-ExactlyOnce $text '  public static long encodeFlatLocation(double lon, double lat) {' @'
  public static long encodeFlatLocation(double lon, double lat) {
    if (com.onthegomap.planetiler.RbtNodeCoordinates.enabled()) return com.onthegomap.planetiler.RbtNodeCoordinates.encode(lon, lat);
'@
        $text = Replace-ExactlyOnce $text '  public static double decodeWorldX(long encoded) {' @'
  public static double decodeWorldX(long encoded) {
    if (com.onthegomap.planetiler.RbtNodeCoordinates.enabled()) return com.onthegomap.planetiler.RbtNodeCoordinates.worldX(encoded);
'@
        $text = Replace-ExactlyOnce $text '  public static double decodeWorldY(long encoded) {' @'
  public static double decodeWorldY(long encoded) {
    if (com.onthegomap.planetiler.RbtNodeCoordinates.enabled()) return com.onthegomap.planetiler.RbtNodeCoordinates.worldY(encoded);
'@
    } elseif ($file.path -like '*/OsmReader.java') {
        $text = Replace-ExactlyOnce $text '      LOGGER.error("Error calling profile.finish", e);' '      throw new IllegalStateException("Fatal profile finalization failure for source " + name, e);'
        $text = Replace-ExactlyOnce $text '      Set<Long> added = new HashSet<>();' "      Set<Long> added = new HashSet<>();`n      boolean duplicateMembers = false;`n      List<LongArrayList> originalMemberRings = new ArrayList<>(relation.members().size());"
        $text = Replace-ExactlyOnce $text '        LongArrayList poly = multipolygonWayGeometries.get(member.ref());' "        LongArrayList poly = multipolygonWayGeometries.get(member.ref());`n        if (RbtSourcePolygonRecovery.enabled() && member.type() == OsmElement.Type.WAY && (poly == null || poly.isEmpty())) throw new IllegalArgumentException(`"Missing way member for source polygon recovery: `" + member.ref());`n        if (member.type() == OsmElement.Type.WAY && poly != null && !poly.isEmpty()) originalMemberRings.add(poly);"
        $text = Replace-ExactlyOnce $text '          if (!added.add(member.ref())) {' "          boolean duplicate = !added.add(member.ref());`n          duplicateMembers |= duplicate;`n          if (duplicate && !RbtImposmSegments.preserveDuplicates()) {"
        $text = Replace-ExactlyOnce $text 'return OsmMultipolygon.build(rings, nodeLocations, id());' 'return OsmMultipolygon.buildWithMemberPolicy(rings, nodeLocations, id(), duplicateMembers, originalMemberRings);'
    } elseif ($file.path -like '*/OsmMultipolygon.java') {
        $text = Replace-ExactlyOnce $text '    return doBuild(rings, nodeCache, osmId, minGap, false);' '    return buildWithPolicy(rings, nodeCache, osmId, minGap, RbtImposmSegments.enabled());'
        $text = Replace-ExactlyOnce $text '  private static Geometry doBuild(' @'
  public static Geometry buildWithMemberPolicy(List<LongArrayList> rings,
    OsmReader.NodeLocationProvider nodeCache, long osmId, boolean duplicateMembers) throws GeometryException {
    return buildWithMemberPolicy(rings, nodeCache, osmId, duplicateMembers, rings);
  }

  public static Geometry buildWithMemberPolicy(List<LongArrayList> rings,
    OsmReader.NodeLocationProvider nodeCache, long osmId, boolean duplicateMembers,
    List<LongArrayList> originalMemberRings) throws GeometryException {
    if (RbtSourcePolygonRecovery.enabled()) return RbtSourcePolygonRecovery.build(rings, originalMemberRings,
      nodeCache, osmId, RbtImposmSegments.useForRelation(duplicateMembers),
      (members, imposm) -> buildWithPolicy(members, nodeCache, osmId, MIN_CLOSE_RING_GAP, imposm));
    if (!RbtImposmSegments.recovery()) return buildWithPolicy(rings, nodeCache, osmId, MIN_CLOSE_RING_GAP, RbtImposmSegments.useForRelation(duplicateMembers));
    Geometry result = null;
    GeometryException failure = null;
    boolean partial;
    com.onthegomap.planetiler.RbtMultipolygonAudit.beginProbe();
    try { result = buildWithPolicy(rings, nodeCache, osmId, MIN_CLOSE_RING_GAP, false); }
    catch (GeometryException error) { failure = error; }
    finally { partial = com.onthegomap.planetiler.RbtMultipolygonAudit.endProbe(); }
    if (failure == null && !partial) return result;
    return buildWithPolicy(originalMemberRings, nodeCache, osmId, MIN_CLOSE_RING_GAP, true);
  }

  private static Geometry buildWithPolicy(List<LongArrayList> rings,
    OsmReader.NodeLocationProvider nodeCache, long osmId, double minGap, boolean imposm) throws GeometryException {
    Geometry result = doBuild(rings, nodeCache, osmId, minGap, false, imposm);
    return imposm ? RbtImposmSegments.makeValid(result) : result;
  }

  private static Geometry doBuild(
'@
        $text = Replace-ExactlyOnce $text @'
    boolean fix
  ) throws GeometryException {
'@ @'
    boolean fix,
    boolean imposm
  ) throws GeometryException {
'@
        $text = Replace-ExactlyOnce $text 'return doBuild(rings, nodeCache, osmId, minGap, true);' 'return doBuild(rings, nodeCache, osmId, minGap, true, imposm);'
        $text = Replace-ExactlyOnce $text 'List<LongArrayList> idSegments = connectPolygonSegments(rings);' 'List<LongArrayList> idSegments = imposm ? RbtImposmSegments.connect(rings) : connectPolygonSegments(rings);'
        $text = Replace-ExactlyOnce $text 'getClosedRings(nodeCache, minGap, fix, idSegments)' 'getClosedRings(nodeCache, minGap, fix, idSegments, osmId)'
        $text = Replace-ExactlyOnce $text 'List<LongArrayList> idSegments) throws GeometryException {' 'List<LongArrayList> idSegments, long osmId) throws GeometryException {'
        $text = Replace-ExactlyOnce $text '    List<Ring> polygons = new ArrayList<>(idSegments.size());' "    List<Ring> polygons = new ArrayList<>(idSegments.size());`n    int unclosed = 0;"
        $text = Replace-ExactlyOnce $text '      int size = segment.size();' "      int size = segment.size();`n      if (size < 4) { unclosed++; continue; }"
        $text = Replace-ExactlyOnce $text @'
        addPolygonRings(polygons, fixed);
      }
    }
    return polygons;
'@ @'
        addPolygonRings(polygons, fixed);
      } else {
        unclosed++;
      }
    }
    if (unclosed > 0 && !polygons.isEmpty()) {
      com.onthegomap.planetiler.RbtMultipolygonAudit.record(osmId, unclosed, polygons.size());
    }
    return polygons;
'@
        # Retain short open fragments for the completeness check as well.
        $text = Replace-ExactlyOnce $text 'if (value.size() >= 4 && (value.get(0) == value.get(value.size() - 1) || entry.key == value.get(0))) {' 'if (value.size() >= 2 && (value.get(0) == value.get(value.size() - 1) || entry.key == value.get(0))) {'
    } elseif ($file.path -like '*/PbfDecoder.java') {
        # Dense and sparse nodes must honor identical block coordinate metadata.
        # Preserve ABT/Imposm's multiplication order before integer cache encoding.
        $text = Replace-ExactlyOnce $text '        ((double) latitude) / 10000000,' '        fieldDecoder.decodeLatitude(latitude),'
        $text = Replace-ExactlyOnce $text '        ((double) longitude) / 10000000,' '        fieldDecoder.decodeLongitude(longitude),'
    } elseif ($file.path -like '*/FeatureGroup.java') {
        $text = Replace-ExactlyOnce $text 'import com.onthegomap.planetiler.VectorTile;' "import com.onthegomap.planetiler.VectorTile;`nimport com.onthegomap.planetiler.RbtPrecision;"
        $text = Replace-ExactlyOnce $text '        VectorTile tile = new VectorTile();' '        VectorTile tile = new VectorTile(RbtPrecision.outputScale(tileCoord.z()));'
        $text = Replace-ExactlyOnce $text 'private static void unscaleAndRemovePointsOutsideBuffer(List<VectorTile.Feature> features, double maxPointBuffer)' 'private static void unscaleAndRemovePointsOutsideBuffer(List<VectorTile.Feature> features, double maxPointBuffer, int outputScale)'
        $text = Replace-ExactlyOnce $text 'if (geometry.scale() != 0) {' 'if (geometry.scale() != outputScale) {'
        $text = Replace-ExactlyOnce $text 'geometry = geometry.unscale();' 'geometry = geometry.rescale(outputScale);'
        $text = Replace-ExactlyOnce $text 'unscaleAndRemovePointsOutsideBuffer(features, config.maxPointBuffer());' 'unscaleAndRemovePointsOutsideBuffer(features, config.maxPointBuffer(), RbtPrecision.outputScale(tileCoord.z()));'
    }
    if ($file.path -like '*/reader/osm/OsmMultipolygon.java') {
$text = Replace-ExactlyOnce $text 'getClosedRings(nodeCache, minGap, fix, idSegments, osmId)' 'getClosedRings(nodeCache, minGap, fix, idSegments, osmId, imposm)'
$text = Replace-ExactlyOnce $text 'List<LongArrayList> idSegments, long osmId) throws GeometryException {' 'List<LongArrayList> idSegments, long osmId, boolean imposm) throws GeometryException {'
$text = Replace-ExactlyOnce $text 'firstId == lastId || tryClose(segment, nodeCache, minGap)' 'firstId == lastId || (imposm ? tryCloseImposm(segment, nodeCache) : tryClose(segment, nodeCache, minGap))'
$gapMethod = @'
  /** Original Imposm geom/ring.go closes only gaps strictly below 1e-6 in import CRS degrees. */
  private static boolean tryCloseImposm(LongArrayList segment, OsmReader.NodeLocationProvider nodeCache) {
    int size = segment.size();
    Coordinate first = nodeCache.getCoordinate(segment.get(0));
    Coordinate last = nodeCache.getCoordinate(segment.get(size - 1));
    double dx = GeoUtils.getWorldLon(first.x) - GeoUtils.getWorldLon(last.x);
    double dy = GeoUtils.getWorldLat(first.y) - GeoUtils.getWorldLat(last.y);
    if (Math.hypot(dx, dy) < 0.000001) {
      segment.set(size - 1, segment.get(0));
      return true;
    }
    return false;
  }
'@
$text = Replace-ExactlyOnce $text '  private static boolean tryClose(LongArrayList segment, OsmReader.NodeLocationProvider nodeCache,' ($gapMethod + "`n`n  private static boolean tryClose(LongArrayList segment, OsmReader.NodeLocationProvider nodeCache,")
    }
    $relative = ($file.path -split '/src/main/java/')[1]
    $target = Join-Path $out $relative
    New-Item -ItemType Directory -Force (Split-Path $target) | Out-Null
    [IO.File]::WriteAllText($target, $text, [Text.UTF8Encoding]::new($false))
    Write-Output "PATCHED $relative"
}
