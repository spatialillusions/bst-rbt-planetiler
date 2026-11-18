param(
    [Parameter(Mandatory = $true)][string]$Request,
    [string]$ProfileJar,
    [string]$SdkJar,
    [string]$Java
)
$ErrorActionPreference = 'Stop'
$ngaProducerRoot = [IO.Path]::GetFullPath("$PSScriptRoot/..")
if (-not $ProfileJar) { $ProfileJar = Join-Path $ngaProducerRoot 'dist/planetiler-rbt.jar' }
if (-not $SdkJar) { $SdkJar = Join-Path $ngaProducerRoot '.tools/planetiler/planetiler-d88cf89.jar' }
if (-not $Java) {
    . "$PSScriptRoot/Resolve-SharedJava.ps1"
    $Java = Resolve-SharedJava
    if (-not $Java) { throw 'Install the documented Java 25 toolchain or pass -Java.' }
}
foreach ($ngaRequiredFile in @($Request, $ProfileJar, $SdkJar, $Java)) {
    if (-not (Test-Path -LiteralPath $ngaRequiredFile -PathType Leaf)) {
        throw "Missing preparation input or distribution file: $ngaRequiredFile"
    }
}
$ngaClasspath = [IO.Path]::GetFullPath($ProfileJar) + [IO.Path]::PathSeparator + [IO.Path]::GetFullPath($SdkJar)
& $Java '-Xmx4g' '-XX:+ExitOnOutOfMemoryError' '-XX:ActiveProcessorCount=2' '-cp' $ngaClasspath 'org.releasablebasemaptiles.rbt.PrepareNgaSnapshot' '--request' ([IO.Path]::GetFullPath($Request))
if ($LASTEXITCODE) { throw "NGA preparation failed with exit code $LASTEXITCODE" }
