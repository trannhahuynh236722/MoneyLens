# Synthetic fixtures only. No Docker, backup/restore execution, or database access.
$ErrorActionPreference = 'Stop'
Set-StrictMode -Version Latest
$verifier = Join-Path (Split-Path $PSScriptRoot -Parent) 'verify-moneylens-restore.manual.ps1'
$tokens = $null
$parseErrors = $null
$null = [Management.Automation.Language.Parser]::ParseFile($verifier, [ref]$tokens, [ref]$parseErrors)
if ($parseErrors.Count -ne 0) { throw 'Verifier syntax failure.' }
. $verifier
$fixtures = [IO.File]::ReadAllText((Join-Path $PSScriptRoot 'fixtures/restore-metadata.synthetic.json')) | ConvertFrom-Json
$passed = 0
foreach ($fixture in $fixtures) {
    $result = Compare-MoneyLensMetadata -SourceLines $fixture.Source -QaLines $fixture.Qa -SourceSchema $fixture.SourceSchema -QaSchema $fixture.QaSchema
    if ($result.Passed -ne $fixture.Expected) {
        $result.Messages | Write-Output
        throw ("Unexpected result: " + $fixture.Name)
    }
    if ($fixture.Expected -and @($result.Messages | Where-Object { $_ -clike 'MATCH *' }).Count -ne 13) {
        throw 'Success without 13 completed sections.'
    }
    if (-not $fixture.Expected -and ($result.Messages -join '') -cmatch 'PASS') {
        throw 'False positive success diagnostic.'
    }
    Write-Output ("OK: " + $fixture.Name)
    $passed++
}
# Exercise the actual entry point's error/exit path in a separate process.
$engine = (Get-Process -Id $PID).Path
$output = @(& $engine -NoProfile -NonInteractive -ExecutionPolicy Bypass -File $verifier 2>&1)
if ($LASTEXITCODE -eq 0 -or ($output -join '') -cmatch 'PASS') { throw 'CLI failed to fail closed.' }
$passed++
Write-Output ("PASS: " + $passed + " tests; PowerShell " + $PSVersionTable.PSVersion)
