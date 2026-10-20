param([ValidateSet('reference','candidate')][string]$Side = 'reference', [int]$Port = 8080, [string]$Directory = 'test-output/comparisons/current')
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$configPath = [IO.Path]::GetFullPath("$rbtRepoRoot/$Directory/$Side/config.json")
if (-not (Test-Path -LiteralPath $configPath)) { throw 'Run scripts/prepare-comparison.mjs first' }
$logRoot = "$rbtRepoRoot/$Directory/$Side"
if (@([Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners() | Where-Object Port -eq $Port).Count) {
    throw "Port $Port already has a listener; stop the intended comparison server first"
}
$node = (Get-Command node.exe).Source
$entrypoint = "$rbtRepoRoot/node_modules/tileserver-gl"
$args = @("`"$entrypoint`"", '--config', "`"$configPath`"", '--bind', '127.0.0.1', '--port', $Port, '--public_url', "http://127.0.0.1:$Port")
$process = Start-Process -FilePath $node -ArgumentList $args -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput "$logRoot/server.log" -RedirectStandardError "$logRoot/server.errors.log"
[ordered]@{ pid = $process.Id; port = $Port; side = $Side; config = $configPath; startedUtc = [DateTime]::UtcNow.ToString('o') } | ConvertTo-Json | Set-Content -LiteralPath "$logRoot/server-run.json" -Encoding UTF8
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    if ($process.HasExited) { throw "TileServer GL exited; inspect $logRoot/server.errors.log" }
    try {
        $response = Invoke-WebRequest -UseBasicParsing "http://127.0.0.1:$Port/health" -TimeoutSec 2
        if ($response.StatusCode -eq 200) { Write-Output "READY $Side http://127.0.0.1:$Port"; exit 0 }
    } catch { }
    Start-Sleep -Seconds 1
}
throw "TileServer GL readiness timed out; inspect $logRoot"
