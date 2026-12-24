# Operator-only workflow: existing hidden prompts handle all credentials.
# Never run unattended. Each step must succeed before the next starts.
[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$ReceiptPath
)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
if([Console]::IsInputRedirected) { throw 'Run in an interactive terminal for the existing hidden password prompts.' }
if(-not(Test-Path -LiteralPath $ReceiptPath -PathType Leaf)) { throw 'Verified receipt is absent.' }
$engine=(Get-Process -Id $PID).Path
function Invoke-RecoveryStep([string]$Name,[string[]]$StepArguments=@()) {
 $scriptPath=Join-Path $PSScriptRoot $Name
 & $engine -NoProfile -ExecutionPolicy Bypass -File $scriptPath @StepArguments
 if($LASTEXITCODE -ne 0) { throw ('Recovery stopped: '+$Name+' failed. Later steps were not started.') }
}
Write-Host 'Use only hidden prompts. Enter the original desired application password at the recovery helper NEW/confirmation prompts.'
Invoke-RecoveryStep 'reset-moneylens-app-password.ps1' @('-ReceiptPath',$ReceiptPath)
Invoke-RecoveryStep 'verify-db-auth.ps1'
# Reuse compiled development classes; no Maven/Android test suite is requested.
Invoke-RecoveryStep 'start-local.ps1' @('-SkipCompile')
