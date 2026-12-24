package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.data.ocr.ReceiptOcrResult
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.camera.AiConfirmationScreen
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FinalUxFlowTest {
    @get:Rule val ui = createComposeRule()

    @Test fun receiptFlow() = verifyFlow(SmartSnapScanType.RECEIPT)
    @Test fun productFlow() = verifyFlow(SmartSnapScanType.PRODUCT)

    private fun verifyFlow(type: SmartSnapScanType) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "finalux_" + java.util.UUID.randomUUID()
        val root = File(base.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
            override fun getNoBackupFilesDir() = File(root, "backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("$prefix-$name", mode)
        }
        val photo = File(root, "fixture.jpg")
        val bitmap = Bitmap.createBitmap(800, 1000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.BLACK; textSize = 38f }
        val lines = if (type == SmartSnapScanType.RECEIPT)
            listOf("HOA DON", "WinMart", "Banh mi  15000", "Tong cong 15000")
        else listOf("Bravo Apple Juice", "1 L", "Gia 25000")
        lines.forEachIndexed { index, line -> canvas.drawText(line, 40f, 100f + index * 75f, paint) }
        photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }
        bitmap.recycle()
        val transactions = TransactionStore(context)
        val finance = FinanceStore(context)
        runBlocking {
            transactions.load()
            finance.load()
            finance.saveWallet(FinanceWallet("qa-wallet", "Ví QA", 100000L), true)
        }
        var snapshot by mutableStateOf<SnapDraftResult?>(null)
        var retaken by mutableStateOf(false)
        var dark by mutableStateOf(false)
        try {
            ui.setContent {
                CompositionLocalProvider(LocalContext provides context,
                    LocalTransactionStore provides transactions, LocalFinanceStore provides finance) {
                    MoneyLensTheme(darkTheme = dark) {
                        val draft = snapshot
                        when {
                            retaken -> androidx.compose.material3.Text("Đã quay lại camera")
                            draft == null -> ReceiptReviewScreen(
                                photo.path, type, onBack = {}, onRetake = { retaken = true },
                                onConfirmSmartSnap = { SmartSnapSessionDraftCache.put(it); snapshot = it }
                            )
                            else -> AiConfirmationScreen(
                                photoPath = photo.path,
                                initialDraft = ReceiptOcrResult(draft.merchantName, null, draft.suggestedAmount,
                                    null, "", "Fixture", draft.suggestedAmount != null),
                                onBack = {}, onSaveSuccess = {}, scanType = type,
                                draftUuid = draft.draftUuid, onRetake = { retaken = true }
                            )
                        }
                    }
                }
            }
            ui.waitUntil(90000) { snapshot != null }
            ui.onNodeWithText("Xác nhận giao dịch AI").assertExists()
            ui.onNodeWithText("Xem lại AI").assertDoesNotExist()
            ui.runOnIdle { assertEquals(0, transactions.transactions.size) }
            saveScreenshot("confirmation-${type.name.lowercase()}-light.png")
            ui.runOnIdle { dark = true }
            ui.waitForIdle()
            saveScreenshot("confirmation-${type.name.lowercase()}-dark.png")
            ui.onNodeWithText("Chụp lại").performClick()
            ui.onNodeWithText("Đã quay lại camera").assertExists()
            ui.runOnIdle { assertEquals(0, transactions.transactions.size) }
        } finally {
            root.deleteRecursively()
            base.deleteSharedPreferences("$prefix-transactions")
            base.deleteSharedPreferences("$prefix-moneylens_finance")
        }
    }

    private fun saveScreenshot(name: String) {
        val image = ui.onRoot().captureToImage().asAndroidBitmap()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "qa/final-ux-ai")
        dir.mkdirs()
        File(dir, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
