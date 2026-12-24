package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.money
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.transaction.ManHinhGiaoDich
import com.moneylens.app.ui.screens.transaction.TransactionItemUi
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.detail.ManHinhChiTietGiaoDich
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Vision09bReceiptE2eTest {
    @get:Rule val compose = createComposeRule()

    private fun isolatedContext(base: Context, label: String): Pair<Context, File> {
        val root = File(base.cacheDir, "vision09b_$label").apply { mkdirs() }
        val wrapped = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = root
            override fun getNoBackupFilesDir(): File = File(root, "no_backup").apply { mkdirs() }
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("vision09b_$label-$name", mode)
        }
        return wrapped to root
    }

    @Test
    fun receiptTotalsStaySingleAcrossHomeHistoryAndDetail(): Unit = runBlocking {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val (context, root) = isolatedContext(target, "screens")
        try {
            val transactions = TransactionStore(context).apply { load() }
            val finance = FinanceStore(context).apply { load() }
            val receipt = TransactionUi(
                id = 9_090_001L,
                title = "WinMart receipt QA",
                category = "Ăn uống",
                amount = 80_000L,
                type = TransactionTypeUi.EXPENSE,
                dateLabel = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                time = "12:30",
                merchant = "WinMart QA",
                iconKey = "restaurant",
                idempotencyKey = "vision09b-receipt-one",
                items = listOf(
                    TransactionItemUi("Sữa", "hộp", BigDecimal("2"), BigDecimal("32000"), BigDecimal("64000")),
                    TransactionItemUi("Bánh mì", "ổ", BigDecimal.ONE, BigDecimal("16000"), BigDecimal("16000"))
                )
            )
            assertTrue(transactions.insertNewTransaction(receipt) is TransactionSaveResult.Inserted)
            assertEquals(1, transactions.transactions.size)
            assertEquals(80_000L, transactions.transactions.single().amount)

            val route = mutableStateOf("home")
            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(
                        LocalContext provides context,
                        LocalTransactionStore provides transactions,
                        LocalFinanceStore provides finance,
                        LocalInspectionMode provides true
                    ) {
                        when (route.value) {
                            "home" -> ManHinhTrangChu(referenceDate = LocalDate.now(), useRemoteOverride = false)
                            "history" -> ManHinhGiaoDich(referenceDate = LocalDate.now(), useRemoteOverride = false)
                            else -> ManHinhChiTietGiaoDich(receipt.id, onBack = {}, onEdit = {}, onDelete = {})
                        }
                    }
                }
            }
            compose.waitForIdle()
            assertTrue(compose.onAllNodesWithText(money(80_000L), substring = true).fetchSemanticsNodes().isNotEmpty())
            saveScreenshot(target, "vision09b-home.png")

            route.value = "history"
            compose.waitForIdle()
            compose.onNodeWithText("WinMart receipt QA", substring = true).assertExists()
            assertTrue(compose.onAllNodesWithText("80.000", substring = true).fetchSemanticsNodes().isNotEmpty())
            assertEquals(1, transactions.transactions.count { it.idempotencyKey == "vision09b-receipt-one" })
            saveScreenshot(target, "vision09b-history.png")

            route.value = "detail"
            compose.waitForIdle()
            compose.onNodeWithText("Chi tiết giao dịch").assertExists()
            assertTrue(compose.onAllNodesWithText("80.000", substring = true).fetchSemanticsNodes().isNotEmpty())
            compose.onNodeWithText("Sữa").performScrollTo().assertExists()
            compose.onNodeWithText("Bánh mì").performScrollTo().assertExists()
            saveScreenshot(target, "vision09b-detail.png")
        } finally {
            target.deleteSharedPreferences("vision09b_screens-transactions")
            target.deleteSharedPreferences("vision09b_screens-moneylens_finance")
            root.deleteRecursively()
        }
    }

    @Test
    fun accountSwitchHidesPreviousReceiptDraftAndFallbackKeepsManualReviewAvailable() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val (context, root) = isolatedContext(target, "accounts")
        val transactions = TransactionStore(context)
        runBlocking { transactions.load() }
        val inbox = SnapInboxStore(context)
        val draftId = "vision09b-shared-draft"
        val parsed = SmartReceiptEngine.parse("HÓA ĐƠN\nTrà sữa 27.000\nTổng cộng 27.000")
        runBlocking {
            inbox.saveOrUpdateDraft(
                SnapDraftResult(
                    draftUuid = draftId,
                    accountKey = "user_101",
                    scanType = SmartSnapScanType.RECEIPT,
                    resolvedSourceType = SmartSnapSourceType.RECEIPT_SCAN,
                    analysisSource = AnalysisSource.QUICK_SCAN,
                    analysisStatus = AnalysisStatus.SUCCESS,
                    buddyState = BuddyState.RECOGNIZED_SUCCESS,
                    transactionDateIso = "2026-12-22T12:30:00",
                    originalImagePath = File(root, "missing-receipt.jpg").absolutePath,
                    merchantName = "ACCOUNT_A_ONLY",
                    extractedTitle = "ACCOUNT_A_ONLY",
                    suggestedAmount = 27_000L,
                    amountSource = AmountSource.RECEIPT_TOTAL,
                    rawOcrPreview = parsed.rawText,
                    receiptAnalysis = parsed,
                    transactionItems = parsed.lineItems.map { it.toTransactionItem() },
                    confirmationState = DraftConfirmationState.SAVED_IN_INBOX
                )
            )
        }
        try {
            AuthSessionStore.save("qa-token-a", "101", "QA A", "a@example.invalid", 3600)
            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(
                        LocalContext provides context,
                        LocalTransactionStore provides transactions,
                        LocalFinanceStore provides FinanceStore(context)
                    ) {
                        ReceiptReviewScreen(
                            photoPath = File(root, "missing-receipt.jpg").absolutePath,
                            draftUuid = draftId,
                            onBack = {},
                            onRetake = {}
                        )
                    }
                }
            }
            compose.onNodeWithText("ACCOUNT_A_ONLY").performScrollTo().assertExists()
            assertTrue(runBlocking { inbox.getDraft("user_101", draftId) != null })

            AuthSessionStore.save("qa-token-b", "202", "QA B", "b@example.invalid", 3600)
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("ACCOUNT_A_ONLY").fetchSemanticsNodes().isEmpty()
            }
            assertTrue(runBlocking { inbox.getDraft("user_202", draftId) == null })
            assertTrue(runBlocking { inbox.getDraft("user_101", draftId) != null })

        } finally {
            AuthSessionStore.clear()
            target.deleteSharedPreferences("vision09b_accounts-transactions")
            target.deleteSharedPreferences("vision09b_accounts-moneylens_finance")
            root.deleteRecursively()
        }
    }

    @Test
    fun failedAiDraftShowsManualReceiptReviewFallback() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val (context, root) = isolatedContext(target, "fallback")
        val transactions = TransactionStore(context)
        runBlocking { transactions.load() }

        val draftId = "vision09b-fallback"
        runBlocking {
            SnapInboxStore(context).saveOrUpdateDraft(
                SnapDraftResult(
                    draftUuid = draftId,
                    accountKey = "local",
                    scanType = SmartSnapScanType.RECEIPT,
                    resolvedSourceType = SmartSnapSourceType.RECEIPT_SCAN,
                    analysisSource = AnalysisSource.QUICK_SCAN,
                    analysisStatus = AnalysisStatus.ERROR,
                    buddyState = BuddyState.CLOUD_AI_UNAVAILABLE,
                    transactionDateIso = "2026-12-22T12:30:00",
                    originalImagePath = File(root, "missing-receipt.jpg").absolutePath,
                    amountSource = AmountSource.UNKNOWN,
                    confirmationState = DraftConfirmationState.SAVED_IN_INBOX
                )
            )
        }
        try {
            AuthSessionStore.clear()
            var confirmed: SnapDraftResult? = null
            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(
                        LocalContext provides context,
                        LocalTransactionStore provides transactions,
                        LocalFinanceStore provides FinanceStore(context)
                    ) {
                        ReceiptReviewScreen(
                            photoPath = File(root, "missing-receipt.jpg").absolutePath,
                            draftUuid = draftId,
                            onBack = {},
                            onRetake = {},
                            onConfirmSmartSnap = { confirmed = it }
                        )
                    }
                }
            }
            compose.onNodeWithText("AI tạm thời không khả dụng").performScrollTo().assertExists()
            compose.onNodeWithTag("review-merchant-input").performScrollTo().performTextReplacement("Nhập tay QA")
            compose.onNodeWithText("Xác nhận kết quả nháp").performScrollTo().performClick()
            compose.runOnIdle { assertEquals("Nhập tay QA", confirmed?.merchantName) }
        } finally {
            AuthSessionStore.clear()
            target.deleteSharedPreferences("vision09b_fallback-transactions")
            target.deleteSharedPreferences("vision09b_fallback-moneylens_finance")
            root.deleteRecursively()
        }
    }

    private fun saveScreenshot(target: Context, name: String) {
        val output = File(target.getExternalFilesDir(null), "qa/vision-09").apply { mkdirs() }
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        try {
            File(output, name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bitmap.recycle() }
    }
}
