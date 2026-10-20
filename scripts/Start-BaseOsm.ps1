param([string]$InputFile,[string]$OutputFile,[string]$WorkDirectory,[double]$MaximumOutputGiB=64,[double]$ReserveFreeGiB=80)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
Push-Location $rbtRepoRoot
try {
    & java -cp "$rbtRepoRoot/target/classes;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.ExportAreaRules --check
    if($LASTEXITCODE){throw 'Build/regenerate the OSM mapping filters first'}
} finally {Pop-Location}
$logs="$rbtRepoRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($logs)|Out-Null
$record="$logs/base-osm-run.json"
if(Test-Path -LiteralPath $record){
    $previous=Get-Content -LiteralPath $record -Raw|ConvertFrom-Json
    $existing=Get-CimInstance Win32_Process -Filter "ProcessId = $($previous.pid)"
    if($existing -and $existing.CommandLine.Contains('prepare-base-osm.py')){Write-Output "Base OSM filtering is already running: PID $($previous.pid)";exit 0}
}
$stamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$log="$logs/base-osm-$stamp.log";$errors="$logs/base-osm-$stamp.errors.log"
$arguments=@("`"$PSScriptRoot/prepare-base-osm.py`"",'--maximum-output-gib',$MaximumOutputGiB.ToString([Globalization.CultureInfo]::InvariantCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString([Globalization.CultureInfo]::InvariantCulture))
foreach($item in @(@('--input',$InputFile),@('--output',$OutputFile),@('--work-directory',$WorkDirectory))){if($item[1]){$arguments+=@($item[0],"`"$($item[1])`"")}}
$process=Start-Process -FilePath "$rbtRepoRoot/.tools/geo/python.exe" -ArgumentList $arguments -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $log -RedirectStandardError $errors
[ordered]@{pid=$process.Id;startedUtc=[DateTime]::UtcNow.ToString('o');log=$log;errors=$errors;maximumOutputGiB=$MaximumOutputGiB;reservedFreeGiB=$ReserveFreeGiB}|ConvertTo-Json|Set-Content -LiteralPath $record -Encoding UTF8
Write-Output "Started bounded base OSM filtering: PID $($process.Id)"
