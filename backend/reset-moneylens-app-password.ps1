# Interactive-only, verified-backup-gated password recovery helper for:
#   - 'moneylens_app'@'localhost'
#   - 'moneylens_app'@'127.0.0.1'
# Uses JDBC PreparedStatement (useServerPrepStmts=false) so passwords are never placed in SQL strings, temp files, or CLI arguments.
[CmdletBinding()]
param(
    [string]$ReceiptPath
)

$ErrorActionPreference = 'Stop'

$BackendDir = $PSScriptRoot
$BackupRoot = 'D:\MoneyLens-private-backups'
$ExpectedMysqlExe = 'C:\xampp-new2\mysql\bin\mysql.exe'
$ExpectedMysqldExe = 'C:\xampp-new2\mysql\bin\mysqld.exe'
$TargetPort = 3306
$TargetDatabase = 'moneylens_db'
$TargetAppUser = 'moneylens_app'
$AdminUser = 'root'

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
    throw 'JDK 21 java.exe not found. Set JAVA_HOME or install JDK 21.'
}

function Find-MariaDbJdbcClasspath {
    $cpFile = Join-Path $BackendDir 'target\local-cp.txt'
    if (Test-Path -LiteralPath $cpFile) {
        $cpRaw = (Get-Content -LiteralPath $cpFile -Raw).Trim()
        if (-not [string]::IsNullOrWhiteSpace($cpRaw)) {
            return $cpRaw
        }
    }
    if ($env:USERPROFILE) {
        $m2MariaDir = Join-Path $env:USERPROFILE '.m2\repository\org\mariadb\jdbc\mariadb-java-client'
        if (Test-Path -LiteralPath $m2MariaDir) {
            $jar = Get-ChildItem -LiteralPath $m2MariaDir -Recurse -Filter 'mariadb-java-client-*.jar' -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -notmatch 'sources|javadoc' } |
                Sort-Object Name -Descending |
                Select-Object -First 1
            if ($jar) { return $jar.FullName }
        }
    }
    throw "MariaDB JDBC driver classpath not found. Run '.\mvnw.cmd -o -B dependency:build-classpath -Dmdep.outputFile=target\local-cp.txt -DincludeScope=runtime' in '$BackendDir'."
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

function Resolve-VerifiedBackupReceipt {
    param([string]$ExplicitPath)

    $candidatePath = $ExplicitPath
    if ([string]::IsNullOrWhiteSpace($candidatePath)) {
        if (-not (Test-Path -LiteralPath $BackupRoot)) {
            throw "Backup root '$BackupRoot' does not exist. Create and verify a backup before resetting passwords."
        }
        $latest = Get-ChildItem -LiteralPath $BackupRoot -Directory -Filter 'moneylens-backup-*' -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending |
            ForEach-Object {
                $r = Join-Path $_.FullName 'restore-verification.receipt.json'
                if (Test-Path -LiteralPath $r) { Get-Item -LiteralPath $r }
            } |
            Select-Object -First 1
        if (-not $latest) {
            throw "No verified restore receipt (restore-verification.receipt.json) found under '$BackupRoot'."
        }
        $candidatePath = $latest.FullName
    }

    if (-not (Test-Path -LiteralPath $candidatePath)) {
        throw "Backup verification receipt not found: '$candidatePath'"
    }

    $receipt = (Get-Content -LiteralPath $candidatePath -Raw) | ConvertFrom-Json
    if ($receipt.restoreVerified -ne $true -or $receipt.schemaAndCountsMatch -ne $true) {
        throw "Backup verification receipt '$candidatePath' is not marked verified (restoreVerified=$($receipt.restoreVerified), schemaAndCountsMatch=$($receipt.schemaAndCountsMatch))."
    }
    if ($receipt.sourceDatabase -ne $TargetDatabase) {
        throw "Backup receipt database mismatch: expected '$TargetDatabase', found '$($receipt.sourceDatabase)'."
    }
    if ([int]$receipt.ddlMismatches -ne 0 -or [int]$receipt.tablesMatched -le 0) {
        throw "Backup receipt indicates invalid verification counts (tablesMatched=$($receipt.tablesMatched), ddlMismatches=$($receipt.ddlMismatches))."
    }

    $sqlPath = Join-Path $receipt.backupDirectory $receipt.sqlFile
    if (-not (Test-Path -LiteralPath $sqlPath)) {
        throw "Referenced backup SQL file does not exist: '$sqlPath'"
    }
    $sqlItem = Get-Item -LiteralPath $sqlPath
    if ($sqlItem.Length -le 0) {
        throw "Referenced backup SQL file is empty: '$sqlPath'"
    }
    $actualSha = (Get-FileHash -LiteralPath $sqlPath -Algorithm SHA256).Hash
    if (-not [string]::Equals($actualSha, [string]$receipt.sqlSha256, [System.StringComparison]::OrdinalIgnoreCase)) {
        throw "Backup SQL SHA-256 mismatch for '$sqlPath'. Expected '$($receipt.sqlSha256)', actual '$actualSha'."
    }

    return [pscustomobject]@{
        ReceiptPath = $candidatePath
        Receipt     = $receipt
        SqlPath     = $sqlPath
        SqlSha256   = $actualSha
    }
}

function Test-PasswordPolicy {
    param([string]$Password)

    if ([string]::IsNullOrEmpty($Password)) {
        return 'Password cannot be empty.'
    }
    if ($Password.Trim().Length -ne $Password.Length) {
        return 'Password must not contain leading or trailing whitespace.'
    }
    if ($Password.Length -lt 12) {
        return 'Password must be at least 12 characters long.'
    }
    if ($Password -match '(?i)^(replace_with_|changeme|password|your_password|placeholder|moneylens$)') {
        return 'Password matches a forbidden placeholder or trivial value.'
    }

    $classes = 0
    if ($Password -cmatch '[A-Z]') { $classes++ }
    if ($Password -cmatch '[a-z]') { $classes++ }
    if ($Password -match '[0-9]') { $classes++ }
    if ($Password -match '[^A-Za-z0-9]') { $classes++ }
    if ($classes -lt 3) {
        return 'Password must include characters from at least 3 of: uppercase, lowercase, digits, symbols.'
    }
    return $null
}

function ConvertFrom-SecureStringBstr {
    param([Parameter(Mandatory = $true)][System.Security.SecureString]$Secure)
    $ptr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($Secure)
    $val = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($ptr)
    return [pscustomobject]@{
        Pointer = $ptr
        Value   = $val
    }
}

function Parse-HelperOutput {
    param([string]$Text)

    $info = @{}
    $tables = New-Object 'System.Collections.Generic.SortedDictionary[string,long]'
    $grants = @{
        'localhost' = New-Object System.Collections.Generic.List[string]
        '127.0.0.1' = New-Object System.Collections.Generic.List[string]
    }
    $meta = New-Object System.Collections.Generic.List[string]
    $postJdbcAuth = New-Object System.Collections.Generic.List[string]
    $rawLines = New-Object System.Collections.Generic.List[string]

    foreach ($line in ($Text -split "`r?`n")) {
        if ([string]::IsNullOrWhiteSpace($line)) { continue }
        $rawLines.Add($line)
        if ($line.StartsWith('INFO|')) {
            $parts = $line.Split('|', 3)
            if ($parts.Length -eq 3) { $info[$parts[1]] = $parts[2] }
        } elseif ($line.StartsWith('TABLE_COUNT|')) {
            $parts = $line.Split('|', 3)
            if ($parts.Length -eq 3) { $tables[$parts[1]] = [long]$parts[2] }
        } elseif ($line.StartsWith('GRANT|')) {
            $parts = $line.Split('|', 3)
            if ($parts.Length -eq 3 -and $grants.ContainsKey($parts[1])) {
                $grants[$parts[1]].Add($parts[2])
            }
        } elseif ($line.StartsWith('POST_JDBC_AUTH|')) {
            $postJdbcAuth.Add($line)
        } elseif ($line.StartsWith('ACCOUNT_META|') -or $line.StartsWith('HASHES_MATCH|')) {
            $meta.Add($line)
        }
    }

    return [pscustomobject]@{
        Info         = $info
        Tables       = $tables
        Grants       = $grants
        Meta         = $meta
        PostJdbcAuth = $postJdbcAuth
        RawLines     = $rawLines
    }
}

function Assert-PostJdbcAuthEvidence {
    param([Parameter(Mandatory = $true)]$ParsedOutput)

    if ($null -eq $ParsedOutput.PostJdbcAuth -or $ParsedOutput.PostJdbcAuth.Count -ne 1) {
        $count = if ($null -eq $ParsedOutput.PostJdbcAuth) { 0 } else { $ParsedOutput.PostJdbcAuth.Count }
        throw "Mandatory JDBC authentication verification failed: expected exactly 1 POST_JDBC_AUTH|PASS result, observed $count."
    }

    $line = $ParsedOutput.PostJdbcAuth[0]
    $expectedPattern = '^POST_JDBC_AUTH\|PASS\|DATABASE=moneylens_db\|CURRENT_USER=(moneylens_app@localhost|moneylens_app@127\.0\.0\.1)$'
    if ($line -cnotmatch $expectedPattern) {
        throw "Mandatory JDBC authentication verification failed or returned invalid evidence: '$line'"
    }
    return $line
}

# 1. Strict interactive guard
if ([Console]::IsInputRedirected) {
    throw 'Non-interactive stdin detected. Run .\reset-moneylens-app-password.ps1 directly in an interactive PowerShell terminal.'
}

$tempJava = $null
$newSecure = $null
$confirmSecure = $null
$adminSecure = $null
$newPtr = [IntPtr]::Zero
$confirmPtr = [IntPtr]::Zero
$adminPtr = [IntPtr]::Zero
$newPlain = $null
$confirmPlain = $null
$adminPlain = $null

try {
    Write-Host '=== MoneyLens MariaDB Application Password Recovery (Authorized 2-Account Reset) ==='

    # 2. Verify XAMPP MariaDB listener on 127.0.0.1:3306
    if (-not (Test-Path -LiteralPath $ExpectedMysqlExe)) {
        throw "Expected MariaDB client not found at '$ExpectedMysqlExe'."
    }
    if (-not (Test-Path -LiteralPath $ExpectedMysqldExe)) {
        throw "Expected MariaDB server not found at '$ExpectedMysqldExe'."
    }
    $listeners = Get-NetTCPConnection -LocalPort $TargetPort -State Listen -ErrorAction SilentlyContinue |
        Where-Object { $_.LocalAddress -eq '127.0.0.1' -or $_.LocalAddress -eq '0.0.0.0' -or $_.LocalAddress -eq '::' }
    if (-not $listeners) {
        throw "No MariaDB listener detected on port $TargetPort. Start XAMPP MariaDB first."
    }
    $listenerProc = $listeners | Select-Object -First 1 | ForEach-Object { Get-Process -Id $_.OwningProcess -ErrorAction SilentlyContinue }
    if (-not $listenerProc -or -not [string]::Equals($listenerProc.Path, $ExpectedMysqldExe, [System.StringComparison]::OrdinalIgnoreCase)) {
        $actualPath = if ($listenerProc) { $listenerProc.Path } else { 'UNKNOWN' }
        throw "Port $TargetPort listener mismatch. Expected '$ExpectedMysqldExe', found '$actualPath'."
    }
    Write-Host "[PREFLIGHT] MariaDB listener verified: $($listenerProc.Path) (PID=$($listenerProc.Id), port=$TargetPort)"

    # 3. Verify Phase A backup receipt & SHA-256 checksum
    $verifiedBackup = Resolve-VerifiedBackupReceipt -ExplicitPath $ReceiptPath
    Write-Host "[PREFLIGHT] Verified backup receipt: $($verifiedBackup.ReceiptPath)"
    Write-Host "[PREFLIGHT] Backup SQL SHA-256 verified: $($verifiedBackup.SqlSha256) ($($verifiedBackup.Receipt.tablesMatched) tables)"

    # 4. Locate JDK 21 & MariaDB JDBC driver
    $javaExe = Find-Jdk21JavaExe
    $cp = Find-MariaDbJdbcClasspath
    Write-Host "[PREFLIGHT] JDK 21: $javaExe"

    # 5. Write single-file Java JDBC helper (never contains passwords or secrets)
    $tempJava = Join-Path ([System.IO.Path]::GetTempPath()) ("MoneyLensAppPwdHelper_" + [guid]::NewGuid().ToString('N') + '.java')
    $javaSource = @'
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public class MoneyLensAppPwdHelper {
    private static final String ADMIN_URL = "jdbc:mariadb://127.0.0.1:3306/mysql?useServerPrepStmts=false";
    private static final String APP_URL = "jdbc:mariadb://127.0.0.1:3306/moneylens_db";
    private static final String ADMIN_USER = "root";
    private static final String APP_USER = "moneylens_app";
    private static final String TARGET_DB = "moneylens_db";
    private static final Pattern SAFE_IDENT = Pattern.compile("^[A-Za-z0-9_]+$");
    private static final Pattern REDACT_BY_PWD = Pattern.compile("IDENTIFIED BY PASSWORD '[^']*'");
    private static final Pattern REDACT_VIA_USING = Pattern.compile("IDENTIFIED VIA [^\\s]+ USING '[^']*'");

    public static void main(String[] args) {
        if (args.length != 1 || (!"preflight".equals(args[0]) && !"apply".equals(args[0]))) {
            System.out.println("ERROR|INVALID_ARGS");
            System.exit(4);
        }
        String mode = args[0];
        String adminPwd = System.getenv("MONEYLENS_ADMIN_DB_PASSWORD_RESET");
        if (adminPwd == null) {
            adminPwd = "";
        }

        try (Connection conn = DriverManager.getConnection(ADMIN_URL, ADMIN_USER, adminPwd)) {
            verifyServerAndAccounts(conn);
            if ("preflight".equals(mode)) {
                emitGrantsAndTableCounts(conn);
                System.exit(0);
            } else {
                String newPwd = System.getenv("MONEYLENS_NEW_DB_PASSWORD_RESET");
                if (newPwd == null || newPwd.isEmpty()) {
                    System.out.println("APPLY_FAIL|stage=env|partial=false|errorCode=-1|SQLState=ENV_MISSING");
                    System.exit(5);
                }

                boolean localhostUpdated = false;
                try (PreparedStatement ps = conn.prepareStatement(
                        "ALTER USER 'moneylens_app'@'localhost' IDENTIFIED VIA mysql_native_password USING PASSWORD(?)")) {
                    ps.setString(1, newPwd);
                    ps.execute();
                    localhostUpdated = true;
                } catch (SQLException ex) {
                    System.out.println("APPLY_FAIL|stage=localhost|partial=false|errorCode="
                            + ex.getErrorCode() + "|SQLState=" + safeSqlState(ex));
                    System.exit(2);
                }

                try (PreparedStatement ps = conn.prepareStatement(
                        "ALTER USER 'moneylens_app'@'127.0.0.1' IDENTIFIED VIA mysql_native_password USING PASSWORD(?)")) {
                    ps.setString(1, newPwd);
                    ps.execute();
                } catch (SQLException ex) {
                    System.out.println("APPLY_FAIL|stage=127.0.0.1|partial=" + localhostUpdated
                            + "|errorCode=" + ex.getErrorCode() + "|SQLState=" + safeSqlState(ex));
                    System.exit(3);
                }

                emitPostAccountMetadata(conn);
                emitGrantsAndTableCounts(conn);
                verifyNewAppJdbcAuth(newPwd);
                System.exit(0);
            }
        } catch (SQLException ex) {
            if ("28000".equals(ex.getSQLState()) && ex.getErrorCode() == 1045) {
                System.out.println("ADMIN_AUTH_REQUIRED|errorCode=" + ex.getErrorCode() + "|SQLState=" + safeSqlState(ex));
                System.exit(10);
            }
            System.out.println("SQL_ERROR|errorCode=" + ex.getErrorCode() + "|SQLState=" + safeSqlState(ex)
                    + "|exception=" + ex.getClass().getSimpleName());
            System.exit(1);
        } catch (IllegalStateException ex) {
            System.out.println("PREFLIGHT_FAIL|reason=" + ex.getMessage());
            System.exit(6);
        }
    }

    private static String safeSqlState(SQLException ex) {
        return ex.getSQLState() == null ? "UNKNOWN" : ex.getSQLState();
    }

    private static void verifyServerAndAccounts(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT @@version, @@datadir")) {
                if (!rs.next()) {
                    throw new IllegalStateException("Unable to read MariaDB version/datadir.");
                }
                String version = rs.getString(1);
                String datadir = rs.getString(2);
                System.out.println("INFO|version|" + version);
                System.out.println("INFO|datadir|" + datadir);
                if (version == null || !version.startsWith("10.4.32")) {
                    throw new IllegalStateException("Unexpected MariaDB version: " + version);
                }
                String normData = datadir == null ? "" : datadir.replace('/', '\\').toLowerCase();
                if (!normData.startsWith("c:\\xampp-new2\\mysql\\data")) {
                    throw new IllegalStateException("Unexpected MariaDB datadir: " + datadir);
                }
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME = ?")) {
                ps.setString(1, TARGET_DB);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Target database missing: " + TARGET_DB);
                    }
                }
            }

            boolean hasLocalhost = false;
            boolean hasLoopback = false;
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT Host, plugin FROM mysql.user WHERE User = ? ORDER BY Host")) {
                ps.setString(1, APP_USER);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String host = rs.getString(1);
                        String plugin = rs.getString(2);
                        if ("localhost".equals(host)) {
                            if (!"mysql_native_password".equals(plugin)) {
                                throw new IllegalStateException("Unexpected plugin for localhost: " + plugin);
                            }
                            hasLocalhost = true;
                        } else if ("127.0.0.1".equals(host)) {
                            if (!"mysql_native_password".equals(plugin)) {
                                throw new IllegalStateException("Unexpected plugin for 127.0.0.1: " + plugin);
                            }
                            hasLoopback = true;
                        }
                    }
                }
            }
            if (!hasLocalhost || !hasLoopback) {
                throw new IllegalStateException("Missing target account(s): localhost=" + hasLocalhost + ", 127.0.0.1=" + hasLoopback);
            }
        }
    }

    private static void emitPostAccountMetadata(Connection conn) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT Host, User, plugin, password_expired, CHAR_LENGTH(Password) AS pwd_len, CHAR_LENGTH(authentication_string) AS auth_len "
                        + "FROM mysql.user WHERE User = ? AND Host IN ('localhost', '127.0.0.1') ORDER BY Host")) {
            ps.setString(1, APP_USER);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    System.out.println("ACCOUNT_META|host=" + rs.getString("Host")
                            + "|user=" + rs.getString("User")
                            + "|plugin=" + rs.getString("plugin")
                            + "|password_expired=" + rs.getString("password_expired")
                            + "|pwd_len=" + rs.getInt("pwd_len")
                            + "|auth_len=" + rs.getInt("auth_len"));
                }
            }
        }

        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT (MAX(CASE WHEN Host='localhost' THEN Password END) = MAX(CASE WHEN Host='127.0.0.1' THEN Password END)) AS hashes_match "
                        + "FROM mysql.user WHERE User = ?")) {
            ps.setString(1, APP_USER);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    System.out.println("HASHES_MATCH|" + rs.getInt("hashes_match"));
                }
            }
        }
    }

    private static void emitGrantsAndTableCounts(Connection conn) throws SQLException {
        emitGrantsFor(conn, "localhost");
        emitGrantsFor(conn, "127.0.0.1");

        List<String> tables = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = ? AND TABLE_TYPE = 'BASE TABLE' ORDER BY TABLE_NAME")) {
            ps.setString(1, TARGET_DB);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String table = rs.getString(1);
                    if (!SAFE_IDENT.matcher(table).matches()) {
                        throw new IllegalStateException("Unsafe table identifier: " + table);
                    }
                    tables.add(table);
                }
            }
        }

        try (Statement st = conn.createStatement()) {
            for (String table : tables) {
                try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM `" + TARGET_DB + "`.`" + table + "`")) {
                    if (rs.next()) {
                        System.out.println("TABLE_COUNT|" + table + "|" + rs.getLong(1));
                    }
                }
            }
        }
    }

    private static void emitGrantsFor(Connection conn, String host) throws SQLException {
        String sql = "SHOW GRANTS FOR '" + APP_USER + "'@'" + host + "'";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String line = rs.getString(1);
                line = REDACT_BY_PWD.matcher(line).replaceAll("IDENTIFIED BY PASSWORD '<REDACTED>'");
                line = REDACT_VIA_USING.matcher(line).replaceAll("IDENTIFIED VIA mysql_native_password USING '<REDACTED>'");
                System.out.println("GRANT|" + host + "|" + line);
            }
        }
    }

    private static void verifyNewAppJdbcAuth(String newPwd) {
        try (Connection appConn = DriverManager.getConnection(APP_URL, APP_USER, newPwd);
             Statement st = appConn.createStatement();
             ResultSet rs = st.executeQuery("SELECT DATABASE(), CURRENT_USER()")) {
            if (!rs.next()) {
                System.out.println("POST_JDBC_AUTH|FAILED|reason=EMPTY_RESULT");
                System.exit(7);
            }
            String db = rs.getString(1);
            String currentUser = rs.getString(2);
            if (!TARGET_DB.equals(db)) {
                System.out.println("POST_JDBC_AUTH|FAILED|reason=DATABASE_MISMATCH|DATABASE=" + db + "|CURRENT_USER=" + currentUser);
                System.exit(8);
            }
            if (!"moneylens_app@localhost".equals(currentUser) && !"moneylens_app@127.0.0.1".equals(currentUser)) {
                System.out.println("POST_JDBC_AUTH|FAILED|reason=CURRENT_USER_MISMATCH|DATABASE=" + db + "|CURRENT_USER=" + currentUser);
                System.exit(9);
            }
            System.out.println("POST_JDBC_AUTH|PASS|DATABASE=" + db + "|CURRENT_USER=" + currentUser);
        } catch (SQLException ex) {
            System.out.println("POST_JDBC_AUTH|FAILED|errorCode=" + ex.getErrorCode() + "|SQLState=" + safeSqlState(ex));
            System.exit(11);
        }
    }
}
'@
    [System.IO.File]::WriteAllText($tempJava, $javaSource, [System.Text.UTF8Encoding]::new($false))

    # 6. Run read-only JDBC preflight & capture pre-reset baseline (prompt hidden for root password only if required)
    [Environment]::SetEnvironmentVariable('MONEYLENS_ADMIN_DB_PASSWORD_RESET', '', 'Process')
    $preRes = Invoke-NativeProcessCaptured -FilePath $javaExe -ArgumentList @('-cp', $cp, $tempJava, 'preflight')
    if ($preRes.ExitCode -eq 10) {
        $adminSecure = Read-Host "Enter MariaDB '$AdminUser' password (hidden)" -AsSecureString
        $adminConverted = ConvertFrom-SecureStringBstr -Secure $adminSecure
        $adminPtr = $adminConverted.Pointer
        $adminPlain = $adminConverted.Value
        [Environment]::SetEnvironmentVariable('MONEYLENS_ADMIN_DB_PASSWORD_RESET', $adminPlain, 'Process')
        $preRes = Invoke-NativeProcessCaptured -FilePath $javaExe -ArgumentList @('-cp', $cp, $tempJava, 'preflight')
    }
    if ($preRes.ExitCode -ne 0) {
        $errOut = (($preRes.StdOut, $preRes.StdErr) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }) -join "`n"
        throw "MariaDB preflight failed (exitCode=$($preRes.ExitCode)):`n$errOut"
    }

    $preParsed = Parse-HelperOutput -Text $preRes.StdOut
    if ($preParsed.Tables.Count -ne [int]$verifiedBackup.Receipt.tablesMatched) {
        throw "Live table count ($($preParsed.Tables.Count)) differs from verified backup receipt ($($verifiedBackup.Receipt.tablesMatched)). Aborting."
    }
    Write-Host "[PREFLIGHT] Server version: $($preParsed.Info['version']) | DataDir: $($preParsed.Info['datadir'])"
    Write-Host "[PREFLIGHT] Target accounts verified: 'moneylens_app'@'localhost' and 'moneylens_app'@'127.0.0.1' (plugin=mysql_native_password)"
    Write-Host "[PREFLIGHT] Baseline captured: $($preParsed.Tables.Count) tables and existing redacted grants."

    # 7. Prompt twice via hidden terminal input for NEW password
    $newSecure = Read-Host "Enter NEW password for '$TargetAppUser' (@localhost and @127.0.0.1, hidden)" -AsSecureString
    $newConverted = ConvertFrom-SecureStringBstr -Secure $newSecure
    $newPtr = $newConverted.Pointer
    $newPlain = $newConverted.Value

    $confirmSecure = Read-Host "Confirm NEW password for '$TargetAppUser' (hidden)" -AsSecureString
    $confirmConverted = ConvertFrom-SecureStringBstr -Secure $confirmSecure
    $confirmPtr = $confirmConverted.Pointer
    $confirmPlain = $confirmConverted.Value

    if (-not [string]::Equals($newPlain, $confirmPlain, [System.StringComparison]::Ordinal)) {
        throw 'Entered passwords do not match. No database changes were made.'
    }

    $policyError = Test-PasswordPolicy -Password $newPlain
    if ($policyError) {
        throw "Password rejected: $policyError No database changes were made."
    }

    # 8. Explicit confirmation before applying ALTER USER
    Write-Host ''
    Write-Host '[CONFIRM] Ready to update MariaDB passwords (via JDBC PreparedStatement PASSWORD(?)) for:'
    Write-Host "  1) 'moneylens_app'@'localhost'"
    Write-Host "  2) 'moneylens_app'@'127.0.0.1'"
    Write-Host "  Password length: $($newPlain.Length) characters (value hidden)"
    $ack = Read-Host 'Type RESET to proceed (anything else aborts)'
    if ($ack -cne 'RESET') {
        Write-Host '[ABORTED] Confirmation not received. Zero database changes were made.'
        exit 1
    }

    # 9. Apply parameterized ALTER USER to both accounts & verify post-state
    [Environment]::SetEnvironmentVariable('MONEYLENS_NEW_DB_PASSWORD_RESET', $newPlain, 'Process')
    $applyRes = Invoke-NativeProcessCaptured -FilePath $javaExe -ArgumentList @('-cp', $cp, $tempJava, 'apply')
    [Environment]::SetEnvironmentVariable('MONEYLENS_NEW_DB_PASSWORD_RESET', $null, 'Process')

    if ($applyRes.ExitCode -ne 0) {
        $combinedApply = (($applyRes.StdOut, $applyRes.StdErr) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }) -join "`n"
        if ($applyRes.ExitCode -eq 3) {
            Write-Error ("[PARTIAL FAILURE] 'moneylens_app'@'localhost' was updated, but 'moneylens_app'@'127.0.0.1' FAILED. " +
                "Execution stopped immediately without silent retry.`nDetails:`n$combinedApply`n" +
                "Recovery: Resolve the MariaDB error and re-run .\reset-moneylens-app-password.ps1 or manually synchronize 'moneylens_app'@'127.0.0.1'.")
        } else {
            Write-Error "Password update failed (exitCode=$($applyRes.ExitCode)):`n$combinedApply"
        }
        exit $applyRes.ExitCode
    }

    $postParsed = Parse-HelperOutput -Text $applyRes.StdOut

    # 10. Require mandatory JDBC auth evidence + compare pre/post grants & table row counts
    $verifiedJdbcLine = Assert-PostJdbcAuthEvidence -ParsedOutput $postParsed

    $diffs = New-Object System.Collections.Generic.List[string]
    foreach ($acct in @('localhost', '127.0.0.1')) {
        $preG = ($preParsed.Grants[$acct] -join "`n")
        $postG = ($postParsed.Grants[$acct] -join "`n")
        if ($preG -ne $postG) {
            $diffs.Add("Grants changed unexpectedly for '$TargetAppUser'@'$acct'.")
        }
    }
    if ($preParsed.Tables.Count -ne $postParsed.Tables.Count) {
        $diffs.Add("Table count changed ($($preParsed.Tables.Count) -> $($postParsed.Tables.Count)).")
    } else {
        foreach ($tbl in $preParsed.Tables.Keys) {
            if (-not $postParsed.Tables.ContainsKey($tbl)) {
                $diffs.Add("Missing table after reset: $tbl")
            } elseif ($preParsed.Tables[$tbl] -ne $postParsed.Tables[$tbl]) {
                $diffs.Add("Row count changed for $tbl ($($preParsed.Tables[$tbl]) -> $($postParsed.Tables[$tbl]))")
            }
        }
    }

    foreach ($m in $postParsed.Meta) {
        Write-Host "[POSTCHECK] $m"
    }
    Write-Host "[POSTCHECK] $verifiedJdbcLine"
    if ($diffs.Count -gt 0) {
        throw ("Post-reset integrity mismatch detected:`n" + ($diffs -join "`n"))
    }
    Write-Host "[POSTCHECK] Verified: Grants and all $($postParsed.Tables.Count) table row counts are 100% unchanged."
    Write-Host ''
    Write-Host 'Next steps:'
    Write-Host '  1. Run .\verify-db-auth.ps1 (CLI + JDBC check)'
    Write-Host '  2. Start MoneyLens Local Backend (port 8081) in Android Studio'
}
finally {
    $newPlain = $null
    $confirmPlain = $null
    $adminPlain = $null
    [Environment]::SetEnvironmentVariable('MONEYLENS_NEW_DB_PASSWORD_RESET', $null, 'Process')
    [Environment]::SetEnvironmentVariable('MONEYLENS_ADMIN_DB_PASSWORD_RESET', $null, 'Process')
    if ($newPtr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($newPtr) }
    if ($confirmPtr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($confirmPtr) }
    if ($adminPtr -ne [IntPtr]::Zero) { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($adminPtr) }
    if ($newSecure) { $newSecure.Dispose() }
    if ($confirmSecure) { $confirmSecure.Dispose() }
    if ($adminSecure) { $adminSecure.Dispose() }
    if ($tempJava -and (Test-Path -LiteralPath $tempJava)) {
        Remove-Item -LiteralPath $tempJava -Force -ErrorAction SilentlyContinue
    }
}
