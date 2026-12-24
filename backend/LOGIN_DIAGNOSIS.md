# MoneyLens login diagnosis — 2026-11-15

## BACKEND-01 update — 2026-11-22

CLI connection is USER-REPORTED successful. Current Spring/XAMPP login and resolution of the historical 1045 issue remain NOT VERIFIED; isolated QA does not prove live login. No production connection, account change or password change was attempted. Current smoke tests mock DataSource/JdbcTemplate and test resources now exist; the historical description below of a real smoke-test datasource is superseded. See [foundation handoff](docs/qa/backend-01-foundation.md).

## Historical investigation — 2026-11-15

Status: INCOMPLETE. The historical MariaDB 1045 mismatch is not yet explained or fixed.
Do not interpret compilation or unit-test success as successful live authentication.

Evidence collected in this session:
- Port 8081 was free before attempting launch and remained free at the final check.
- MariaDB XAMPP is listening on port 3306, PID 16296,
  executable c:/xampp/mysql/bin/mysqld.exe; authentication is not verified this session.
- The tool PowerShell's Execution Policy blocks direct .ps1 execution. Running the
  launcher in a child powershell.exe with process-only -ExecutionPolicy Bypass
  confirms the missing-DB-secret guard exits 1 as intended; no system policy changed.
  In the user's interactive terminal, if the same policy blocks scripts, use
  Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass before the steps below.
- The Android Studio tool process has neither MONEYLENS_DB_PASSWORD nor
  MONEYLENS_JWT_SECRET in Process/User/Machine scope. A different PowerShell
  session's variables are not evidence of this JVM's environment.
- No checked Spring datasource/password/JSON/profile or Java/Maven option environment
  overrides were present in the tool process.
- POM has no Maven profiles or custom Spring Boot plugin launch configuration.
- src/test/resources does not exist; contextLoads is a real @SpringBootTest.
  Historical Surefire output confirms its real Hikari connection, not an H2 substitution.
- AuthServiceTest mocks repository/JWT only for unit tests.
- AuthService correctly throws 401 for invalid credentials and propagates DB failures.
- Full mvnw.cmd test was actually run: 8 tests, 1 context initialization error
  due to missing MONEYLENS_JWT_SECRET; BUILD FAILURE.
- After the Java diagnostic change, AuthServiceTest and JwtExpirationTest were rerun:
  7 tests, zero failures/errors, BUILD SUCCESS; Java production code compiled.
- gradlew.bat :app:compileDebugKotlin :app:testDebugUnitTest:
  BUILD SUCCESSFUL, exit 0.
- PowerShell parser: start-local.ps1 and verify-login.ps1 each have zero syntax errors.
- ADB: emulator-5554 attached; no physical device attached.
- Live wrong-password/valid-password/unknown-user/invalid-request HTTP checks,
  successful MariaDB startup, plugin-versus-JAR comparison and device login
  are NOT VERIFIED. Tool process lacks DB/JWT secrets and account password.

Changes in this session:
- DatabaseConnectionCheck.java: retain SELECT 1 readiness check; log property source
  names and whether the actual Hikari password matches the JVM environment.
  Never log passwords, hashes, JWT secrets or tokens. Failures still abort startup.
- start-local.ps1: hidden secret prompts (-PromptSecrets), Base64 JWT validation,
  port occupancy check without killing processes, additional override guards,
  optional -Jar packaging/start, propagate command failure and restore directory.
- verify-login.ps1: read-only HTTP checks for 401/400/200; hidden account password;
  validate all six response fields without printing the token.
- This report: record current limitations rather than claim a root-cause fix.
- No Android source, database credentials, grants, tables, user data or UI changed
  in this session. Existing working-tree changes were retained.

Next required evidence, in the user's terminal:
1. Start MariaDB in XAMPP.
2. Run .\start-local.ps1 -PromptSecrets -Test; enter the EXISTING DB password and
   EXISTING Base64 JWT secret at the hidden prompts. Never send secrets in chat.
3. Run .\start-local.ps1 in that same terminal; inspect Database configuration,
   Database property and Database connection lines. The process must stay alive.
4. In a second terminal run .\verify-login.ps1 and enter the existing account
   password at its hidden prompt. Only the status/contract table is printed.
5. Stop that MoneyLens instance before comparing .\start-local.ps1 -Jar in the
   terminal holding the same environment, then repeat the HTTP checks.
6. If poolPasswordMatchesEnv=false, inspect the reported property source and
   Hikari overrides; if true but 1045 persists, compare the successful CLI
   connection using the SAME terminal credentials and MariaDB instance/account.
   A localhost label in an error alone does not establish the cause.

## Earlier investigation (historical)


## Evidence
- Existing backend PID 13316 listens on 8081. POST /api/auth/login using the supplied wrong password returns 500.
- MariaDB PID 16296 on port 3306 is c:/xampp/mysql/bin/mysqld.exe.
- A temporary read-only Java attach probe inspected the backend JVM environment (not merely the tool terminal). Both MONEYLENS variables are present. SPRING_DATASOURCE_URL/USERNAME/PASSWORD, SPRING_APPLICATION_JSON, SPRING_PROFILES_ACTIVE, SPRING_CONFIG_LOCATION and SPRING_CONFIG_ADDITIONAL_LOCATION are absent. No spring.* or moneylens.* JVM system properties were found.
- The backend working directory is D:/doan2/backend. Its classpath application.properties targets jdbc:mariadb://127.0.0.1:3306/moneylens_db with user moneylens_app.
- A JDBC connection from that JVM using its environment and application.properties fails with SQLState 28000 / code 1045. The password is resolved, rather than an unresolved placeholder. No secret values were output.
- This establishes DB authentication failure before BCrypt. It does NOT establish why these credentials are rejected while the separate interactive database login succeeds. Comparison with the known-working terminal remains required.
- The tool shell has neither MoneyLens secret in Process/User/Machine environment. It cannot restart a working backend using the user's terminal-local variables.
- UserRepository uses a parameterized query. AuthService already returns 401 for invalid credentials and should not map DB outages to invalid credentials.

## Changes
- DatabaseConnectionCheck: SELECT 1 against the real Spring DataSource during startup; failures abort readiness. No schema/data changes.
- start-local.ps1: launch/test from the terminal containing the intended secrets; reject common ambiguous Spring environment overrides without displaying values.
- Android API URL selected through BuildConfig: Debug default http://10.0.2.2:8081/; Release uses moneylens.releaseApiBaseUrl and requires HTTPS when configured.
- RetrofitAuthRepository resolves its API lazily inside login's exception handling, so absent Release URL does not crash screen construction.
- Debug network security permits HTTP only for 10.0.2.2, 127.0.0.1 and localhost. Release is not relaxed.
- Added AuthService unit tests for valid credentials, wrong password, unknown/inactive user and database failure. Repository/JWT mocks are isolated to unit tests; production APIs are unchanged.
- Existing session save/clear, Home display name, Profile full name/email and local-data wording were reviewed and retained. UI, Figma assets and navigation layouts were not modified.

## Verification
- :app:compileDebugKotlin: passed after BuildConfig changes.
- mvnw test: failed contextLoads because MONEYLENS_JWT_SECRET is absent in the tool shell. The original JWT tests passed.
- mvnw -Dtest=AuthServiceTest,JwtExpirationTest test: 7 tests passed. These are unit tests, not live DB/API success.
- Live /api/db-check: no JWT -> 401; invalid JWT -> 401.
- Live correct-password login and valid-JWT protected access: not verified.
- emulator-5554 is connected. Successful login, account display and logout on device remain unverified while DB credentials fail.
- No physical device is attached; physical-device connection is unverified.
- No database/user/password/grant changes, commits or pushes were performed.

## Resume safely
In the terminal with the verified working DB password and JWT secret, stop the old backend and run:
    .\start-local.ps1 -Test
    .\start-local.ps1
Do not paste secrets into chat or tracked files. This script does not set/reset passwords.

For a USB physical device (replace SERIAL with the physical device serial):
    adb -s SERIAL reverse tcp:8081 tcp:8081
    .\gradlew.bat :app:installDebug -Pmoneylens.debugApiBaseUrl=http://127.0.0.1:8081/
Run Gradle from D:/doan2. This URL uses the reverse tunnel; do not use 10.0.2.2 on a physical device. Reapply reverse after reconnecting the device if necessary.
For a standard emulator, build without the override to use 10.0.2.2.
HTTP LAN hosts are intentionally not permitted by the current debug allowlist; use ADB reverse or configure an explicit debug-only LAN allowlist.
Release requires an actual HTTPS backend URL; no production host has been invented.
