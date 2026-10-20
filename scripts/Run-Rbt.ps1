param([Parameter(ValueFromRemainingArguments=$true)][string[]]$ProfileArguments)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
Push-Location $rbtRepoRoot
try {
    $artifact = if($env:RBT_PROFILE_ARTIFACT){[IO.Path]::GetFullPath($env:RBT_PROFILE_ARTIFACT)}else{"$rbtRepoRoot/target/planetiler-rbt-0.1.0-SNAPSHOT.jar"}
    if (-not (Test-Path -LiteralPath $artifact)) { throw 'Run scripts/Build.ps1 first' }
    $runtimeRoot = "$rbtRepoRoot/.tools/rbt-run-artifacts"
    [IO.Directory]::CreateDirectory($runtimeRoot) | Out-Null
    $temporary = "$runtimeRoot/$([Guid]::NewGuid()).jar"
    Copy-Item -LiteralPath $artifact -Destination $temporary
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $archive = [IO.Compression.ZipFile]::OpenRead($temporary)
    try {
        if (-not $archive.GetEntry('org/releasablebasemaptiles/rbt/RbtMain.class') -or -not $archive.GetEntry('com/onthegomap/planetiler/VectorTile.class')) { throw 'Profile jar lacks its main class or precision overlay; rebuild it' }
    } finally { $archive.Dispose() }
    $artifactHash = (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash.ToLowerInvariant()
    $snapshot = "$runtimeRoot/$artifactHash.jar"
    if (Test-Path -LiteralPath $snapshot) {
        if ((Get-FileHash -LiteralPath $snapshot -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifactHash) { throw 'Frozen profile jar cache is corrupt' }
        # This is the exact temporary file created above, not a recursive deletion.
        Remove-Item -LiteralPath $temporary
    } else {
        try { [IO.File]::Move($temporary,$snapshot) }
        catch {
            if (-not (Test-Path -LiteralPath $snapshot) -or (Get-FileHash -LiteralPath $snapshot -Algorithm SHA256).Hash.ToLowerInvariant() -ne $artifactHash) { throw }
            Remove-Item -LiteralPath $temporary
        }
    }
    $revision = (& git.exe rev-parse HEAD).Trim()
    # Suppress line-ending conversion warnings without changing repository
    # settings; PS5 turns native stderr into a terminating error when redirected.
    & git.exe -c core.safecrlf=false diff --quiet HEAD
    if ($LASTEXITCODE -eq 1) { $revision += '+dirty' }
    elseif ($LASTEXITCODE) { throw 'Cannot inspect profile working tree' }
    if($env:RBT_PROFILE_ARTIFACT){$revision="frozen-artifact:$artifactHash"}
    $memory = if ($env:RBT_HEAP) { $env:RBT_HEAP } else { '8g' }
    & java "-Xmx$memory" --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED "-Drbt.profile.sha256=$artifactHash" "-Drbt.profile.path=$snapshot" "-Drbt.profile.revision=$revision" -cp "$snapshot;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.RbtMain @ProfileArguments
    if ($LASTEXITCODE) { throw 'RBT generation failed' }
} finally { Pop-Location }
exit 0
