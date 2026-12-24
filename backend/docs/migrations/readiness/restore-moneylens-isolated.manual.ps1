# MANUAL ONLY. Creates a fresh isolated container; never resumes or removes an existing one.
# Compatible syntax: Windows PowerShell 5.1 and PowerShell 7.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$BackupDirectory,
    [Parameter(Mandatory=$true)][ValidatePattern('^[A-Fa-f0-9]{64}$')][string]$ExpectedSha256,
    [switch]$RunIsolatedRestore
)
Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$stage = 'preflight'
$dockerPath = $null
$dockerContext = $null
$containerId = $null
$restoreResult = $null

function Stop-Restore {
    param([string]$Reason)
    $failure = [InvalidOperationException]::new("[stage=$stage] $Reason")
    $failure.Data['MoneyLens.SafeMessage'] = $true
    throw $failure
}

function Invoke-DockerCommand {
    param(
        [Parameter(Mandatory=$true)][string[]]$Arguments,
        [IO.Stream]$InputStream = $null,
        [ValidateRange(1,3600)][int]$TimeoutSeconds = 120,
        [switch]$HashStandardOutput
    )
    $nativeArguments = @()
    if ($dockerContext) { $nativeArguments += @('--context', $dockerContext) }
    $nativeArguments += $Arguments
    try {
        return Invoke-MoneyLensProcess -Executable $dockerPath -Arguments $nativeArguments `
            -InputStream $InputStream -TimeoutSeconds $TimeoutSeconds -HashStandardOutput:$HashStandardOutput
    } catch {
        Stop-Restore 'Docker client transport failed; raw diagnostics suppressed.'
    }
}

function Assert-CommandSuccess {
    param($Result, [string]$Operation)
    $sqlError = ($Result.StdOut -match '(?im)^\s*ERROR\b' -or $Result.StdErr -match '(?im)^\s*ERROR\b')
    if ($Result.TimedOut -or $Result.ExitCode -ne 0 -or $Result.StdinFailed -or
        $Result.OutputFailed -or -not $Result.InputCompleted -or $sqlError) {
        $safe = Get-MoneyLensSqlDiagnostics ($Result.StdErr + [Environment]::NewLine + $Result.StdOut)
        Stop-Restore "$Operation failed (exit=$($Result.ExitCode), timeout=$($Result.TimedOut), stdin=$($Result.StdinFailed), output=$($Result.OutputFailed))$safe; raw output suppressed."
    }
}

function ConvertFrom-SingleJsonObject {
    param([string]$Json)
    try {
        $parsed = ConvertFrom-Json -InputObject $Json -ErrorAction Stop
        $objects = @($parsed)
    }
    catch { Stop-Restore 'Docker returned invalid JSON; raw output suppressed.' }
    if ($objects.Count -ne 1) { Stop-Restore 'Expected exactly one Docker inspection object.' }
    return $objects[0]
}

function Assert-IsolatedContainer {
    $inspection = Invoke-DockerCommand -Arguments @('inspect', '--type=container', $container) -TimeoutSeconds 15
    Assert-CommandSuccess $inspection 'Container inspection'
    $details = ConvertFrom-SingleJsonObject $inspection.StdOut
    $labelProperty = $details.Config.Labels.PSObject.Properties['moneylens.restore.token']
    if ($null -eq $labelProperty -or $labelProperty.Value -cne $nonce -or
        $details.Id -cne $containerId -or $details.Name -cne ("/" + $container) -or
        $details.Config.Image -cne 'mariadb:10.4.32' -or
        $details.HostConfig.NetworkMode -cne 'none') {
        Stop-Restore 'Container identity/image/nonce/network verification failed.'
    }
    # Refuse all persistent mounts, including bind mounts and anonymous/named volumes.
    if (@($details.Mounts | Where-Object { $_.Type -ne 'tmpfs' }).Count -ne 0) {
        Stop-Restore 'Container has a host or persistent mount.'
    }
    if ($details.HostConfig.PublishAllPorts -or
        ($null -ne $details.HostConfig.PortBindings -and
         @($details.HostConfig.PortBindings.PSObject.Properties).Count -ne 0)) {
        Stop-Restore 'Container has configured published ports.'
    }
    if ($null -ne $details.NetworkSettings.Ports) {
        foreach ($port in $details.NetworkSettings.Ports.PSObject.Properties) {
            if ($null -ne $port.Value -and @($port.Value).Count -gt 0) {
                Stop-Restore 'Container has an active published port.'
            }
        }
    }
    # Empty-string tmpfs options are valid: test presence, not truthiness of the value.
    if ($null -eq $details.HostConfig.Tmpfs -or
        $null -eq $details.HostConfig.Tmpfs.PSObject.Properties['/var/lib/mysql'] -or
        $null -eq $details.HostConfig.Tmpfs.PSObject.Properties['/tmp']) {
        Stop-Restore 'MySQL data and import directories must both be tmpfs-backed.'
    }
    if (-not $details.State.Running) { Stop-Restore 'Isolated container is not running.' }
}

try {
    . (Join-Path $PSScriptRoot 'restore-streaming.transport.ps1')
    if (-not $RunIsolatedRestore) { Stop-Restore 'Review the runbook and explicitly supply -RunIsolatedRestore.' }
    $directory = [IO.Path]::GetFullPath($BackupDirectory)
    $backup = Join-Path $directory 'moneylens.sql'
    $manifestPath = Join-Path $directory 'manifest.json'
    if (-not (Test-Path -LiteralPath $backup -PathType Leaf) -or
        -not (Test-Path -LiteralPath $manifestPath -PathType Leaf)) {
        Stop-Restore 'Completed backup and manifest required; partial files are refused.'
    }
    $manifest = Get-Content -LiteralPath $manifestPath -Raw | ConvertFrom-Json
    $hash = (Get-FileHash -Algorithm SHA256 -LiteralPath $backup).Hash
    if ($hash -ne $ExpectedSha256 -or $hash -ne $manifest.sha256 -or
        (Get-Item -LiteralPath $backup).Length -ne $manifest.byteLength) {
        Stop-Restore 'Backup SHA-256/size mismatch.'
    }
    if ($manifest.sourceDatabase -ne 'moneylens_db' -or
        $manifest.sourceSchemaSelectedByDump -isnot [bool] -or
        $manifest.sourceSchemaSelectedByDump -ne $false -or
        $manifest.dataBaselineSha256 -notmatch '^[A-Fa-f0-9]{64}$') {
        Stop-Restore 'Unsupported manifest/dump format or missing data-baseline checksum.'
    }

    $stage = 'verify-isolation'
    if ($env:DOCKER_HOST -or $env:DOCKER_CONTEXT) {
        Stop-Restore 'Clear Docker endpoint/context environment overrides; select a verified local context.'
    }
    $dockerPath = Resolve-MoneyLensDockerExecutable
    $contextResult = Invoke-DockerCommand -Arguments @('context', 'inspect') -TimeoutSeconds 15
    Assert-CommandSuccess $contextResult 'Docker context inspection'
    $context = ConvertFrom-SingleJsonObject $contextResult.StdOut
    if ($context.Endpoints.docker.Host -notmatch '^(npipe:|unix:)' -or
        [string]::IsNullOrWhiteSpace($context.Name)) {
        Stop-Restore 'A local Docker context is required.'
    }
    # Pin the inspected context for every subsequent Docker command.
    $dockerContext = $context.Name
    $nonce = [Guid]::NewGuid().ToString('N')
    $container = 'moneylens-restore-' + $nonce
    $schema = 'moneylens_restore_' + $nonce

    $stage = 'create-container'
    # No --rm: retain this NEW container on failure for private diagnosis. Never target an old one.
    $startResult = Invoke-DockerCommand -Arguments @(
        'run', '--detach', '--name', $container, '--network', 'none',
        '--label', "moneylens.restore.token=$nonce", '--tmpfs', '/var/lib/mysql',
        '--tmpfs', '/tmp', '--env', 'MYSQL_ALLOW_EMPTY_PASSWORD=yes',
        'mariadb:10.4.32', '--event-scheduler=OFF'
    )
    Assert-CommandSuccess $startResult 'Disposable container creation'
    $containerId = $startResult.StdOut.Trim()
    if ($containerId -notmatch '^[a-f0-9]{64}$') { Stop-Restore 'Unexpected new container identifier.' }
    Write-Host "New QA container retained for verification: $container"

    $stage = 'verify-isolation'
    Assert-IsolatedContainer
    $stage = 'wait-ready'
    $clock = [Diagnostics.Stopwatch]::StartNew()
    $ready = $false
    while ($clock.Elapsed.TotalSeconds -lt 120) {
        $ping = Invoke-DockerCommand -Arguments @(
            'exec', $container, 'mysqladmin', '--user=root', '--protocol=socket',
            '--connect-timeout=2', 'ping'
        ) -TimeoutSeconds 5
        if (-not $ping.TimedOut -and $ping.ExitCode -eq 0) {
            # ping alone can report a live server before authenticated queries work.
            $probe = Invoke-DockerCommand -Arguments @(
                'exec', $container, 'mysql', '--user=root', '--protocol=socket',
                '--connect-timeout=2', '--batch', '--skip-column-names', '--execute=SELECT 1;'
            ) -TimeoutSeconds 5
            if (-not $probe.TimedOut -and $probe.ExitCode -eq 0 -and $probe.StdOut.Trim() -eq '1') {
                $ready = $true
                break
            }
        }
        # Nonzero exits/stderr during startup are expected; retry without printing them.
        Start-Sleep -Milliseconds 500
    }
    if (-not $ready) { Stop-Restore 'MariaDB did not become query-ready within 120 seconds.' }

    $stage = 'version-check'
    $result = Invoke-DockerCommand -Arguments @(
        'exec', $container, 'mysql', '--user=root', '--protocol=socket',
        '--batch', '--skip-column-names', '--execute=SELECT VERSION();'
    )
    Assert-CommandSuccess $result 'Version query'
    if ($result.StdOut.Trim() -notmatch '^10\.4\.32-MariaDB(?:-|$)') {
        Stop-Restore 'Unexpected isolated server version.'
    }

    $stage = 'verify-isolation'
    Assert-IsolatedContainer
    $stage = 'create-qa-schema'
    $result = Invoke-DockerCommand -Arguments @(
        'exec', $container, 'mysql', '--user=root', '--protocol=socket',
        "--execute=CREATE DATABASE $schema CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
    )
    Assert-CommandSuccess $result 'Fresh QA schema creation'

    $stage = 'verify-isolation'
    Assert-IsolatedContainer
    $stage = 'import'
    # Lock against writes/replacement, reverify the SAME handle, then stream its original bytes.
    $sqlInput = [IO.File]::Open($backup, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::Read)
    try {
        $algorithm = [Security.Cryptography.SHA256]::Create()
        try { $streamHash = ([BitConverter]::ToString($algorithm.ComputeHash($sqlInput))).Replace('-','') }
        finally { $algorithm.Dispose() }
        if ($streamHash -ne $ExpectedSha256 -or $streamHash -ne $manifest.sha256 -or
            $sqlInput.Length -ne $manifest.byteLength) { Stop-Restore 'Backup changed before import.' }
        $sqlInput.Position = 0
        Assert-IsolatedContainer
        $restoreResult = Invoke-DockerCommand -Arguments @(
            'exec', '-i', $container, 'mysql', '--no-defaults', '--user=root', '--protocol=socket',
            '--batch', '--binary-mode', '--skip-force', '--default-character-set=utf8mb4', "--database=$schema"
        ) -InputStream $sqlInput -TimeoutSeconds 3600
        Assert-CommandSuccess $restoreResult 'Restore import'
    } finally {
        try { $sqlInput.Dispose() } catch { }
    }

    $stage = 'verify-isolation'
    Assert-IsolatedContainer
    $stage = 'post-restore-check'
    $queryArguments = @(
        'exec', $container, 'mysql', '--user=root', '--protocol=socket',
        '--batch', '--skip-column-names', "--database=$schema"
    )
    $result = Invoke-DockerCommand -Arguments ($queryArguments + @(
        "--execute=SELECT COUNT(*) FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='moneylens_db';"
    ))
    Assert-CommandSuccess $result 'Source-schema absence check'
    if ($result.StdOut.Trim() -ne '0') { Stop-Restore 'Dump created or selected the source schema; reject rehearsal.' }
    $result = Invoke-DockerCommand -Arguments ($queryArguments + @(
        '--execute=SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE();'
    ))
    Assert-CommandSuccess $result 'Restored inventory query'
    if ($result.StdOut.Trim() -notmatch '^[1-9][0-9]*$') { Stop-Restore 'Restored inventory is empty.' }
    $result = Invoke-DockerCommand -Arguments ($queryArguments + @(
        "--execute=SELECT (SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA=DATABASE() AND LOCATE('moneylens_db',VIEW_DEFINITION)>0)+(SELECT COUNT(*) FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=DATABASE() AND LOCATE('moneylens_db',ROUTINE_DEFINITION)>0)+(SELECT COUNT(*) FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND LOCATE('moneylens_db',ACTION_STATEMENT)>0)+(SELECT COUNT(*) FROM information_schema.EVENTS WHERE EVENT_SCHEMA=DATABASE() AND LOCATE('moneylens_db',EVENT_DEFINITION)>0)+(SELECT COUNT(*) FROM information_schema.KEY_COLUMN_USAGE WHERE TABLE_SCHEMA=DATABASE() AND REFERENCED_TABLE_SCHEMA='moneylens_db');"
    ))
    Assert-CommandSuccess $result 'Source-reference check'
    if ($result.StdOut.Trim() -ne '0') { Stop-Restore 'Source-qualified definitions remain; require reviewed mapping.' }
    $result = Invoke-DockerCommand -Arguments ($queryArguments + @('--execute=SELECT @@event_scheduler;'))
    Assert-CommandSuccess $result 'Event-scheduler check'
    if ($result.StdOut.Trim() -ne 'OFF') { Stop-Restore 'Isolated event scheduler must remain OFF.' }
    $result = Invoke-DockerCommand -Arguments @(
        'exec', $container, 'mysqldump', '--user=root', '--protocol=socket',
        '--default-character-set=utf8mb4', '--single-transaction', '--quick', '--skip-lock-tables',
        '--no-create-info', '--order-by-primary', '--skip-extended-insert', '--skip-comments',
        '--skip-add-locks', '--skip-disable-keys', '--skip-triggers', '--hex-blob', '--tz-utc',
        '--compact', '--complete-insert', $schema
    ) -HashStandardOutput -TimeoutSeconds 3600
    Assert-CommandSuccess $result 'Restored data export/checksum'
    if ($result.StdOutSha256 -ne $manifest.dataBaselineSha256) {
        Stop-Restore 'Restored data checksum mismatch; review privately without exposing rows.'
    }
    Write-Host "Import and data checksum completed in QA schema: $schema"
    Write-Host 'Complete the runbook structure/count/FK checks before accepting recovery.'
} catch {
    # Known failures already contain a safe original reason and the stage where they occurred.
    if ($_.Exception.Data.Contains('MoneyLens.SafeMessage')) { throw }
    # Do not publish native output, manifest JSON snippets or arbitrary exception messages.
    Stop-Restore ("Local operation failed (" + $_.Exception.GetType().Name + '); raw diagnostics suppressed.')
} finally {
    # No inspect, rm, stop or other fallible cleanup here: preserve the original stage/error.
    # Existing containers (including d4977d9e9059) are never addressed by this script.
    $restoreResult = $null
}
