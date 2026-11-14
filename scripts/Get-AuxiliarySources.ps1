param(
    [int]$Concurrency = 4,
    [string]$Only,
    [switch]$AuxiliaryOnly,
    [string]$CatalogFile = "$PSScriptRoot/../config/auxiliary-sources.json",
    [string]$DataDirectory = "$PSScriptRoot/../test-data"
)
$ErrorActionPreference = 'Stop'
if ($Concurrency -lt 1 -or $Concurrency -gt 16) { throw 'Concurrency must be between 1 and 16' }
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$catalogPath = [IO.Path]::GetFullPath($CatalogFile)
$catalog = Get-Content -LiteralPath $catalogPath -Raw | ConvertFrom-Json
$dataRoot = [IO.Path]::GetFullPath($DataDirectory)
$logRoot = "$dataRoot/download-logs"
New-Item -ItemType Directory -Force $logRoot | Out-Null
$lockPath = "$logRoot/download.lock"
try { $lock = [IO.File]::Open($lockPath, 'OpenOrCreate', 'ReadWrite', 'None') }
catch { throw 'Another source download process holds the download lock' }

function Write-State($Entry, $State) {
    $destination = Join-Path $dataRoot $Entry.path
    $sidecar = "$destination.source.json"
    $temporary = "$sidecar.tmp"
    $State | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $temporary -Encoding UTF8
    Move-Item -LiteralPath $temporary -Destination $sidecar -Force
}

function Complete-File($Entry, $Destination, $Headers) {
    $bytes = (Get-Item -LiteralPath $Destination).Length
    if ($Entry.expectedBytes -and $bytes -ne $Entry.expectedBytes) { throw "Size mismatch: $bytes != $($Entry.expectedBytes)" }
    $stream = [IO.File]::OpenRead($Destination)
    try {
        $magic = New-Object byte[] 4
        [void]$stream.Read($magic, 0, 4)
        $signature = [Text.Encoding]::ASCII.GetString($magic)
        if ($Entry.zipped -and ($magic[0] -ne 80 -or $magic[1] -ne 75)) { throw 'Expected ZIP data' }
        if ($Entry.format -eq 'gpkg' -and -not $Entry.zipped -and $signature -ne 'SQLi') { throw 'Expected SQLite GeoPackage data' }
        if ($Entry.format -eq 'geoparquet') {
            [void]$stream.Seek(-4, [IO.SeekOrigin]::End)
            $tail = New-Object byte[] 4
            [void]$stream.Read($tail, 0, 4)
            if ($signature -ne 'PAR1' -or [Text.Encoding]::ASCII.GetString($tail) -ne 'PAR1') { throw 'Expected Parquet header and footer' }
        }
        if ($bytes -eq 0) { throw 'Empty download' }
    } finally { $stream.Dispose() }
    if ($Entry.zipped) {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [IO.Compression.ZipFile]::OpenRead($Destination)
        try {
            if ($zip.Entries.Count -eq 0) { throw 'Empty ZIP archive' }
            $zipEntries = @($zip.Entries | ForEach-Object { [ordered]@{ name = $_.FullName; bytes = $_.Length } })
        } finally { $zip.Dispose() }
    }
    $hashAlgorithm = [Security.Cryptography.SHA256]::Create()
    $hashStream = [IO.File]::OpenRead($Destination)
    try { $sha = [BitConverter]::ToString($hashAlgorithm.ComputeHash($hashStream)).Replace('-', '').ToLowerInvariant() }
    finally { $hashStream.Dispose(); $hashAlgorithm.Dispose() }
    return [ordered]@{
        id = $Entry.id
        status = 'complete'
        url = $Entry.url
        path = $Entry.path
        bytes = $bytes
        sha256 = $sha
        completedUtc = [DateTime]::UtcNow.ToString('o')
        upstreamCommit = $catalog.upstreamCommit
        overtureRelease = if ($Entry.format -eq 'geoparquet') { $catalog.overtureRelease } else { $null }
        responseHeaders = if ($Headers -and (Test-Path -LiteralPath $Headers)) { [IO.File]::ReadAllText($Headers) } else { $null }
        archiveEntries = $zipEntries
    }
}

$pending = New-Object 'System.Collections.Generic.Queue[object]'
$active = New-Object 'System.Collections.Generic.List[object]'
$failed = 0
$done = 0
$skipped = 0
try {
    foreach ($entry in $catalog.entries) {
        if ($Only -and $entry.id -notlike $Only) { continue }
        if ($AuxiliaryOnly -and $entry.format -eq 'geoparquet') { continue }
        $destination = Join-Path $dataRoot $entry.path
        New-Item -ItemType Directory -Force (Split-Path $destination) | Out-Null
        if ((Test-Path -LiteralPath $destination) -and (Test-Path -LiteralPath "$destination.source.json")) {
            $state = Get-Content -LiteralPath "$destination.source.json" -Raw | ConvertFrom-Json
            if ($state.status -eq 'complete' -and $state.bytes -eq (Get-Item -LiteralPath $destination).Length -and $state.url -eq $entry.url) {
                $skipped++
                continue
            }
        }
        if ($entry.localSource) {
            $state = Complete-File $entry $destination ''
            Write-State $entry $state
            $done++
        } else { $pending.Enqueue($entry) }
    }
    Write-Output "Queued $($pending.Count) files; verified local files: $done; previously complete: $skipped"
    while ($pending.Count -gt 0 -or $active.Count -gt 0) {
        while ($pending.Count -gt 0 -and $active.Count -lt $Concurrency) {
            $entry = $pending.Dequeue()
            $destination = Join-Path $dataRoot $entry.path
            $partial = "$destination.part"
            $safeId = $entry.id -replace '[^a-zA-Z0-9_.-]', '_'
            $headers = "$logRoot/$safeId.headers"
            $errors = "$logRoot/$safeId.log"
            $curlArgs = @('--fail', '--location', '--silent', '--show-error', '--retry', '3', '--retry-delay', '3', '--connect-timeout', '30', '--speed-time', '120', '--speed-limit', '1024', '--dump-header', "`"$headers`"", '--output', "`"$partial`"")
            $requestHeaders = @()
            # Versioned Overture objects are pinned to the ETag in the catalog.
            if ($entry.format -eq 'geoparquet') {
                $requestHeaders += "If-Match: `"$($entry.etag)`""
                if ((Test-Path -LiteralPath $partial) -and -not $entry.forceFull) { $curlArgs += @('--continue-at', '-') }
            } elseif ((Test-Path -LiteralPath $partial) -and (Test-Path -LiteralPath $headers) -and -not $entry.forceFull) {
                # Preserve interrupted downloads only when the server can validate the original object.
                $oldHeaders = [IO.File]::ReadAllText($headers)
                $etagMatches = [regex]::Matches($oldHeaders, '(?im)^ETag:\s*([^\r\n]+)')
                if ($etagMatches.Count -gt 0) {
                    $requestHeaders += "If-Range: $($etagMatches[$etagMatches.Count - 1].Groups[1].Value.Trim())"
                    $curlArgs += @('--continue-at', '-')
                }
            }
            if ($requestHeaders.Count -gt 0) {
                $requestHeaderFile = "$headers.request"
                [IO.File]::WriteAllLines($requestHeaderFile, [string[]]$requestHeaders)
                $curlArgs += @('--header', "`"@$requestHeaderFile`"")
            }
            $curlArgs += "`"$($entry.url)`""
            Write-State $entry ([ordered]@{ id = $entry.id; status = 'downloading'; url = $entry.url; path = $entry.path; startedUtc = [DateTime]::UtcNow.ToString('o') })
            $process = Start-Process -FilePath 'curl.exe' -ArgumentList $curlArgs -PassThru -WindowStyle Hidden -RedirectStandardError $errors
            # Keep the OS process handle open so Windows PowerShell retains ExitCode after exit.
            $null = $process.Handle
            $active.Add([pscustomobject]@{ entry = $entry; process = $process; partial = $partial; destination = $destination; headers = $headers; errors = $errors })
            Write-Output "START $($entry.id)"
        }
        foreach ($job in @($active.ToArray())) {
            if (-not $job.process.HasExited) { continue }
            $job.process.WaitForExit()
            if ($job.process.ExitCode -eq 33 -and -not $job.entry.forceFull) {
                # Some upstream CDNs advertise ranges but ignore conditional range requests.
                # A full retry overwrites the partial file; completed files are never removed.
                $job.entry | Add-Member -NotePropertyName forceFull -NotePropertyValue $true -Force
                $pending.Enqueue($job.entry)
                Write-State $job.entry ([ordered]@{ id = $job.entry.id; status = 'queued_retry'; url = $job.entry.url; path = $job.entry.path; reason = 'Server did not honor resume; full download queued' })
                Write-Output "RETRY FULL $($job.entry.id): server did not honor resume"
                [void]$active.Remove($job)
                $job.process.Dispose()
                continue
            }
            try {
                if ($job.process.ExitCode -ne 0) { throw "curl exit $($job.process.ExitCode): $(Get-Content -LiteralPath $job.errors -Raw)" }
                $state = Complete-File $job.entry $job.partial $job.headers
                Move-Item -LiteralPath $job.partial -Destination $job.destination -Force
                Write-State $job.entry $state
                $done++
                Write-Output "DONE $($job.entry.id) ($($state.bytes) bytes)"
            } catch {
                $failed++
                Write-State $job.entry ([ordered]@{ id = $job.entry.id; status = 'failed'; url = $job.entry.url; path = $job.entry.path; error = $_.Exception.Message; attemptedUtc = [DateTime]::UtcNow.ToString('o') })
                Write-Output "FAILED $($job.entry.id): $($_.Exception.Message)"
            } finally { [void]$active.Remove($job); $job.process.Dispose() }
        }
        if ($active.Count -gt 0) { Start-Sleep -Seconds 2 }
    }
    Write-Output "Finished: $done downloaded/local, $skipped previously complete, $failed failed"
} finally {
    foreach ($job in $active) { if (-not $job.process.HasExited) { $job.process.Kill() }; $job.process.Dispose() }
    $lock.Dispose()
}
if ($failed -gt 0) { exit 1 }
