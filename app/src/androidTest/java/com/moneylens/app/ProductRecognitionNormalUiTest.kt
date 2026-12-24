package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Normal route regression: fixture is only a local blank image, never a provider/UI replacement. */
@RunWith(AndroidJUnit4::class)
class ProductRecognitionNormalUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun normalBlankProductKeepsManualEntryAndHidesDiagnosticControls() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "vision05_normal_" + UUID.randomUUID()
        val root = File(base.cacheDir, prefix).apply { mkdirs() }
        val fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir() = root
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("$prefix-$name", mode)
        }
        val photo = File(root, "blank.png")
        Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888).also { bitmap ->
            bitmap.eraseColor(android.graphics.Color.LTGRAY)
            photo.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        val transactions = TransactionStore(fixture)
        val finance = FinanceStore(fixture)
        runBlocking { transactions.load(); finance.load() }
        try {
            ui.setContent {
                CompositionLocalProvider(
                    LocalContext provides fixture,
                    LocalTransactionStore provides transactions,
                    LocalFinanceStore provides finance
                ) {
                    MoneyLensTheme {
                        ReceiptReviewScreen(photo.path, SmartSnapScanType.PRODUCT,
                            onBack = {}, onRetake = {})
                    }
                }
            }
            ui.waitUntil(20000) {
                runCatching {
                    ui.onNodeWithText("Mình chưa đọc đủ thông tin sản phẩm. Bạn nhập tên, danh mục và số tiền thực tế nhé!")
                        .assertExists()
                }.isSuccess
            }
            ui.onNodeWithText("Semantic Shadow QA").assertDoesNotExist()
            ui.onNodeWithText("Quét lại và lưu trace QA cục bộ").assertDoesNotExist()
            ui.onNodeWithText("Chọn vùng sản phẩm").assertDoesNotExist()
            val emptyInput = SemanticsMatcher.expectValue(
                androidx.compose.ui.semantics.SemanticsProperties.EditableText,
                androidx.compose.ui.text.AnnotatedString("")
            )
            ui.onNodeWithTag("review-amount-input").performScrollTo().assert(emptyInput)
            ui.onNodeWithTag("review-product-title-input").performScrollTo().assert(emptyInput)
            ui.onNodeWithTag("review-merchant-input").assertDoesNotExist()
            ui.onNodeWithTag("review-note-input").assertDoesNotExist()
        } finally {
            base.deleteSharedPreferences("$prefix-transactions")
            base.deleteSharedPreferences("$prefix-moneylens_finance")
            root.deleteRecursively()
        }
    }
}
