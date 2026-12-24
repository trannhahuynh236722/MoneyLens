<#
Reads existing MariaDB --batch output only; no database connection.
Allowed value normalization: selected server schema_name only; MariaDB packaging
suffix only when its embedded upstream version is identical; sql_mode ordinal
ordering with every token (including duplicates) preserved. All other field bytes
are literal, including whitespace, NULL, escapes and empty trailing fields.
Rows are ordinal multisets (duplicates preserved). Tabs delimit fields.
Empty sections REQUIRE exact headers or explicit aggregate-zero evidence:
marker<TAB>section_name<TAB>object_count followed by
MONEYLENS_EMPTY<TAB>StoredRoutines|Triggers|Events<TAB>0 at the section position.
Only a fresh aggregate query may produce that evidence. MariaDB 10.4 may omit
empty result sets; absence remains incomplete evidence, never proof of emptiness.
PASS covers only the metadata/aggregates selected by the unchanged verification
SQL, not stored-object bodies, privileges or the restored full data checksum.
#>
[CmdletBinding()]
param(
    [string]$SourceMetadata,
    [string]$QaMetadata,
    [string]$BackupDirectory,
    [string]$SourceSchema = 'moneylens_db',
    [string]$QaSchema = 'moneylens_restore_a00de6fb476b41da81ea448f14f95ada',
    [ValidatePattern('^[A-Fa-f0-9]{64}$')]
    [string]$ExpectedBackupSha256 = 'E1F1BAB8181498BBE9A7924B760F938FC7F133BE248396DA717865D97054CB91'
)
function Get-MoneyLensSections {
    # Explicit ordered descriptors; no dictionary member-name collision.
    @(
        [pscustomobject]@{ Name = 'ServerIdentity'; Header = "schema_name`tserver_version`tevent_scheduler" }
        [pscustomobject]@{ Name = 'SqlVariables'; Header = "Variable_name`tValue" }
        [pscustomobject]@{ Name = 'TableInventory'; Header = "TABLE_NAME`tTABLE_TYPE`tENGINE`tTABLE_COLLATION" }
        [pscustomobject]@{ Name = 'ColumnDefinitions'; Header = "TABLE_NAME`tORDINAL_POSITION`tCOLUMN_NAME`tCOLUMN_TYPE`tIS_NULLABLE`tCOLUMN_DEFAULT`tEXTRA`tCHARACTER_SET_NAME`tCOLLATION_NAME" }
        [pscustomobject]@{ Name = 'Indexes'; Header = "TABLE_NAME`tINDEX_NAME`tNON_UNIQUE`tSEQ_IN_INDEX`tCOLUMN_NAME" }
        [pscustomobject]@{ Name = 'KeyRelationships'; Header = "TABLE_NAME`tCONSTRAINT_NAME`tCOLUMN_NAME`tREFERENCED_TABLE_NAME`tREFERENCED_COLUMN_NAME" }
        [pscustomobject]@{ Name = 'ForeignKeyRules'; Header = "TABLE_NAME`tCONSTRAINT_NAME`tUPDATE_RULE`tDELETE_RULE" }
        [pscustomobject]@{ Name = 'CheckConstraints'; Header = "TABLE_NAME`tCONSTRAINT_NAME`tCHECK_CLAUSE" }
        [pscustomobject]@{ Name = 'StoredRoutines'; Header = "ROUTINE_NAME`tROUTINE_TYPE`tSQL_DATA_ACCESS`tSECURITY_TYPE" }
        [pscustomobject]@{ Name = 'Triggers'; Header = "TRIGGER_NAME`tEVENT_OBJECT_TABLE`tEVENT_MANIPULATION`tACTION_TIMING" }
        [pscustomobject]@{ Name = 'Events'; Header = "EVENT_NAME`tSTATUS" }
        [pscustomobject]@{ Name = 'ExactRowCounts'; Header = "table_name`trow_count" }
        [pscustomobject]@{ Name = 'OrphanRelationships'; Header = "relation_name`torphan_count" }
    )
}
function Read-MoneyLensMetadata {
    param([string[]]$Lines, [object[]]$Sections)
    $rows = @{}
    $seen = @{}
    $current = $null
    $previous = -1
    $expectEmptyEvidence = $false
    $emptyEvidence = @{}
    foreach ($line in $Lines) {
        if ($line.Length -eq 0) { continue }
        if ($expectEmptyEvidence) {
            if ($line -cnotmatch '^MONEYLENS_EMPTY\t(StoredRoutines|Triggers|Events)\t0$') {
                throw 'Invalid explicit empty inventory evidence.'
            }
            $emptyName = $Matches[1]
            $emptyEvidence[$emptyName] = $true
            $line = @($Sections | Where-Object { $_.Name -ceq $emptyName })[0].Header
            $expectEmptyEvidence = $false
        } elseif ($line -ceq "marker`tsection_name`tobject_count") {
            $expectEmptyEvidence = $true
            continue
        }
        $headerIndex = -1
        for ($i = 0; $i -lt $Sections.Count; $i++) {
            if ($line -ceq $Sections[$i].Header) { $headerIndex = $i; break }
        }
        if ($headerIndex -ge 0) {
            if ($headerIndex -le $previous) { throw 'Duplicate or unordered header.' }
            $current = $Sections[$headerIndex]
            $previous = $headerIndex
            $seen[$current.Name] = $true
            $rows[$current.Name] = [Collections.Generic.List[string]]::new()
            continue
        }
        if ($null -eq $current) { throw 'Data without header.' }
        $fields = $line.Split([char[]]@([char]9), [StringSplitOptions]::None)
        if ($fields.Count -ne $current.Header.Split([char]9).Count) { throw 'Malformed tab-delimited row.' }
        if ($emptyEvidence.ContainsKey($current.Name)) { throw 'Rows contradict explicit empty evidence.' }
        $rows[$current.Name].Add($line)
    }
    if ($expectEmptyEvidence) { throw 'Truncated empty evidence.' }
    [pscustomobject]@{ Rows = $rows; Seen = $seen }
}
function Convert-MoneyLensRow {
    param([string]$Row, [string]$Section, [string]$Schema)
    $fields = $Row.Split([char[]]@([char]9), [StringSplitOptions]::None)
    if ($Section -ceq 'ServerIdentity') {
        if ($fields[0] -cne $Schema) { throw 'Unexpected schema.' }
        $fields[0] = '<selected-schema>'
        if ($fields[1] -cmatch '^(\d+\.\d+\.\d+)-MariaDB(?:-(?:\d+:)?(\d+\.\d+\.\d+)\+maria~[a-zA-Z0-9.]+)?$') {
            $version = $Matches[1]
            if ($Matches[2] -and $Matches[2] -cne $version) { throw 'Conflicting package version.' }
            $fields[1] = $version + '-MariaDB'
        }
    }
    if ($Section -ceq 'SqlVariables' -and $fields[0] -ceq 'sql_mode') {
        [string[]]$modes = $fields[1].Split([char]',')
        [Array]::Sort($modes, [StringComparer]::Ordinal)
        $fields[1] = $modes -join ','
    }
    $fields -join [char]9
}
function Test-MoneyLensCoverage {
    param($Parsed)
    $r = $Parsed.Rows
    foreach ($name in @('ServerIdentity','SqlVariables','TableInventory','ColumnDefinitions',
            'ExactRowCounts','OrphanRelationships')) {
        if ($Parsed.Seen.ContainsKey($name) -and $r[$name].Count -eq 0) { throw 'Required rows absent.' }
    }
    if ($Parsed.Seen.ContainsKey('ServerIdentity') -and $r['ServerIdentity'].Count -ne 1) { throw 'Server cardinality.' }
    if ($Parsed.Seen.ContainsKey('SqlVariables')) {
        $names = @($r['SqlVariables'] | ForEach-Object { $_.Split([char]9)[0] })
        if ($names.Count -ne 4) { throw 'Variable cardinality.' }
        foreach ($name in @('sql_mode','foreign_key_checks','unique_checks','check_constraint_checks')) {
            if (@($names | Where-Object { $_ -ceq $name }).Count -ne 1) { throw 'Missing variable.' }
        }
        foreach ($row in $r['SqlVariables']) {
            $f = $row.Split([char]9)
            if ($f[0] -cne 'sql_mode' -and $f[1] -cne 'ON') { throw 'Integrity switch not ON.' }
        }
    }
    if ($Parsed.Seen.ContainsKey('OrphanRelationships')) {
        $names = @($r['OrphanRelationships'] | ForEach-Object { $_.Split([char]9)[0] })
        if ($names.Count -ne 4) { throw 'Orphan cardinality.' }
        foreach ($name in @('transactions_user','transactions_category','transactions_snap','categories_user')) {
            if (@($names | Where-Object { $_ -ceq $name }).Count -ne 1) { throw 'Missing orphan relationship.' }
        }
        foreach ($row in $r['OrphanRelationships']) {
            if ($row.Split([char]9)[1] -cne '0') { throw 'Nonzero or invalid orphan count.' }
        }
    }
    if ($Parsed.Seen.ContainsKey('ExactRowCounts')) {
        $counts = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach ($row in $r['ExactRowCounts']) {
            $f = $row.Split([char]9)
            if ($f[1] -cnotmatch '^(0|[1-9][0-9]*)$' -or -not $counts.Add($f[0])) { throw 'Invalid/duplicate table count.' }
        }
        if ($Parsed.Seen.ContainsKey('TableInventory')) {
            $tables = @($r['TableInventory'] | Where-Object { $_.Split([char]9)[1] -ceq 'BASE TABLE' } |
                ForEach-Object { $_.Split([char]9)[0] })
            if ($tables.Count -ne $counts.Count) { throw 'Incomplete base-table counts.' }
            foreach ($table in $tables) {
                if (-not $counts.Contains($table)) { throw 'Missing base-table count.' }
            }
        }
    }
}
function Compare-MoneyLensMetadata {
    param([string[]]$SourceLines, [string[]]$QaLines, [string]$SourceSchema, [string]$QaSchema)
    $ErrorActionPreference = 'Stop'
    Set-StrictMode -Version Latest
    $messages = [Collections.Generic.List[string]]::new()
    $passed = $true
    try {
        $sections = @(Get-MoneyLensSections)
        $source = Read-MoneyLensMetadata $SourceLines $sections
        $qa = Read-MoneyLensMetadata $QaLines $sections
        Test-MoneyLensCoverage $source
        Test-MoneyLensCoverage $qa
        foreach ($section in $sections) {
            $name = $section.Name
            if (-not $source.Seen.ContainsKey($name) -or -not $qa.Seen.ContainsKey($name)) {
                $messages.Add("FAIL ${name}: missing header (source=$($source.Seen.ContainsKey($name)), QA=$($qa.Seen.ContainsKey($name)))")
                $passed = $false
                continue
            }
            [string[]]$left = @($source.Rows[$name] | ForEach-Object { Convert-MoneyLensRow $_ $name $SourceSchema })
            [string[]]$right = @($qa.Rows[$name] | ForEach-Object { Convert-MoneyLensRow $_ $name $QaSchema })
            [Array]::Sort($left, [StringComparer]::Ordinal)
            [Array]::Sort($right, [StringComparer]::Ordinal)
            $equal = $left.Count -eq $right.Count
            if ($equal) {
                for ($i = 0; $i -lt $left.Count; $i++) {
                    if ($left[$i] -cne $right[$i]) { $equal = $false; break }
                }
            }
            if (-not $equal) { $passed = $false }
            $label = if ($equal) { 'MATCH' } else { 'FAIL' }
            $messages.Add("$label ${name}: source=$($left.Count), QA=$($right.Count)")
        }
    } catch {
        $passed = $false
        $messages.Add('FAIL: parser/validation exception; comparison incomplete, raw diagnostics suppressed.')
    }
    [pscustomobject]@{ Passed = $passed; Messages = $messages.ToArray() }
}
if ($MyInvocation.InvocationName -ne '.') {
    $ErrorActionPreference = 'Stop'
    Set-StrictMode -Version Latest
    try {
        if (-not $SourceMetadata -or -not $QaMetadata -or -not $BackupDirectory) { throw 'Required paths absent.' }
        $sqlPath = Join-Path $PSScriptRoot 'backup-verification.readonly.sql'
        if ((Get-FileHash -LiteralPath $sqlPath -Algorithm SHA256).Hash -ne
            '908C1D86BA7829D95F79CD1279CBC14BABFFEAE3EE688CF818F777698A748010') { throw 'SQL hash mismatch.' }
        $dumpPath = Join-Path $BackupDirectory 'moneylens.sql'
        $manifest = [IO.File]::ReadAllText((Join-Path $BackupDirectory 'manifest.json')) | ConvertFrom-Json
        $hash = (Get-FileHash -LiteralPath $dumpPath -Algorithm SHA256).Hash
        $sidecar = [IO.File]::ReadAllText((Join-Path $BackupDirectory 'moneylens.sql.sha256')).Trim()
        if ($hash -ne $ExpectedBackupSha256 -or $hash -ne $manifest.sha256 -or $hash -ne $sidecar -or
            (Get-Item -LiteralPath $dumpPath).Length -ne $manifest.byteLength) { throw 'Backup integrity mismatch.' }
        Write-Output 'MATCH: backup expected/manifest/sidecar SHA-256 and length; verification SQL SHA-256.'
        $result = Compare-MoneyLensMetadata -SourceLines ([IO.File]::ReadAllLines($SourceMetadata)) -QaLines ([IO.File]::ReadAllLines($QaMetadata)) -SourceSchema $SourceSchema -QaSchema $QaSchema
        $result.Messages | Write-Output
        if (-not $result.Passed) { Write-Output 'FAIL: restore metadata verification incomplete or different.'; exit 1 }
        Write-Output 'PASS: all 13 metadata sections compared successfully.'
        exit 0
    } catch {
        Write-Output 'FAIL: verification/integrity exception; no acceptance, raw diagnostics suppressed.'
        exit 1
    }
}
