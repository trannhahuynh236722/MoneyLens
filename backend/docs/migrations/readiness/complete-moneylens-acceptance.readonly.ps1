# Read-only completion against the EXISTING container. Never imports or issues a receipt.
[CmdletBinding()]
param([string]$BackupDirectory='D:\MoneyLens-private-backups\moneylens-backup-20261202T103447359Z-03ed3b592bdb40c68109a2de8a92769d')
$ErrorActionPreference='Stop'
Set-StrictMode -Version Latest
. (Join-Path $PSScriptRoot 'restore-streaming.transport.ps1')
. (Join-Path $PSScriptRoot 'verify-moneylens-restore.manual.ps1') -BackupDirectory $BackupDirectory
$docker='C:\Users\Tran Huynh Chi\AppData\Local\Programs\DockerDesktop\resources\bin\docker.exe'
$mysql='C:\xampp-new2\mysql\bin\mysql.exe'
$container='moneylens-restore-a00de6fb476b41da81ea448f14f95ada'
$qaSchema='moneylens_restore_a00de6fb476b41da81ea448f14f95ada'
$sourceSchema='moneylens_db'
$mode='NO_ZERO_IN_DATE,NO_ZERO_DATE,NO_ENGINE_SUBSTITUTION'
$utf8=[Text.UTF8Encoding]::new($false)
$tab=[string][char]9
$nl=[string][char]10
$stage='integrity'
function Assert-Local($Condition,[string]$Message) { if (-not $Condition) { throw $Message } }
function Invoke-Captured([string]$Exe,[string[]]$NativeArgs,[IO.Stream]$InputStream=$null) {
 $r=Invoke-MoneyLensProcess -Executable $Exe -Arguments $NativeArgs -InputStream $InputStream -TimeoutSeconds 120
 Assert-Local ($r.ExitCode -eq 0 -and -not $r.TimedOut -and -not $r.StdinFailed -and -not $r.OutputFailed) 'Native command failed.'
 Assert-Local ([string]::IsNullOrWhiteSpace($r.StdErr)) 'Native diagnostic requires private review.'
 return $r.StdOut
}
function Save-Private([string]$Name,[string]$Text) {
 $path=Join-Path $evidence $Name
 Assert-Local (-not (Test-Path -LiteralPath $path)) 'Refusing evidence overwrite.'
 [IO.File]::WriteAllText($path,$Text,$utf8)
}
function Invoke-Sql([bool]$Qa,[string]$Sql) {
 $stream=[IO.MemoryStream]::new($utf8.GetBytes($Sql))
 try {
  if ($Qa) {
   return Invoke-Captured $docker @('--context','desktop-linux','exec','-i',$container,'mysql','--no-defaults','--user=root','--default-character-set=utf8mb4','--batch',$qaSchema) $stream
  }
  return Invoke-Captured $mysql @('--no-defaults','--protocol=TCP','--host=127.0.0.1','--port=3306','--user=root','--default-character-set=utf8mb4','--batch',$sourceSchema) $stream
 } finally { $stream.Dispose() }
}
function Lines([string]$Text) { return @($Text -split '\r?\n' | Where-Object { $_.Length -gt 0 }) }
function Quote-Ident([string]$Value) { return ([char]96 + $Value.Replace(''+[char]96,(''+[char]96+[char]96)) + [char]96) }
try {
 $protected=@('moneylens.sql','manifest.json','moneylens.sql.sha256','data-baseline.sql',
 'source-metadata/source-verification.out.txt','source-metadata/qa-verification.out.txt')
 $before=@{}
 foreach($p in $protected) { $before[$p]=(Get-FileHash -LiteralPath (Join-Path $BackupDirectory $p) -Algorithm SHA256).Hash }
 $manifest=[IO.File]::ReadAllText((Join-Path $BackupDirectory 'manifest.json')) | ConvertFrom-Json
 Assert-Local ($before['moneylens.sql'] -ceq 'E1F1BAB8181498BBE9A7924B760F938FC7F133BE248396DA717865D97054CB91') 'Backup hash mismatch.'
 Assert-Local ($before['moneylens.sql'] -eq $manifest.sha256 -and
 [IO.File]::ReadAllText((Join-Path $BackupDirectory 'moneylens.sql.sha256')).Trim() -eq $manifest.sha256 -and
 (Get-Item -LiteralPath (Join-Path $BackupDirectory 'moneylens.sql')).Length -eq $manifest.byteLength) 'Manifest/sidecar mismatch.'
 Assert-Local ($before['data-baseline.sql'] -ceq 'B9306C41FF8360859721556CA3B56196908D504C81D9C9E2A4484CF60B9AA480' -and
 $before['data-baseline.sql'] -eq $manifest.dataBaselineSha256 -and
 $manifest.sourceDatabase -ceq $sourceSchema -and $manifest.writersAndDdlPaused -eq $true) 'Baseline/manifest mismatch.'
 $sqlPath=Join-Path $PSScriptRoot 'backup-verification.readonly.sql'
 Assert-Local ((Get-FileHash -LiteralPath $sqlPath -Algorithm SHA256).Hash -ceq '908C1D86BA7829D95F79CD1279CBC14BABFFEAE3EE688CF818F777698A748010') 'Verification SQL changed.'
 $acl=Get-Acl -LiteralPath $BackupDirectory
 Assert-Local $acl.AreAccessRulesProtected 'Backup ACL inheritance enabled.'
 $allowedSids=@([Security.Principal.WindowsIdentity]::GetCurrent().User.Value,'S-1-5-18')
 foreach($rule in $acl.Access) {
  Assert-Local ($rule.AccessControlType -ne 'Allow' -or $allowedSids -contains $rule.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value) 'Unexpected backup ACL principal.'
 }
 $evidence=Join-Path $BackupDirectory ('acceptance-evidence-'+[DateTime]::UtcNow.ToString('yyyyMMddTHHmmssfffZ')+'-'+[guid]::NewGuid().ToString('N'))
 $null=New-Item -ItemType Directory -Path $evidence
 $stage='container'
 $inspect=Invoke-Captured $docker @('--context','desktop-linux','inspect',$container)
 Save-Private 'container-inspect.private.json' $inspect
 $details=($inspect | ConvertFrom-Json)[0]
 Assert-Local ($details.Id -ceq 'ac29137dc229ce2bdab21625f15a57e619a126d5ba24a79ea82f63581a7be5df' -and
 $details.Name -ceq ('/'+$container) -and $details.State.Running -eq $true -and
 $details.Config.Image -ceq 'mariadb:10.4.32' -and $details.Config.Labels.'moneylens.restore.token' -ceq 'a00de6fb476b41da81ea448f14f95ada' -and
 $details.HostConfig.NetworkMode -ceq 'none' -and @($details.Mounts | Where-Object { $null -ne $_ }).Count -eq 0 -and
 @($details.HostConfig.PortBindings.PSObject.Properties).Count -eq 0 -and
 @($details.HostConfig.Tmpfs.PSObject.Properties.Name) -ccontains '/var/lib/mysql' -and
 @($details.HostConfig.Tmpfs.PSObject.Properties.Name) -ccontains '/tmp' -and
 @($details.NetworkSettings.Ports.PSObject.Properties).Count -eq 0) 'Isolation mismatch.'
 $context=Invoke-Captured $docker @('--context','desktop-linux','context','inspect','desktop-linux')
 Save-Private 'docker-context.private.json' $context
 $endpoint=($context|ConvertFrom-Json)[0].Endpoints.docker.Host
 Assert-Local ($endpoint -like 'npipe://*') 'Nonlocal Docker endpoint.'
 $image=Invoke-Captured $docker @('--context','desktop-linux','image','inspect',$details.Image)
 Save-Private 'image-inspect.private.json' $image
 $imageDetails=($image|ConvertFrom-Json)[0]
 Assert-Local ($imageDetails.Os -ceq 'linux' -and $imageDetails.Architecture -ceq 'amd64') 'Image architecture mismatch.'
 $stage='capture'
 $inventorySql="SELECT 'routines' AS object_type,COUNT(*) AS object_count FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=DATABASE() UNION ALL SELECT 'triggers',COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() UNION ALL SELECT 'events',COUNT(*) FROM information_schema.EVENTS WHERE EVENT_SCHEMA=DATABASE() UNION ALL SELECT 'views',COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA=DATABASE();"
 $inventory=@{}
 foreach($side in @('source','qa')) {
  $text=Invoke-Sql ($side -ceq 'qa') ("START TRANSACTION READ ONLY;"+$inventorySql+"ROLLBACK;")
  Save-Private ($side+'-inventory.private.tsv') $text
  $inventory[$side]=@($text|ConvertFrom-Csv -Delimiter ([char]9))
  Assert-Local ($inventory[$side].Count -eq 4) 'Incomplete inventory.'
  foreach($item in $inventory[$side]) { Assert-Local ($item.object_count -ceq '0') 'Nonempty stored objects: private SHOW CREATE review required.' }
 }
 $originalSettings=Invoke-Sql $true 'SELECT @@GLOBAL.sql_mode AS global_sql_mode,@@SESSION.sql_mode AS session_sql_mode,@@event_scheduler AS event_scheduler;'
 Save-Private 'qa-original-settings.private.tsv' $originalSettings
 # SQL file stays unchanged. Add explicit aggregate-zero evidence at each optional
 # section position in this NEW capture. Missing markers still fail closed.
 $sql=[IO.File]::ReadAllText($sqlPath)
 foreach($entry in @(
  @('StoredRoutines','ROUTINE_NAME','ROUTINES','ROUTINE_SCHEMA'),
  @('Triggers','TRIGGER_NAME','TRIGGERS','TRIGGER_SCHEMA'),
  @('Events','EVENT_NAME','EVENTS','EVENT_SCHEMA'))) {
  $pattern='(?s)SELECT '+$entry[1]+',.*?ORDER BY '+$entry[1]+';'
  $found=[regex]::Matches($sql,$pattern)
  Assert-Local ($found.Count -eq 1) 'SQL section marker ambiguity.'
  $marker=$nl+"SELECT 'MONEYLENS_EMPTY' AS marker,'"+$entry[0]+"' AS section_name,COUNT(*) AS object_count FROM information_schema."+$entry[2]+" WHERE "+$entry[3]+"=DATABASE() HAVING COUNT(*)=0;"
  $sql=$sql.Replace($found[0].Value,$found[0].Value+$marker)
 }
 $sourceText=Invoke-Sql $false $sql
 Save-Private 'source-live-verification.private.tsv' $sourceText
 $qaText=Invoke-Sql $true ("SET SESSION sql_mode='"+$mode+"';"+$sql)
 Save-Private 'qa-session-aligned-verification.private.tsv' $qaText
 $sections=@(Get-MoneyLensSections)
 $sourceParsed=Read-MoneyLensMetadata (Lines $sourceText) $sections
 $qaParsed=Read-MoneyLensMetadata (Lines $qaText) $sections
 foreach($parsed in @($sourceParsed,$qaParsed)) {
  Assert-Local ($parsed.Rows['SqlVariables'] -ccontains ('sql_mode'+$tab+$mode)) 'Effective session mode mismatch.'
  Assert-Local ($parsed.Rows['ServerIdentity'][0].Split([char]9)[2] -ceq 'OFF') 'Event scheduler not OFF.'
 }
 $result=Compare-MoneyLensMetadata (Lines $sourceText) (Lines $qaText) $sourceSchema $qaSchema
 $result.Messages|Write-Output
 Save-Private 'metadata-comparison.txt' ($result.Messages -join $nl)
 Assert-Local $result.Passed 'Complete metadata comparison failed.'
 # Compare all historically present sections with fresh source metadata/counts.
 $historical=Read-MoneyLensMetadata ([IO.File]::ReadAllLines((Join-Path $BackupDirectory 'source-metadata/source-verification.out.txt'))) $sections
 foreach($section in $sections) {
  if (-not $historical.Seen.ContainsKey($section.Name)) {
   Assert-Local (@('StoredRoutines','Triggers','Events') -ccontains $section.Name) 'Historical mandatory header absent.'
   continue
  }
  [string[]]$a=@($historical.Rows[$section.Name])
  [string[]]$b=@($sourceParsed.Rows[$section.Name])
  [Array]::Sort($a,[StringComparer]::Ordinal)
  [Array]::Sort($b,[StringComparer]::Ordinal)
  Assert-Local ($a.Count -eq $b.Count -and ($a -join $nl) -ceq ($b -join $nl)) 'Live source drift from historical metadata/counts.'
 }
 $stage='full-foreign-keys'
 $fkSql="SELECT CONSTRAINT_NAME,TABLE_NAME,COLUMN_NAME,REFERENCED_TABLE_SCHEMA,REFERENCED_TABLE_NAME,REFERENCED_COLUMN_NAME,ORDINAL_POSITION FROM information_schema.KEY_COLUMN_USAGE WHERE CONSTRAINT_SCHEMA=DATABASE() AND REFERENCED_TABLE_NAME IS NOT NULL ORDER BY TABLE_NAME,CONSTRAINT_NAME,ORDINAL_POSITION;"
 $fks=@{}
 foreach($side in @('source','qa')) {
  $fkText=Invoke-Sql ($side -ceq 'qa') $fkSql
  Save-Private ($side+'-full-fk.private.tsv') $fkText
  $fks[$side]=@($fkText | ConvertFrom-Csv -Delimiter ([char]9))
  $schema=if($side -ceq 'qa'){$qaSchema}else{$sourceSchema}
  foreach($fk in $fks[$side]) {
   Assert-Local ($fk.REFERENCED_TABLE_SCHEMA -ceq $schema) 'Cross-schema FK dependency.'
   $fk.REFERENCED_TABLE_SCHEMA='<selected-schema>'
  }
 }
 Assert-Local (($fks['source']|ConvertTo-Json -Compress) -ceq ($fks['qa']|ConvertTo-Json -Compress)) 'Full FK mapping mismatch.'
 $groups=@($fks['source'] | Group-Object TABLE_NAME,CONSTRAINT_NAME)
 Assert-Local ($groups.Count -eq $sourceParsed.Rows['ForeignKeyRules'].Count) 'Incomplete FK grouping.'
 $composite=0
 foreach($side in @('source','qa')) {
  $queries=[Collections.Generic.List[string]]::new()
  $i=0
  foreach($group in $groups) {
   $cols=@($group.Group|Sort-Object {[int]$_.ORDINAL_POSITION})
   if($side -ceq 'source' -and $cols.Count -gt 1){$composite++}
   for($ordinal=0;$ordinal -lt $cols.Count;$ordinal++){
    Assert-Local ([int]$cols[$ordinal].ORDINAL_POSITION -eq ($ordinal+1)) 'Noncontiguous FK ordinal.'
   }
   $nonNull=($cols|ForEach-Object {'c.'+(Quote-Ident $_.COLUMN_NAME)+' IS NOT NULL'}) -join ' AND '
   $join=($cols|ForEach-Object {'p.'+(Quote-Ident $_.REFERENCED_COLUMN_NAME)+'=c.'+(Quote-Ident $_.COLUMN_NAME)}) -join ' AND '
   $queries.Add("SELECT $i AS fk_id,COUNT(*) AS orphan_count FROM "+(Quote-Ident $cols[0].TABLE_NAME)+" c WHERE "+$nonNull+" AND NOT EXISTS (SELECT 1 FROM "+(Quote-Ident $cols[0].REFERENCED_TABLE_NAME)+" p WHERE "+$join+");")
   $i++
  }
  $orphanText=Invoke-Sql ($side -ceq 'qa') ("START TRANSACTION READ ONLY;"+($queries -join $nl)+"ROLLBACK;")
  Save-Private ($side+'-all-fk-orphans.private.tsv') $orphanText
  $values=@(Lines $orphanText | Where-Object {$_ -cne ('fk_id'+$tab+'orphan_count')})
  Assert-Local ($values.Count -eq $groups.Count) 'Incomplete full FK orphan output.'
  for($i=0;$i -lt $values.Count;$i++){Assert-Local ($values[$i] -ceq ([string]$i+$tab+'0')) 'Nonzero/invalid FK orphan count.'}
 }
 $unexpected=Invoke-Sql $true "SELECT COUNT(*) AS unexpected_schema_count FROM information_schema.SCHEMATA WHERE SCHEMA_NAME NOT IN ('information_schema','mysql','performance_schema','sys','$qaSchema'); SELECT COUNT(*) AS source_schema_count FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='moneylens_db';"
 Save-Private 'qa-schema-boundaries.private.tsv' $unexpected
 Assert-Local (((Lines $unexpected) -join '|') -ceq 'unexpected_schema_count|0|source_schema_count|0') 'Unexpected QA schema.'
 $afterSettings=Invoke-Sql $true 'SELECT @@GLOBAL.sql_mode AS global_sql_mode,@@SESSION.sql_mode AS session_sql_mode,@@event_scheduler AS event_scheduler;'
 Save-Private 'qa-settings-after.private.tsv' $afterSettings
 Assert-Local ($originalSettings -ceq $afterSettings) 'Persistent QA settings changed.'
 $stage='final-integrity'
 foreach($p in $protected) { Assert-Local ((Get-FileHash -LiteralPath (Join-Path $BackupDirectory $p) -Algorithm SHA256).Hash -ceq $before[$p]) 'Original evidence changed.' }
 $finalInspect=Invoke-Captured $docker @('--context','desktop-linux','inspect','--format','{{.State.Running}}',$container)
 Assert-Local ($finalInspect.Trim() -ceq 'true') 'QA no longer running.'
 $summary=[ordered]@{
  technicalMetadataAndForeignKeysPassed=$true; sourceObservableMetadataAndCountDrift=$false
  exactTableCount=$sourceParsed.Rows['ExactRowCounts'].Count
  totalRows=(@($sourceParsed.Rows['ExactRowCounts']|ForEach-Object {[long]$_.Split([char]9)[1]})|Measure-Object -Sum).Sum
  foreignKeys=$groups.Count; compositeForeignKeys=$composite; allForeignKeyOrphanCountsZero=$true
  storedRoutines=0;triggers=0;events=0;views=0
  sessionModeAligned=$mode; globalSettingsUnchanged=$true; backupAndBaselineIntegrityPassed=$true
  restoredDataChecksumEvidence='Reuse prior operator-confirmed successful checksum; not rerun.'
  originalsUnchanged=$before; checkedUtc=[DateTime]::UtcNow.ToString('o'); acceptance='BLOCKED'
  blockers=@('Runbook requires second independently secured copy with matching hash; none evidenced.',
   'Historical restore duration and operator RPO/RTO acceptance not present in supplied evidence.')
  limitations=@('Equal metadata/counts do not establish absence of equal-count application-row changes.',
   'Session-only alignment does not establish identical application runtime SQL modes.')
  receiptCreated=$false
 }
 Save-Private 'acceptance-checks.private.json' ($summary|ConvertTo-Json -Depth 8)
 Write-Output ("PASS: technical metadata and all "+$groups.Count+" FK orphan checks on both databases; composite="+$composite+".")
 Write-Output 'PASS: backup/manifest/baseline hashes, source observable metadata/count baseline, isolation and unchanged originals.'
 Write-Output 'BLOCKED: final receipt withheld pending runbook second-copy and historical duration/RPO/RTO evidence.'
 Write-Output ("Private evidence directory: "+$evidence)
 exit 0
} catch {
 Write-Output ("FAIL: acceptance check stage="+$stage+"; type="+$_.Exception.GetType().Name+"; line="+$_.InvocationInfo.ScriptLineNumber+"; errorId="+$_.FullyQualifiedErrorId+"; raw diagnostics suppressed; no receipt created.")
 exit 1
}
