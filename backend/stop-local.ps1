# Safely checks and stops MoneyLens Local Backend on fixed port 8081.
# Never terminates unrelated processes, MariaDB (3306), or QA tools.
[CmdletBinding()]
param(
    [switch]$Status
)

$ErrorActionPreference = 'Stop'
$FixedLocalPort = 8081

function Write-Info([string]$Message) {
    Write-Host "[LOCAL-BACKEND] $Message"
}

function Write-ErrLine([string]$Message) {
    Write-Host "[LOCAL-BACKEND][ERROR] $Message" -ForegroundColor Red
}

function Get-ListeningPids([int]$TargetPort) {
    $pids = New-Object System.Collections.Generic.List[int]
    try {
        $conns = Get-NetTCPConnection -LocalPort $TargetPort -State Listen -ErrorAction Stop
        foreach ($c in $conns) {
            if ($c.OwningProcess -gt 0 -and -not $pids.Contains([int]$c.OwningProcess)) {
                $pids.Add([int]$c.OwningProcess)
            }
        }
        return $pids
    } catch {
        $lines = netstat -ano -p TCP 2>$null | Select-String -Pattern "[:.]$TargetPort\s+.*LISTENING\s+(\d+)\s*$"
        foreach ($m in $lines) {
            if ($m.Matches.Count -gt 0) {
                $pidVal = [int]$m.Matches[0].Groups[1].Value
                if ($pidVal -gt 0 -and -not $pids.Contains($pidVal)) {
                    $pids.Add($pidVal)
                }
            }
        }
        return $pids
    }
}

$pids = Get-ListeningPids -TargetPort $FixedLocalPort
if ($pids.Count -eq 0) {
    Write-Info "Port $FixedLocalPort is free. No MoneyLens Local Backend is currently running."
    exit 0
}

$localBackendPids = New-Object System.Collections.Generic.List[int]
$foreignOwners = New-Object System.Collections.Generic.List[string]

foreach ($ownerPid in $pids) {
    $proc = Get-Process -Id $ownerPid -ErrorAction SilentlyContinue
    $procName = if ($proc) { $proc.ProcessName } else { 'unknown' }
    $cmdLine = $null
    try {
        $wmi = Get-CimInstance Win32_Process -Filter "ProcessId = $ownerPid" -ErrorAction SilentlyContinue
        if ($wmi) { $cmdLine = $wmi.CommandLine }
    } catch {
        $cmdLine = $null
    }

    $isLocalBackend = $cmdLine -and
        ($cmdLine -match 'MoneylensBackendApplication|moneylens-backend.*\.jar') -and
        ($cmdLine -notmatch 'QaFinanceServerRunner|QaSessionServerRunner')

    if ($isLocalBackend) {
        $localBackendPids.Add($ownerPid)
        Write-Info "Detected MoneyLens Local Backend on port $FixedLocalPort (PID=$ownerPid, Process=$procName)."
    } else {
        $foreignOwners.Add("PID=$ownerPid ($procName)")
    }
}

if ($foreignOwners.Count -gt 0) {
    Write-ErrLine ("Port $FixedLocalPort is occupied by a non-Local-Backend process: " + ($foreignOwners -join ', '))
    Write-ErrLine 'Refusing to terminate unrelated processes automatically.'
    exit 1
}

if ($Status) {
    Write-Info "Status check complete: port $FixedLocalPort is active (not stopped because -Status was specified)."
    exit 0
}

foreach ($targetPid in $localBackendPids) {
    Write-Info "Stopping MoneyLens Local Backend (PID=$targetPid) on port $FixedLocalPort..."
    Stop-Process -Id $targetPid -ErrorAction Stop
}

$freed = $false
for ($i = 0; $i -lt 20; $i++) {
    if ((Get-ListeningPids -TargetPort $FixedLocalPort).Count -eq 0) {
        $freed = $true
        break
    }
    Start-Sleep -Milliseconds 500
}

if (-not $freed) {
    Write-ErrLine "Port $FixedLocalPort still has an active listener after 10 seconds."
    exit 1
}

Write-Info "MoneyLens Local Backend stopped cleanly. Port $FixedLocalPort is now free."
exit 0
