param([string]$Output,[string]$RunId = ('global-z0-3-' + [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')))
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
if (-not $Output) { $Output = "test-output/candidates/$RunId.mbtiles" }
if (-not $env:RBT_HEAP) { $env:RBT_HEAP = '4g' }
Push-Location $rbtRepoRoot
try {
    $contract = Get-Content -LiteralPath config/layer-contract.json -Raw | ConvertFrom-Json
    $layers = @($contract.layers | Where-Object minzoom -le 3 | ForEach-Object id) -join ','
    $profileArguments = @('--region=global','--osm-path=test-data/extracts/global-places.osm.pbf',"--output=$Output",'--bounds=-180,-85.051129,180,85.051129','--minzoom=0','--maxzoom=3',"--layers=$layers",'--threads=6','--storage=mmap','--nodemap-type=sortedtable','--hydrographic-path=test-data/prepared/adapters/hydrographic-label/labels.parquet','--nga-places-path=test-data/auxiliary/nga-rest/global/populated_places/records.tsv','--nga-places-manifest=test-data/auxiliary/nga-rest/global/populated_places/records.source.json','--nga-places-index=test-data/prepared/indexes/nga-places-global.sqlite')
    & "$PSScriptRoot/Measure-Rbt.ps1" -RunId $RunId @profileArguments
    if ($LASTEXITCODE) { throw 'Global low-zoom generation failed; inspect its run logs' }
    $validation = "test-output/validation/$RunId.json"
    & "$PSScriptRoot/Test-Archive.ps1" -Archive $Output -Report $validation
    if ($LASTEXITCODE) { throw 'Global low-zoom geometry/schema verification failed' }
    [ordered]@{ status='structurally-validated-development'; parityAccepted=$false; archive=$Output; buildManifest="$Output.build.json"; validation=$validation; metrics="test-output/performance/$RunId/metrics.json"; zooms=@(0,3); completedUtc=[DateTime]::UtcNow.ToString('o') } | ConvertTo-Json | Set-Content -LiteralPath test-output/global-preview-current.json -Encoding UTF8
    Write-Output "Global development preview ready: $Output"
} finally { Pop-Location }
exit 0
