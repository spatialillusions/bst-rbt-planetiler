param([string[]]$Only)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$toolsRoot = "$repo/.tools"
$downloads = "$toolsRoot/downloads"
New-Item -ItemType Directory -Force $downloads | Out-Null
$config = Get-Content -LiteralPath "$repo/config/toolchain-lock.json" -Raw | ConvertFrom-Json
. "$PSScriptRoot/Resolve-SharedJava.ps1"
. "$PSScriptRoot/Use-Toolchain.ps1"
$config.tools = @($config.tools | Where-Object { $_.id -notin @('jdk', 'node', 'maven', 'micromamba') })
Write-Output 'READY installed Java, Node and Maven'
$jobs = @()
foreach ($tool in $config.tools) {
    if ($Only -and $tool.id -notin $Only) { continue }
    $archive = "$downloads/$($tool.archive)"
    if (-not (Test-Path -LiteralPath $archive)) {
        $arguments = @('--fail', '--location', '--silent', '--show-error', '--retry', '3', '--connect-timeout', '30', '--output', "`"$archive.part`"", "`"$($tool.url)`"")
        $process = Start-Process curl.exe -ArgumentList $arguments -WindowStyle Hidden -PassThru -RedirectStandardError "$downloads/$($tool.id).log"
        $null = $process.Handle
        $jobs += [pscustomobject]@{ tool = $tool; archive = $archive; process = $process }
    }
}
foreach ($job in $jobs) {
    $job.process.WaitForExit()
    if ($job.process.ExitCode -ne 0) { throw "Download failed: $($job.tool.id); inspect .tools/downloads/$($job.tool.id).log" }
    Move-Item -LiteralPath "$($job.archive).part" -Destination $job.archive
    $job.process.Dispose()
}
foreach ($tool in $config.tools) {
    if ($Only -and $tool.id -notin $Only) { continue }
    $archive = "$downloads/$($tool.archive)"
    $algorithm = if ($tool.sha512) { 'SHA512' } else { 'SHA256' }
    $expected = if ($tool.sha512) { $tool.sha512 } else { $tool.sha256 }
    if ((Get-FileHash -LiteralPath $archive -Algorithm $algorithm).Hash.ToLowerInvariant() -ne $expected) {
        throw "Checksum mismatch for $($tool.id); the pinned artifact must not be silently replaced"
    }
    $destination = "$toolsRoot/$($tool.id)"
    New-Item -ItemType Directory -Force $destination | Out-Null
    if (-not (Test-Path -LiteralPath "$destination/installed.json")) {
        if ($tool.kind -eq 'zip') { Expand-Archive -LiteralPath $archive -DestinationPath $destination -Force }
        elseif ($tool.kind -eq 'tar') { & tar.exe -xf $archive -C $destination; if ($LASTEXITCODE) { throw 'Archive extraction failed' } }
        else { Copy-Item -LiteralPath $archive -Destination "$destination/$($tool.archive)" -Force }
        [ordered]@{ id = $tool.id; version = $tool.version; checksum = $expected; installedUtc = [DateTime]::UtcNow.ToString('o') } | ConvertTo-Json | Set-Content -LiteralPath "$destination/installed.json" -Encoding UTF8
    }
    Write-Output "READY $($tool.id) $($tool.version)"
}
