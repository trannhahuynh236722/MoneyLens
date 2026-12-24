# Launches MoneyLens Local Backend on port 8081 using local MariaDB (moneylens_db) and real Gmail SMTP.
# Prompts for missing secrets with hidden terminal input and clears launcher env vars on exit.
[CmdletBinding()]
param(
    [switch]$Test,
    [switch]$Jar,
    [switch]$PromptSecrets,
    [switch]$SkipCompile
)

$ErrorActionPreference = 'Stop'

if ($Test -and $Jar) {
    throw 'Choose either -Test or -Jar.'
}

$BackendDir = $PSScriptRoot
$FixedLocalPort = 8081
$scriptPopulatedSecrets = New-Object System.Collections.Generic.List[string]
$previousJavaHome = [Environment]::GetEnvironmentVariable('JAVA_HOME', 'Process')
$previousPath = $env:PATH
$locationPushed = $false

function Write-Info([string]$Message) {
    Write-Host "[LOCAL-BACKEND] $Message"
}

function Write-WarnLine([string]$Message) {
    Write-Warning "[LOCAL-BACKEND] $Message"
}

function Write-ErrLine([string]$Message) {
    Write-Host "[LOCAL-BACKEND][ERROR] $Message" -ForegroundColor Red
}

function Test-IsMissingOrPlaceholder([string]$Value) {
    if ([string]::IsNullOrWhiteSpace($Value)) {
        return $true
    }
    return $Value.Trim().StartsWith('replace_with_', [System.StringComparison]::OrdinalIgnoreCase)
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
            foreach ($vendor in @('Eclipse Adoptium', 'Java', 'Microsoft', 'BellSoft', 'Amazon Corretto', 'Zulu', 'AdoptOpenJDK')) {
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

function Assert-PortFreeOrFail([int]$TargetPort) {
    $pids = Get-ListeningPids -TargetPort $TargetPort
    if ($pids.Count -eq 0) {
        return
    }

    $details = New-Object System.Collections.Generic.List[string]
    $hasMoneyLensBackend = $false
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
        if ($cmdLine -and ($cmdLine -match 'MoneylensBackendApplication|moneylens-backend')) {
            $hasMoneyLensBackend = $true
        }
        $details.Add("PID=$ownerPid ($procName)")
    }

    $ownerSummary = $details -join ', '
    if ($hasMoneyLensBackend) {
        Write-ErrLine "MoneyLens Local Backend is ALREADY running on port $TargetPort ($ownerSummary)."
        Write-ErrLine "Only one Backend instance is permitted on port $TargetPort."
        Write-Info "Run '.\stop-local.ps1' (or click Stop / 'Stop MoneyLens Local Backend' in Android Studio) before starting again."
        throw "Port $TargetPort is already occupied by an active MoneyLens Backend ($ownerSummary)."
    }

    Write-ErrLine "Port $TargetPort is currently occupied by another process: $ownerSummary."
    Write-ErrLine 'Refusing to terminate unrelated processes automatically. Free port 8081 and retry.'
    throw "Port $TargetPort is occupied by $ownerSummary. Refusing to terminate any process."
}

function Read-NonSecretProperties([string]$FilePath, [string[]]$AllowedKeys) {
    $result = @{}
    if (-not (Test-Path -LiteralPath $FilePath)) {
        return $result
    }
    $allowedSet = New-Object 'System.Collections.Generic.HashSet[string]' ([System.StringComparer]::Ordinal)
    foreach ($k in $AllowedKeys) { [void]$allowedSet.Add($k) }

    foreach ($rawLine in [System.IO.File]::ReadLines($FilePath)) {
        $line = $rawLine.Trim()
        if ([string]::IsNullOrWhiteSpace($line) -or $line.StartsWith('#')) {
            continue
        }
        $eqIdx = $line.IndexOf('=')
        if ($eqIdx -le 0) {
            continue
        }
        $key = $line.Substring(0, $eqIdx).Trim()
        if ($allowedSet.Contains($key)) {
            $result[$key] = $line.Substring($eqIdx + 1).Trim()
        }
    }
    return $result
}

function Assert-LocalConfigFiles {
    $envFile = Join-Path $BackendDir '.env'
    $localPropsFile = Join-Path $BackendDir 'application-local.properties'

    if (-not (Test-Path -LiteralPath $envFile)) {
        throw "Missing '$envFile'. Local Backend requires backend/.env."
    }
    if (-not (Test-Path -LiteralPath $localPropsFile)) {
        throw "Missing '$localPropsFile'. Local Backend requires backend/application-local.properties."
    }

    $envSafe = Read-NonSecretProperties -FilePath $envFile -AllowedKeys @(
        'SERVER_PORT',
        'MAIL_PROVIDER',
        'MONEYLENS_EMAIL_PROVIDER',
        'MONEYLENS_SMTP_HOST',
        'MONEYLENS_SMTP_PORT',
        'MONEYLENS_SMTP_AUTH',
        'MONEYLENS_SMTP_STARTTLS',
        'MONEYLENS_SMTP_SSL',
        'MONEYLENS_REGISTRATION_MODE',
        'MONEYLENS_REQUIRE_VERIFIED_REGISTRATION'
    )
    $localSafe = Read-NonSecretProperties -FilePath $localPropsFile -AllowedKeys @(
        'server.port',
        'moneylens.email.provider',
        'moneylens.auth.registration.mode',
        'moneylens.auth.otp.require-verified-registration'
    )

    if ($envSafe.ContainsKey('SERVER_PORT') -and $envSafe['SERVER_PORT'] -ne "$FixedLocalPort") {
        throw "Local launch stopped: backend/.env sets SERVER_PORT=$($envSafe['SERVER_PORT']) (expected $FixedLocalPort)."
    }
    if ($localSafe.ContainsKey('server.port') -and $localSafe['server.port'] -ne "$FixedLocalPort") {
        throw "Local launch stopped: backend/application-local.properties sets server.port=$($localSafe['server.port']) (expected $FixedLocalPort)."
    }

    $procMailProvider = [Environment]::GetEnvironmentVariable('MAIL_PROVIDER', 'Process')
    $procMoneyLensProvider = [Environment]::GetEnvironmentVariable('MONEYLENS_EMAIL_PROVIDER', 'Process')
    $envMailProvider = if ($envSafe.ContainsKey('MAIL_PROVIDER')) { $envSafe['MAIL_PROVIDER'] } elseif ($envSafe.ContainsKey('MONEYLENS_EMAIL_PROVIDER')) { $envSafe['MONEYLENS_EMAIL_PROVIDER'] } else { $null }
    $effectiveProvider = if (-not [string]::IsNullOrWhiteSpace($procMailProvider)) {
        $procMailProvider
    } elseif (-not [string]::IsNullOrWhiteSpace($procMoneyLensProvider)) {
        $procMoneyLensProvider
    } elseif (-not [string]::IsNullOrWhiteSpace($envMailProvider)) {
        $envMailProvider
    } else {
        'disabled'
    }

    if ($effectiveProvider.Trim().ToLowerInvariant() -eq 'qa-in-memory') {
        throw 'Local launch stopped: email provider is set to qa-in-memory. Local Backend must not use QA in-memory mail.'
    }
    if ($localSafe.ContainsKey('moneylens.email.provider') -and $localSafe['moneylens.email.provider'].Trim().ToLowerInvariant() -eq 'qa-in-memory') {
        throw 'Local launch stopped: application-local.properties forces qa-in-memory.'
    }
    if ($effectiveProvider.Trim().ToLowerInvariant() -ne 'smtp') {
        throw "Local launch stopped: MAIL_PROVIDER is '$effectiveProvider' (expected 'smtp' for real Gmail OTP)."
    }

    $smtpHost = if ($envSafe.ContainsKey('MONEYLENS_SMTP_HOST')) { $envSafe['MONEYLENS_SMTP_HOST'] } else { 'smtp.gmail.com' }
    $smtpPort = if ($envSafe.ContainsKey('MONEYLENS_SMTP_PORT')) { $envSafe['MONEYLENS_SMTP_PORT'] } else { '587' }
    $smtpAuth = if ($envSafe.ContainsKey('MONEYLENS_SMTP_AUTH')) { $envSafe['MONEYLENS_SMTP_AUTH'] } else { 'true' }
    $smtpStartTls = if ($envSafe.ContainsKey('MONEYLENS_SMTP_STARTTLS')) { $envSafe['MONEYLENS_SMTP_STARTTLS'] } else { 'true' }
    $smtpSsl = if ($envSafe.ContainsKey('MONEYLENS_SMTP_SSL')) { $envSafe['MONEYLENS_SMTP_SSL'] } else { 'false' }

    Write-Info 'Config check: backend/.env=OK, backend/application-local.properties=OK'
    Write-Info "Email provider check: provider=$effectiveProvider, host=$smtpHost, port=$smtpPort, auth=$smtpAuth, starttls=$smtpStartTls, ssl=$smtpSsl"
}

function Assert-MariaDbLocalReady {
    $services = @()
    try {
        $services = @(Get-Service -ErrorAction SilentlyContinue | Where-Object { $_.Name -match 'mysql|maria' -or $_.DisplayName -match 'mysql|maria' })
    } catch {
        $services = @()
    }
    if ($services.Count -gt 0) {
        $svcSummary = ($services | ForEach-Object { "$($_.Name)=$($_.Status)" }) -join ', '
        Write-Info "Windows DB services: $svcSummary"
    } else {
        Write-Info 'Windows DB services: none registered (expected for XAMPP standalone MariaDB).'
    }

    $pids3306 = Get-ListeningPids -TargetPort 3306
    if ($pids3306.Count -eq 0) {
        throw 'MariaDB port 3306 is NOT listening. Start MariaDB/XAMPP MySQL on port 3306 and retry.'
    }

    $ownerPid = $pids3306[0]
    $proc = Get-Process -Id $ownerPid -ErrorAction SilentlyContinue
    $procName = if ($proc) { $proc.ProcessName } else { 'unknown' }
    $exePath = $null
    try {
        if ($proc -and $proc.Path) {
            $exePath = $proc.Path
        } else {
            $wmi = Get-CimInstance Win32_Process -Filter "ProcessId = $ownerPid" -ErrorAction SilentlyContinue
            if ($wmi) { $exePath = $wmi.ExecutablePath }
        }
    } catch {
        $exePath = $null
    }

    $dbDirVerified = $false
    if (-not [string]::IsNullOrWhiteSpace($exePath)) {
        $mysqlRoot = Split-Path -Parent (Split-Path -Parent $exePath)
        $dataDir = Join-Path $mysqlRoot 'data'
        if (Test-Path -LiteralPath $dataDir) {
            $dbDir = Join-Path $dataDir 'moneylens_db'
            if (-not (Test-Path -LiteralPath $dbDir)) {
                throw "MariaDB data directory '$dataDir' does not contain 'moneylens_db'."
            }
            $dbDirVerified = $true
        }
    }

    $dbNote = if ($dbDirVerified) { "database 'moneylens_db' verified on disk" } else { "database target 'moneylens_db'" }
    Write-Info "MariaDB Local check: PASS (port 3306 LISTENING, PID=$ownerPid, process=$procName, $dbNote)."
}

function Set-SecretFromHiddenPrompt([string]$Name) {
    if ([Console]::IsInputRedirected) {
        throw "$Name is required in Process environment, and terminal stdin is non-interactive (cannot prompt safely)."
    }
    $secure = Read-Host "Enter $Name (hidden)" -AsSecureString
    $pointer = [IntPtr]::Zero
    try {
        $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
        $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
        if (Test-IsMissingOrPlaceholder $plain) {
            $plain = $null
            throw "$Name cannot be empty or a placeholder."
        }
        [Environment]::SetEnvironmentVariable($Name, $plain, 'Process')
        $plain = $null
        if (-not $scriptPopulatedSecrets.Contains($Name)) {
            $scriptPopulatedSecrets.Add($Name)
        }
    } finally {
        if ($pointer -ne [IntPtr]::Zero) {
            [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
        }
        if ($secure) {
            $secure.Dispose()
        }
    }
}

try {
    # 1. Block dangerous overrides
    $overrides = @(
        'SERVER_PORT',
        'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME', 'SPRING_DATASOURCE_PASSWORD',
        'SPRING_DATASOURCE_HIKARI_PASSWORD', 'SPRING_DATASOURCE_HIKARI_USERNAME',
        'SPRING_DATASOURCE_HIKARI_JDBC_URL',
        'SPRING_APPLICATION_JSON', 'SPRING_CONFIG_LOCATION', 'SPRING_CONFIG_ADDITIONAL_LOCATION',
        'SPRING_CONFIG_NAME', 'SPRING_PROFILES_ACTIVE',
        'JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', '_JAVA_OPTIONS', 'MAVEN_OPTS', 'MAVEN_ARGS'
    )
    foreach ($name in $overrides) {
        if ([Environment]::GetEnvironmentVariable($name, 'Process')) {
            throw "Local launch stopped: $name is set in Process environment. Review this override before launching (value hidden)."
        }
    }

    # 2. Detect JDK 21
    $jdk21Home = Find-Jdk21Home
    if (-not $jdk21Home) {
        throw 'JDK 21 was not found. Install JDK 21 (or configure Gradle/Adoptium JDK 21) and retry.'
    }
    $javaExe = Join-Path $jdk21Home 'bin\java.exe'
    $env:JAVA_HOME = $jdk21Home
    $env:PATH = "$(Join-Path $jdk21Home 'bin');$env:PATH"
    Write-Info "JDK 21 detected: $jdk21Home"

    # 3. Pre-flight Local config, MariaDB 3306, and port 8081 checks (before prompting secrets)
    if (-not $Test) {
        Assert-LocalConfigFiles
        Assert-MariaDbLocalReady
        Assert-PortFreeOrFail -TargetPort $FixedLocalPort
        Write-Info "Port $FixedLocalPort availability check: PASS (free; single development backend target; Emulator URL: http://10.0.2.2:$FixedLocalPort/)."
    }

    # 4. Resolve required runtime secrets without logging or writing to disk
    foreach ($name in @('MONEYLENS_DB_PASSWORD', 'MONEYLENS_JWT_SECRET')) {
        if ($PromptSecrets) {
            Set-SecretFromHiddenPrompt -Name $name
            continue
        }

        $procVal = [Environment]::GetEnvironmentVariable($name, 'Process')
        if (-not (Test-IsMissingOrPlaceholder $procVal)) {
            $procVal = $null
            continue
        }

        $userVal = [Environment]::GetEnvironmentVariable($name, 'User')
        if (-not (Test-IsMissingOrPlaceholder $userVal)) {
            [Environment]::SetEnvironmentVariable($name, $userVal, 'Process')
            $userVal = $null
            if (-not $scriptPopulatedSecrets.Contains($name)) {
                $scriptPopulatedSecrets.Add($name)
            }
            Write-Info "$name loaded from Windows User environment for this launcher session (will be cleared on exit)."
            continue
        }
        $userVal = $null

        Write-Info "$name was not found in Process/User environment (or only placeholder exists in .env)."
        Set-SecretFromHiddenPrompt -Name $name
    }

    # Validate JWT secret length without printing it
    $jwtBytes = $null
    try {
        $jwtBytes = [Convert]::FromBase64String($env:MONEYLENS_JWT_SECRET)
        if ($jwtBytes.Length -lt 32) { throw 'short' }
    } catch {
        throw 'MONEYLENS_JWT_SECRET must be Base64 encoding at least 32 bytes (value hidden).'
    } finally {
        if ($jwtBytes) { [Array]::Clear($jwtBytes, 0, $jwtBytes.Length) }
    }

    $mvnwCmd = Join-Path $BackendDir 'mvnw.cmd'
    if (-not (Test-Path -LiteralPath $mvnwCmd)) {
        throw "Maven wrapper not found at '$mvnwCmd'."
    }

    Push-Location $BackendDir
    $locationPushed = $true

    if ($Test) {
        & $mvnwCmd -B test
        if ($LASTEXITCODE -ne 0) {
            throw "MoneyLens test command failed with exit code $LASTEXITCODE."
        }
        exit 0
    }

    if ($Jar) {
        Write-Info 'Building executable JAR...'
        & $mvnwCmd -o -B '-DskipTests' package
        if ($LASTEXITCODE -ne 0) {
            throw "Package failed with exit code $LASTEXITCODE."
        }
        Assert-PortFreeOrFail -TargetPort $FixedLocalPort
        Write-Info "Starting Local Backend JAR on port $FixedLocalPort (Ctrl+C or .\stop-local.ps1 to terminate)..."
        & $javaExe -jar .\target\moneylens-backend-0.0.1-SNAPSHOT.jar "--server.port=$FixedLocalPort"
        if ($LASTEXITCODE -ne 0) {
            throw "Local Backend JAR exited with code $LASTEXITCODE."
        }
        exit 0
    }

    if (-not $SkipCompile) {
        Write-Info 'Compiling Local Backend main sources (mvn -o -B compile)...'
        & $mvnwCmd -o -B compile
        if ($LASTEXITCODE -ne 0) {
            throw "Maven compile failed with exit code $LASTEXITCODE."
        }
    } else {
        Write-Info 'Skipping Maven compile (-SkipCompile specified).'
    }

    $cpFile = Join-Path $BackendDir 'target\local-cp.txt'
    Write-Info 'Building runtime classpath (excluding test-classes and QA runners)...'
    & $mvnwCmd -o -B -q dependency:build-classpath '-Dmdep.outputFile=target\local-cp.txt' -DincludeScope=runtime
    if ($LASTEXITCODE -ne 0) {
        throw "Maven dependency:build-classpath failed with exit code $LASTEXITCODE."
    }

    $mainClassesDir = Join-Path $BackendDir 'target\classes'
    if (-not (Test-Path -LiteralPath $mainClassesDir) -or -not (Test-Path -LiteralPath $cpFile)) {
        throw 'Required build outputs (target\classes or target\local-cp.txt) are missing.'
    }

    $depsClasspath = (Get-Content -LiteralPath $cpFile -Raw).Trim()
    if ([string]::IsNullOrWhiteSpace($depsClasspath)) {
        throw "Generated classpath file '$cpFile' is empty."
    }

    $fullClasspath = "$mainClassesDir;$depsClasspath"
    if ($fullClasspath -match 'test-classes') {
        throw 'Safety check failed: test-classes must not be on Local Backend runtime classpath.'
    }

    Assert-PortFreeOrFail -TargetPort $FixedLocalPort

    Write-Info "Starting MoneylensBackendApplication on fixed port $FixedLocalPort (Spring Boot imports .env + application-local.properties)..."
    Write-Info "Press Ctrl+C, click Stop in Android Studio, or run .\stop-local.ps1 to stop cleanly and clear launcher secrets."
    & $javaExe -cp $fullClasspath com.moneylens.backend.MoneylensBackendApplication "--server.port=$FixedLocalPort"
    $javaExit = $LASTEXITCODE
    if ($javaExit -ne 0) {
        throw "MoneylensBackendApplication exited with code $javaExit."
    }
    Write-Info 'MoneylensBackendApplication stopped cleanly.'
}
finally {
    if ($locationPushed) {
        Pop-Location
    }
    foreach ($secretName in $scriptPopulatedSecrets) {
        [Environment]::SetEnvironmentVariable($secretName, $null, 'Process')
    }
    if ($scriptPopulatedSecrets.Count -gt 0) {
        Write-Info "Cleared $($scriptPopulatedSecrets.Count) launcher secret variable(s) from Process environment."
    }
    [Environment]::SetEnvironmentVariable('JAVA_HOME', $previousJavaHome, 'Process')
    $env:PATH = $previousPath
}
