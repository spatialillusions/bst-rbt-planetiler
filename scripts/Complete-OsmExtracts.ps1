param([string]$Config = "$PSScriptRoot/../config/osm-extracts.json")
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$configPath = [IO.Path]::GetFullPath($Config)
$spec = Get-Content -LiteralPath $configPath -Raw | ConvertFrom-Json
$configHash = (Get-FileHash -LiteralPath $configPath -Algorithm SHA256).Hash.ToLowerInvariant()
$inputFile = Get-Item -LiteralPath (Join-Path $rbtRepoRoot $spec.input)
$version = (& osmium --version | Select-Object -First 1)
$native = Get-Content -LiteralPath "$rbtRepoRoot/test-output/extraction/osmium-config.json" -Raw | ConvertFrom-Json
& java -cp "$rbtRepoRoot/target/classes;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.ExportAreaRules
if ($LASTEXITCODE) { throw 'Build the area eligibility rule exporter first' }
foreach ($area in $spec.extracts) {
    $output = "$rbtRepoRoot/test-data/extracts/$($area.id).osm.pbf"
    $source = if (Test-Path -LiteralPath $output) { $output } else { "$rbtRepoRoot/test-output/extraction/$($area.id).osm.pbf" }
    if (-not (Test-Path -LiteralPath $source)) { throw "Extract is missing: $source" }
    $definition = @($native.extracts | Where-Object output -eq "$($area.id).osm.pbf")
    if ($definition.Count -ne 1) { throw "No unique extraction definition for $($area.id)" }
    for ($i = 0; $i -lt 4; $i++) { if ([double]$definition[0].bbox[$i] -ne [double]$area.processingBounds[$i]) { throw 'Extraction bounds changed; do not finalize stale work' } }
    $started = [DateTime]::UtcNow.ToString('o')
    if (Test-Path -LiteralPath "$output.source.json") {
        $old = Get-Content -LiteralPath "$output.source.json" -Raw | ConvertFrom-Json
        if ($old.configSha256 -ne $configHash -or $old.inputBytes -ne $inputFile.Length) { throw 'Existing extract provenance does not match the current source/configuration' }
        $started = $old.startedUtc
    }
    & osmium check-refs $source
    if ($LASTEXITCODE) { throw "Missing nodes in $($area.id)" }
    & python "$PSScriptRoot/check-osm-areas.py" $source
    if ($LASTEXITCODE) { throw "Missing mapped polygon relation members in $($area.id)" }
    & python "$PSScriptRoot/check-osm-rivers.py" $source
    if ($LASTEXITCODE) { throw "Missing waterway relation context in $($area.id)" }
    $riverCheck = Get-Content -LiteralPath "$source.river-check.json" -Raw | ConvertFrom-Json
    $check = Get-Content -LiteralPath "$source.area-check.json" -Raw | ConvertFrom-Json
    $hash = (Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($source -ne $output) {
        Move-Item -LiteralPath $source -Destination $output
        Move-Item -LiteralPath "$source.area-check.json" -Destination "$output.area-check.json" -Force
        Move-Item -LiteralPath "$source.river-check.json" -Destination "$output.river-check.json" -Force
    }
    [ordered]@{ status='complete'; id=$area.id; configSha256=$configHash; input=$spec.input; inputBytes=$inputFile.Length; inputLastWriteUtc=$inputFile.LastWriteTimeUtc.ToString('o'); bytes=(Get-Item -LiteralPath $output).Length; sha256=$hash; strategy=$spec.strategy; strategyOptions=$spec.strategyOptions; processingBounds=$area.processingBounds; comparisonBounds=$area.comparisonBounds; tool=$version; startedUtc=$started; completedUtc=[DateTime]::UtcNow.ToString('o'); nodeReferences='complete'; mappedAreaRelationReferences=$check; waterwayRelationReferences=$riverCheck; areaRulesSha256=(Get-FileHash -LiteralPath "$rbtRepoRoot/config/osm-area-rules.json" -Algorithm SHA256).Hash.ToLowerInvariant() } | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath "$output.source.json" -Encoding UTF8
    Write-Output "EXTRACT VERIFIED $($area.id)"
}
