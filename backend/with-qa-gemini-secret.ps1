[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$Command,
    [string[]]$Arguments = @()
)

$ErrorActionPreference = 'Stop'
$dpapiPath = Join-Path $env:LOCALAPPDATA 'MoneyLens\gemini-api-key.dpapi'
if (-not (Test-Path -LiteralPath $dpapiPath)) {
    throw "DPAPI secret file not found at '$dpapiPath'."
}

$rawEnc = [System.IO.File]::ReadAllText($dpapiPath, [System.Text.Encoding]::ASCII).Trim()
$sec = ConvertTo-SecureString $rawEnc
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
try {
    $env:MONEYLENS_GEMINI_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    & $Command @Arguments
    exit $LASTEXITCODE
} finally {
    $env:MONEYLENS_GEMINI_API_KEY = $null
    if ($bstr -ne [IntPtr]::Zero) {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr)
    }
    $sec.Dispose()
}
