# Non-destructive device test commands

Use Gradle only to build APKs, then install with adb install -r and invoke instrumentation directly.
Do not use connectedDebugAndroidTest on a user's populated device: the current UTP setup uninstalls the target APK during cleanup.

1. gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest
2. adb -s emulator-5554 install -r app/build/outputs/apk/debug/app-debug.apk
3. adb -s emulator-5554 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
4. adb -s emulator-5554 shell am instrument -w com.moneylens.app.test/androidx.test.runner.AndroidJUnitRunner
5. adb -s emulator-5554 pull /sdcard/Android/data/com.moneylens.app/files/stage1-qa qa/stage1/

StartupNavigationTest restores only the original onboarding flag in teardown. It never clears transaction preferences.
Device display overrides and night mode must be restored after QA.
