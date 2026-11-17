param(
    [Parameter(Mandatory = $true)][string]$Request,
    [string]$ProfileJar,
    [string]$SdkJar,
    [string]$DuckdbJar,
    [string]$Java
)
$ErrorActionPreference = 'Stop'
$landcoverProducerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $ProfileJar) { $ProfileJar = Join-Path $landcoverProducerRoot 'dist/planetiler-rbt.jar' }
if (-not $SdkJar) { $SdkJar = Join-Path $landcoverProducerRoot '.tools/planetiler/planetiler-d88cf89.jar' }
if (-not $DuckdbJar) {
    $landcoverPom = [xml](Get-Content -LiteralPath (Join-Path $landcoverProducerRoot 'pom.xml') -Raw)
    $DuckdbJar = Join-Path $landcoverProducerRoot "dist/lib/duckdb_jdbc-$($landcoverPom.project.properties.'duckdb.version')-classes.jar"
}
if (-not $Java) {
    . "$PSScriptRoot/Resolve-SharedJava.ps1"
    $Java = Resolve-SharedJava
    if (-not $Java) { throw 'Install the documented Java 25 toolchain or pass -Java.' }
}
foreach ($landcoverRequiredFile in @($Request, $ProfileJar, $SdkJar, $DuckdbJar, $Java)) {
    if (-not (Test-Path -LiteralPath $landcoverRequiredFile -PathType Leaf)) { throw "Missing preparation input or distribution file: $landcoverRequiredFile" }
}
$landcoverClasspath = @($ProfileJar, $SdkJar, $DuckdbJar | ForEach-Object { [IO.Path]::GetFullPath($_) }) -join [IO.Path]::PathSeparator
& $Java '-Xmx1g' '-XX:+ExitOnOutOfMemoryError' '-XX:ActiveProcessorCount=1' '--enable-native-access=ALL-UNNAMED' "-Djava.library.path=$([IO.Path]::GetDirectoryName($ProfileJar))/native" '-cp' $landcoverClasspath 'org.releasablebasemaptiles.rbt.PrepareOvertureLandcover' '--request' ([IO.Path]::GetFullPath($Request))
if ($LASTEXITCODE) { throw "Land-cover extraction failed with exit code $LASTEXITCODE" }
