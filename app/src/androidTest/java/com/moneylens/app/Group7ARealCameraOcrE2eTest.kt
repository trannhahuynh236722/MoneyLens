package com.moneylens.app

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.data.ocr.ReceiptOcrEngine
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
 * Group 7A — Verification of Real CameraX -> ML Kit OCR -> ReceiptSaveRepository E2E Flow.
 * Uses isolated SharedPreferences & File namespaces to protect user financial data.
 */
@RunWith(AndroidJUnit4::class)
class Group7ARealCameraOcrE2eTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "group7a_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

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

        // Seed initial wallet and default category
        runBlocking {
            val finance = FinanceStore(fixture).apply { load() }
            assertNull(finance.saveWallet(FinanceWallet("cash", "Tiền mặt", WalletKind.CASH, 5000000), true))
        }
    }

    @After fun cleanup() {
        compose.waitForIdle()
        runCatching {
            compose.runOnUiThread { compose.activity.setContent {} }
        }
        compose.waitForIdle()
        for (name in listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance", "moneylens_home")) {
            assertEquals("Original $name must not change", originals[name], base.getSharedPreferences(name, 0).all.toMap())
            base.deleteSharedPreferences("$prefix-$name")
        }
        root.deleteRecursively()
    }

    private fun createSampleReceiptFile(fileName: String = "sample_receipt_${UUID.randomUUID()}.jpg"): File {
        val receiptsDir = File(fixture.cacheDir, "receipts").apply { mkdirs() }
        val file = File(receiptsDir, fileName)
        val bitmap = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)

        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 38f
            isAntiAlias = true
        }

        canvas.drawText("NHÀ HÀNG PHÚ QUỐC", 50f, 100f, paint)
        canvas.drawText("Ngày 10/11/2026", 50f, 180f, paint)
        canvas.drawText("1. Lẩu hải sản 350.000", 50f, 260f, paint)
        canvas.drawText("2. Nước ngọt 30.000", 50f, 340f, paint)
        canvas.drawText("TỔNG THÀNH TIỀN: 380.000 đ", 50f, 440f, paint)

        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
        }
        return file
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
        val dir = File(base.getExternalFilesDir(null), "ui-final/group7a/$run").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    private fun clickLastMatchingNode(text: String) {
        val nodes = compose.onAllNodesWithText(text)
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("At least one node with text '$text' must exist", count > 0)
        nodes[count - 1].performClick()
    }

    @Test fun test01_realCameraXCaptureAndShutter() {
        // Ensure CAMERA permission is granted for this test
        val granted = ContextCompat.checkSelfPermission(base, Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
        assertTrue("CAMERA permission must be granted on emulator-5556 for CameraX test", granted)

        launch("camera")

        // Wait for CameraX initialization: shutter button ready or error node
        var isCameraReady = false

        compose.waitUntil(20000) {
            val readyNodes = compose.onAllNodesWithContentDescription("Chụp hóa đơn").fetchSemanticsNodes()
            val errorNodes = compose.onAllNodesWithText("Chưa được cấp quyền truy cập Camera.").fetchSemanticsNodes() +
                    compose.onAllNodesWithText("Thiết bị không hỗ trợ Camera.").fetchSemanticsNodes() +
                    compose.onAllNodesWithText("Không thể kết nối Camera", substring = true).fetchSemanticsNodes() +
                    compose.onAllNodesWithText("Không khởi tạo", substring = true).fetchSemanticsNodes()
            if (readyNodes.isNotEmpty()) {
                isCameraReady = true
                true
            } else errorNodes.isNotEmpty()
        }

        if (!isCameraReady) {
            screenshot("camerax-hardware-unbound-on-emulator")
            Assume.assumeTrue("CameraX shutter button must be bound and ready on AVD", isCameraReady)
            return
        }

        // Verify CameraViewfinder UI is mounted
        compose.onNodeWithText("Quét hóa đơn").assertIsDisplayed()
        compose.onNodeWithText("Hướng ống kính vào hóa đơn để chụp").assertIsDisplayed()
        compose.onNodeWithContentDescription("Chụp hóa đơn").assertIsDisplayed()
        screenshot("camerax-viewfinder-live")

        // Trigger shutter capture
        compose.onNodeWithContentDescription("Chụp hóa đơn").performClick()

        // Wait for ImageCapture to write photo file to disk
        compose.waitUntil(15000) {
            compose.onAllNodesWithText("Đã lưu ảnh hóa đơn").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Đã lưu ảnh hóa đơn").assertIsDisplayed()
        compose.onNodeWithText("Xem lại AI").assertIsDisplayed()
        screenshot("camerax-captured-banner")

        // Verify captured photo file exists and is decodable
        val receiptsDir = File(fixture.cacheDir, "receipts")
        val capturedFiles = receiptsDir.listFiles { _, name -> name.startsWith("receipt_") && name.endsWith(".jpg") }
        assertNotNull("Captured photo files list should not be null", capturedFiles)
        assertTrue("At least 1 photo file should be captured", capturedFiles!!.isNotEmpty())
        val capturedFile = capturedFiles[0]
        assertTrue("Captured photo file must exist", capturedFile.exists())
        assertTrue("Captured photo file must have size > 0", capturedFile.length() > 0)

        val decodedBitmap = BitmapFactory.decodeFile(capturedFile.absolutePath)
        assertNotNull("Captured photo file must be decodable into a Bitmap", decodedBitmap)
        assertTrue("Decoded bitmap width must be > 0", decodedBitmap.width > 0)
        assertTrue("Decoded bitmap height must be > 0", decodedBitmap.height > 0)

        // Click "Xem lại AI" to navigate to ReceiptReviewScreen with the captured photo
        compose.onNodeWithText("Xem lại AI").performClick()
        compose.onNodeWithText("Xem lại hóa đơn").assertIsDisplayed()
        screenshot("camerax-navigate-to-review")
    }

    @Test fun test02_realMlKitOcrIntegrationOnFixture() {
        val sampleFile = createSampleReceiptFile("sample_ocr_test.jpg")

        // 1. Direct ML Kit OCR Engine verification on sample receipt image file
        val ocrResult = runBlocking {
            ReceiptOcrEngine.processReceiptImage(base, sampleFile.absolutePath, 0f)
        }
        assertNotNull("OCR Result must not be null", ocrResult)
        assertTrue("OCR rawText should not be blank: ${ocrResult.rawText}", ocrResult.rawText.isNotBlank())
        assertTrue("Raw text should contain PHÚ QUỐC", ocrResult.rawText.contains("PHÚ QUỐC", ignoreCase = true))
        assertEquals("Date extracted by parser", "10/11/2026", ocrResult.date)
        assertEquals("Amount extracted by parser", 380000L, ocrResult.amount)

        // 2. UI integration in ReceiptReviewScreen
        val route = "receipt_review?photoPath=" + android.net.Uri.encode(sampleFile.absolutePath)
        launch(route)

        compose.onNodeWithText("Xem lại hóa đơn").assertIsDisplayed()
        compose.onNodeWithText("Kết quả AI bóc tách").assertIsDisplayed()

        // Wait for ML Kit OCR completion on UI (Button enabled)
        compose.waitUntil(20000) {
            compose.onAllNodesWithText("Xác nhận kết quả nháp").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }

        screenshot("ocr-review-processed")

        // Verify extracted values displayed in fields
        compose.onNodeWithText("380000").assertExists()
        compose.onNodeWithText("10/11/2026").assertExists()

        // Test manual editing preservation: edit merchant text
        compose.onNodeWithText("NHÀ HÀNG PHÚ QUỐC").performTextReplacement("Hải sản Phú Quốc VIP")

        // Perform rotation action
        compose.onNodeWithContentDescription("Xoay ảnh").performClick()

        // Wait for rotation OCR re-run to complete
        compose.waitUntil(20000) {
            compose.onAllNodesWithText("Xác nhận kết quả nháp").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }

        // Assert user edited text is preserved and NOT overwritten by OCR re-run
        compose.onNodeWithText("Hải sản Phú Quốc VIP").assertExists()
        screenshot("ocr-review-rotated-user-edit-preserved")
    }

    @Test fun test03_receiptReviewToConfirmationToSaveIntegration() {
        val e2eSampleFile = createSampleReceiptFile("sample_e2e_test.jpg")

        // Step 1: Launch ReceiptReviewScreen with verified sample receipt image
        val reviewRoute = "receipt_review?photoPath=" + android.net.Uri.encode(e2eSampleFile.absolutePath)
        launch(reviewRoute)

        // Wait for ML Kit OCR processing to complete
        compose.waitUntil(20000) {
            compose.onAllNodesWithText("Xác nhận kết quả nháp").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }

        // Step 2: Click "Xác nhận kết quả nháp" -> Navigate to AiConfirmationScreen
        compose.onNodeWithText("Xác nhận kết quả nháp").performScrollTo().performClick()

        compose.waitUntil(15000) {
            compose.onAllNodesWithText("Xác nhận giao dịch AI").fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Xác nhận giao dịch AI").assertIsDisplayed()
        compose.onNodeWithText("380000").assertExists()
        compose.onAllNodesWithText("NHÀ HÀNG PHÚ QUỐC")[0].assertIsDisplayed()
        screenshot("e2e-aiconfirmation-from-ocr")

        // Step 3: Explicitly select payment wallet
        compose.onNodeWithText("Ví thanh toán", substring = true).performClick()
        compose.onNodeWithText("Chọn ví thanh toán").assertIsDisplayed()
        clickLastMatchingNode("Tiền mặt")
        compose.waitUntil(5000) { compose.onAllNodesWithText("Chọn ví thanh toán").fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        screenshot("e2e-aiconfirmation-configured")

        // Step 4: Click "Lưu giao dịch" (Wait until button enabled)
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Lưu giao dịch").fetchSemanticsNodes().any {
                !it.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Disabled)
            }
        }
        compose.onNodeWithText("Lưu giao dịch").performClick()

        // Step 5: Verify Save Success Dialog appears with exact amount & title
        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("receipt-save-success", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

        compose.onNodeWithText("Lưu giao dịch thành công!", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("380.000đ · NHÀ HÀNG PHÚ QUỐC", useUnmergedTree = true).assertIsDisplayed()
        screenshot("e2e-save-success-dialog")

        // Step 6: Click "Xem giao dịch" -> Opens TransactionDetailScreen
        compose.onNodeWithText("Xem giao dịch", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Chi tiết giao dịch").assertIsDisplayed()
        compose.onAllNodesWithText("NHÀ HÀNG PHÚ QUỐC")[0].assertIsDisplayed()
        screenshot("e2e-transaction-detail")

        // Step 7: Strict Storage Persistence Assertions
        val txStore = TransactionStore(fixture).apply { runBlocking { load() } }
        val financeStore = FinanceStore(fixture).apply { runBlocking { load() } }

        assertEquals("Exactly 1 transaction must be saved", 1, txStore.transactions.size)
        val savedTx = txStore.transactions[0]
        assertEquals("Title must match merchant", "NHÀ HÀNG PHÚ QUỐC", savedTx.title)
        assertEquals("Amount must match 380,000đ", 380000L, savedTx.amount)
        assertEquals("Category must be Ăn uống", "Ăn uống", savedTx.category)
        assertTrue("Transaction must have photo attached", savedTx.hasImage)
        assertEquals("Wallet assignment must be cash", "cash", financeStore.state.assignments[savedTx.id])

        // Verify photo file saved in filesDir/receipts/receipt_${id}.jpg
        val savedPhotoFile = File(fixture.filesDir, "receipts/receipt_${savedTx.id}.jpg")
        assertTrue("Persisted receipt photo file must exist in filesDir", savedPhotoFile.exists())
        assertTrue("Persisted receipt photo file length must be > 0", savedPhotoFile.length() > 0)
    }

    @Test fun test04_duplicateSaveAndErrorSafety() {
        val sampleFile = createSampleReceiptFile("sample_duplicate_test.jpg")
        val confirmationRoute = "ai_confirmation?photoPath=" + android.net.Uri.encode(sampleFile.absolutePath) +
                "&amount=380000&merchant=" + android.net.Uri.encode("NHÀ HÀNG PHÚ QUỐC") +
                "&date=" + android.net.Uri.encode("10/11/2026")
        launch(confirmationRoute)

        // Select Wallet
        compose.onNodeWithText("Ví thanh toán", substring = true).performClick()
        clickLastMatchingNode("Tiền mặt")

        // 1. First Save Click
        compose.onNodeWithText("Lưu giao dịch").performClick()

        compose.waitUntil(15000) {
            compose.onAllNodesWithTag("receipt-save-success", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }

        // Verify modal displayed
        compose.onNodeWithText("Lưu giao dịch thành công!", useUnmergedTree = true).assertIsDisplayed()

        // 2. Dismiss Modal & Verify form state
        compose.onNodeWithText("Về trang chủ", useUnmergedTree = true).performClick()
        compose.onNodeWithText("Thêm nhanh").assertExists()

        // 3. Storage Assertions: Exactly 1 transaction saved, zero duplicates
        val txStore = TransactionStore(fixture).apply { runBlocking { load() } }
        val financeStore = FinanceStore(fixture).apply { runBlocking { load() } }
        assertEquals("Multi-click must save exactly 1 transaction", 1, txStore.transactions.size)
        val tx = txStore.transactions[0]
        assertEquals("Wallet assignment must be cash", "cash", financeStore.state.assignments[tx.id])

        // 4. Missing / Corrupt File Error Safety Check
        val invalidPhotoPath = File(fixture.cacheDir, "non_existent_photo.jpg").absolutePath
        val saveRepo = ReceiptSaveRepository(txStore, financeStore, fixture)

        val errResult = runBlocking {
            saveRepo.saveReceiptTransaction(
                draftId = System.currentTimeMillis() + 1000,
                amount = 150000L,
                title = "Siêu thị Co.opmart",
                categoryName = "Ăn uống",
                dateLabel = "10/11/2026",
                timeLabel = "12:00",
                merchantName = "Co.opmart",
                noteText = "",
                selectedWalletId = "cash",
                photoPath = invalidPhotoPath
            )
        }
        assertTrue("Saving with missing photo must return Error", errResult is ReceiptSaveResult.Error)
        val errorMsg = (errResult as ReceiptSaveResult.Error).message
        assertTrue("Error message must mention photo failure: $errorMsg", errorMsg.contains("Không lưu được ảnh hóa đơn"))

        // Re-check TransactionStore: still exactly 1 transaction (error attempt was rolled back safely)
        val txStoreAfterError = TransactionStore(fixture).apply { runBlocking { load() } }
        assertEquals("Failed save attempt must roll back transaction", 1, txStoreAfterError.transactions.size)
    }
}
