# Dot-source in a build/session: . ./scripts/Use-Toolchain.ps1
$rbtRepoRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
. "$PSScriptRoot/Resolve-SharedJava.ps1"
$rbtSharedJava = Resolve-SharedJava
$rbtJavaExe = if ($rbtSharedJava) { Get-Item -LiteralPath $rbtSharedJava }
$rbtNodeCommand = Get-Command node.exe -ErrorAction SilentlyContinue
$rbtNodeExe = if ($rbtNodeCommand) { Get-Item -LiteralPath $rbtNodeCommand.Source }
elseif (Test-Path -LiteralPath "$env:ProgramFiles/nodejs/node.exe") { Get-Item -LiteralPath "$env:ProgramFiles/nodejs/node.exe" }
$rbtMavenHome = $env:MAVEN_HOME
if (-not $rbtMavenHome) { $rbtMavenHome = Join-Path $env:LOCALAPPDATA 'Programs/Apache/Maven/apache-maven-3.9.11' }
if (Test-Path -LiteralPath "$rbtMavenHome/bin/mvn.cmd") { $env:Path = "$rbtMavenHome/bin;$env:Path" }
$rbtMavenCommand = Get-Command mvn.cmd -ErrorAction SilentlyContinue
$rbtMavenCmd = if ($rbtMavenCommand) { Get-Item -LiteralPath $rbtMavenCommand.Source }
if (-not $rbtJavaExe -or -not $rbtNodeExe -or -not $rbtMavenCmd) {
    throw 'Install Temurin 25.0.4.1+1, Node 24 and Maven. Set JDK25_HOME, MAVEN_HOME or PATH as needed.'
}
$env:JAVA_HOME = Split-Path (Split-Path $rbtJavaExe.FullName)
$env:Path = "$($rbtJavaExe.DirectoryName);$($rbtNodeExe.DirectoryName);$($rbtMavenCmd.DirectoryName);$env:Path"
$rbtPythonExe = $env:RBT_PYTHON
if ($rbtPythonExe -and -not (Test-Path -LiteralPath $rbtPythonExe -PathType Leaf)) {
    throw 'RBT_PYTHON must name an installed Python executable.'
}
if (-not $rbtPythonExe) { $rbtPythonExe = Join-Path $env:LOCALAPPDATA 'Programs/Python/Python313/python.exe' }
if (Test-Path -LiteralPath $rbtPythonExe -PathType Leaf) {
    $rbtPythonExe = (Resolve-Path -LiteralPath $rbtPythonExe).Path
    $env:RBT_PYTHON = $rbtPythonExe
    $env:Path = "$(Split-Path $rbtPythonExe);$(Split-Path $rbtPythonExe)/Scripts;$env:Path"
}
$rbtOsmiumHome = Join-Path $env:LOCALAPPDATA 'Programs/BattleStaffTools/osmium'
if (Test-Path -LiteralPath "$rbtOsmiumHome/osmium.exe") { $env:Path = "$rbtOsmiumHome;$env:Path" }
$rbtGitExe = Join-Path $env:ProgramFiles 'Git/cmd/git.exe'
if (Test-Path -LiteralPath $rbtGitExe) { $env:Path = "$(Split-Path $rbtGitExe);$env:Path" }

# Recreate disposable local build/test workspace after inactive Temp cleanup.
$rbtGeodataRoot = if ($env:RBT_GEODATA_ROOT) { $env:RBT_GEODATA_ROOT } else { Join-Path $env:USERPROFILE 'geodata' }
$rbtTempRoot = [IO.Path]::GetFullPath((Join-Path $rbtGeodataRoot 'Temp')).TrimEnd('\')
$rbtLocalWork = if ($env:RBT_WORK_ROOT) { [IO.Path]::GetFullPath($env:RBT_WORK_ROOT) } else { Join-Path $rbtTempRoot 'bst-rbt-planetiler/local' }
if (-not $rbtLocalWork.StartsWith($rbtTempRoot+'\',[StringComparison]::OrdinalIgnoreCase)) { throw 'RBT_WORK_ROOT must name an owned directory under RBT_GEODATA_ROOT/Temp' }
New-Item -ItemType Directory -Path "$rbtLocalWork/temp", "$rbtLocalWork/output" -Force | Out-Null
$env:TEMP = "$rbtLocalWork/temp"
$env:TMP = $env:TEMP
$env:TMPDIR = $env:TEMP
if (-not $env:RBT_NEW_REGIONAL_TEST_ROOT) {
    $env:RBT_NEW_REGIONAL_TEST_ROOT = "$rbtLocalWork/tests/$([guid]::NewGuid().ToString('N'))"
    New-Item -ItemType Directory -Path $env:RBT_NEW_REGIONAL_TEST_ROOT -Force | Out-Null
}
if (-not (Get-Item -LiteralPath "$rbtRepoRoot/test-output" -Force -ErrorAction SilentlyContinue)) {
    New-Item -ItemType Junction -Path "$rbtRepoRoot/test-output" -Target "$rbtLocalWork/output" | Out-Null
}

if (-not $env:RBT_EMPTY_TILE_TEST_ROOT) { $env:RBT_EMPTY_TILE_TEST_ROOT = $env:RBT_NEW_REGIONAL_TEST_ROOT }

$env:PYTHONDONTWRITEBYTECODE = '1'

$rbtGisConfiguration = if ($env:RBT_GEODESIC_CONFIG) { $env:RBT_GEODESIC_CONFIG } else { "$rbtRepoRoot/dist/native/native-geodesic-windows.json" }
if (Test-Path -LiteralPath $rbtGisConfiguration -PathType Leaf) {
    $rbtGisLayout = Get-Content -LiteralPath $rbtGisConfiguration -Raw | ConvertFrom-Json
    if ($rbtGisLayout.schema -eq 'bst.installed-gis-layout/v2') {
        $env:PATH = (@($rbtGisLayout.nativeDirectories) -join [IO.Path]::PathSeparator) + [IO.Path]::PathSeparator + $env:PATH
        $env:GDAL_DATA = $rbtGisLayout.gdalData
        $env:PROJ_DATA = $rbtGisLayout.projData
        $env:PROJ_NETWORK = 'OFF'
    }
}
