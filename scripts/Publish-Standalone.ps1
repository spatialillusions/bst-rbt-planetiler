param(
    [Parameter(Mandatory)][string]$BuildDirectory,
    [Parameter(Mandatory)][string]$MavenRepository,
    [Parameter(Mandatory)][string]$SdkJar,
    [string]$GisConfiguration,
    [string]$PreparationGeosConfiguration,
    [string]$SpatialExtension,
    [string]$SourceBuiltGisGeosDirectory,
    [string]$WagyuConfiguration,
    [string]$DestinationDirectory,
    [switch]$ExternalGis
)
$ErrorActionPreference = 'Stop'
if ($ExternalGis) {
    if ($GisConfiguration -or $PreparationGeosConfiguration -or $SpatialExtension -or $SourceBuiltGisGeosDirectory) {
        throw 'Supply GIS paths at launch with RBT_WINDOWS_GIS_ROOT when publishing with -ExternalGis.'
    }
} elseif (!$GisConfiguration -or !$PreparationGeosConfiguration -or !$SpatialExtension) {
    throw 'Supply GisConfiguration, PreparationGeosConfiguration and SpatialExtension for the bundled runtime, or use -ExternalGis.'
}
$producerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $DestinationDirectory) { $DestinationDirectory = Join-Path $producerRoot 'dist/standalone' }
if (-not $WagyuConfiguration) { $WagyuConfiguration = Join-Path $producerRoot 'config/wagyu-kernel.json' }
$publishedDestination = [IO.Path]::GetFullPath($DestinationDirectory)
if (Test-Path -LiteralPath $publishedDestination) { throw 'Publish a fresh standalone distribution directory.' }
$destination = $publishedDestination + '.partial-' + [guid]::NewGuid().ToString('N')
$wagyu = Get-Content -LiteralPath $WagyuConfiguration -Raw | ConvertFrom-Json
$runtimeLock = Get-Content -LiteralPath (Join-Path $producerRoot 'config/windows-runtime-lock.json') -Raw | ConvertFrom-Json
if ($runtimeLock.schema -ne 'bst.rbt.windows-runtime-lock/v1') { throw 'Unrecognized Windows runtime lock.' }
$runtimeNotices = $runtimeLock.notices
$runtimeTrees = $runtimeLock.trees
$runtimeFiles = $runtimeLock.files
$sourceGeos = $runtimeLock.sourcePreparationGeos
if ($ExternalGis) {
    $runtimeNotices = @($runtimeNotices | Where-Object { $_.path -cmatch '^duckdb(-jdbc)?-[0-9]' })
    $runtimeTrees = @()
    $runtimeFiles = @($runtimeFiles | Where-Object { $_.path -cnotin @('native/geodesic.h', 'native/spatial.duckdb_extension') })
} else {
    $gis = Get-Content -LiteralPath $GisConfiguration -Raw | ConvertFrom-Json
    $geos = Get-Content -LiteralPath $PreparationGeosConfiguration -Raw | ConvertFrom-Json
    if ($sourceGeos -and $geos.librarySha256 -eq $sourceGeos.librarySha256 -and
        $geos.coreLibrarySha256 -eq $sourceGeos.coreLibrarySha256) {
        $runtimeNotices = @($runtimeNotices | Where-Object { !$_.path.StartsWith('shapely-2.2.0/', [StringComparison]::Ordinal) }) + @($sourceGeos.notice)
        $runtimeTrees = @($runtimeTrees | Where-Object path -CNE $sourceGeos.tree.path) + @($sourceGeos.tree)
    }
}
$gisGeos = @{}
if ($SourceBuiltGisGeosDirectory) {
    $sourceGis = $runtimeLock.sourceGisGeos
    foreach ($pin in $sourceGis.libraries) {
        $library = Join-Path $SourceBuiltGisGeosDirectory $pin.name
        if (!(Test-Path -LiteralPath $library -PathType Leaf) -or
            (Get-FileHash -LiteralPath $library -Algorithm SHA256).Hash -ne $pin.sha256) {
            throw "Source-built GIS GEOS library differs from its pin: $($pin.name)"
        }
        $gisGeos[$pin.name] = $library
    }
    $runtimeTrees = @($runtimeTrees | Where-Object path -CNE $sourceGis.tree.path) + @($sourceGis.tree)
}
$vendoredCenterlines = Join-Path $producerRoot 'vendor/rbt-schema/static_data/ne_physical_centerlines.fgb.zip'
$runwaySurfaces = Join-Path $producerRoot 'config/runway-surfaces.json'
$inputFiles = @($SdkJar, $runwaySurfaces, $vendoredCenterlines)
if (!$ExternalGis) { $inputFiles += @($gis.library, $gis.header, $geos.library, $geos.coreLibrary, $SpatialExtension) }
foreach ($inputFile in $inputFiles) {
    if (-not (Test-Path -LiteralPath $inputFile -PathType Leaf)) { throw "Required distribution input missing $inputFile" }
}
if (!$ExternalGis -and ((Get-FileHash -LiteralPath $geos.library -Algorithm SHA256).Hash -ne $geos.librarySha256 -or
    (Get-FileHash -LiteralPath $geos.coreLibrary -Algorithm SHA256).Hash -ne $geos.coreLibrarySha256)) { throw 'Preparation GEOS identity differs.' }
$profilePath = Join-Path $BuildDirectory 'planetiler-rbt-0.1.0-SNAPSHOT.jar'
$embeddedNotices = [ordered]@{
    'META-INF/LICENSE' = Join-Path $producerRoot 'LICENSE'
    'META-INF/NOTICE.md' = Join-Path $producerRoot 'NOTICE.md'
}
foreach ($notice in Get-ChildItem -LiteralPath (Join-Path $producerRoot 'src/main/resources/META-INF/licenses') -File) {
    $embeddedNotices["META-INF/licenses/$($notice.Name)"] = $notice.FullName
}
$profileArchive = [IO.Compression.ZipFile]::OpenRead($profilePath)
try {
    foreach ($name in $embeddedNotices.Keys) {
        $entry = $profileArchive.GetEntry($name)
        if (-not $entry) { throw "Compiled profile lacks $name. Rebuild it before packaging." }
        $stream = $entry.Open()
        try { $embedded = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($stream)) }
        finally { $stream.Dispose() }
        if ($embedded -ne (Get-FileHash -LiteralPath $embeddedNotices[$name] -Algorithm SHA256).Hash) {
            throw "Compiled profile and checkout have different $name bytes. Rebuild it before packaging."
        }
    }
} finally { $profileArchive.Dispose() }
& "$PSScriptRoot/Publish-Dist.ps1" -BuildDirectory $BuildDirectory -MavenRepository $MavenRepository -DestinationDirectory $destination
$native = Join-Path $destination 'native'
Copy-Item -LiteralPath $SdkJar -Destination (Join-Path $destination 'lib/planetiler-sdk.jar')
$sdkArchive = [IO.Compression.ZipFile]::OpenRead($SdkJar)
try {
    $sqliteEntry = $sdkArchive.GetEntry('org/sqlite/native/Windows/x86_64/sqlitejdbc.dll')
    if (-not $sqliteEntry) { throw 'Pinned SDK lacks the Windows x64 SQLite native library.' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($sqliteEntry, (Join-Path $native 'sqlitejdbc.dll'), $false)
} finally { $sdkArchive.Dispose() }
$producerPom = [xml](Get-Content -LiteralPath (Join-Path $producerRoot 'pom.xml') -Raw)
$duckdbVersion = $producerPom.project.properties.'duckdb.version'
$archiveDate = $producerPom.project.properties.'project.build.outputTimestamp'
$jarTool = Join-Path (Split-Path (Get-Command java.exe).Source) 'jar.exe'
$jarFile = Join-Path $destination 'planetiler-rbt.jar'
$manifestFile = Join-Path $BuildDirectory ('standalone-' + [guid]::NewGuid().ToString('N') + '.mf')
try {
    "Class-Path: lib/planetiler-sdk.jar lib/duckdb_jdbc-$duckdbVersion-classes.jar`nEnable-Native-Access: ALL-UNNAMED`n`n" | Set-Content -LiteralPath $manifestFile -Encoding ascii
    & $jarTool --update --file $jarFile "--date=$archiveDate" --main-class org.releasablebasemaptiles.rbt.RbtCli --manifest $manifestFile
    if ($LASTEXITCODE) { throw 'Cannot set standalone JAR entrypoint and dependency manifest.' }
} finally { Remove-Item -LiteralPath $manifestFile }
$buildMetadataPath = Join-Path $destination 'planetiler-rbt.jar.build.json'
$buildMetadata = Get-Content -LiteralPath $buildMetadataPath -Raw | ConvertFrom-Json
$buildMetadata.sha256 = (Get-FileHash -LiteralPath $jarFile -Algorithm SHA256).Hash.ToLowerInvariant()
$buildMetadata.bytes = (Get-Item -LiteralPath $jarFile).Length
$buildMetadata | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $buildMetadataPath -Encoding utf8
$lock = Get-Content -LiteralPath (Join-Path $producerRoot 'config/toolchain-lock.json') -Raw | ConvertFrom-Json
$sdkExpected = ($lock.tools | Where-Object id -eq planetiler).sha256
if ((Get-FileHash -LiteralPath (Join-Path $destination 'lib/planetiler-sdk.jar') -Algorithm SHA256).Hash.ToLowerInvariant() -ne $sdkExpected) { throw 'Published SDK differs from the pinned ABI.' }
$wagyuLibrary = $wagyu.library
if (-not [IO.Path]::IsPathRooted($wagyuLibrary)) {
    $wagyuLibrary = Join-Path (Split-Path (Split-Path ([IO.Path]::GetFullPath($WagyuConfiguration)))) $wagyuLibrary
}
if ((Get-FileHash -LiteralPath $wagyuLibrary -Algorithm SHA256).Hash.ToLowerInvariant() -ne $wagyu.binarySha256) { throw 'Wagyu identity differs.' }
Copy-Item -LiteralPath $wagyuLibrary -Destination (Join-Path $native 'wagyu.dll')
$wagyu.library = 'wagyu.dll'
$wagyu | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $native 'wagyu.json') -Encoding utf8
if (!$ExternalGis) {
    Copy-Item -LiteralPath $SpatialExtension -Destination (Join-Path $native 'spatial.duckdb_extension')
    $gisTarget = Join-Path $native 'gis'
    $geosTarget = Join-Path $native 'abt-geos'
    New-Item -ItemType Directory -Path $gisTarget, $geosTarget -Force | Out-Null
    foreach ($library in Get-ChildItem -LiteralPath (Split-Path $gis.library) -File -Filter '*.dll') {
        $source = if ($gisGeos.ContainsKey($library.Name)) { $gisGeos[$library.Name] } else { $library.FullName }
        Copy-Item -LiteralPath $source -Destination $gisTarget
    }
    foreach ($library in Get-ChildItem -LiteralPath (Split-Path $geos.library) -File -Filter '*.dll') {
        Copy-Item -LiteralPath $library.FullName -Destination $geosTarget
    }
    Copy-Item -LiteralPath $gis.header -Destination (Join-Path $native 'geodesic.h')
    Copy-Item -LiteralPath $gis.gdalData -Destination (Join-Path $native 'gdal-data') -Recurse
    Copy-Item -LiteralPath $gis.projData -Destination (Join-Path $native 'proj-data') -Recurse
    $portable = [ordered]@{}
    foreach ($property in $gis.PSObject.Properties) { $portable[$property.Name] = $property.Value }
    $portable.library = 'gis/' + (Split-Path $gis.library -Leaf)
    $portable.header = 'geodesic.h'
    $portable.gdalLibrary = 'gis/gdal.dll'
    $portable.gdalData = 'gdal-data'
    $portable.projData = 'proj-data'
    $portable.nativeDirectories = @('gis')
    $portable | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $native 'runtime-layout.json') -Encoding utf8
    $geos.library = 'abt-geos/' + (Split-Path $geos.library -Leaf)
    $geos.coreLibrary = 'abt-geos/' + (Split-Path $geos.coreLibrary -Leaf)
    $geos | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $native 'abt-geos.json') -Encoding utf8
}
$resources = Join-Path $destination 'resources'
$runtimeConfigurations = @('layer-contract.json','source-credits.json','toolchain-lock.json','auxiliary-sources.json',
    'nga-rest-sources.json','disdi-source-preparation.json','osm-base-filters.json','independent-osm-families.json',
    'osm-area-rules.json','osm-relation-member-rules.json','osm-global-place-filters.json','dam-target-filters.json',
    'osm-extracts.json','runway-surfaces.json')
foreach ($folder in @('config','vendor')) {
    $sourceRoot = Join-Path $producerRoot $folder
    foreach ($source in Get-ChildItem -LiteralPath $sourceRoot -File -Recurse) {
        if ($source.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Distribution resources must be regular files.' }
        if ($source.Extension -notin @('.json','.yml','.yaml','.sql','.csv','.txt') -and $source.FullName -ne $vendoredCenterlines) { continue }
        if ($folder -eq 'config' -and $source.Name -notin $runtimeConfigurations) { continue }
        if ($folder -eq 'vendor' -and -not ($source.FullName.StartsWith((Join-Path $sourceRoot 'rbt-schema') + [IO.Path]::DirectorySeparatorChar) -or $source.Name -eq 'rbt-schema-provenance.json')) { continue }
        $relative = [IO.Path]::GetRelativePath($producerRoot, $source.FullName)
        $target = Join-Path $resources $relative
        New-Item -ItemType Directory -Path (Split-Path $target) -Force | Out-Null
        Copy-Item -LiteralPath $source.FullName -Destination $target
    }
}
Copy-Item -LiteralPath (Join-Path $producerRoot 'LICENSE'), (Join-Path $producerRoot 'NOTICE.md') -Destination $destination
$licenseRoot = Join-Path $destination 'licenses'
$vendoredNotices = @(
    'planetiler/LICENSE', 'planetiler/NOTICE.md', 'rbt-schema/LICENSE', 'rbt-schema/NOTICE', 'imposm/LICENSE',
    'wagyu/LICENSE.md', 'wagyu/mapbox/LICENSE-wagyu', 'wagyu/mapbox/LICENSE-geometry.hpp', 'wagyu/mapbox/LICENSE-variant'
)
foreach ($relative in $vendoredNotices) {
    $target = Join-Path $licenseRoot $relative
    New-Item -ItemType Directory -Path (Split-Path $target) -Force | Out-Null
    Copy-Item -LiteralPath (Join-Path $producerRoot "vendor/$relative") -Destination $target
}
Copy-Item -LiteralPath (Join-Path $producerRoot 'src/main/resources/META-INF/licenses') -Destination (Join-Path $licenseRoot 'embedded') -Recurse
foreach ($notice in $runtimeNotices) {
    $source = Join-Path $producerRoot "vendor/windows-runtime/$($notice.path)"
    if ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ne $notice.sha256) {
        throw "Windows runtime notice differs from its pin: $($notice.path)"
    }
    $target = Join-Path $licenseRoot "windows-runtime/$($notice.path)"
    New-Item -ItemType Directory -Path (Split-Path $target) -Force | Out-Null
    Copy-Item -LiteralPath $source -Destination $target
}

$files = @(foreach ($file in Get-ChildItem -LiteralPath $destination -File -Recurse | Sort-Object -Property FullName -CaseSensitive) {
    [ordered]@{
        path = [IO.Path]::GetRelativePath($destination, $file.FullName).Replace('\','/')
        bytes = $file.Length
        sha256 = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }
})
foreach ($locked in $runtimeFiles) {
    $actual = $files | Where-Object path -CEQ $locked.path
    if (-not $actual -or $actual.bytes -ne $locked.bytes -or $actual.sha256 -ne $locked.sha256) {
        throw "Windows runtime file differs from its pin: $($locked.path)"
    }
}
foreach ($locked in $runtimeTrees) {
    $prefix = $locked.path + '/'
    [string[]]$rows = @(foreach ($item in $files) {
        if ($item.path.StartsWith($prefix, [StringComparison]::Ordinal)) {
            $size = $item.bytes.ToString([Globalization.CultureInfo]::InvariantCulture)
            "$($item.path.Substring($prefix.Length))`t$size`t$($item.sha256)`n"
        }
    })
    [Array]::Sort($rows, [StringComparer]::Ordinal)
    $bytes = [Text.Encoding]::UTF8.GetBytes([string]::Concat($rows))
    $digest = [Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($bytes))
    if ($rows.Length -ne $locked.fileCount -or $digest -ne $locked.inventorySha256) {
        throw "Windows runtime inventory differs from its pin: $($locked.path) ($($rows.Length) files, SHA-256 $digest)"
    }
}
$manifest = [ordered]@{
    schema = 'bst.java-rbt-distribution/v1'
    entrypoint = 'planetiler-rbt.jar'
    python_runtime_required = $false
    platform = 'windows-x86_64'
    files = $files
}
if ($ExternalGis) {
    $manifest.runtime = [ordered]@{
        gis = 'external'
        gisFiles = @($runtimeLock.files | Where-Object { $_.path -cin @('native/geodesic.h', 'native/spatial.duckdb_extension') })
        gisTrees = @($runtimeLock.trees) + @($runtimeLock.sourceGisGeos.tree, $sourceGeos.tree)
    }
}
$manifest | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $destination 'distribution.json') -Encoding utf8
Move-Item -LiteralPath $destination -Destination $publishedDestination
Write-Output "PUBLISHED standalone Java producer $publishedDestination"
