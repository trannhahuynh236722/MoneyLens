$ErrorActionPreference = 'Stop'
$directory = Join-Path $env:LOCALAPPDATA 'MoneyLens'
[System.IO.Directory]::CreateDirectory($directory) | Out-Null
$secret = Read-Host 'Nhap Buddy Gemini API key (an, khong hien thi)' -AsSecureString
if ($secret.Length -eq 0) { throw 'Key rong.' }
$path = Join-Path $directory 'buddy-gemini-api-key.dpapi'
$encrypted = ConvertFrom-SecureString $secret
[System.IO.File]::WriteAllText($path, $encrypted, [System.Text.Encoding]::ASCII)
Write-Host 'Da luu Buddy key bang DPAPI cho Windows user hien tai.'
