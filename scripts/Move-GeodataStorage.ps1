param(
    [string]$GeodataRoot = 'D:\geodata',
    [Parameter(Mandatory=$true)][string]$Audit,
    [switch]$Apply
)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$geo = [IO.Path]::GetFullPath($GeodataRoot).TrimEnd('\')
$project = Join-Path $geo 'projects\bst-rbt-planetiler'
$inputs = Join-Path $project 'inputs'
$outputs = Join-Path $project 'outputs'
$auditPath = [IO.Path]::GetFullPath($Audit)
$proof = Get-Content -LiteralPath $auditPath -Raw | ConvertFrom-Json
if ($proof.status -ne 'complete-byte-identical-shared-source-audit') { throw 'Complete source byte audit required' }
if ([IO.Path]::GetPathRoot($repo) -ne [IO.Path]::GetPathRoot($geo)) { throw 'This migration requires same-volume metadata moves' }

function Assert-Within([string]$Path, [string]$Root) {
    $full = [IO.Path]::GetFullPath($Path)
    $boundary = [IO.Path]::GetFullPath($Root).TrimEnd('\') + '\'
    if (-not $full.StartsWith($boundary, [StringComparison]::OrdinalIgnoreCase)) { throw "Path escapes intended root: $full" }
}
function Assert-RealAncestors([string]$Path) {
    $current = [IO.Path]::GetFullPath($Path)
    while ($current) {
        if (Test-Path -LiteralPath $current) {
            if ((Get-Item -LiteralPath $current -Force).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Unexpected junction ancestor: $current" }
        }
        $current = [IO.Path]::GetDirectoryName($current)
    }
}
function Assert-Unchanged($File, [string]$Path, [bool]$Right) {
    $item = Get-Item -LiteralPath $Path
    $mtime = ([long]$item.LastWriteTimeUtc.Ticks - 621355968000000000) * 100
    $expectedTime = if ($Right) { $File.rightMtimeNs } else { $File.leftMtimeNs }
    if ($item.Length -ne $File.bytes -or $mtime -ne $expectedTime -or $File.sha256 -ne $File.rightSha256) { throw "Audited file changed: $Path" }
}
$pairs = @(
    @{ source=(Join-Path $repo 'test-data'); destination=$inputs },
    @{ source=(Join-Path $repo 'test-output'); destination=$outputs }
)
Assert-RealAncestors $geo
foreach ($pair in $pairs) {
    Assert-Within $pair.source $repo
    Assert-Within $pair.destination $geo
    Assert-RealAncestors $pair.source
    Assert-RealAncestors $pair.destination
    if (-not (Test-Path -LiteralPath $pair.source -PathType Container) -or (Test-Path -LiteralPath $pair.destination)) { throw 'Use an unmigrated source and fresh destination' }
}
foreach ($file in $proof.files) {
    Assert-Within $file.left (Join-Path $repo 'test-data')
    Assert-Within $file.right $geo
    Assert-RealAncestors $file.right
    Assert-Unchanged $file $file.left $false
    Assert-Unchanged $file $file.right $true
}
$plan = @{ repository=$repo; geodataRoot=$geo; project=$project; roots=$pairs; largeSharedFiles=@($proof.files | Where-Object { $_.bytes -gt 1GB }); audit=$auditPath; apply=[bool]$Apply }
if (-not $Apply) { $plan | ConvertTo-Json -Depth 8; return }
$busy = @(Get-CimInstance Win32_Process | Where-Object { $_.Name -match '^(java|python|python3|osmium)\.exe$' })
if ($busy.Count) { throw 'Stop data workers before relocating their roots' }
$record = Join-Path $geo ('migrations\bst-rbt-planetiler-' + [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssZ'))
Assert-Within $record $geo
Assert-RealAncestors $record
if (Test-Path -LiteralPath $record) { throw 'Use a fresh migration receipt directory' }
[IO.Directory]::CreateDirectory($record) | Out-Null
$plan.scriptSha256 = (Get-FileHash -LiteralPath $PSCommandPath -Algorithm SHA256).Hash.ToLowerInvariant()
Copy-Item -LiteralPath $PSCommandPath -Destination (Join-Path $record 'executed-script.ps1')
$events = [Collections.Generic.List[object]]::new()
function Save-Event($Event) {
    $events.Add($Event)
    @{ status='in-progress'; plan=$plan; events=@($events.ToArray()) } | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath (Join-Path $record 'migration.json') -Encoding UTF8
}
function Move-And-Link([string]$Source, [string]$Destination) {
    Assert-Within $Source $repo
    Assert-Within $Destination $geo
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($Destination)) | Out-Null
    Save-Event @{stage='before-root-move';source=$Source;destination=$Destination}
    Move-Item -LiteralPath $Source -Destination $Destination
    try { New-Item -ItemType Junction -Path $Source -Target $Destination | Out-Null }
    catch {
        # Restore the exact verified directory only if link creation made no entry.
        if (-not (Test-Path -LiteralPath $Source)) { Move-Item -LiteralPath $Destination -Destination $Source }
        throw
    }
    Save-Event @{stage='root-linked';source=$Source;destination=$Destination}
}
foreach ($pair in $pairs) { Move-And-Link $pair.source $pair.destination }
foreach ($file in $plan.largeSharedFiles) {
    $relative = $file.left.Substring((Join-Path $repo 'test-data').Length).TrimStart('\')
    $physical = Join-Path $inputs $relative
    $backup = Join-Path $record ('original-files\'+$relative)
    Assert-Within $physical $inputs
    Assert-Within $backup $record
    Assert-Unchanged $file $physical $false
    Assert-Unchanged $file $file.right $true
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($backup)) | Out-Null
    Save-Event @{stage='before-shared-file-link';path=$physical;shared=$file.right;backup=$backup;sha256=$file.sha256}
    Move-Item -LiteralPath $physical -Destination $backup
    try { New-Item -ItemType HardLink -Path $physical -Target $file.right | Out-Null }
    catch { if (-not (Test-Path -LiteralPath $physical)) { Move-Item -LiteralPath $backup -Destination $physical }; throw }
    Save-Event @{stage='shared-file-linked-backup-retained';path=$physical;shared=$file.right;backup=$backup;bytes=$file.bytes;sha256=$file.sha256}
}
foreach ($entry in @(@{alias=(Join-Path $geo 'Overture');target=(Join-Path $inputs 'overture')},@{alias=(Join-Path $geo 'RBT\auxiliary');target=(Join-Path $inputs 'auxiliary')})) {
    Assert-Within $entry.alias $geo
    Assert-Within $entry.target $inputs
    if (Test-Path -LiteralPath $entry.alias) { throw "Shared alias already exists: $($entry.alias)" }
    [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($entry.alias)) | Out-Null
    New-Item -ItemType Junction -Path $entry.alias -Target $entry.target | Out-Null
    Save-Event @{stage='shared-directory-alias';path=$entry.alias;target=$entry.target}
}
@{status='roots-relocated-source-backups-retained';plan=$plan;events=@($events.ToArray());recordDirectory=$record;note='No backup was deleted. Verify pipeline/evidence access before reclaiming identical copies.'} | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath (Join-Path $record 'migration.json') -Encoding UTF8
Write-Output "MIGRATED $record"
