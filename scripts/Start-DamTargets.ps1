param(
    [string]$InputFile='test-data/extracts/global-base.osm.pbf',
    [string]$Output='test-data/extracts/global-dam-targets.osm.pbf',
    [string]$WorkDirectory='test-output/extraction/global-dam-targets',
    [double]$MaximumOutputGiB=2,[double]$MaximumContextGiB=1,
    [double]$ReserveFreeGiB=64,[double]$AdditionalReservedGiB=80
)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
$rbtDamLogs="$rbtRepoRoot/test-data/download-logs"
[IO.Directory]::CreateDirectory($rbtDamLogs)|Out-Null
$rbtDamRecord="$rbtDamLogs/dam-targets-run.json"
if(Test-Path -LiteralPath $rbtDamRecord){
    $rbtDamPrevious=Get-Content -LiteralPath $rbtDamRecord -Raw|ConvertFrom-Json
    $rbtDamActive=Get-CimInstance Win32_Process -Filter "ProcessId = $($rbtDamPrevious.pid)"
    if($rbtDamActive -and $rbtDamActive.CommandLine.Contains('prepare-dam-targets.py')){Write-Output "Dam target preparation is already running: PID $($rbtDamPrevious.pid)";exit 0}
}
$rbtDamStamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ')
$rbtDamLog="$rbtDamLogs/dam-targets-$rbtDamStamp.log";$rbtDamErrors="$rbtDamLogs/dam-targets-$rbtDamStamp.errors.log"
$rbtDamCulture=[Globalization.CultureInfo]::InvariantCulture
$rbtDamArguments=@("`"$PSScriptRoot/prepare-dam-targets.py`"",'--input',"`"$InputFile`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--maximum-output-gib',$MaximumOutputGiB.ToString($rbtDamCulture),'--maximum-context-gib',$MaximumContextGiB.ToString($rbtDamCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString($rbtDamCulture),'--additional-reserved-gib',$AdditionalReservedGiB.ToString($rbtDamCulture))
$rbtDamProcess=Start-Process -FilePath "$rbtRepoRoot/.tools/geo/python.exe" -ArgumentList $rbtDamArguments -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $rbtDamLog -RedirectStandardError $rbtDamErrors
[ordered]@{pid=$rbtDamProcess.Id;startedUtc=[DateTime]::UtcNow.ToString('o');log=$rbtDamLog;errors=$rbtDamErrors;input=$InputFile;output=$Output;workDirectory=$WorkDirectory}|ConvertTo-Json|Set-Content -LiteralPath $rbtDamRecord -Encoding UTF8
Write-Output "Started dam-target preparation: PID $($rbtDamProcess.Id)"
