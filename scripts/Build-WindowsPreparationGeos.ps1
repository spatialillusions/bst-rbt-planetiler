# Build the Windows ABT preparation GEOS pair or the standard-name GIS GEOS pair.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$SourceArchive,
    [Parameter(Mandatory)][string]$DestinationDirectory,
    [string]$BuildToolsDirectory = "${env:ProgramFiles(x86)}\Microsoft Visual Studio\2022\BuildTools",
    [string]$WindowsKitsDirectory = "${env:ProgramFiles(x86)}\Windows Kits\10",
    [ValidateRange(1, 8)][int]$Jobs = 4,
    [ValidateSet('Preparation', 'Gis')][string]$BuildProfile = 'Preparation'
)
$ErrorActionPreference = 'Stop'
if (!$IsWindows -or [Runtime.InteropServices.RuntimeInformation]::OSArchitecture -ne 'X64') {
    throw 'Windows x64 is required to build GEOS.'
}

function Get-PhysicalItem([string]$Path) {
    $item = Get-Item -LiteralPath $Path -Force
    for ($parent = $item; $parent; $parent = if ($parent -is [IO.FileInfo]) { $parent.Directory } else { $parent.Parent }) {
        if ($parent.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw "Path traverses a reparse point: $Path" }
    }
    return $item
}

$profile = if ($BuildProfile -eq 'Gis') {
    @{
        name = 'gis'
        version = '3.15.0'
        sourceUrl = 'https://github.com/libgeos/geos/releases/download/3.15.0/geos-3.15.0.tar.bz2'
        sourceBytes = 7120409
        sourceSha = 'd5e5192a686d065eaed082de14dd26244c5c8e02bff16b2c6cce3265f648e00e'
        core = 'geos.dll'
        capi = 'geos_c.dll'
        coreSha = 'efcf2f2ab7292201ef169cbe2728221ded44bf47ac5cc13802fdd9a84099ad7f'
        capiSha = 'fcd9bb66b62d8e2e438157e3ba1011ff2b4172b4557f0a1ec03531a1b85027b7'
        otherLibraries = 'rbt_abt_geos_3141|rbt_abt_geos_c_3141'
        bindingFile = 'gis-geos.json'
    }
} else {
    @{
        name = 'preparation'
        version = '3.14.1'
        sourceUrl = 'https://download.osgeo.org/geos/geos-3.14.1.tar.bz2'
        sourceBytes = 7013834
        sourceSha = '3c20919cda9a505db07b5216baa980bacdaa0702da715b43f176fb07eff7e716'
        core = 'rbt_abt_geos_3141.dll'
        capi = 'rbt_abt_geos_c_3141.dll'
        otherLibraries = 'geos|geos_c'
        bindingFile = 'abt-geos.json'
    }
}
$version = $profile.version
$source = Get-PhysicalItem $SourceArchive
if ($source.PSIsContainer -or $source.Length -ne $profile.sourceBytes -or
    (Get-FileHash -LiteralPath $source.FullName).Hash -ne $profile.sourceSha) {
    throw "The input must match the pinned GEOS $version source archive."
}
$destination = [IO.Path]::GetFullPath($DestinationDirectory, (Get-Location).ProviderPath)
$parent = Get-PhysicalItem (Split-Path -Parent $destination)
if (!$parent.PSIsContainer -or (Test-Path -LiteralPath $destination)) { throw 'Use a fresh destination with an existing parent directory.' }
if ([IO.DriveInfo]::new([IO.Path]::GetPathRoot($destination)).AvailableFreeSpace -lt 2GB) { throw 'Reserve 2 GiB for the GEOS build.' }

$vs = (Get-PhysicalItem $BuildToolsDirectory).FullName
$sdk = (Get-PhysicalItem $WindowsKitsDirectory).FullName
foreach ($directory in @($parent.FullName, $vs, $sdk)) {
    if ($directory -match '[%!?^&|<>\r\n]' -or $directory -match '[^\u0020-\u007e]') {
        throw "Use a path that the native build command can represent: $directory"
    }
}
$msvcVersion = '14.44.35207'
$sdkVersion = '10.0.26100.0'
$msvc = Join-Path $vs "VC/Tools/MSVC/$msvcVersion"
$msvcBin = Join-Path $msvc 'bin/Hostx64/x64'
$cmakeRoot = Join-Path $vs 'Common7/IDE/CommonExtensions/Microsoft/CMake'
$cmake = Get-PhysicalItem (Join-Path $cmakeRoot 'CMake/bin/cmake.exe')
$ninja = Get-PhysicalItem (Join-Path $cmakeRoot 'Ninja/ninja.exe')
$vcvars = (Get-PhysicalItem (Join-Path $vs 'VC/Auxiliary/Build/vcvars64.bat')).FullName
$toolPins = [ordered]@{
    $vcvars = '6b516d8fcf543c14b2d861e1f45661e0029230fe0dc48e86ce78522801822209'
    (Join-Path $vs 'VC/Auxiliary/Build/vcvarsall.bat') = 'ee67e4181ae2578b7842f9f1549a7f66e2166638fa544ce6838d9e9033a02275'
    $cmake.FullName = '6fe2e6431b45cf32b9b2f3e50a8efae046a2366eb34d0fb36da027cf56102aec'
    $ninja.FullName = 'ff29bcb5f547174bae6b73c84278cce9b674e8ebc2f3c3926ab21030b33f34b8'
    (Join-Path $msvcBin 'cl.exe') = 'fe251ef50a1545b1b0835ee17b1e785459712b38d79e45b5c1d3d28970a36619'
    (Join-Path $msvcBin 'c1.dll') = '6176d88c3e682f64ef960e29ecde0ff431785da664eba854e571e280dba6604b'
    (Join-Path $msvcBin 'c1xx.dll') = 'b96238e05dcc5fd9aa2614ab5e29ee2f9d3fd775fe41ce0a2202875956f383ed'
    (Join-Path $msvcBin 'c2.dll') = 'b057a18570f712ffb535e227825a291706620f3337e5b13d896d6586fb6b3cec'
    (Join-Path $msvcBin 'link.exe') = 'a364af801a8539e4324d9489313dbf001d959128451fc99a27b24676bbac058f'
    (Join-Path $msvcBin 'dumpbin.exe') = 'cfee7ed764b7b0866aae0be12f9c0ad2a7f5aecc4046ba2b7de26335827ca815'
    (Join-Path $msvc 'lib/x64/msvcprt.lib') = '59d3ab1065f0a14bd9b27debef4008a91eafbc7411290013f61091bf12dfca0f'
    (Join-Path $msvc 'lib/x64/msvcrt.lib') = '07670951a39739b6d1b50421ae61707ef23c8dff50cdf35f99408711478f3a7c'
    (Join-Path $msvc 'lib/x64/vcruntime.lib') = '1acbd98b43a4be8373e25c65dcae4412f36f6111d6b64e47e4a2a97a1d16b27b'
    (Join-Path $sdk "bin/$sdkVersion/x64/rc.exe") = '43da1503c262c30894c851589bf0155f8365d77e63a5f7bc13982320e3a6b42d'
    (Join-Path $sdk "bin/$sdkVersion/x64/mt.exe") = '1b8a272d586a9ab53ac2ccd457a88bd0210d7d7ac3daea5b34743cc2afe73b26'
    (Join-Path $sdk "Lib/$sdkVersion/ucrt/x64/ucrt.lib") = '7ef4eac926bf597d2f243f16cdfed7e0db22cb3ca34a1d7e088a84c994a03d66'
    (Join-Path $sdk "Lib/$sdkVersion/um/x64/kernel32.lib") = '341c7d56125a03b458e4d5093e4c79b33123ccfdfd610fe236937b8e6f3134bb'
}
$tools = foreach ($path in $toolPins.Keys) {
    $file = Get-PhysicalItem $path
    if ((Get-FileHash -LiteralPath $file.FullName).Hash -ne $toolPins[$path]) { throw "Build tool differs from its pin: $path" }
    [ordered]@{path=$file.FullName; bytes=$file.Length; sha256=$toolPins[$path]}
}
$targetsName = "$($profile.name)-geos.cmake"
$targets = Join-Path $PSScriptRoot "lib/windows-$targetsName"
$scratch = Join-Path $parent.FullName (".rbt-$($profile.name)-geos-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $scratch | Out-Null
try {
    $stage = Join-Path $scratch 'result'
    New-Item -ItemType Directory -Path "$scratch/temp", "$stage/bin" | Out-Null
    Copy-Item -LiteralPath $targets -Destination "$stage/$targetsName"
    $buildSource = Join-Path $scratch "geos-$version.tar.bz2"
    Copy-Item -LiteralPath $source.FullName -Destination $buildSource
    if ((Get-FileHash -LiteralPath $buildSource).Hash -ne $profile.sourceSha) { throw 'Copied GEOS source differs from its pin.' }
    & "$env:SystemRoot/System32/tar.exe" -xf $buildSource --directory $scratch
    if ($LASTEXITCODE) { throw 'Could not extract the GEOS source archive.' }
    $recipe = @"
@echo off
setlocal
for %%i in ("%~dp0..") do set "WORK=%%~fi"
set "PATH=%SystemRoot%\System32;%SystemRoot%;%SystemRoot%\System32\WindowsPowerShell\v1.0"
for %%v in (CC CXX CL _CL_ LINK _LINK_ CFLAGS CXXFLAGS LDFLAGS INCLUDE LIB LIBPATH VCToolsVersion VCToolsInstallDir WindowsSdkDir WindowsSDKVersion VSCMD_VER) do set "%%v="
set "TEMP=%WORK%\temp"
set "TMP=%TEMP%"
call "$vcvars" $sdkVersion -vcvars_ver=14.44
if errorlevel 1 exit /b 1
if /i not "%VCToolsInstallDir%"=="$msvc\" exit /b 2
if /i not "%WindowsSdkDir%"=="$sdk\" exit /b 3
"$($cmake.FullName)" -S "%WORK%\geos-$version" -B "%WORK%\build" -G Ninja "-DCMAKE_MAKE_PROGRAM=$($ninja.FullName)" -DCMAKE_BUILD_TYPE=Release -DCMAKE_MSVC_RUNTIME_LIBRARY=MultiThreadedDLL -DBUILD_SHARED_LIBS=ON -DBUILD_TESTING=OFF "-DCMAKE_PROJECT_INCLUDE=%WORK%\result\$targetsName"
if errorlevel 1 exit /b 4
"$($cmake.FullName)" --build "%WORK%\build" --parallel $Jobs --target geos geos_c
if errorlevel 1 exit /b 5
"@
    $buildCommand = Join-Path $stage 'build-geos.cmd'
    [IO.File]::WriteAllText($buildCommand, ($recipe -replace '\r?\n', "`r`n") + "`r`n", [Text.Encoding]::ASCII)
    & $env:ComSpec /d /c $buildCommand *> "$stage/build-geos.log"
    if ($LASTEXITCODE) {
        Get-Content -LiteralPath "$stage/build-geos.log" -Tail 25 | Write-Host
        throw "GEOS source build failed with exit code $LASTEXITCODE."
    }

    $flags = Get-Content -LiteralPath "$scratch/build/build.ninja" -Raw
    if ($flags -notmatch '(?m)^  FLAGS =[^\r\n]*/EHsc[^\r\n]*/experimental:deterministic[^\r\n]*/pathmap:') {
        throw 'GEOS output lacks the expected MSVC exception and path-mapping flags.'
    }
    $core = $profile.core
    $capi = $profile.capi
    foreach ($name in @($core, $capi)) {
        Copy-Item -LiteralPath "$scratch/build/bin/$name" -Destination "$stage/bin/$name"
        & "$msvcBin/dumpbin.exe" /nologo /dependents "$stage/bin/$name" *> "$stage/$name.imports.txt"
        if ($LASTEXITCODE) { throw "Cannot verify GEOS imports: $name" }
    }
    $capiImports = Get-Content -LiteralPath "$stage/$capi.imports.txt" -Raw
    $coreImports = Get-Content -LiteralPath "$stage/$core.imports.txt" -Raw
    $corePattern = [regex]::Escape($core)
    if ($capiImports -notmatch "(?im)^\s*$corePattern\s*$" -or
        $capiImports -notmatch '(?im)^\s*msvcp140\.dll\s*$' -or $coreImports -notmatch '(?im)^\s*msvcp140\.dll\s*$' -or
        ($capiImports + $coreImports) -match "(?im)^\s*($($profile.otherLibraries)|msvcp140-[a-zA-Z0-9]+)\.dll\s*$") {
        throw "Unexpected $($profile.name) GEOS imports."
    }

    $binding = [ordered]@{
        library = Join-Path $destination "bin/$capi"
        coreLibrary = Join-Path $destination "bin/$core"
        version = $version
        librarySha256 = (Get-FileHash -LiteralPath "$stage/bin/$capi").Hash.ToLowerInvariant()
        coreLibrarySha256 = (Get-FileHash -LiteralPath "$stage/bin/$core").Hash.ToLowerInvariant()
    }
    if ($BuildProfile -eq 'Gis' -and
        ($binding.librarySha256 -ne $profile.capiSha -or $binding.coreLibrarySha256 -ne $profile.coreSha)) {
        throw "GIS GEOS output differs from the qualified SHA-256 pins. geos.dll $($binding.coreLibrarySha256), geos_c.dll $($binding.librarySha256)"
    }
    $binding | ConvertTo-Json | Set-Content -LiteralPath "$stage/$($profile.bindingFile)" -Encoding utf8
    Copy-Item -LiteralPath "$scratch/geos-$version/COPYING" -Destination "$stage/COPYING"
    [ordered]@{
        schema = "bst.rbt.windows-$($profile.name)-geos-build/v1"; source = $profile.sourceUrl; sourceSha256 = $profile.sourceSha
        toolset = $msvcVersion; sdkVersion = $sdkVersion; tools = $tools; binding = $binding
        recipeSha256 = (Get-FileHash -LiteralPath "$stage/build-geos.cmd").Hash.ToLowerInvariant()
        targetsSha256 = (Get-FileHash -LiteralPath "$stage/$targetsName").Hash.ToLowerInvariant()
    } | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath "$stage/build.json" -Encoding utf8
    [IO.Directory]::Move($stage, $destination)
    Write-Output "Built Windows $($profile.name) GEOS configuration $destination\$($profile.bindingFile)"
} finally {
    $owned = Get-PhysicalItem $scratch
    if ($owned.FullName -cne $scratch -or $owned.Parent.FullName -cne $parent.FullName -or
        @(Get-ChildItem -LiteralPath $scratch -Force -Recurse | Where-Object { $_.Attributes -band [IO.FileAttributes]::ReparsePoint }).Count) {
        throw 'Unexpected GEOS build scratch path.'
    }
    Remove-Item -LiteralPath $scratch -Recurse -Force
}
