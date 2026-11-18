param(
    [Parameter(Mandatory = $true)][string]$Context,
    [Parameter(Mandatory = $true)][string]$SpatialExtension,
    [string]$GdalConfiguration,
    [string]$OutputDirectory,
    [string]$ProfileJar,
    [string]$SdkJar,
    [string]$DuckdbJar,
    [string]$Java
)
$ErrorActionPreference = 'Stop'
$adminProducerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $GdalConfiguration) { $GdalConfiguration = Join-Path $adminProducerRoot 'dist/native/native-geodesic-windows.json' }
if (-not $ProfileJar) { $ProfileJar = Join-Path $adminProducerRoot 'dist/planetiler-rbt.jar' }
if (-not $SdkJar) { $SdkJar = Join-Path $adminProducerRoot '.tools/planetiler/planetiler-d88cf89.jar' }
if (-not $DuckdbJar) {
    $adminPom = [xml](Get-Content -LiteralPath (Join-Path $adminProducerRoot 'pom.xml') -Raw)
    $DuckdbJar = Join-Path $adminProducerRoot "dist/lib/duckdb_jdbc-$($adminPom.project.properties.'duckdb.version')-classes.jar"
}
if (-not $Java) {
    . "$PSScriptRoot/Resolve-SharedJava.ps1"
    $Java = Resolve-SharedJava
    if (-not $Java) { throw 'Install the documented Java 25 toolchain or pass -Java.' }
}
foreach ($adminRequiredFile in @($ProfileJar, $SdkJar, $DuckdbJar, $SpatialExtension, $GdalConfiguration, $Java)) {
    if (-not (Test-Path -LiteralPath $adminRequiredFile -PathType Leaf)) { throw "Missing preparation input or distribution file: $adminRequiredFile" }
}
$adminGis = Get-Content -LiteralPath $GdalConfiguration -Raw | ConvertFrom-Json
$adminOriginalPath = $env:PATH
$adminClasspath = @($ProfileJar, $SdkJar, $DuckdbJar | ForEach-Object { [IO.Path]::GetFullPath($_) }) -join [IO.Path]::PathSeparator
$adminArguments = @('-Xmx4g', '-XX:+ExitOnOutOfMemoryError', '-XX:ActiveProcessorCount=4', '--enable-native-access=ALL-UNNAMED', "-Djava.library.path=$([IO.Path]::GetDirectoryName($ProfileJar))/native", '-cp', $adminClasspath, 'org.releasablebasemaptiles.rbt.PrepareAdmin', '--context', ([IO.Path]::GetFullPath($Context)), '--spatial-extension', ([IO.Path]::GetFullPath($SpatialExtension)), '--gdal-config', ([IO.Path]::GetFullPath($GdalConfiguration)))
if ($OutputDirectory) { $adminArguments += @('--output-directory', ([IO.Path]::GetFullPath($OutputDirectory))) }
try {
    $env:PATH = (@($adminGis.nativeDirectories) -join [IO.Path]::PathSeparator) + [IO.Path]::PathSeparator + $adminOriginalPath
    & $Java @adminArguments
    if ($LASTEXITCODE) { throw "Administrative preparation failed with exit code $LASTEXITCODE" }
} finally { $env:PATH = $adminOriginalPath }
