param([string]$DataDirectory = "$PSScriptRoot/../test-data")
$ErrorActionPreference = 'Stop'
$dataRoot = [IO.Path]::GetFullPath($DataDirectory)
$metadata = "$dataRoot/download-logs/current-run.json"
if (-not (Test-Path -LiteralPath $metadata)) { throw 'No recorded source download manager; no process was stopped' }
$run = Get-Content -LiteralPath $metadata -Raw | ConvertFrom-Json
$manager = Get-CimInstance Win32_Process -Filter "ProcessId = $($run.pid)"
$scriptPath = [IO.Path]::GetFullPath("$PSScriptRoot/Get-AuxiliarySources.ps1").Replace('\','/')
if ($manager) {
    if ($manager.Name -notin @('powershell.exe','pwsh.exe') -or -not $manager.CommandLine.Replace('\','/').Contains($scriptPath)) { throw 'Recorded PID does not match this source download manager; no process was stopped' }
    if ([Math]::Abs(($manager.CreationDate.ToUniversalTime() - [DateTime]::Parse($run.startedUtc).ToUniversalTime()).TotalSeconds) -gt 10) { throw 'Recorded download PID creation time does not match; no process was stopped' }
    # Stop the scheduler first so it cannot create another curl between enumeration and cancellation.
    Stop-Process -Id $manager.ProcessId
}
$stopped = [Collections.Generic.List[int]]::new()
foreach ($child in @(Get-CimInstance Win32_Process -Filter "ParentProcessId = $($run.pid)")) {
    $match = [regex]::Match($child.CommandLine,'--output\s+"([^"]+\.part)"')
    if ($child.Name -ne 'curl.exe' -or -not $match.Success) { throw 'Unexpected child of recorded manager; inspect it manually before restarting downloads' }
    $partial = [IO.Path]::GetFullPath($match.Groups[1].Value).Replace('\','/')
    if (-not $partial.StartsWith($dataRoot.Replace('\','/').TrimEnd('/')+'/',[StringComparison]::OrdinalIgnoreCase)) { throw 'Downloader child writes outside its data directory; it was not stopped' }
    $process = Get-Process -Id $child.ProcessId -ErrorAction SilentlyContinue
    if ($process) { Stop-Process -Id $child.ProcessId; if (-not $process.WaitForExit(10000)) { throw 'Download worker did not stop' };$stopped.Add([int]$child.ProcessId) }
}
try { $lock = [IO.File]::Open("$dataRoot/download-logs/download.lock",'OpenOrCreate','ReadWrite','None');$lock.Dispose() }
catch { throw 'Source download lock is still held; do not start another manager' }
[ordered]@{ managerPid=$run.pid; stoppedWorkerPids=@($stopped); stoppedUtc=[DateTime]::UtcNow.ToString('o'); partialFilesPreserved=$true } | ConvertTo-Json | Set-Content -LiteralPath "$dataRoot/download-logs/last-stop.json" -Encoding UTF8
Write-Output "STOPPED source download manager $($run.pid) and $($stopped.Count) curl workers; partial files preserved"
