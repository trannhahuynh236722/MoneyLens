param([string]$Maven = '.\mvnw.cmd')
$ErrorActionPreference = 'Stop'
$path = Join-Path $env:LOCALAPPDATA 'MoneyLens\buddy-gemini-api-key.dpapi'
if (-not (Test-Path -LiteralPath $path)) { throw 'Buddy DPAPI key missing. Run save-buddy-gemini-secret.ps1 first.' }
$encrypted = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::ASCII).Trim()
$secret = ConvertTo-SecureString $encrypted
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
try {
    $env:BUDDY_GEMINI_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    $env:BUDDY_GEMINI_MODEL = 'gemini-3.5-flash-lite'
    & $Maven '-q' '-Dtest=BuddyLiveVerificationManual' '-Dbuddy.live.approved=true' 'test'
    exit $LASTEXITCODE
} finally {
    $env:BUDDY_GEMINI_API_KEY = $null
    $env:BUDDY_GEMINI_MODEL = $null
    if ($bstr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}
