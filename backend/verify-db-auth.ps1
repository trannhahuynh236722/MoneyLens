# Independent read-only MariaDB CLI + JDBC credential check for moneylens_app@127.0.0.1:3306/moneylens_db.
# Prompts for password via hidden input, never passes secrets on command line, continues to JDBC even if CLI fails, and clears env vars on exit.
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'

$BackendDir = $PSScriptRoot
$jdbcUrl = 'jdbc:mariadb://127.0.0.1:3306/moneylens_db'
$dbUser = 'moneylens_app'
$mysqlExe = 'C:\xampp-new2\mysql\bin\mysql.exe'

function Find-Jdk21JavaExe {
    $candidates = New-Object System.Collections.Generic.List[string]
    if ($env:JAVA_HOME) { $candidates.Add((Join-Path $env:JAVA_HOME 'bin\java.exe')) }
    if ($env:USERPROFILE) {
        $gradleJdks = Join-Path $env:USERPROFILE '.gradle\jdks'
        if (Test-Path -LiteralPath $gradleJdks) {
            Get-ChildItem -LiteralPath $gradleJdks -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match '21' } |
                ForEach-Object { $candidates.Add((Join-Path $_.FullName 'bin\java.exe')) }
        }
    }
    $pathJava = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($pathJava -and $pathJava.Source) { $candidates.Add($pathJava.Source) }
    foreach ($c in $candidates) {
        if (Test-Path -LiteralPath $c) { return $c }
    }
    throw 'java.exe not found.'
}

function Invoke-NativeProcessCaptured {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [Parameter(Mandatory = $true)][string[]]$ArgumentList
    )
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $FilePath
    $psi.UseShellExecute = $false
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true

    # Quote arguments safely for ProcessStartInfo.Arguments (compatible with Windows PowerShell 5.1)
    $quotedArgs = foreach ($arg in $ArgumentList) {
        if ($arg -match '[\s"]') {
            '"' + ($arg -replace '(\\*)"', '$1$1\"' -replace '(\\+)$', '$1$1') + '"'
        } else {
            $arg
        }
    }
    $psi.Arguments = ($quotedArgs -join ' ')

    $proc = New-Object System.Diagnostics.Process
    $proc.StartInfo = $psi
    [void]$proc.Start()
    $stdoutTask = $proc.StandardOutput.ReadToEndAsync()
    $stderrTask = $proc.StandardError.ReadToEndAsync()
    $proc.WaitForExit()

    return [pscustomobject]@{
        ExitCode = $proc.ExitCode
        StdOut   = $stdoutTask.GetAwaiter().GetResult()
        StdErr   = $stderrTask.GetAwaiter().GetResult()
    }
}

if ([Console]::IsInputRedirected) {
    throw 'Terminal stdin is non-interactive. Run .\verify-db-auth.ps1 in an interactive terminal to enter the password hidden.'
}

$secure = Read-Host "Enter password for $dbUser (hidden)" -AsSecureString
$pointer = [IntPtr]::Zero
$plain = $null
$tempJava = $null

$cliStatus = 'SKIPPED'
$cliErrorCode = 'N/A'
$cliSqlState = 'N/A'
$cliExit = 0

$jdbcStatus = 'NOT_RUN'
$jdbcErrorCode = 'N/A'
$jdbcSqlState = 'N/A'
$jdbcExit = 1

try {
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    $plain = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    if ([string]::IsNullOrEmpty($plain)) {
        throw 'Password cannot be empty.'
    }

    Write-Host "[DB-AUTH-CHECK] Target: $jdbcUrl | User: $dbUser (password length=$($plain.Length), value hidden)"

    # 1. MariaDB CLI check (uses ProcessStartInfo so stderr does not trigger PowerShell NativeCommandError)
    if (Test-Path -LiteralPath $mysqlExe) {
        [Environment]::SetEnvironmentVariable('MYSQL_PWD', $plain, 'Process')
        try {
            $cliArgs = @(
                '--no-defaults',
                '--protocol=TCP',
                '--host=127.0.0.1',
                '--port=3306',
                "--user=$dbUser",
                '--database=moneylens_db',
                '--batch',
                '--execute=SELECT DATABASE() AS db_name, CURRENT_USER() AS current_account;'
            )
            $cliRes = Invoke-NativeProcessCaptured -FilePath $mysqlExe -ArgumentList $cliArgs
            $cliExit = $cliRes.ExitCode
            $combinedCli = (($cliRes.StdOut, $cliRes.StdErr) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }) -join "`n"

            if ($cliExit -eq 0) {
                $cliStatus = 'PASS'
                $cliErrorCode = '0'
                $cliSqlState = '00000'
                Write-Host '[DB-AUTH-CHECK][CLI] PASS:'
                foreach ($line in ($combinedCli -split "`r?`n")) {
                    if (-not [string]::IsNullOrWhiteSpace($line)) {
                        Write-Host "  $line"
                    }
                }
            } else {
                $cliStatus = 'FAILED'
                if ($combinedCli -match 'ERROR\s+(\d+)\s+\(([0-9A-Za-z]+)\)') {
                    $cliErrorCode = $Matches[1]
                    $cliSqlState = $Matches[2]
                } else {
                    $cliErrorCode = "exit_$cliExit"
                    $cliSqlState = 'UNKNOWN'
                }
                Write-Host "[DB-AUTH-CHECK][CLI] FAILED | errorCode=$cliErrorCode | SQLState=$cliSqlState | exitCode=$cliExit"
                foreach ($line in ($combinedCli -split "`r?`n")) {
                    if (-not [string]::IsNullOrWhiteSpace($line)) {
                        Write-Host "  $line"
                    }
                }
            }
        } finally {
            [Environment]::SetEnvironmentVariable('MYSQL_PWD', $null, 'Process')
        }
    } else {
        Write-Warning "[DB-AUTH-CHECK][CLI] Skipped: '$mysqlExe' not found."
    }

    # 2. Standalone MariaDB JDBC check (always runs regardless of CLI outcome)
    $cpFile = Join-Path $BackendDir 'target\local-cp.txt'
    if (-not (Test-Path -LiteralPath $cpFile)) {
        throw "Missing '$cpFile'. Run .\mvnw.cmd -o -B dependency:build-classpath -Dmdep.outputFile=target\local-cp.txt -DincludeScope=runtime first."
    }
    $cp = (Get-Content -LiteralPath $cpFile -Raw).Trim()
    $javaExe = Find-Jdk21JavaExe

    $tempJava = Join-Path ([System.IO.Path]::GetTempPath()) ("DbAuthProbe_" + [guid]::NewGuid().ToString('N') + '.java')
    $javaSource = @'
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class DbAuthProbe {
    public static void main(String[] args) {
        String url = "jdbc:mariadb://127.0.0.1:3306/moneylens_db";
        String user = "moneylens_app";
        String password = System.getenv("MONEYLENS_DB_PASSWORD_PROBE");
        if (password == null || password.isEmpty()) {
            System.out.println("JDBC_AUTH=FAILED | errorCode=-1 | SQLState=ENV_MISSING | exception=IllegalStateException");
            System.exit(2);
        }
        try (Connection conn = DriverManager.getConnection(url, user, password);
             Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT DATABASE(), CURRENT_USER()")) {
            if (rs.next()) {
                System.out.println("JDBC_AUTH=PASS | DATABASE=" + rs.getString(1) + " | CURRENT_USER=" + rs.getString(2));
            }
            System.exit(0);
        } catch (SQLException ex) {
            System.out.println("JDBC_AUTH=FAILED | errorCode=" + ex.getErrorCode()
                    + " | SQLState=" + ex.getSQLState()
                    + " | exception=" + ex.getClass().getSimpleName());
            System.exit(1);
        }
    }
}
'@
    [System.IO.File]::WriteAllText($tempJava, $javaSource, [System.Text.UTF8Encoding]::new($false))
    [Environment]::SetEnvironmentVariable('MONEYLENS_DB_PASSWORD_PROBE', $plain, 'Process')
    try {
        $jdbcRes = Invoke-NativeProcessCaptured -FilePath $javaExe -ArgumentList @('-cp', $cp, $tempJava)
        $jdbcExit = $jdbcRes.ExitCode
        $combinedJdbc = (($jdbcRes.StdOut, $jdbcRes.StdErr) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }) -join "`n"

        if ($jdbcExit -eq 0) {
            $jdbcStatus = 'PASS'
            $jdbcErrorCode = '0'
            $jdbcSqlState = '00000'
        } else {
            $jdbcStatus = 'FAILED'
            if ($combinedJdbc -match 'errorCode=([^\s|]+)') { $jdbcErrorCode = $Matches[1] }
            if ($combinedJdbc -match 'SQLState=([^\s|]+)') { $jdbcSqlState = $Matches[1] }
        }

        foreach ($line in ($combinedJdbc -split "`r?`n")) {
            if (-not [string]::IsNullOrWhiteSpace($line)) {
                Write-Host "[DB-AUTH-CHECK][JDBC] $line"
            }
        }
    } finally {
        [Environment]::SetEnvironmentVariable('MONEYLENS_DB_PASSWORD_PROBE', $null, 'Process')
    }

    Write-Host "[DB-AUTH-CHECK][SUMMARY] CLI=$cliStatus (errorCode=$cliErrorCode, SQLState=$cliSqlState) | JDBC=$jdbcStatus (errorCode=$jdbcErrorCode, SQLState=$jdbcSqlState)"
    if ($cliExit -ne 0 -or $jdbcExit -ne 0) {
        exit 1
    }
}
finally {
    $plain = $null
    [Environment]::SetEnvironmentVariable('MYSQL_PWD', $null, 'Process')
    [Environment]::SetEnvironmentVariable('MONEYLENS_DB_PASSWORD_PROBE', $null, 'Process')
    if ($pointer -ne [IntPtr]::Zero) {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    }
    if ($secure) {
        $secure.Dispose()
    }
    if ($tempJava -and (Test-Path -LiteralPath $tempJava)) {
        Remove-Item -LiteralPath $tempJava -Force -ErrorAction SilentlyContinue
    }
}
