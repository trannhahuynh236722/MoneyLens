# Copies existing verified backup bytes only; never runs backup/restore or SQL.
# Explicit exception was authorized by the operator in this recovery conversation.
[CmdletBinding()]
param([switch]$FinalizeDevelopmentReceipt)
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
$backup='D:\MoneyLens-private-backups\moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d'
$expected='E1F1BAB8181498BBE9A7924B760F938FC7F133BE248396DA717865D97054CB91'
$evidence=Join-Path $backup 'acceptance-evidence-20261202T130916889Z-f2fc4affc0ae448f8c02d77a4e644b3d'
$receiptPath=Join-Path $backup 'restore-verification.receipt.json'
$utf8=[Text.UTF8Encoding]::new($false)
$stage='authorization'
function Require($Condition,[string]$Message) {if(-not $Condition){throw $Message}}
function Write-NewJson([string]$Path,$Value) {
 $bytes=$utf8.GetBytes(($Value|ConvertTo-Json -Depth 12))
 $stream=[IO.File]::Open($Path,[IO.FileMode]::CreateNew,[IO.FileAccess]::Write,[IO.FileShare]::None)
 try {$stream.Write($bytes,0,$bytes.Length)} finally {$stream.Dispose()}
}
try {
 Require $FinalizeDevelopmentReceipt 'Explicit development finalization switch required.'
 Require (-not(Test-Path -LiteralPath $receiptPath)) 'Receipt already exists; refusing overwrite.'
 $summaryPath=Join-Path $evidence 'acceptance-checks.private.json'
 $summary=[IO.File]::ReadAllText($summaryPath)|ConvertFrom-Json
 Require ($summary.technicalMetadataAndForeignKeysPassed -is [bool] -and $summary.technicalMetadataAndForeignKeysPassed -and
 $summary.backupAndBaselineIntegrityPassed -eq $true -and
 $summary.allForeignKeyOrphanCountsZero -eq $true -and
 $summary.exactTableCount -eq 24 -and $summary.totalRows -eq 23 -and
 $summary.foreignKeys -eq 36 -and $summary.compositeForeignKeys -eq 7 -and
 $summary.sourceObservableMetadataAndCountDrift -eq $false) 'Saved accepted technical evidence incomplete.'
 $stage='second-copy'
 $copy=Join-Path $env:USERPROFILE ('MoneyLens-private-recovery-copy-'+[guid]::NewGuid().ToString('N'))
 Require ([IO.Path]::GetPathRoot($copy) -ieq 'C:\') 'Copy must be on C.'
 # Refuse repository/reparse ancestors. This is a new directory, never reused.
 $parent=Get-Item -LiteralPath $env:USERPROFILE
 while($null -ne $parent) {
  Require (($parent.Attributes -band [IO.FileAttributes]::ReparsePoint) -eq 0) 'Reparse ancestor refused.'
  Require (-not(Test-Path -LiteralPath (Join-Path $parent.FullName '.git'))) 'Copy ancestor is inside Git.'
  $parent=$parent.Parent
 }
 Require (-not(Test-Path -LiteralPath $copy)) 'Copy location already exists.'
 $null=New-Item -ItemType Directory -Path $copy
 # Establish ACL before any private bytes are written.
 $sid=[Security.Principal.WindowsIdentity]::GetCurrent().User
 $security=[Security.AccessControl.DirectorySecurity]::new()
 $security.SetOwner($sid)
 $security.SetAccessRuleProtection($true,$false)
 foreach($principal in @($sid,[Security.Principal.SecurityIdentifier]::new('S-1-5-18'))) {
  $rule=[Security.AccessControl.FileSystemAccessRule]::new($principal,
   [Security.AccessControl.FileSystemRights]::FullControl,
   [Security.AccessControl.InheritanceFlags]'ContainerInherit,ObjectInherit',
   [Security.AccessControl.PropagationFlags]::None,[Security.AccessControl.AccessControlType]::Allow)
  $security.AddAccessRule($rule)
 }
 Set-Acl -LiteralPath $copy -AclObject $security
 $acl=Get-Acl -LiteralPath $copy
 Require $acl.AreAccessRulesProtected 'Destination ACL not protected.'
 foreach($rule in $acl.Access) {
  $value=$rule.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value
  Require ($rule.AccessControlType -ne 'Allow' -or @($sid.Value,'S-1-5-18') -contains $value) 'Unexpected destination access.'
 }
 $hashes=[ordered]@{}
 $efsFailures=0
 foreach($property in $summary.originalsUnchanged.PSObject.Properties) {
  $relative=$property.Name
  Require ($relative -notmatch '(^[\\/]|:|\.\.)') 'Invalid evidence path.'
  $source=Join-Path $backup $relative
  $destination=Join-Path $copy $relative
  Require ((Get-FileHash -LiteralPath $source -Algorithm SHA256).Hash -ceq $property.Value) 'Original changed since acceptance.'
  $null=[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($destination))
  [IO.File]::Copy($source,$destination,$false)
  # EFS is preferred, but ACL protection is mandatory even if EFS is unavailable.
  try {[IO.File]::Encrypt($destination)} catch {$efsFailures++}
  $hash=(Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash
  Require ($hash -ceq $property.Value) 'Second-copy hash mismatch.'
  $hashes[$relative]=$hash
 }
 Require ($hashes['moneylens.sql'] -ceq $expected) 'Second backup hash mismatch.'
 $stage='timing-and-record'
 $qaCapture=Get-Item -LiteralPath (Join-Path $backup 'source-metadata/qa-verification.out.txt')
 $containerCreated='2026-12-02T12:11:34.808559001Z'
 $timing=[ordered]@{
  containerCreatedUtc=$containerCreated
  containerStartedUtc='2026-12-02T12:11:34.92340792Z'
  timestampSource='Existing desktop-linux docker inspect result recorded during this task.'
  firstQaCaptureLastWriteUtc=$qaCapture.LastWriteTimeUtc.ToString('o')
  observedEvidenceIntervalSeconds=($qaCapture.LastWriteTimeUtc-[DateTimeOffset]::Parse('2026-12-02T12:11:34.8085590+00:00').UtcDateTime).TotalSeconds
  restoreStartUtc=$null;restoreEndUtc=$null;exactRestoreDurationSeconds=$null
  rpoSeconds=$null;rtoSeconds=$null
  interpretation='Container creation to saved QA capture is an observed evidence interval, not import duration or measured RTO. Exact import timing unavailable; no failure-time baseline for RPO.'
 }
 $exception=[ordered]@{
  scope='local-development-only'
  accepted=$true
  acceptedUtc=[DateTime]::UtcNow.ToString('o')
  authorizationSource='Explicit operator message in current recovery conversation.'
  operatorStatement='I accept the temporary development-only exception for the second backup copy on the same physical SSD and the unavailable exact RPO/RTO measurements. I understand that this does not protect against physical SSD failure and is not production-level disaster recovery acceptance.'
  physicalDiskIndependent=$false
  physicalDiskFailureProtection=$false
  productionDisasterRecoveryAccepted=$false
 }
 $copyEvidence=[ordered]@{
  directory=$copy
  independentlyProtectedAcl=$true
  allowedPrincipals=@($sid.Value,'S-1-5-18')
  samePhysicalSsdAsOriginal=$true
  separatePartition='C: copy; D: original'
  hashes=$hashes
  encryption=if($efsFailures -eq 0){'EFS enabled on every copied file'}else{'EFS unavailable for one or more files; ACL-protected copy, encryption not claimed'}
  efsFailures=$efsFailures
  limitation='No protection against physical SSD failure. EFS, where supported, depends on the Windows user encryption certificate.'
 }
 Write-NewJson (Join-Path $copy 'copy-evidence.private.json') $copyEvidence
 $record=[ordered]@{
  timing=$timing;developmentException=$exception;secondCopy=$copyEvidence
  technicalEvidencePath=$summaryPath
  technicalEvidenceSha256=(Get-FileHash -LiteralPath $summaryPath -Algorithm SHA256).Hash
  priorImportAndRestoredDataChecksum='Operator-confirmed PASS; reused without rerunning.'
 }
 Write-NewJson (Join-Path $backup 'recovery-finalization.private.json') $record
 $stage='receipt'
 $receipt=[ordered]@{
  formatVersion=1
  restoreVerified=[bool]$summary.technicalMetadataAndForeignKeysPassed
  schemaAndCountsMatch=[bool]$summary.technicalMetadataAndForeignKeysPassed
  sourceDatabase='moneylens_db'
  ddlMismatches=0
  tablesMatched=[int]$summary.exactTableCount
  backupDirectory=$backup;sqlFile='moneylens.sql';sqlSha256=$hashes['moneylens.sql']
  dataBaselineSha256=$hashes['data-baseline.sql']
  verifiedUtc=[DateTime]::UtcNow.ToString('o')
  verificationScope='local-development-only'
  totalRows=[int]$summary.totalRows
  foreignKeys=[int]$summary.foreignKeys
  compositeForeignKeys=[int]$summary.compositeForeignKeys
  secondCopy=$copyEvidence;timing=$timing;developmentException=$exception
  technicalEvidence=$record.technicalEvidencePath
  technicalEvidenceSha256=$record.technicalEvidenceSha256
  importAndRestoredDataChecksumEvidence=$record.priorImportAndRestoredDataChecksum
  limitation='Session-only SQL mode alignment does not prove identical application runtime behavior. Metadata/count equality cannot rule out equal-count row changes.'
 }
 # Validate the exact existing recovery function before publishing any receipt.
 $tokens=$null;$errors=$null
 $backend=Split-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) -Parent
 $helper=Join-Path $backend 'reset-moneylens-app-password.ps1'
 $ast=[Management.Automation.Language.Parser]::ParseFile($helper,[ref]$tokens,[ref]$errors)
 Require ($errors.Count -eq 0) 'Recovery syntax validation failed.'
 $function=$ast.Find({param($node) $node -is [Management.Automation.Language.FunctionDefinitionAst] -and $node.Name -ceq 'Resolve-VerifiedBackupReceipt'},$true)
 Require ($null -ne $function) 'Existing receipt validation absent.'
 Invoke-Expression $function.Extent.Text
 $TargetDatabase='moneylens_db'
 Write-NewJson $receiptPath $receipt
 $validated=Resolve-VerifiedBackupReceipt -ExplicitPath $receiptPath
 Require ($validated.Receipt.tablesMatched -eq 24 -and $validated.SqlSha256 -ceq $expected) 'Existing receipt validation failed.'
 Write-Output 'CREATED: local-development-only receipt; existing recovery receipt validation PASS.'
 Write-Output ('Second-copy SHA-256 MATCH; protected location: '+$copy)
 Write-Output ('Encryption: '+$copyEvidence.encryption)
 Write-Output ('Observed evidence interval seconds: '+$timing.observedEvidenceIntervalSeconds+'; exact RPO/RTO unavailable and explicitly accepted for development only.')
 Write-Output 'No password helper, backup, restore, SQL command or application launch was executed.'
} catch {
 Write-Output ('FAIL: finalization stage='+$stage+'; '+$_.Exception.GetType().Name+'; line='+$_.InvocationInfo.ScriptLineNumber+'; details suppressed.')
 exit 1
}
