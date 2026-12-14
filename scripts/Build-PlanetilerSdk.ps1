# Internal clean-source bootstrap used when the exact original SDK is absent.
param(
    [Parameter(Mandatory)][string]$OutputPath,
    [Parameter(Mandatory)][string]$Python,
    [Parameter(Mandatory)][string]$Maven,
    [Parameter(Mandatory)][string]$WorkRoot
)
$ErrorActionPreference = 'Stop'
$repo = [IO.Path]::GetFullPath("$PSScriptRoot/..")
$lock = Get-Content -LiteralPath "$repo/config/toolchain-lock.json" -Raw | ConvertFrom-Json
$sdk = $lock.tools | Where-Object id -eq planetiler
$sourceBuild = $sdk.sourceBuild
$recipe = Join-Path $repo $sourceBuild.zipRecipe
if ((Get-FileHash -LiteralPath $recipe -Algorithm SHA256).Hash -ne $sourceBuild.zipRecipeSha256) {
    throw 'Planetiler ZIP recipe checksum differs from the toolchain lock.'
}
$mavenVersion = & $Maven '-Dstyle.color=never' --version
if ($LASTEXITCODE -or ($mavenVersion -join "`n") -notmatch "Apache Maven $([regex]::Escape($sourceBuild.mavenVersion))(?:\s|$)") {
    throw "Planetiler source recovery requires installed Apache Maven $($sourceBuild.mavenVersion)."
}

$workParent = Get-Item -LiteralPath $WorkRoot
for ($ancestor = $workParent; $ancestor; $ancestor = $ancestor.Parent) {
    if ($ancestor.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Planetiler build scratch must have a physical directory path.' }
}
$workDrive = [IO.DriveInfo]::new([IO.Path]::GetPathRoot($workParent.FullName))
if ($workDrive.AvailableFreeSpace -lt 3GB) { throw 'Planetiler source recovery needs 3 GiB free for its checkout, Maven scratch and reserve.' }
$name = "planetiler-sdk-$([guid]::NewGuid().ToString('N'))"
$work = Join-Path $workParent.FullName $name
$log = "$work.log"
$source = Join-Path $work 'source'
$mavenRepository = Join-Path $work 'maven'
New-Item -ItemType Directory -Path $work | Out-Null
"Planetiler $($sdk.version), OpenMapTiles $($sourceBuild.openMapTilesCommit), recipe $($sourceBuild.zipRecipeSha256)" | Set-Content -LiteralPath $log
$mavenVersion | Add-Content -LiteralPath $log
Write-Output "Building pinned Planetiler source; progress log: $log"
try {
    $gitOptions = @('-c','core.autocrlf=false','-c','core.symlinks=false','-c','core.longpaths=true')
    & git @gitOptions init --quiet $source
    if ($LASTEXITCODE) { throw 'Could not create the Planetiler source checkout.' }
    & git @gitOptions -C $source remote add origin $sourceBuild.repository
    if ($LASTEXITCODE) { throw 'Could not set the pinned Planetiler source remote.' }
    & git @gitOptions -C $source fetch --quiet --depth 1 origin $sdk.version
    if ($LASTEXITCODE) { throw "Could not fetch Planetiler source $($sdk.version)." }
    & git @gitOptions -C $source checkout --quiet --detach FETCH_HEAD
    if ($LASTEXITCODE) { throw 'Could not check out the pinned Planetiler source.' }
    $commit = & git -C $source rev-parse HEAD
    $gitlink = & git -C $source ls-tree HEAD -- planetiler-openmaptiles
    if ($LASTEXITCODE -or $commit -ne $sdk.version -or $gitlink -ne "160000 commit $($sourceBuild.openMapTilesCommit)`tplanetiler-openmaptiles") {
        throw 'Planetiler source commit or OpenMapTiles submodule pin differs.'
    }
    & git @gitOptions -C $source submodule update --init --depth 1 -- planetiler-openmaptiles
    if ($LASTEXITCODE) { throw 'Could not fetch the pinned OpenMapTiles submodule.' }
    $submodule = & git -C "$source/planetiler-openmaptiles" rev-parse HEAD
    if ($LASTEXITCODE -or $submodule -ne $sourceBuild.openMapTilesCommit) { throw 'OpenMapTiles checkout differs from the locked commit.' }

    Push-Location -LiteralPath $source
    try {
        $arguments = @('-B','-ntp','-Pflatten','-Dspotless.check.skip=true','-DskipTests',"-Dmaven.repo.local=$mavenRepository",'package')
        "Maven arguments: $($arguments -join ' ')" | Add-Content -LiteralPath $log
        & $Maven @arguments *>> $log
        if ($LASTEXITCODE) {
            Get-Content -LiteralPath $log -Tail 30
            throw "Pinned Planetiler source build failed. See $log"
        }
    } finally { Pop-Location }

    & $Python -B "$PSScriptRoot/planetiler-sdk-archive.py" restore (Join-Path $source $sourceBuild.assembly) $recipe $OutputPath
    if ($LASTEXITCODE) { throw "Could not restore the locked Planetiler SDK from the source build. See $log" }
    $content = Get-Item -LiteralPath $OutputPath
    if ($content.Length -ne $sdk.bytes -or (Get-FileHash -LiteralPath $OutputPath -Algorithm SHA256).Hash -ne $sdk.sha256) {
        throw 'The restored Planetiler SDK differs from the original upstream archive.'
    }
    "Restored exact SDK SHA-256 $($sdk.sha256)" | Add-Content -LiteralPath $log
} finally {
    $workItem = Get-Item -LiteralPath $work -Force
    $children = @(Get-ChildItem -LiteralPath $work -Recurse -Force)
    if ($workItem.FullName -ne $work -or $workItem.Attributes -band [IO.FileAttributes]::ReparsePoint -or
        $children.Where({$_.Attributes -band [IO.FileAttributes]::ReparsePoint}).Count) {
        throw "Unexpected path in Planetiler source scratch; inspect $work before cleanup."
    }
    $bytes = ($children.Where({$_ -is [IO.FileInfo]}) | Measure-Object -Property Length -Sum).Sum
    Remove-Item -LiteralPath $work -Recurse -Force
    "Removed $bytes bytes of isolated source and dependency scratch from $work" | Add-Content -LiteralPath $log
}
