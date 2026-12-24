package com.moneylens.app

import android.content.Context
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class StartupNavigationTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val preferences get() = context.getSharedPreferences("moneylens_onboarding", Context.MODE_PRIVATE)
    private var previousState: Boolean? = null

    @Before fun prepareFirstRun() {
        previousState = if (preferences.contains("completed_v1")) preferences.getBoolean("completed_v1", false) else null
        check(preferences.edit().putBoolean("completed_v1", false).commit())
    }

    @After fun restoreState() {
        val editor = preferences.edit()
        previousState?.let { editor.putBoolean("completed_v1", it) } ?: editor.remove("completed_v1")
        check(editor.commit())
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val output = File(base.getExternalFilesDir(null), "startup-qa").apply { mkdirs() }
        val image = compose.onAllNodes(isRoot()).onFirst().captureToImage()
        File(output, "$name.png").outputStream().use { stream ->
            image.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
        }
    }

    private fun waitForText(text: String) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 15_000) {
            val found = runCatching {
                compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = false).fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
            if (found) return
            Thread.sleep(50)
        }
        throw AssertionError("Timed out waiting for text containing '$text'")
    }

    @Test fun firstRunCompletesAllPagesAndRelaunchGoesToLocalHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Quản lý tiền")
            screenshot("onboarding-01")
            compose.onNode(hasContentDescription("Tiếp tục")).performClick()
            waitForText("Chụp thay vì nhập")
            screenshot("onboarding-02")
            compose.onNode(hasContentDescription("Tiếp tục")).performClick()
            waitForText("Nhớ bạn đã mua gì")
            screenshot("onboarding-03")
            compose.onNode(hasContentDescription("Tiếp tục")).performClick()
            waitForText("Chào mừng đến với")
            screenshot("welcome-first-run")
            compose.onNode(hasTestTag("auth_welcome_login")).performScrollTo().performClick()
            waitForText("Quên mật khẩu?")
            screenshot("login-first-run")
            compose.onNode(hasText("Chưa có tài khoản? Đăng ký") and hasClickAction()).performScrollTo().performClick()
            waitForText("Đã có tài khoản? Đăng nhập")
            screenshot("register")
            compose.onNodeWithText("Đã có tài khoản? Đăng nhập").performScrollTo().performClick()
            waitForText("Tiếp tục sử dụng cục bộ")
            compose.onNodeWithText("Tiếp tục sử dụng cục bộ").performScrollTo().performClick()
            waitForText("Thêm nhanh")
            screenshot("home-first-run")
        }

        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Thêm nhanh")
            screenshot("home-relaunch")
        }
    }

    @Test fun registerInputValidationRequiresMatchingPasswords() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Bỏ qua")
            compose.onNodeWithText("Bỏ qua").performClick()
            waitForText("Tạo tài khoản mới")
            compose.onNode(hasTestTag("auth_welcome_register")).performScrollTo().performClick()
            waitForText("Tạo tài khoản")
            compose.onNode(hasTestTag("auth_register_name")).performScrollTo().performTextInput("test-user")
            compose.onNode(hasTestTag("auth_register_email")).performScrollTo().performTextInput("test@moneylens.app")
            compose.onNode(hasTestTag("auth_register_password")).performScrollTo().performTextInput("test-password")
            compose.onNode(hasTestTag("auth_register_confirm")).performScrollTo().performTextInput("mismatching-password")
            screenshot("register-keyboard")
            compose.onNode(hasTestTag("auth_register_submit")).performScrollTo().performClick()
            waitForText("Mật khẩu xác nhận không khớp.")
            compose.onNodeWithText("Đã hiểu").performClick()
        }
    }

    @Test fun contextualPermissionEducationCanBeDismissed() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Bỏ qua")
            compose.onNodeWithText("Bỏ qua").performClick()
            waitForText("Tiếp tục sử dụng cục bộ")
            compose.onNode(hasTestTag("auth_welcome_local")).performScrollTo().performClick()
            waitForText("Thêm nhanh")
            compose.onNode(hasText("Tài khoản") and hasClickAction()).performClick()
            waitForText("Bạn của MoneyLens")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("AI & Quyền riêng tư"))
            compose.onNodeWithText("AI & Quyền riêng tư").performScrollTo().performClick()
            waitForText("Tôi hiểu")
            screenshot("privacy")
            compose.onNodeWithText("Tôi hiểu").performScrollTo().performClick()
            waitForText("Bạn của MoneyLens")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Thông báo"))
            compose.onNodeWithText("Thông báo").performScrollTo().performClick()
            waitForText("Bật thông báo")
            screenshot("notifications")
            compose.onNodeWithText("Để sau").performScrollTo().performClick()
            waitForText("Bạn của MoneyLens")
            compose.onNode(hasContentDescription("Camera") and hasClickAction()).performClick()
            compose.waitUntil(15_000) {
                compose.onAllNodes(
                    hasContentDescription("MoneyLens Camera") or
                    hasContentDescription("Chụp hóa đơn") or
                    hasText("Quét hóa đơn") or
                    hasText("Cho phép", substring = true) or
                    hasText("BƯỚC 1 / 3")
                ).fetchSemanticsNodes().isNotEmpty()
            }
            screenshot("camera-permission")
            if (compose.onAllNodes(hasText("Để sau")).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("Để sau").performScrollTo().performClick()
            }
        }
    }

    @Test fun skipKeepsAuthenticationOptionalAndResetValidatesEmail() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitForText("Bỏ qua")
            compose.onNodeWithText("Bỏ qua").performClick()
            waitForText("Đăng nhập")
            compose.onNode(hasTestTag("auth_welcome_login")).performScrollTo().performClick()
            waitForText("Quên mật khẩu?")
            compose.onNodeWithText("Quên mật khẩu?").performScrollTo().performClick()
            waitForText("Gửi mã xác nhận")
            screenshot("reset")
            compose.onNode(hasTestTag("auth_forgot_email")).performScrollTo().performTextInput("invalid-email")
            compose.onNode(hasTestTag("auth_forgot_submit")).performScrollTo().performClick()
            waitForText("Vui lòng nhập email hợp lệ.")
            compose.onNodeWithText("Đã hiểu").performClick()
        }
        Assert.assertTrue(preferences.getBoolean("completed_v1", false))
    }
}
