package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/**
 * Group 6B — Camera, ML Kit OCR & AI Confirmation UI & Integration E2E Tests.
 * Uses isolated SharedPreferences and temp image fixtures.
 */
@RunWith(AndroidJUnit4::class)
class Group6BCameraOcrUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "group6b_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()
    private lateinit var testPhotoFile: File

    @Before fun prepare() {
        originals = listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance", "moneylens_home")
            .associateWith { base.getSharedPreferences(it, 0).all.toMap() }
        root = File(base.cacheDir, prefix).apply { mkdirs() }
        fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        }

        // Generate synthetic receipt image fixture in cache
        val receiptsDir = File(fixture.cacheDir, "receipts").apply { mkdirs() }
        testPhotoFile = File(receiptsDir, "test_receipt_6b.jpg")
        val bitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 24f
            isAntiAlias = true
        }
        canvas.drawText("HIGHLANDS COFFEE", 40f, 80f, paint)
        canvas.drawText("Ngay: 09/11/2026", 40f, 130f, paint)
        canvas.drawText("Tong tien: 85.000d", 40f, 180f, paint)
        FileOutputStream(testPhotoFile).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }

        // Seed initial wallet and categories
        runBlocking {
            val finance = FinanceStore(fixture).apply { load() }
            assertNull(finance.saveWallet(FinanceWallet("cash", "Tiền mặt", WalletKind.CASH, 2000000), true))
        }
    }

    @After fun cleanup() {
        compose.runOnUiThread { compose.activity.setContent {} }
        compose.waitForIdle()
        for (name in listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance", "moneylens_home")) {
            assertEquals("Original $name must not change", originals[name], base.getSharedPreferences(name, 0).all.toMap())
            base.deleteSharedPreferences("$prefix-$name")
        }
        if (::testPhotoFile.isInitialized && testPhotoFile.exists()) {
            testPhotoFile.delete()
        }
        root.deleteRecursively()
    }

    private val dark = mutableStateOf(false)
    private val scale = mutableFloatStateOf(1f)

    private fun launch(route: String, night: Boolean = false, font: Float = 1f) {
        dark.value = night
        scale.floatValue = font
        compose.runOnUiThread {
            compose.activity.setContent {
                SideEffect {
                    WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                        isAppearanceLightStatusBars = !dark.value
                        isAppearanceLightNavigationBars = !dark.value
                    }
                }
                CompositionLocalProvider(
                    androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
                    LocalContext provides fixture,
                    LocalDensity provides Density(compose.activity.resources.displayMetrics.widthPixels / 390f, scale.floatValue)
                ) {
                    MoneyLensTheme(dark.value) { MoneyLensNavHost(startDestination = route) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(600)
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val run = InstrumentationRegistry.getArguments().getString("captureRun") ?: prefix
        val dir = File(base.getExternalFilesDir(null), "ui-final/group6b/$run").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun test01_cameraViewfinderAndPermissions() {
        // Permission Education screen
        launch("permission/camera")
        compose.onNodeWithText("Cho phép truy cập\nCamera?", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Cho phép").assertIsDisplayed()
        screenshot("camera-permission-light")

        // Camera viewfinder route
        launch("camera")
        compose.waitForIdle()
        screenshot("camera-viewfinder-light")

        // Dark & Large Modes
        launch("camera", night = true)
        screenshot("camera-viewfinder-dark")

        launch("camera", font = 1.5f)
        screenshot("camera-viewfinder-large")
    }

    @Test fun test02_receiptReviewAndOcrProcessing() {
        val route = "receipt_review?photoPath=" + android.net.Uri.encode(testPhotoFile.absolutePath)
        launch(route)

        compose.onNodeWithText("Xem lại hóa đơn").assertIsDisplayed()
        compose.onNodeWithContentDescription("Xoay ảnh").assertIsDisplayed()
        compose.onNodeWithText("Kết quả AI bóc tách").assertIsDisplayed()

        // Wait for ML Kit OCR background task to complete
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("Chụp lại").fetchSemanticsNodes().isNotEmpty()
        }

        screenshot("receipt-review-light")

        // Verify fields
        compose.onNodeWithText("Xác nhận kết quả nháp").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Chụp lại hóa đơn khác").performScrollTo().assertIsDisplayed()

        // Dark & Large Modes
        launch(route, night = true)
        screenshot("receipt-review-dark")

        launch(route, font = 1.5f)
        screenshot("receipt-review-large")
    }

    @Test fun test03_aiConfirmationAndSheetPickers() {
        val route = "ai_confirmation?photoPath=" + android.net.Uri.encode(testPhotoFile.absolutePath) +
                "&amount=85000&merchant=" + android.net.Uri.encode("Highlands Coffee") +
                "&date=" + android.net.Uri.encode("09/11/2026") +
                "&note=" + android.net.Uri.encode("Cà phê sáng")
        launch(route)

        compose.onNodeWithText("Xác nhận giao dịch AI").assertIsDisplayed()
        compose.onAllNodesWithText("Highlands Coffee")[0].assertIsDisplayed()
        screenshot("ai-confirmation-light")

        // Open Category Sheet
        compose.onNodeWithText("Danh mục").performClick()
        compose.onNodeWithText("Chọn danh mục chi tiêu").assertIsDisplayed()
        compose.onAllNodesWithText("Ăn uống")[1].performClick()

        // Open Wallet Sheet
        compose.onNodeWithText("Ví thanh toán").performClick()
        compose.onNodeWithText("Chọn ví thanh toán").assertIsDisplayed()
        compose.onAllNodesWithText("Tiền mặt")[0].performClick()

        screenshot("ai-confirmation-configured")

        // Dark & Large Modes
        launch(route, night = true)
        screenshot("ai-confirmation-dark")

        launch(route, font = 1.5f)
        screenshot("ai-confirmation-large")
    }

    @Test fun test04_saveSuccessDialogIntegration() {
        val route = "ai_confirmation?photoPath=" + android.net.Uri.encode(testPhotoFile.absolutePath) +
                "&amount=85000&merchant=" + android.net.Uri.encode("Highlands Coffee") +
                "&date=" + android.net.Uri.encode("09/11/2026") +
                "&note=" + android.net.Uri.encode("Cà phê sáng")
        launch(route)

        // Select Wallet
        compose.onNodeWithText("Ví thanh toán").performClick()
        compose.onAllNodesWithText("Tiền mặt")[0].performClick()

        // Click Save
        compose.onNodeWithText("Lưu giao dịch").performClick()

        // Verify Save Success Dialog appears (Figma Node 79:2825)
        compose.waitUntil(5000) {
            compose.onAllNodesWithText("Lưu giao dịch thành công!").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Lưu giao dịch thành công!").assertIsDisplayed()
        compose.onNodeWithText("Xem giao dịch").assertIsDisplayed()
        compose.onNodeWithText("Về trang chủ").assertIsDisplayed()
        screenshot("save-success-dialog-light")

        // Test Navigation to Transaction Detail
        compose.onNodeWithText("Xem giao dịch").performClick()
        compose.onNodeWithText("Chi tiết giao dịch").assertIsDisplayed()
        compose.onAllNodesWithText("Highlands Coffee")[0].assertIsDisplayed()
        screenshot("transaction-detail-from-success")

        // Verify exact 1 transaction persisted
        val txStore = TransactionStore(fixture).apply { runBlocking { load() } }
        assertEquals(1, txStore.transactions.size)
        assertEquals(85000L, txStore.transactions[0].amount)
        assertEquals("Highlands Coffee", txStore.transactions[0].title)
    }

    @Test fun test05_snapInboxScreen() {
        launch("snap_inbox")
        compose.onNodeWithText("Snap Inbox").assertIsDisplayed()
        compose.onNodeWithText("Ảnh đang chờ xử lý").assertIsDisplayed()
        compose.onAllNodesWithText("Tất cả")[0].assertIsDisplayed()
        compose.onNodeWithText("Chụp ảnh mới").assertIsDisplayed()
        screenshot("snap-inbox-light")

        // Filter tabs
        compose.onNodeWithText("Chưa xử lý").performClick()
        compose.onNodeWithText("Đã xử lý").performClick()

        // Dark & Large Modes
        launch("snap_inbox", night = true)
        screenshot("snap-inbox-dark")

        launch("snap_inbox", font = 1.5f)
        screenshot("snap-inbox-large")
    }
}
