package com.moneylens.app

import android.content.Context
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.assertEquals
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class DashboardScreensTest {
    companion object {
        private var previousOnboarding: Boolean? = null

        @BeforeClass @JvmStatic fun prepareHomeStateBeforeLaunch() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val preferences = context.getSharedPreferences("moneylens_onboarding", Context.MODE_PRIVATE)
            previousOnboarding = if (preferences.contains("completed_v1")) preferences.getBoolean("completed_v1", false) else null
            check(preferences.edit().putBoolean("completed_v1", true).commit())
            context.getSharedPreferences("moneylens_appearance", Context.MODE_PRIVATE)
                .edit().putString("mode", "SYSTEM").commit()
        }

        @AfterClass @JvmStatic fun restoreOnboardingStateAfterAll() {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val preferences = context.getSharedPreferences("moneylens_onboarding", Context.MODE_PRIVATE)
            val editor = preferences.edit()
            previousOnboarding?.let { editor.putBoolean("completed_v1", it) } ?: editor.remove("completed_v1")
            check(editor.commit())
        }
    }

    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun testScope(block: (Context, File) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val output = File(base.getExternalFilesDir(null), "dashboard-qa").apply { mkdirs() }
        block(base, output)
    }

    private fun sha256(file: File): String {
        if (!file.exists()) return "absent"
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buffer = ByteArray(8192)
            var read: Int
            while (stream.read(buffer).also { read = it } >= 0) md.update(buffer, 0, read)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun captureScreen(outputDir: File, name: String) {
        compose.waitForIdle()
        val screenshot = compose.onAllNodes(isRoot()).onFirst().captureToImage()
        val file = File(outputDir, "$name.png")
        file.outputStream().use<java.io.OutputStream, Unit> { stream ->
            screenshot.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)
        }
    }

    private fun waitText(text: String, timeout: Long = 15_000) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeout) {
            val found = runCatching {
                compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() ||
                compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = false).fetchSemanticsNodes().isNotEmpty()
            }.getOrDefault(false)
            if (found) return
            Thread.sleep(50)
        }
        runCatching { Log.e("DEBUG_TEST_FAIL", "Failure in waitText('$text'):\n" + compose.onRoot().printToString()) }
        throw AssertionError("Timed out waiting for text containing '$text'")
    }

    private fun ensureOnHome() {
        if (compose.onAllNodes(hasText("Bỏ qua"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(hasText("Bỏ qua") and hasClickAction(), useUnmergedTree = true).performClick()
        }
        if (compose.onAllNodes(hasText("Tiếp tục sử dụng cục bộ"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
            compose.onNode(hasText("Tiếp tục sử dụng cục bộ") and hasClickAction(), useUnmergedTree = true).performScrollTo().performClick()
        }
        waitText("Thêm nhanh")
    }

    @Test fun analyticsAndGuestProfile() = testScope { context, outputDir ->
        val prefFile = File(context.filesDir.parentFile, "shared_prefs/transactions.xml")
        val beforeHash = sha256(prefFile)
        try {
            fun capture(name: String) = captureScreen(outputDir, name)
            ensureOnHome()
            compose.onNode(hasText("Thống kê") and hasClickAction()).performClick()
            waitText("Thống kê chi tiêu")
            compose.onNodeWithText("Thống kê chi tiêu").assertIsDisplayed()
            capture("analytics-month")
            compose.onNode(hasText("Quý") and hasClickAction()).performClick()
            compose.onNodeWithText("Phân bổ chi tiêu").assertIsDisplayed()
            capture("analytics-quarter")
            compose.onNode(hasText("Năm") and hasClickAction()).performClick()
            compose.onNodeWithText("Phân bổ chi tiêu").assertIsDisplayed()
            capture("analytics-year")
            compose.onNode(hasText("Tháng") and hasClickAction()).performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Lịch chi tiêu"))
            compose.onNode(hasText("Lịch chi tiêu") and hasClickAction()).performClick()
            waitText("Lịch chi tiêu")
            compose.onNodeWithText("Lịch chi tiêu").assertIsDisplayed()
            capture("calendar")
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Thống kê chi tiêu")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Xu hướng chi tiêu"))
            compose.onNodeWithText("Xu hướng chi tiêu").assertIsDisplayed()
            capture("analytics-bottom")
            compose.onNode(hasText("Tài khoản") and hasClickAction()).performClick()
            waitText("Bạn của MoneyLens")
            compose.onNodeWithText("Nguyễn Minh Anh").assertDoesNotExist()
            capture("profile")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Xuất dữ liệu"))
            compose.onNode(hasText("Xuất dữ liệu") and hasClickAction()).assertIsDisplayed()
            capture("profile-bottom")
            compose.onNode(hasText("Giao diện & Hiển thị") and hasClickAction()).performScrollTo().performClick()
            waitText("Chọn giao diện phù hợp với bạn")
            capture("appearance")
            compose.onNode(hasText("Tối") and hasClickAction() and !hasText("Giao diện & Hiển thị")).performClick()
            compose.waitUntil(5_000) { context.getSharedPreferences("moneylens_appearance", Context.MODE_PRIVATE).getString("mode", null) == "DARK" }
            capture("profile-forced-dark")
            compose.onNode(hasText("Giao diện & Hiển thị") and hasClickAction()).performScrollTo().performClick()
            compose.onNode(hasText("Sáng") and hasClickAction() and !hasText("Giao diện & Hiển thị")).performClick()
            compose.waitUntil(5_000) { context.getSharedPreferences("moneylens_appearance", Context.MODE_PRIVATE).getString("mode", null) == "LIGHT" }
            capture("profile-forced-light")
            compose.onNode(hasText("Giao diện & Hiển thị") and hasClickAction()).performScrollTo().performClick()
            compose.onNode(hasText("Theo hệ thống") and hasClickAction() and !hasText("Giao diện & Hiển thị")).performClick()
            compose.onNode(hasText("AI & Quyền riêng tư") and hasClickAction()).performScrollTo().performClick()
            waitText("Tôi hiểu")
            compose.onNodeWithText("Tôi hiểu").performScrollTo().performClick()
            compose.onNode(hasText("Thông báo") and hasClickAction()).performScrollTo().performClick()
            waitText("Bật thông báo")
            compose.onNodeWithText("Để sau").performScrollTo().performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            compose.onNode(hasText("Đăng nhập", substring = true) and hasClickAction()).performScrollTo().performClick()
            waitText("Quên mật khẩu?")
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Bạn của MoneyLens")
            compose.onNode(hasText("Home") and hasClickAction()).performClick()
            waitText("Thêm nhanh")
        } finally {
            assertEquals(beforeHash, sha256(prefFile))
        }
    }

    @Test fun homeCalendarAndQuickCategory() = testScope { context, outputDir ->
        val prefFile = File(context.filesDir.parentFile, "shared_prefs/transactions.xml")
        val beforeHash = sha256(prefFile)
        try {
            fun capture(name: String) = captureScreen(outputDir, name)
            ensureOnHome()
            compose.onNodeWithText("Chi tiêu tháng 11, 2026", substring = true).assertIsDisplayed()
            capture("home")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Chưa có giao dịch", substring = true))
            compose.onNodeWithText("Thêm khoản thu chi đầu tiên của bạn.", substring = true).assertIsDisplayed()
            capture("home-bottom")
            compose.onNode(hasText("Home") and hasClickAction()).performClick()
            compose.onNode(hasText("Ăn uống") and hasClickAction()).performClick()
            waitText("Thêm giao dịch")
            compose.onNodeWithText("Ăn uống").assertIsDisplayed()
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Thêm nhanh")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Xem tháng ›"))
            compose.onNode(hasText("Xem tháng ›") and hasClickAction()).performClick()
            waitText("Lịch chi tiêu")
            compose.onNodeWithText("Lịch chi tiêu").assertIsDisplayed()
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Thêm nhanh")
        } finally {
            assertEquals(beforeHash, sha256(prefFile))
        }
    }

    @Test fun financeNavigationAndEmptyEditorsAreNonDestructive() = testScope { context, _ ->
        val prefFile = File(context.filesDir.parentFile, "shared_prefs/transactions.xml")
        val financePrefFile = File(context.filesDir.parentFile, "shared_prefs/moneylens_finance.xml")
        val beforeHash = sha256(prefFile)
        val beforeFinanceHash = sha256(financePrefFile)
        try {
            ensureOnHome()
            compose.onNode(hasText("Tài khoản") and hasClickAction()).performClick()
            waitText("Bạn của MoneyLens")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Tùy chọn tài chính"))
            compose.onNode(hasText("Tùy chọn tài chính") and hasClickAction()).performClick()
            waitText("Mặc định giao dịch")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Quản lý ví"))
            compose.onNode(hasText("Quản lý ví") and hasClickAction()).performClick()
            waitText("Danh sách ví")
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Mặc định giao dịch")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Ngân sách"))
            compose.onNode(hasText("Ngân sách") and hasClickAction()).performClick()
            waitText("Danh mục chi tiêu")
            compose.onNodeWithText("Danh mục chi tiêu").assertIsDisplayed()
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Mặc định giao dịch")
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Danh mục chi tiêu"))
            compose.onNode(hasText("Danh mục chi tiêu") and hasClickAction()).performClick()
            waitText("Thu nhập")
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Mặc định giao dịch")
            compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            compose.onAllNodes(hasContentDescription("Quay lại") or hasText("‹")).onFirst().performClick()
            waitText("Bạn của MoneyLens")
            compose.onNode(hasText("Home") and hasClickAction()).performClick()
            waitText("Thêm nhanh")
        } finally {
            assertEquals(beforeHash, sha256(prefFile))
            assertEquals(beforeFinanceHash, sha256(financePrefFile))
        }
    }
}
