# Read-only login checks. No user registration or database writes.
[CmdletBinding()]
param([string]$Email = 'moneylens.test01@example.com')
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http
$client = [System.Net.Http.HttpClient]::new()
$client.Timeout = [TimeSpan]::FromSeconds(15)
function Invoke-LoginCheck {
    param([string]$Name, [object]$Body, [int]$Expected)
    $content = [System.Net.Http.StringContent]::new(
        ($Body | ConvertTo-Json -Compress), [Text.Encoding]::UTF8, 'application/json')
    try {
        $response = $client.PostAsync('http://127.0.0.1:8081/api/auth/login', $content).GetAwaiter().GetResult()
        try {
            $status = [int]$response.StatusCode
            $contract = $true
            if ($status -eq 200) {
                $result = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
                $contract = $result.userId -gt 0 -and
                    -not [string]::IsNullOrWhiteSpace($result.fullName) -and
                    $result.email -eq $Email -and
                    -not [string]::IsNullOrWhiteSpace($result.accessToken) -and
                    $result.tokenType -eq 'Bearer' -and $result.expiresIn -gt 0
                $result = $null
            }
            [pscustomobject]@{Test=$Name;Expected=$Expected;Actual=$status;ContractValid=$contract;Pass=($status -eq $Expected -and $contract)}
        } finally { $response.Dispose() }
    } catch {
        # Never print exception bodies, requests or token responses.
        [pscustomobject]@{Test=$Name;Expected=$Expected;Actual='Connection failed';ContractValid=$false;Pass=$false}
    } finally { $content.Dispose() }
}
try {
    Invoke-LoginCheck 'Wrong password' @{email=$Email;password='SaiMatKhau123!'} 401
    Invoke-LoginCheck 'Unknown account' @{email=("missing-" + [Guid]::NewGuid().ToString('N') + '@example.invalid');password='InvalidPassword123!'} 401
    Invoke-LoginCheck 'Invalid request' @{email='not-an-email';password=''} 400
    $secure = Read-Host 'Existing account password (hidden)' -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try {
        $body = @{email=$Email;password=[Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)}
        Invoke-LoginCheck 'Valid account; all six response fields' $body 200
    } finally {
        $body.password = $null
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
        $secure.Dispose()
    }
} finally { $client.Dispose() }
