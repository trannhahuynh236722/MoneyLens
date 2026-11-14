# Reproduce the final checks

From D:/doan2, with emulator-5554 running:

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest --console=plain
```

Run instrumentation directly. The following is the actual final matrix command; it retains the installed app and restores the original device overrides. Read test output for `OK`, because `am instrument` can return shell exit 0 even when a test fails. FinanceScreensTest and store tests use isolated preference names; DashboardScreensTest opens/cancels production forms and verifies original financial file hashes.

```powershell
adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
if ($LASTEXITCODE -ne 0) { throw 'App install failed' }
adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
if ($LASTEXITCODE -ne 0) { throw 'Test install failed' }
$qaConfigurations = @(@{label='dark360';size='1080x2340';night='yes'}, @{label='light390';size='1170x2532';night='no'}, @{label='light360';size='1080x2340';night='no'}, @{label='dark390';size='1170x2532';night='yes'})
try {
 foreach ($qaConfiguration in $qaConfigurations) {
  Write-Output "CONFIGURATION: $($qaConfiguration.label)"
  adb -s emulator-5554 shell wm size $qaConfiguration.size
  adb -s emulator-5554 shell wm density 480
  adb -s emulator-5554 shell cmd uimode night $qaConfiguration.night
  adb -s emulator-5554 shell am force-stop com.moneylens.app
  $qaResult = (& adb -s emulator-5554 shell am instrument -w -e class com.moneylens.app.DashboardScreensTest,com.moneylens.app.TransactionSummaryStoreTest,com.moneylens.app.DashboardChartsTest com.moneylens.app.test/androidx.test.runner.AndroidJUnitRunner | Out-String)
  Write-Output $qaResult
  adb -s emulator-5554 pull /sdcard/Android/data/com.moneylens.app/files/dashboard-qa "qa/finance/final-production-$($qaConfiguration.label)"
  adb -s emulator-5554 pull /sdcard/Android/data/com.moneylens.app/files/dashboard-fixture-qa "qa/finance/final-production-$($qaConfiguration.label)-fixture"
  if ($qaConfiguration.label -eq 'light390') {
   $qaFinanceResult = (& adb -s emulator-5554 shell am instrument -w -e class com.moneylens.app.FinanceScreensTest com.moneylens.app.test/androidx.test.runner.AndroidJUnitRunner | Out-String)
   Write-Output $qaFinanceResult
   adb -s emulator-5554 pull /sdcard/Android/data/com.moneylens.app/files/finance-fixture-qa qa/finance/final-fixture-light390
   if (-not $qaFinanceResult.Contains('OK (3 tests)')) { throw 'Finance UI tests failed' }
  }
  if ($qaConfiguration.label -eq 'dark360') {
   $qaRegressionResult = (& adb -s emulator-5554 shell am instrument -w -e class com.moneylens.app.FinanceStoreTest,com.moneylens.app.StartupNavigationTest com.moneylens.app.test/androidx.test.runner.AndroidJUnitRunner | Out-String)
   Write-Output $qaRegressionResult
   if (-not $qaRegressionResult.Contains('OK (7 tests)')) { throw 'Finance/startup regression failed' }
  }
  if (-not $qaResult.Contains('OK (5 tests)')) { throw "Dashboard tests failed in $($qaConfiguration.label)" }
 }
} finally {
 adb -s emulator-5554 shell wm size 1080x2340
 adb -s emulator-5554 shell wm density 480
 adb -s emulator-5554 shell cmd uimode night yes
}
```

The separate Dark360 FinanceScreensTest run used the same direct instrumentation command and captured qa/finance/final-fixture-dark360. Unit tests include real period/category aggregation, CSV escaping and finance balance/month invariants. See RESULTS.md for results and the historical Stage1 data limitation in MIGRATION_STATUS.md.
