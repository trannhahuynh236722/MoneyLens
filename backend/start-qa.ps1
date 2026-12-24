[CmdletBinding()]
param(
    [int]$Port = 8082,
    [switch]$SkipCompile
)

$ErrorActionPreference = 'Stop'

function Write-Info([string]$Message) {
    Write-Host "[QA-BACKEND] $Message"
}

function Write-WarnLine([string]$Message) {
    Write-Warning "[QA-BACKEND] $Message"
}

function Write-ErrLine([string]$Message) {
    Write-Host "[QA-BACKEND][ERROR] $Message" -ForegroundColor Red
}

function Get-JavaMajorVersion([string]$JavaExePath) {
    if (-not (Test-Path -LiteralPath $JavaExePath)) {
        return $null
    }
    try {
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = $JavaExePath
        $psi.Arguments = '-version'
        $psi.UseShellExecute = $false
        $psi.RedirectStandardOutput = $true
        $psi.RedirectStandardError = $true
        $psi.CreateNoWindow = $true

        $proc = [System.Diagnostics.Process]::Start($psi)
        $stdout = $proc.StandardOutput.ReadToEnd()
        $stderr = $proc.StandardError.ReadToEnd()
        $proc.WaitForExit()
        $output = "$stdout`n$stderr"
        if ($output -match 'version\s+"(\d+)(?:\.(\d+))?') {
            $first = [int]$Matches[1]
            if ($first -eq 1 -and $Matches[2]) {
                return [int]$Matches[2]
            }
            return $first
        }
    } catch {
        return $null
    }
    return $null
}

function Find-Jdk21Home {
    $candidates = New-Object System.Collections.Generic.List[string]

    foreach ($envName in @('JAVA_HOME', 'JDK_21', 'JAVA_HOME_21_X64')) {
        $val = [Environment]::GetEnvironmentVariable($envName, 'Process')
        if (-not [string]::IsNullOrWhiteSpace($val)) {
            $candidates.Add($val.Trim())
        }
    }

    $searchRoots = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($env:GRADLE_USER_HOME)) {
        $searchRoots.Add((Join-Path $env:GRADLE_USER_HOME 'jdks'))
    }
    if (-not [string]::IsNullOrWhiteSpace($env:USERPROFILE)) {
        $searchRoots.Add((Join-Path $env:USERPROFILE '.gradle\jdks'))
        $searchRoots.Add((Join-Path $env:USERPROFILE '.jdks'))
    }
    if (-not [string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
        $searchRoots.Add((Join-Path $env:LOCALAPPDATA 'Programs\Eclipse Adoptium'))
    }
    foreach ($pf in @($env:ProgramFiles, ${env:ProgramFiles(x86)})) {
        if (-not [string]::IsNullOrWhiteSpace($pf)) {
            foreach ($vendor in @('Eclipse Adoptium', 'Java', 'Microsoft', 'BellSoft', 'Amazon Corretto', 'Zulu')) {
                $searchRoots.Add((Join-Path $pf $vendor))
            }
        }
    }

    foreach ($root in $searchRoots) {
        if (Test-Path -LiteralPath $root) {
            Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
                Sort-Object Name -Descending |
                ForEach-Object { $candidates.Add($_.FullName) }
        }
    }

    $pathJava = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($pathJava -and $pathJava.Source) {
        $binDir = Split-Path -Parent $pathJava.Source
        $homeDir = Split-Path -Parent $binDir
        if (-not [string]::IsNullOrWhiteSpace($homeDir)) {
            $candidates.Add($homeDir)
        }
    }

    $seen = New-Object 'System.Collections.Generic.HashSet[string]' ([System.StringComparer]::OrdinalIgnoreCase)
    foreach ($candidate in $candidates) {
        if ([string]::IsNullOrWhiteSpace($candidate)) { continue }
        $resolved = $candidate.TrimEnd('\', '/')
        if (-not $seen.Add($resolved)) { continue }
        $javaExe = Join-Path $resolved 'bin\java.exe'
        $major = Get-JavaMajorVersion -JavaExePath $javaExe
        if ($major -eq 21) {
            return $resolved
        }
    }
    return $null
}

function Find-DockerExe {
    $cmd = Get-Command docker.exe -ErrorAction SilentlyContinue
    if ($cmd -and $cmd.Source -and (Test-Path -LiteralPath $cmd.Source)) {
        return $cmd.Source
    }

    $fallbackPaths = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
        $fallbackPaths.Add((Join-Path $env:LOCALAPPDATA 'Programs\DockerDesktop\resources\bin\docker.exe'))
        $fallbackPaths.Add((Join-Path $env:LOCALAPPDATA 'Programs\Docker\Docker\resources\bin\docker.exe'))
    }
    if (-not [string]::IsNullOrWhiteSpace($env:ProgramFiles)) {
        $fallbackPaths.Add((Join-Path $env:ProgramFiles 'Docker\Docker\resources\bin\docker.exe'))
    }

    foreach ($p in $fallbackPaths) {
        if (Test-Path -LiteralPath $p) {
            return $p
        }
    }
    return $null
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
        $lines = netstat -ano -p TCP 2>$null | Select-String -Pattern "[:.]$TargetPort\s+.*LISTENING\s+(\d+)$"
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

function Assert-PortAvailableOrReport([int]$TargetPort) {
    $pids = Get-ListeningPids -TargetPort $TargetPort
    if ($pids.Count -eq 0) {
        return $true
    }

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

        if ($cmdLine -and ($cmdLine -match 'QaFinanceServerRunner|QaSessionServerRunner|moneylens-backend')) {
            Write-Info "QA Backend is ALREADY running on port $TargetPort (PID: $ownerPid, Process: $procName)."
            Write-Info 'Skipping startup so no duplicate server is created. Existing instance was left untouched.'
            return $false
        }

        Write-ErrLine "Port $TargetPort is already in use by PID $ownerPid ($procName)."
        Write-ErrLine "Refusing to terminate PID $ownerPid automatically. Free port $TargetPort manually and retry."
        exit 1
    }

    return $false
}

function Assert-SafeEnvironment {
    $forbidden = @(
        'SPRING_DATASOURCE_URL',
        'SPRING_DATASOURCE_USERNAME',
        'SPRING_DATASOURCE_PASSWORD',
        'SPRING_DATASOURCE_DRIVER_CLASS_NAME',
        'SPRING_PROFILES_ACTIVE',
        'SPRING_APPLICATION_JSON',
        'SPRING_CONFIG_LOCATION',
        'SPRING_CONFIG_ADDITIONAL_LOCATION',
        'SPRING_CONFIG_IMPORT',
        'MONEYLENS_DB_PASSWORD',
        'MONEYLENS_QA_DB_HOST',
        'MONEYLENS_QA_DB_PORT',
        'MONEYLENS_QA_DB_SCHEMA',
        'MONEYLENS_QA_DB_USER',
        'MONEYLENS_QA_DB_PASSWORD',
        'JAVA_TOOL_OPTIONS',
        'JDK_JAVA_OPTIONS',
        '_JAVA_OPTIONS',
        'MAVEN_OPTS',
        'MAVEN_ARGS'
    )

    foreach ($name in $forbidden) {
        $val = [Environment]::GetEnvironmentVariable($name, 'Process')
        if (-not [string]::IsNullOrWhiteSpace($val)) {
            Write-ErrLine "Unsafe environment override detected: '$name' is set in this shell."
            Write-ErrLine 'Unset it before running QA Backend to guarantee isolation from personal database/JVM settings.'
            exit 1
        }
    }

    # Isolate personal app secrets from QA JVM if inherited from User/Machine environment.
    $isolatedSecrets = @(
        'MONEYLENS_JWT_SECRET',
        'MONEYLENS_OTP_SECRET',
        'MONEYLENS_PASSWORD_RESET_SECRET',
        'MONEYLENS_SMTP_PASSWORD',
        'MONEYLENS_SMTP_USERNAME',
        'MONEYLENS_SMTP_FROM_ADDRESS',
        'RESEND_API_KEY',
        'MONEYLENS_GOOGLE_CLIENT_ID'
    )
    $cleared = New-Object System.Collections.Generic.List[string]
    foreach ($secretVar in $isolatedSecrets) {
        $val = [Environment]::GetEnvironmentVariable($secretVar, 'Process')
        if (-not [string]::IsNullOrWhiteSpace($val)) {
            [Environment]::SetEnvironmentVariable($secretVar, $null, 'Process')
            $cleared.Add($secretVar)
        }
    }
    if ($cleared.Count -gt 0) {
        Write-Info ("Isolated process env by clearing inherited personal variables: " + ($cleared -join ', '))
    }
}

$BackendDir = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not (Test-Path -LiteralPath (Join-Path $BackendDir 'pom.xml'))) {
    Write-ErrLine "pom.xml not found in '$BackendDir'."
    exit 1
}

if ($Port -eq 8081 -or $Port -le 0 -or $Port -gt 65535) {
    Write-ErrLine "Invalid QA port '$Port'. Port must be between 1 and 65535 and never 8081."
    exit 1
}

Push-Location $BackendDir
try {
    Write-Info '=== MoneyLens QA Backend Launcher ==='
    Write-Info "Working directory: $BackendDir"
    Write-Info "Target port: $Port"

    # 1. Check port availability and duplicate QA instance first
    $canStart = Assert-PortAvailableOrReport -TargetPort $Port
    if (-not $canStart) {
        exit 0
    }

    # 2. Check environment safety
    Assert-SafeEnvironment
    Write-Info 'Environment isolation check: PASS (no unsafe DB/Spring overrides).'

    # 3. Detect JDK 21
    $jdk21Home = Find-Jdk21Home
    if (-not $jdk21Home) {
        Write-ErrLine 'JDK 21 was not found. Install JDK 21 (or set JAVA_HOME / Gradle JDK 21 toolchain) and retry.'
        exit 1
    }
    $javaExe = Join-Path $jdk21Home 'bin\java.exe'
    $env:JAVA_HOME = $jdk21Home
    $env:PATH = "$(Join-Path $jdk21Home 'bin');$env:PATH"
    Write-Info "JDK 21 detected: $jdk21Home"

    # 4. Check Docker Engine and container launch capability
    $dockerExe = Find-DockerExe
    if (-not $dockerExe) {
        Write-ErrLine 'Docker CLI (docker.exe) was not found. Install/start Docker Desktop and retry.'
        exit 1
    }
    $dockerBin = Split-Path -Parent $dockerExe
    if ($env:PATH -notlike "*$dockerBin*") {
        $env:PATH = "$dockerBin;$env:PATH"
    }

    $dockerInfo = & $dockerExe info --format '{{.ServerVersion}} ({{.OSType}})' 2>&1
    if ($LASTEXITCODE -ne 0) {
        Write-ErrLine "Docker Engine is not reachable:`n$($dockerInfo -join "`n")"
        Write-ErrLine 'Please start Docker Desktop and wait until Engine is running.'
        exit 1
    }
    Write-Info "Docker Engine ready: $dockerInfo"

    $qaImage = 'mariadb:10.4.32'
    & $dockerExe image inspect $qaImage *> $null
    if ($LASTEXITCODE -eq 0) {
        $probeOut = & $dockerExe run --rm --entrypoint true $qaImage 2>&1
        if ($LASTEXITCODE -ne 0) {
            Write-ErrLine "Docker container startup check failed for ${qaImage}:`n$($probeOut -join "`n")"
            exit 1
        }
        Write-Info "Docker container execution check: PASS ($qaImage)."
    } else {
        Write-WarnLine "Image '$qaImage' is not cached locally yet; Testcontainers will pull it on startup."
    }

    # 5. Maven test-compile & test classpath
    $mvnwCmd = Join-Path $BackendDir 'mvnw.cmd'
    if (-not (Test-Path -LiteralPath $mvnwCmd)) {
        Write-ErrLine "Maven wrapper not found at '$mvnwCmd'."
        exit 1
    }

    if (-not $SkipCompile) {
        Write-Info 'Running Maven test-compile...'
        & $mvnwCmd -o -B test-compile
        if ($LASTEXITCODE -ne 0) {
            Write-ErrLine "Maven test-compile failed (exit code $LASTEXITCODE)."
            exit $LASTEXITCODE
        }
    } else {
        Write-Info 'Skipping Maven test-compile (-SkipCompile specified).'
    }

    $cpFile = Join-Path $BackendDir 'target\qa-cp.txt'
    Write-Info 'Building Maven test classpath...'
    & $mvnwCmd -o -B -q dependency:build-classpath "-Dmdep.outputFile=target\qa-cp.txt" -DincludeScope=test
    if ($LASTEXITCODE -ne 0) {
        Write-ErrLine "Maven dependency:build-classpath failed (exit code $LASTEXITCODE)."
        exit $LASTEXITCODE
    }

    $testClassesDir = Join-Path $BackendDir 'target\test-classes'
    $mainClassesDir = Join-Path $BackendDir 'target\classes'
    if (-not (Test-Path -LiteralPath $testClassesDir) -or -not (Test-Path -LiteralPath $mainClassesDir) -or -not (Test-Path -LiteralPath $cpFile)) {
        Write-ErrLine 'Required build outputs (target\test-classes, target\classes, or target\qa-cp.txt) are missing.'
        exit 1
    }

    $depsClasspath = (Get-Content -LiteralPath $cpFile -Raw).Trim()
    if ([string]::IsNullOrWhiteSpace($depsClasspath)) {
        Write-ErrLine "Generated classpath file '$cpFile' is empty."
        exit 1
    }

    # target\test-classes MUST precede target\classes so src/test/resources/application.properties shadows main config.
    $fullClasspath = "$testClassesDir;$mainClassesDir;$depsClasspath"

    # Re-check port before launching JVM
    $canStart = Assert-PortAvailableOrReport -TargetPort $Port
    if (-not $canStart) {
        exit 0
    }

    Write-Info 'Starting QaFinanceServerRunner (Testcontainers mariadb:10.4.32 + Spring Boot)...'
    Write-Info 'Database target: ephemeral Testcontainers moneylens_qa_* (port 3306 / moneylens_db are blocked).'
    Write-Info 'Press Ctrl+C (or Stop in Android Studio) to gracefully stop the server and MariaDB container.'

    & $javaExe "-Dmoneylens.qa.server.port=$Port" -cp $fullClasspath com.moneylens.backend.qa.QaFinanceServerRunner
    $javaExit = $LASTEXITCODE
    if ($javaExit -ne 0) {
        Write-ErrLine "QaFinanceServerRunner exited with code $javaExit."
    } else {
        Write-Info 'QaFinanceServerRunner stopped cleanly.'
    }
    exit $javaExit
}
finally {
    Pop-Location
}
