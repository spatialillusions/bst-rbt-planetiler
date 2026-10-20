$ErrorActionPreference = 'Stop'
. "$PSScriptRoot/Use-Toolchain.ps1"
Push-Location $rbtRepoRoot
try {
    foreach ($script in Get-ChildItem -LiteralPath "$rbtRepoRoot/scripts" -Filter '*.ps1') {
        $tokens = $null; $errors = $null
        [void][System.Management.Automation.Language.Parser]::ParseFile($script.FullName, [ref]$tokens, [ref]$errors)
        if ($errors.Count) { throw "PowerShell parse error in $($script.Name): $($errors.Message -join '; ')" }
    }
    & node scripts/check-repository.mjs
    if ($LASTEXITCODE) { throw 'Repository/documentation checks failed' }
    & node scripts/generate-contract.mjs --check
    if ($LASTEXITCODE) { throw 'Generated contract differs from pinned rules' }
    & node --test 'test/tooling/*.test.mjs'
    if ($LASTEXITCODE) { throw 'Tooling tests failed' }
    & "$PSScriptRoot/Build.ps1"
    if ($LASTEXITCODE) { throw 'Java build/tests failed' }
    & java -cp "$rbtRepoRoot/target/classes;$rbtRepoRoot/.tools/planetiler/planetiler-d88cf89.jar" org.releasablebasemaptiles.rbt.ExportAreaRules --check
    if ($LASTEXITCODE) { throw 'Generated OSM eligibility rules differ from the profile' }
} finally { Pop-Location }
exit 0
