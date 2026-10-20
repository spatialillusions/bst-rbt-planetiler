param([switch]$VerifyHashes)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$catalog = Get-Content -LiteralPath "$repo/config/auxiliary-sources.json" -Raw | ConvertFrom-Json
$results = foreach ($entry in $catalog.entries) {
    $file = Join-Path "$repo/test-data" $entry.path
    $status = 'missing'
    $bytes = 0L
    $message = $null
    if (Test-Path -LiteralPath "$file.source.json") {
        $state = Get-Content -LiteralPath "$file.source.json" -Raw | ConvertFrom-Json
        $status = $state.status
        $message = $state.error
        if ($status -eq 'complete') {
            if (-not (Test-Path -LiteralPath $file)) { $status = 'missing' }
            else {
                $bytes = (Get-Item -LiteralPath $file).Length
                if ($bytes -ne $state.bytes -or ($entry.expectedBytes -and $bytes -ne $entry.expectedBytes)) {
                    $status = 'invalid'
                    $message = 'File size differs from manifest'
                } elseif ($state.url -ne $entry.url) {
                    $status = 'invalid'
                    $message = 'Source URL differs from pinned catalog'
                } elseif ($VerifyHashes -and (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLowerInvariant() -ne $state.sha256) {
                    $status = 'invalid'
                    $message = 'SHA-256 differs from manifest'
                }
            }
        }
    }
    if ($status -ne 'complete' -and (Test-Path -LiteralPath "$file.part")) {
        $bytes = (Get-Item -LiteralPath "$file.part").Length
        if ($status -eq 'missing') { $status = 'partial' }
    }
    [pscustomobject]@{ id = $entry.id; status = $status; bytes = $bytes; path = $entry.path; error = $message }
}
$report = [ordered]@{
    checkedUtc = [DateTime]::UtcNow.ToString('o')
    overtureRelease = $catalog.overtureRelease
    hashesRechecked = [bool]$VerifyHashes
    complete = @($results | Where-Object status -eq complete).Count
    total = @($results).Count
    completeBytes = ($results | Where-Object status -eq complete | Measure-Object bytes -Sum).Sum
    results = @($results)
}
$report | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath "$repo/test-data/source-status.json" -Encoding UTF8
$results | Group-Object status | Select-Object Name,Count | Format-Table -AutoSize
Write-Output "Complete bytes: $($report.completeBytes); Overture release: $($catalog.overtureRelease)"
if ($report.complete -ne $report.total) { exit 1 }
