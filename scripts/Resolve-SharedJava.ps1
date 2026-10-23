# Return the pinned account-wide JDK, or null so portable provisioning can proceed.
function Resolve-SharedJava {
    $jdkCandidates = @($env:JDK25_HOME, $env:JAVA_HOME,
        (Join-Path $env:LOCALAPPDATA 'Programs\Eclipse Adoptium\jdk-25.0.4.1+1'))
    foreach ($jdkCandidate in $jdkCandidates) {
        if (-not $jdkCandidate) { continue }
        $releaseFile = Join-Path $jdkCandidate 'release'
        $javaFile = Join-Path $jdkCandidate 'bin\java.exe'
        if ((Test-Path -LiteralPath $releaseFile) -and (Test-Path -LiteralPath $javaFile)) {
            if ((Get-Content -LiteralPath $releaseFile -Raw) -match 'IMPLEMENTOR_VERSION="Temurin-25\.0\.4\.1\+1"') {
                return (Resolve-Path -LiteralPath $javaFile).Path
            }
        }
    }
}
