param(
    [Parameter(Mandatory = $true)][string]$Context,
    [Parameter(Mandatory = $true)][string]$SpatialExtension,
    [string]$Region,
    [string]$OutputDirectory,
    [string]$ProfileJar,
    [string]$SdkJar,
    [string]$DuckdbJar,
    [string]$Java
)
$ErrorActionPreference = 'Stop'
$hydroProducerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $ProfileJar) { $ProfileJar = Join-Path $hydroProducerRoot 'dist/planetiler-rbt.jar' }
if (-not $SdkJar) { $SdkJar = Join-Path $hydroProducerRoot '.tools/planetiler/planetiler-d88cf89.jar' }
if (-not $DuckdbJar) {
    $hydroPom = [xml](Get-Content -LiteralPath (Join-Path $hydroProducerRoot 'pom.xml') -Raw)
    $DuckdbJar = Join-Path $hydroProducerRoot "dist/lib/duckdb_jdbc-$($hydroPom.project.properties.'duckdb.version')-classes.jar"
}
if (-not $Java) {
    . "$PSScriptRoot/Resolve-SharedJava.ps1"
    $Java = Resolve-SharedJava
    if (-not $Java) { throw 'Install the documented Java 25 toolchain or pass -Java.' }
}
foreach ($hydroRequiredFile in @($ProfileJar, $SdkJar, $DuckdbJar, $SpatialExtension, $Java)) {
    if (-not (Test-Path -LiteralPath $hydroRequiredFile -PathType Leaf)) { throw "Missing preparation input or distribution file: $hydroRequiredFile" }
}
$hydroClasspath = @($ProfileJar, $SdkJar, $DuckdbJar | ForEach-Object { [IO.Path]::GetFullPath($_) }) -join [IO.Path]::PathSeparator
$hydroArguments = @('-Xmx4g', '-XX:+ExitOnOutOfMemoryError', '-XX:ActiveProcessorCount=2', '--enable-native-access=ALL-UNNAMED', "-Djava.library.path=$([IO.Path]::GetDirectoryName($ProfileJar))/native", '-cp', $hydroClasspath, 'org.releasablebasemaptiles.rbt.PrepareHydrographic', '--context', ([IO.Path]::GetFullPath($Context)), '--spatial-extension', ([IO.Path]::GetFullPath($SpatialExtension)))
if ($Region) { $hydroArguments += @('--region', $Region) }
if ($OutputDirectory) { $hydroArguments += @('--output-directory', ([IO.Path]::GetFullPath($OutputDirectory))) }
& $Java @hydroArguments
if ($LASTEXITCODE) { throw "Hydrographic preparation failed with exit code $LASTEXITCODE" }
