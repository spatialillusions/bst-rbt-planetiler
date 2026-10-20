param([string]$SourceManifest = 'test-data/auxiliary/nga-rest/global/populated_places/records.source.json', [string]$Output = 'test-data/prepared/indexes/nga-places-global.sqlite')
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
Push-Location $rbtRepoRoot
try {
    $artifact = "$rbtRepoRoot/target/planetiler-rbt-0.1.0-SNAPSHOT.jar"
    if (-not (Test-Path -LiteralPath $artifact)) { throw 'Run scripts/Build.ps1 first' }
    $directory = "$rbtRepoRoot/.tools/rbt-run-artifacts"
    [IO.Directory]::CreateDirectory($directory) | Out-Null
    $snapshot = "$directory/place-index-$([Guid]::NewGuid()).jar"
    Copy-Item -LiteralPath $artifact -Destination $snapshot
    try {
        & java -Xmx2g --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED -cp "$snapshot;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.PreparePlaceIndex $SourceManifest $Output
        if ($LASTEXITCODE) { throw 'NGA place index preparation failed' }
    } finally { Remove-Item -LiteralPath $snapshot }
} finally { Pop-Location }
exit 0
