param(
    [ValidateSet('cemeteries','landcover')][string]$Family='cemeteries',
    [string]$InputFile='test-data/extracts/global-base.osm.pbf',
    [string]$Output='test-data/extracts/global-cemeteries.osm.pbf',
    [string]$WorkDirectory='test-output/extraction/global-cemeteries',
    [double]$MaximumOutputGiB=2,[double]$MaximumContextGiB=1,
    [double]$ReserveFreeGiB=64,[double]$AdditionalReservedGiB=80
)
$ErrorActionPreference='Stop'
if($Family -eq 'landcover'){
    if(-not $PSBoundParameters.ContainsKey('Output')){$Output='test-data/extracts/global-landcover.osm.pbf'}
    if(-not $PSBoundParameters.ContainsKey('WorkDirectory')){$WorkDirectory='test-output/extraction/global-landcover'}
}
. "$PSScriptRoot/Use-Toolchain.ps1"
$rbtFamilyLogs="$rbtRepoRoot/test-data/download-logs";[IO.Directory]::CreateDirectory($rbtFamilyLogs)|Out-Null
$rbtFamilyRecord="$rbtFamilyLogs/independent-osm-$Family-run.json"
if(Test-Path $rbtFamilyRecord){
    $rbtPrevious=Get-Content $rbtFamilyRecord -Raw|ConvertFrom-Json
    $rbtActive=Get-CimInstance Win32_Process -Filter "ProcessId = $($rbtPrevious.pid)"
    if($rbtActive -and $rbtActive.CommandLine.Contains('prepare-independent-osm.py')){Write-Output "Independent source preparation already running: PID $($rbtPrevious.pid)";exit 0}
}
$rbtStamp=[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ');$rbtLog="$rbtFamilyLogs/independent-osm-$Family-$rbtStamp.log";$rbtErrors="$rbtFamilyLogs/independent-osm-$Family-$rbtStamp.errors.log"
$rbtCulture=[Globalization.CultureInfo]::InvariantCulture
$rbtArgs=@("`"$PSScriptRoot/prepare-independent-osm.py`"",'--family',$Family,'--input',"`"$InputFile`"",'--output',"`"$Output`"",'--work-directory',"`"$WorkDirectory`"",'--maximum-output-gib',$MaximumOutputGiB.ToString($rbtCulture),'--maximum-context-gib',$MaximumContextGiB.ToString($rbtCulture),'--reserve-free-gib',$ReserveFreeGiB.ToString($rbtCulture),'--additional-reserved-gib',$AdditionalReservedGiB.ToString($rbtCulture))
$rbtProcess=Start-Process -FilePath "$rbtRepoRoot/.tools/geo/python.exe" -ArgumentList $rbtArgs -WorkingDirectory $rbtRepoRoot -WindowStyle Hidden -PassThru -RedirectStandardOutput $rbtLog -RedirectStandardError $rbtErrors
[ordered]@{pid=$rbtProcess.Id;startedUtc=[DateTime]::UtcNow.ToString('o');family=$Family;input=$InputFile;output=$Output;workDirectory=$WorkDirectory;log=$rbtLog;errors=$rbtErrors}|ConvertTo-Json|Set-Content $rbtFamilyRecord -Encoding UTF8
Write-Output "Started independent $Family source: PID $($rbtProcess.Id)"
