# Dot-source in a build/session: . ./scripts/Use-Toolchain.ps1
$rbtRepoRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
. "$PSScriptRoot/Resolve-SharedJava.ps1"
$rbtSharedJava = Resolve-SharedJava
$rbtJavaExe = if ($rbtSharedJava) { Get-Item -LiteralPath $rbtSharedJava } else {
    Get-ChildItem "$rbtRepoRoot/.tools/jdk" -Filter java.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
}
$rbtNodeExe = Get-ChildItem "$rbtRepoRoot/.tools/node" -Filter node.exe -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
$rbtMavenCmd = Get-ChildItem "$rbtRepoRoot/.tools/maven" -Filter mvn.cmd -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $rbtJavaExe -or -not $rbtNodeExe -or -not $rbtMavenCmd) { throw 'Run scripts/Initialize-Toolchain.ps1 first' }
$env:JAVA_HOME = Split-Path (Split-Path $rbtJavaExe.FullName)
$env:Path = "$($rbtJavaExe.DirectoryName);$($rbtNodeExe.DirectoryName);$($rbtMavenCmd.DirectoryName);$env:Path"
if (Test-Path -LiteralPath "$rbtRepoRoot/.tools/geo/python.exe") {
    $env:Path = "$rbtRepoRoot/.tools/geo/Library/bin;$rbtRepoRoot/.tools/geo/Scripts;$rbtRepoRoot/.tools/geo;$env:Path"
    $env:GDAL_DATA = "$rbtRepoRoot/.tools/geo/Library/share/gdal"
    $env:PROJ_DATA = "$rbtRepoRoot/.tools/geo/Library/share/proj"
}
$rbtGitExe = 'C:/Program Files/Git/cmd/git.exe'
if (Test-Path -LiteralPath $rbtGitExe) { $env:Path = "$(Split-Path $rbtGitExe);$env:Path" }
