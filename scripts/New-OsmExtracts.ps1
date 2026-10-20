param([string]$Config = "$PSScriptRoot/../config/osm-extracts.json", [switch]$Refresh)
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$configPath = [IO.Path]::GetFullPath($Config)
$spec = Get-Content -LiteralPath $configPath -Raw | ConvertFrom-Json
$inputPath = Join-Path $rbtRepoRoot $spec.input
$inputFile = Get-Item -LiteralPath $inputPath
$outputRoot = "$rbtRepoRoot/test-data/extracts"
$workRoot = "$rbtRepoRoot/test-output/extraction"
New-Item -ItemType Directory -Force $outputRoot, $workRoot | Out-Null
$configHash = (Get-FileHash -LiteralPath $configPath -Algorithm SHA256).Hash.ToLowerInvariant()
& java -cp "$rbtRepoRoot/target/classes;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.ExportAreaRules --check
if ($LASTEXITCODE) { throw 'Build/regenerate the extraction eligibility rules first' }
$extractionLock = [IO.File]::Open("$workRoot/extraction.lock", [IO.FileMode]::OpenOrCreate, [IO.FileAccess]::ReadWrite, [IO.FileShare]::None)
try {
$pending = @()
foreach ($area in $spec.extracts) {
    if ($area.id -notmatch '^[a-z][a-z0-9-]*$') { throw 'Invalid extract ID' }
    $output = "$outputRoot/$($area.id).osm.pbf"
    $sidecar = "$output.source.json"
    if (Test-Path -LiteralPath $sidecar) {
        $state = Get-Content -LiteralPath $sidecar -Raw | ConvertFrom-Json
        if ($state.status -eq 'complete' -and $state.waterwayRelationReferences.status -eq 'complete' -and $state.configSha256 -eq $configHash -and $state.inputBytes -eq $inputFile.Length -and (Test-Path -LiteralPath $output) -and (Get-Item -LiteralPath $output).Length -eq $state.bytes) { continue }
    }
    if (Test-Path -LiteralPath $output) {
        if (-not $Refresh) { throw "A stale/unverified extract exists: $output; inspect it and use -Refresh to preserve it and rebuild" }
        $backup = "$outputRoot/history/$([DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ'))"
        New-Item -ItemType Directory -Force $backup | Out-Null
        # Both paths are explicit children of the extract workspace; preserve, never delete, the old input.
        if (-not ([IO.Path]::GetFullPath($output)).StartsWith([IO.Path]::GetFullPath($outputRoot) + [IO.Path]::DirectorySeparatorChar)) { throw 'Extract path escaped workspace' }
        if (-not ([IO.Path]::GetFullPath($backup)).StartsWith([IO.Path]::GetFullPath($outputRoot) + [IO.Path]::DirectorySeparatorChar)) { throw 'Extract backup path escaped workspace' }
        Move-Item -LiteralPath $output -Destination $backup
        foreach ($suffix in @('.source.json','.area-check.json','.river-check.json')) {
            if (Test-Path -LiteralPath "$output$suffix") { Move-Item -LiteralPath "$output$suffix" -Destination $backup }
        }
    }
    $pending += $area
}
if (-not $pending.Count) { Write-Output 'All configured extracts already complete'; exit 0 }
$nativeConfig = [ordered]@{ directory = $workRoot; extracts = @($pending | ForEach-Object { [ordered]@{ output = "$($_.id).osm.pbf"; bbox = $_.processingBounds; description = "RBT development processing margin: $($_.id)" } }) }
$nativePath = "$workRoot/osmium-config.json"
[IO.File]::WriteAllText($nativePath, ($nativeConfig | ConvertTo-Json -Depth 8), [Text.UTF8Encoding]::new($false))
$version = (& osmium --version | Select-Object -First 1)
$started = [DateTime]::UtcNow
$strategyArgs = @($spec.strategyOptions | ForEach-Object { '--option'; $_ })
& osmium extract --config $nativePath --strategy $spec.strategy @strategyArgs --set-bounds --overwrite --verbose --no-progress $inputPath
if ($LASTEXITCODE) { throw 'OSM extraction failed; incomplete outputs remain in test-output/extraction' }
foreach ($area in $pending) {
    $temporary = "$workRoot/$($area.id).osm.pbf"
    & osmium check-refs $temporary
    if ($LASTEXITCODE) { throw "Missing node references in $($area.id)" }
    & python "$PSScriptRoot/check-osm-areas.py" $temporary
    if ($LASTEXITCODE) { throw "Incomplete polygon/boundary relations in $($area.id)" }
    & python "$PSScriptRoot/check-osm-rivers.py" $temporary
    if ($LASTEXITCODE) { throw "Incomplete waterway relation context in $($area.id)" }
    $hash = (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash.ToLowerInvariant()
    $output = "$outputRoot/$($area.id).osm.pbf"
    Move-Item -LiteralPath $temporary -Destination $output
    $check = Get-Content -LiteralPath "$temporary.area-check.json" -Raw | ConvertFrom-Json
    Move-Item -LiteralPath "$temporary.area-check.json" -Destination "$output.area-check.json" -Force
    $riverCheck = Get-Content -LiteralPath "$temporary.river-check.json" -Raw | ConvertFrom-Json
    Move-Item -LiteralPath "$temporary.river-check.json" -Destination "$output.river-check.json" -Force
    [ordered]@{ status = 'complete'; id = $area.id; configSha256 = $configHash; input = $spec.input; inputBytes = $inputFile.Length; inputLastWriteUtc = $inputFile.LastWriteTimeUtc.ToString('o'); bytes = (Get-Item $output).Length; sha256 = $hash; strategy = $spec.strategy; strategyOptions = $spec.strategyOptions; processingBounds = $area.processingBounds; comparisonBounds = $area.comparisonBounds; tool = $version; startedUtc = $started.ToString('o'); completedUtc = [DateTime]::UtcNow.ToString('o'); nodeReferences='complete'; mappedAreaRelationReferences=$check; waterwayRelationReferences=$riverCheck; areaRulesSha256=(Get-FileHash -LiteralPath "$rbtRepoRoot/config/osm-area-rules.json" -Algorithm SHA256).Hash.ToLowerInvariant() } | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath "$output.source.json" -Encoding UTF8
    Write-Output "EXTRACT READY $($area.id)"
}
} finally { $extractionLock.Dispose() }
