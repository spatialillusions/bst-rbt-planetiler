param(
    [Parameter(Mandatory)][string]$BuildDirectory,
    [Parameter(Mandatory)][string]$MavenRepository,
    [Parameter(Mandatory)][string]$SdkJar,
    [Parameter(Mandatory)][string]$GisConfiguration,
    [Parameter(Mandatory)][string]$PreparationGeosConfiguration,
    [Parameter(Mandatory)][string]$SpatialExtension,
    [string]$WagyuConfiguration,
    [string]$DestinationDirectory
)
$ErrorActionPreference = 'Stop'
$producerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $DestinationDirectory) { $DestinationDirectory = Join-Path $producerRoot 'dist/standalone' }
if (-not $WagyuConfiguration) { $WagyuConfiguration = Join-Path $producerRoot 'config/wagyu-kernel.json' }
$publishedDestination = [IO.Path]::GetFullPath($DestinationDirectory)
if (Test-Path -LiteralPath $publishedDestination) { throw 'Publish a fresh standalone distribution directory.' }
$destination = $publishedDestination + '.partial-' + [guid]::NewGuid().ToString('N')
$gis = Get-Content -LiteralPath $GisConfiguration -Raw | ConvertFrom-Json
$geos = Get-Content -LiteralPath $PreparationGeosConfiguration -Raw | ConvertFrom-Json
$wagyu = Get-Content -LiteralPath $WagyuConfiguration -Raw | ConvertFrom-Json
foreach ($inputFile in @($SdkJar, $gis.library, $gis.header, $geos.library, $geos.coreLibrary, $SpatialExtension)) {
    if (-not (Test-Path -LiteralPath $inputFile -PathType Leaf)) { throw "Required distribution input missing $inputFile" }
}
if ((Get-FileHash -LiteralPath $geos.library -Algorithm SHA256).Hash.ToLowerInvariant() -ne $geos.librarySha256 -or
    (Get-FileHash -LiteralPath $geos.coreLibrary -Algorithm SHA256).Hash.ToLowerInvariant() -ne $geos.coreLibrarySha256) { throw 'Preparation GEOS identity differs.' }
& "$PSScriptRoot/Publish-Dist.ps1" -BuildDirectory $BuildDirectory -MavenRepository $MavenRepository -DestinationDirectory $destination
$native = Join-Path $destination 'native'
Copy-Item -LiteralPath $SpatialExtension -Destination (Join-Path $native 'spatial.duckdb_extension')
$gisTarget = Join-Path $native 'gis'
$geosTarget = Join-Path $native 'abt-geos'
New-Item -ItemType Directory -Path $gisTarget, $geosTarget -Force | Out-Null
Copy-Item -LiteralPath $SdkJar -Destination (Join-Path $destination 'lib/planetiler-sdk.jar')
$sdkArchive = [IO.Compression.ZipFile]::OpenRead($SdkJar)
try {
    $sqliteEntry = $sdkArchive.GetEntry('org/sqlite/native/Windows/x86_64/sqlitejdbc.dll')
    if (-not $sqliteEntry) { throw 'Pinned SDK lacks the Windows x64 SQLite native library.' }
    [IO.Compression.ZipFileExtensions]::ExtractToFile($sqliteEntry, (Join-Path $native 'sqlitejdbc.dll'), $false)
} finally { $sdkArchive.Dispose() }
$producerPom = [xml](Get-Content -LiteralPath (Join-Path $producerRoot 'pom.xml') -Raw)
$duckdbVersion = $producerPom.project.properties.'duckdb.version'
$jarTool = Join-Path (Split-Path (Get-Command java.exe).Source) 'jar.exe'
$jarFile = Join-Path $destination 'planetiler-rbt.jar'
& $jarTool --update --file $jarFile --main-class org.releasablebasemaptiles.rbt.RbtCli
if ($LASTEXITCODE) { throw 'Cannot set standalone JAR entrypoint.' }
$manifestFile = Join-Path $BuildDirectory ('standalone-' + [guid]::NewGuid().ToString('N') + '.mf')
try {
    "Class-Path: lib/planetiler-sdk.jar lib/duckdb_jdbc-$duckdbVersion-classes.jar`nEnable-Native-Access: ALL-UNNAMED`n`n" | Set-Content -LiteralPath $manifestFile -Encoding ascii
    & $jarTool --update --file $jarFile --manifest $manifestFile
    if ($LASTEXITCODE) { throw 'Cannot set standalone JAR dependency manifest.' }
} finally { Remove-Item -LiteralPath $manifestFile }
$buildMetadataPath = Join-Path $destination 'planetiler-rbt.jar.build.json'
$buildMetadata = Get-Content -LiteralPath $buildMetadataPath -Raw | ConvertFrom-Json
$buildMetadata.sha256 = (Get-FileHash -LiteralPath $jarFile -Algorithm SHA256).Hash.ToLowerInvariant()
$buildMetadata.bytes = (Get-Item -LiteralPath $jarFile).Length
$buildMetadata | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $buildMetadataPath -Encoding utf8
$lock = Get-Content -LiteralPath (Join-Path $producerRoot 'config/toolchain-lock.json') -Raw | ConvertFrom-Json
$sdkExpected = ($lock.tools | Where-Object id -eq planetiler).sha256
if ((Get-FileHash -LiteralPath (Join-Path $destination 'lib/planetiler-sdk.jar') -Algorithm SHA256).Hash.ToLowerInvariant() -ne $sdkExpected) { throw 'Published SDK differs from the pinned ABI.' }
foreach ($library in Get-ChildItem -LiteralPath (Split-Path $gis.library) -File -Filter '*.dll') {
    Copy-Item -LiteralPath $library.FullName -Destination $gisTarget
}
foreach ($library in Get-ChildItem -LiteralPath (Split-Path $geos.library) -File -Filter '*.dll') {
    Copy-Item -LiteralPath $library.FullName -Destination $geosTarget
}
Copy-Item -LiteralPath $gis.header -Destination (Join-Path $native 'geodesic.h')
Copy-Item -LiteralPath $gis.gdalData -Destination (Join-Path $native 'gdal-data') -Recurse
Copy-Item -LiteralPath $gis.projData -Destination (Join-Path $native 'proj-data') -Recurse
$wagyuLibrary = $wagyu.library
if (-not [IO.Path]::IsPathRooted($wagyuLibrary)) {
    $wagyuLibrary = Join-Path (Split-Path (Split-Path ([IO.Path]::GetFullPath($WagyuConfiguration)))) $wagyuLibrary
}
if ((Get-FileHash -LiteralPath $wagyuLibrary -Algorithm SHA256).Hash.ToLowerInvariant() -ne $wagyu.binarySha256) { throw 'Wagyu identity differs.' }
Copy-Item -LiteralPath $wagyuLibrary -Destination (Join-Path $native 'wagyu.dll')
$wagyu.library = 'wagyu.dll'
$wagyu | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $native 'wagyu.json') -Encoding utf8
$portable = @{}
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
$resources = Join-Path $destination 'resources'
$runtimeConfigurations = @('layer-contract.json','source-credits.json','toolchain-lock.json','auxiliary-sources.json',
    'nga-rest-sources.json','disdi-source-preparation.json','osm-base-filters.json','independent-osm-families.json',
    'osm-area-rules.json','osm-relation-member-rules.json','osm-global-place-filters.json','dam-target-filters.json','osm-extracts.json')
foreach ($folder in @('config','vendor')) {
    $sourceRoot = Join-Path $producerRoot $folder
    foreach ($source in Get-ChildItem -LiteralPath $sourceRoot -File -Recurse) {
        if ($source.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Distribution resources must be regular files.' }
        if ($source.Extension -notin @('.json','.yml','.yaml','.sql','.csv','.txt')) { continue }
        if ($folder -eq 'config' -and $source.Name -notin $runtimeConfigurations) { continue }
        if ($folder -eq 'vendor' -and -not ($source.FullName.StartsWith((Join-Path $sourceRoot 'rbt-schema') + [IO.Path]::DirectorySeparatorChar) -or $source.Name -eq 'rbt-schema-provenance.json')) { continue }
        $relative = [IO.Path]::GetRelativePath($producerRoot, $source.FullName)
        $target = Join-Path $resources $relative
        New-Item -ItemType Directory -Path (Split-Path $target) -Force | Out-Null
        Copy-Item -LiteralPath $source.FullName -Destination $target
    }
}
$files = @()
foreach ($file in Get-ChildItem -LiteralPath $destination -File -Recurse) {
    $files += @{
        path = [IO.Path]::GetRelativePath($destination, $file.FullName).Replace('\','/')
        bytes = $file.Length
        sha256 = (Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant()
    }
}
@{
    schema = 'bst.java-rbt-distribution/v1'
    entrypoint = 'planetiler-rbt.jar'
    python_runtime_required = $false
    platform = 'windows-x86_64'
    files = $files
} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $destination 'distribution.json') -Encoding utf8
Move-Item -LiteralPath $destination -Destination $publishedDestination
Write-Output "PUBLISHED standalone Java producer $publishedDestination"
