# MoneyLens Local AI Development Launcher
# Loads DPAPI secrets into environment variables, starts backend on 8081, and clears secrets on exit.
[CmdletBinding()]
param(
    [switch]$SkipCompile
)

$ErrorActionPreference = 'Stop'
$BackendDir = $PSScriptRoot

function Write-Info([string]$Message) {
    Write-Host "[LOCAL-AI-DEV] $Message" -ForegroundColor Cyan
}

function Write-ErrLine([string]$Message) {
    Write-Host "[LOCAL-AI-DEV][ERROR] $Message" -ForegroundColor Red
}

$geminiDpapi = Join-Path $env:LOCALAPPDATA 'MoneyLens\gemini-api-key.dpapi'
$buddyDpapi  = Join-Path $env:LOCALAPPDATA 'MoneyLens\buddy-gemini-api-key.dpapi'

if (-not (Test-Path -LiteralPath $geminiDpapi)) {
    Write-ErrLine "SmartSnap DPAPI secret not found at '$geminiDpapi'."
    throw "DPAPI secret missing. Please ask owner to enter a valid Gemini API key once."
}

if (-not (Test-Path -LiteralPath $buddyDpapi)) {
    Write-Info "Buddy DPAPI secret not found at '$buddyDpapi', using SmartSnap DPAPI key for Buddy."
    $buddyDpapi = $geminiDpapi
}

Write-Info "Decrypting DPAPI secrets from LocalAppData..."
$secGemini = ConvertTo-SecureString ([System.IO.File]::ReadAllText($geminiDpapi).Trim())
$bstrGemini = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secGemini)

$secBuddy = ConvertTo-SecureString ([System.IO.File]::ReadAllText($buddyDpapi).Trim())
$bstrBuddy = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secBuddy)

try {
    $env:MONEYLENS_GEMINI_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstrGemini)
    $env:BUDDY_GEMINI_API_KEY     = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstrBuddy)
    $env:BUDDY_AI_LIVE            = "true"

    Write-Info "Secrets loaded into Process environment (will be cleared on exit)."
    Write-Info "Starting Local Backend via start-local.ps1..."

    Push-Location $BackendDir
    if ($SkipCompile) {
        .\start-local.ps1 -SkipCompile
    } else {
        .\start-local.ps1
    }
} finally {
    Pop-Location -ErrorAction SilentlyContinue
    $env:MONEYLENS_GEMINI_API_KEY = $null
    $env:BUDDY_GEMINI_API_KEY     = $null
    $env:BUDDY_AI_LIVE            = $null

    if ($bstrGemini -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstrGemini) }
    if ($bstrBuddy  -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstrBuddy) }
    if ($secGemini) { $secGemini.Dispose() }
    if ($secBuddy)  { $secBuddy.Dispose() }

    Write-Info "Cleared all AI secret variables from Process environment."
}
