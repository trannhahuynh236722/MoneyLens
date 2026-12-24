$ErrorActionPreference = 'Stop'
$path = Join-Path $env:LOCALAPPDATA 'MoneyLens\buddy-gemini-api-key.dpapi'
if (-not (Test-Path -LiteralPath $path)) { throw 'Buddy DPAPI key missing.' }
$encrypted = [System.IO.File]::ReadAllText($path, [System.Text.Encoding]::ASCII).Trim()
$secret = ConvertTo-SecureString $encrypted
$bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
try {
    $env:BUDDY_GEMINI_API_KEY = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr)
    $env:BUDDY_GEMINI_MODEL = 'gemini-3.5-flash-lite'
    $env:BUDDY_AI_LIVE = 'true'
    & '.\mvnw.cmd' '-q' 'spring-boot:run' '-Dspring-boot.run.arguments=--server.port=8083'
    exit $LASTEXITCODE
} finally {
    $env:BUDDY_GEMINI_API_KEY = $null
    $env:BUDDY_GEMINI_MODEL = $null
    $env:BUDDY_AI_LIVE = $null
    if ($bstr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}
