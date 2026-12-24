# MANUAL ONLY. This script exports data; it never runs migration or restore.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$BackupRoot,
    [Parameter(Mandatory=$true)][ValidatePattern('^[A-Za-z0-9_]+$')][string]$DatabaseUser,
    [string]$XamppBin = 'C:\xampp\mysql\bin',
    [switch]$WritersAndDdlPaused
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
if (-not $WritersAndDdlPaused) { throw 'Pause all writers, events/jobs and DDL first; then explicitly supply -WritersAndDdlPaused.' }
if ($env:MYSQL_PWD) { throw 'Remove MYSQL_PWD from this terminal first. Use the hidden native password prompt.' }
if (-not [IO.Path]::IsPathRooted($BackupRoot) -or $BackupRoot.StartsWith('\\')) { throw 'Use an absolute local NTFS backup path outside every repository.' }
$root = [IO.Path]::GetFullPath($BackupRoot)
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '../../..')).TrimEnd('\')
if ($root.TrimEnd('\') -eq $workspace -or $root.StartsWith($workspace+'\',[StringComparison]::OrdinalIgnoreCase)) { throw 'Backup destination is inside the workspace.' }
$cursor = $root
while ($cursor) {
    if (Test-Path -LiteralPath (Join-Path $cursor '.git')) { throw 'Backup destination is inside a Git worktree.' }
    if (Test-Path -LiteralPath $cursor) {
        if ((Get-Item -LiteralPath $cursor).Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Symlink/junction destinations are refused.' }
    }
    $parent = Split-Path -Parent $cursor
    if ($parent -eq $cursor) { break }
    $cursor = $parent
}
$mysql = Join-Path $XamppBin 'mysql.exe'
$dump = Join-Path $XamppBin 'mysqldump.exe'
foreach ($client in @($mysql,$dump)) {
    if (-not (Test-Path -LiteralPath $client -PathType Leaf)) { throw 'XAMPP database client missing.' }
    $version = & $client --no-defaults --version
    if ($LASTEXITCODE -ne 0 -or "$version" -notmatch '10\.4\.32-MariaDB') { throw 'Use the matching MariaDB 10.4.32 XAMPP clients.' }
}
# All SQL sent to XAMPP is metadata/aggregate SELECT; no DDL or DML.
$connectionArgs = @('--no-defaults','--protocol=TCP','--host=127.0.0.1','--port=3306',"--user=$DatabaseUser",'--password','--default-character-set=utf8mb4')
Write-Host 'Password prompt 1: metadata and engine checks (hidden input).'
$identity = & $mysql @connectionArgs --batch --skip-column-names --database=moneylens_db --execute="SELECT CONCAT(VERSION(),'|',DATABASE(),'|',@@port); SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_TYPE='BASE TABLE' AND ENGINE<>'InnoDB';"
if ($LASTEXITCODE -ne 0) { throw 'Metadata check failed. Do not publish raw client output.' }
$identityText = ($identity | ForEach-Object { "$_" }) -join [Environment]::NewLine
if ($identityText -notmatch '10\.4\.32-MariaDB\|moneylens_db\|3306' -or $identityText.Trim() -notmatch '(?m)^0\s*$') { throw 'Wrong server/schema or non-InnoDB tables; stop for a reviewed backup strategy.' }
New-Item -ItemType Directory -Path $root -Force | Out-Null
$stamp = [DateTime]::UtcNow.ToString('yyyyMMddTHHmmssfffZ')
$run = Join-Path $root ("moneylens-backup-"+$stamp+"-"+[Guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $run | Out-Null
# Protect EMPTY directory before any sensitive bytes are written.
$sid = [Security.Principal.WindowsIdentity]::GetCurrent().User
$system = New-Object Security.Principal.SecurityIdentifier('S-1-5-18')
$acl = New-Object Security.AccessControl.DirectorySecurity
$acl.SetOwner($sid)
$acl.SetAccessRuleProtection($true,$false)
foreach ($principal in @($sid,$system)) {
    $rule = New-Object Security.AccessControl.FileSystemAccessRule($principal,'FullControl','ContainerInherit,ObjectInherit','None','Allow')
    $acl.AddAccessRule($rule)
}
Set-Acl -LiteralPath $run -AclObject $acl
$actualAcl = Get-Acl -LiteralPath $run
if (-not $actualAcl.AreAccessRulesProtected) { throw 'Protected backup ACL was not applied.' }
foreach ($rule in $actualAcl.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier])) {
    if ($rule.AccessControlType -eq 'Allow' -and $rule.IdentityReference.Value -notin @($sid.Value,$system.Value)) { throw 'Unexpected backup read access.' }
}
$partial = Join-Path $run 'moneylens.sql.partial'
$sqlFile = Join-Path $run 'moneylens.sql'
$dumpErrors = Join-Path $run 'dump-errors.private.log'
$started = [DateTime]::UtcNow.ToString('o')
Write-Host 'Password prompt 2: full database export (hidden input).'
# Intentionally omit --databases: no generated CREATE DATABASE/USE for the source schema.
# Full single-database export includes tables/views, routines, triggers and events.
# --result-file preserves bytes; no PowerShell text redirection/transcoding.
$dumpArgs = $connectionArgs + @('--single-transaction','--quick','--skip-lock-tables','--routines','--events','--triggers','--hex-blob','--default-character-set=utf8mb4','--skip-add-drop-table',"--log-error=$dumpErrors","--result-file=$partial",'moneylens_db')
& $dump @dumpArgs
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $partial) -or (Get-Item -LiteralPath $partial).Length -eq 0) {
    throw 'Backup failed. Partial export remains private and MUST NOT be treated as recoverable; inspect errors locally without sharing payloads.'
}
Move-Item -LiteralPath $partial -Destination $sqlFile
$hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $sqlFile).Hash
$dataFile = Join-Path $run 'data-baseline.sql'
Write-Host 'Password prompt 3: deterministic data-only baseline, still under the SAME paused-writer window.'
$dataOptions = @('--no-create-info','--order-by-primary','--skip-extended-insert','--skip-comments','--skip-add-locks','--skip-disable-keys','--skip-triggers','--hex-blob','--tz-utc','--compact','--complete-insert')
$baselineArgs = $connectionArgs + @('--single-transaction','--quick','--skip-lock-tables') + $dataOptions + @("--result-file=$dataFile",'moneylens_db')
& $dump @baselineArgs
if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $dataFile)) { throw 'Data baseline failed; backup is not accepted for verification.' }
$dataHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $dataFile).Hash
# These are deliberately local/private metadata files, not repository artifacts.
$manifest = [ordered]@{
    formatVersion=1; sourceDatabase='moneylens_db'; serverVersion='10.4.32-MariaDB'
    startedUtc=$started; completedUtc=[DateTime]::UtcNow.ToString('o')
    fileName='moneylens.sql'; byteLength=(Get-Item -LiteralPath $sqlFile).Length; sha256=$hash
    fullDatabase=$true; includesRoutines=$true; includesEvents=$true; includesTriggers=$true
    includesServerUsersAndGrants=$false; writersAndDdlPaused=$true
    restoreVerified=$false; sourceSchemaSelectedByDump=$false
    dataBaselineSha256=$dataHash; dataBaselineFile='data-baseline.sql'
}
$manifest | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $run 'manifest.json') -Encoding UTF8
$hash | Set-Content -LiteralPath (Join-Path $run 'moneylens.sql.sha256') -Encoding ASCII
Write-Host "Export complete. Private directory: $run"
Write-Host "SHA-256: $hash"
Write-Host 'This is NOT restore verification. Keep all writers paused for baseline capture; follow backup-verification.md.'
