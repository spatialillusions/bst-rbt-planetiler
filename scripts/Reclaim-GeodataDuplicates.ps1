param(
    [Parameter(Mandatory=$true)][string]$Migration,
    [Parameter(Mandatory=$true)][string]$Verification,
    [switch]$Apply
)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath((Split-Path -Parent $PSScriptRoot))
$python = Join-Path $repo '.tools\geo\python.exe'
$migrationPath = [IO.Path]::GetFullPath($Migration)
$verificationPath = [IO.Path]::GetFullPath($Verification)
$state = Get-Content -LiteralPath $migrationPath -Raw | ConvertFrom-Json
$verified = Get-Content -LiteralPath $verificationPath -Raw | ConvertFrom-Json
$record = [IO.Path]::GetDirectoryName($migrationPath)
$geo = [IO.Path]::GetFullPath($state.plan.geodataRoot)
function Assert-Within([string]$Path, [string]$Root) {
    $boundary = [IO.Path]::GetFullPath($Root).TrimEnd('\') + '\'
    if (-not [IO.Path]::GetFullPath($Path).StartsWith($boundary,[StringComparison]::OrdinalIgnoreCase)) { throw "Unexpected path: $Path" }
}
function Assert-RealAncestors([string]$Path) {
    $current = [IO.Path]::GetFullPath($Path)
    while ($current) {
        if ((Test-Path -LiteralPath $current) -and ((Get-Item -LiteralPath $current -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)) { throw "Unexpected reparse point: $current" }
        $current = [IO.Path]::GetDirectoryName($current)
    }
}
Assert-Within $record (Join-Path $geo 'migrations')
if ($state.status -ne 'roots-relocated-source-backups-retained' -or $verified.status -ne 'all-storage-qualification-checks-pass' -or $verified.migrationSha256 -ne (Get-FileHash -LiteralPath $migrationPath -Algorithm SHA256).Hash.ToLowerInvariant()) { throw 'Successful storage qualification bound to this migration is required' }
$files = @($state.events | Where-Object { $_.stage -eq 'shared-file-linked-backup-retained' })
if ($files.Count -ne 3) { throw 'Only the three reviewed source duplicates may be reclaimed' }
foreach ($file in $files) {
    Assert-Within $file.backup $record
    Assert-Within $file.path (Join-Path $state.plan.project 'inputs')
    Assert-Within $file.shared $geo
    $original = $state.plan.largeSharedFiles | Where-Object { $_.sha256 -eq $file.sha256 }
    if (@($original).Count -ne 1) { throw 'Ambiguous full-byte source proof' }
    foreach ($path in @($file.backup,$file.path,$file.shared)) {
        Assert-RealAncestors $path
        $item = Get-Item -LiteralPath $path
        $mtime = ([long]$item.LastWriteTimeUtc.Ticks - 621355968000000000) * 100
        if ($item.Length -ne $file.bytes -or $mtime -ne $original.rightMtimeNs) { throw "Audited source metadata changed: $path" }
    }
    & $python -c 'import os,sys; raise SystemExit(0 if os.path.samefile(sys.argv[1],sys.argv[2]) else 1)' $file.path $file.shared
    if ($LASTEXITCODE) { throw 'Project/shared names are not already the same physical file' }
}
if (-not $Apply) { @{files=$files;bytes=($files | Measure-Object bytes -Sum).Sum;apply=$false} | ConvertTo-Json -Depth 6; return }
$receipt = Join-Path $record 'deduplication.json'
if (Test-Path -LiteralPath $receipt) { throw 'Inspect existing reclamation receipt before retrying' }
$beforeFree = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($geo)).AvailableFreeSpace
$completed = [Collections.Generic.List[object]]::new()
foreach ($file in $files) {
    # This is a specific, byte-audited redundant leaf file, never a recursive delete.
    # Shared data and the verified project hard link both remain throughout.
    Remove-Item -LiteralPath $file.backup -Force
    New-Item -ItemType HardLink -Path $file.backup -Target $file.shared | Out-Null
    & $python -c 'import os,sys; raise SystemExit(0 if os.path.samefile(sys.argv[1],sys.argv[2]) else 1)' $file.backup $file.shared
    if ($LASTEXITCODE) { throw 'Retained backup name did not become the intended hard link' }
    $completed.Add(@{path=$file.backup;shared=$file.shared;bytes=$file.bytes;sha256=$file.sha256;independentBackup=$false})
    @{status='in-progress';files=@($completed.ToArray())} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $receipt -Encoding UTF8
}
$afterFree = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($geo)).AvailableFreeSpace
@{status='complete-verified-duplicate-reclamation';migrationSha256=$verified.migrationSha256;verificationSha256=(Get-FileHash -LiteralPath $verificationPath -Algorithm SHA256).Hash.ToLowerInvariant();files=@($completed.ToArray());duplicateBytes=($files | Measure-Object bytes -Sum).Sum;availableBytesBefore=$beforeFree;availableBytesAfter=$afterFree;note='Original duplicate names now hard-link shared data; these are aliases, not independent backups.'} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $receipt -Encoding UTF8
Write-Output "RECLAIMED $($afterFree-$beforeFree) bytes"
