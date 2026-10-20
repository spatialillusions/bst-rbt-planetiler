param(
    [Parameter(Mandatory=$true)][string]$Plan,
    [Parameter(Mandatory=$true)][string]$Output,
    [Parameter(Mandatory=$true)][string]$WorkDirectory,
    [string]$RawManifest='test-data/prepared/overture-inputs/global/manifest.json',
    [int]$Threads=12,[string]$Heap='4g',
    [double]$ReserveFreeGiB=64,[double]$MaximumScratchGiB=16,[double]$MaximumOutputGiB=64
)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$logs="$rbtRepoRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($logs)|Out-Null
$record="$logs/building-shards-run.json"
if(Test-Path -LiteralPath $record){
    $previous=Get-Content -LiteralPath $record -Raw|ConvertFrom-Json
    $active=Get-CimInstance Win32_Process -Filter "ProcessId = $($previous.pid)"
    if($active -and $active.CommandLine.Contains('build-building-shards.py')){Write-Output "Building owner manager is already running: PID $($previous.pid)";exit 0}
}
$stamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$log="$logs/building-shards-$stamp.log";$errors="$logs/building-shards-$stamp.errors.log"
$arguments=@("`"$PSScriptRoot/build-building-shards.py`"",'--plan',"`"$Plan`"",'--raw-manifest',"`"$RawManifest`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--threads',$Threads,'--heap',$Heap,'--reserve-free-gib',$ReserveFreeGiB.ToString([Globalization.CultureInfo]::InvariantCulture),'--maximum-scratch-gib',$MaximumScratchGiB.ToString([Globalization.CultureInfo]::InvariantCulture),'--maximum-output-gib',$MaximumOutputGiB.ToString([Globalization.CultureInfo]::InvariantCulture))
$process=Start-Process -FilePath "$rbtRepoRoot/.tools/geo/python.exe" -ArgumentList $arguments -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $log -RedirectStandardError $errors
[ordered]@{pid=$process.Id;startedUtc=[DateTime]::UtcNow.ToString('o');log=$log;errors=$errors;plan=$Plan;output=$Output;workDirectory=$WorkDirectory}|ConvertTo-Json|Set-Content -LiteralPath $record -Encoding UTF8
Write-Output "Started owned building generation: PID $($process.Id)"
