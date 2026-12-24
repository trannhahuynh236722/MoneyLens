package com.moneylens.app

import android.content.ContextWrapper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.camera.ReceiptReviewScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class SmartReceiptInboxRestoreUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun reopenSavedReviewWithoutImageKeepsAnalysisAndManualEdits() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val namespace = "qa_receipt_restore_${System.nanoTime()}"
        val directory = File(target.cacheDir, namespace).apply { mkdirs() }
        val isolated = object : ContextWrapper(target) {
            override fun getFilesDir() = directory
            override fun getSharedPreferences(name: String, mode: Int) =
                target.getSharedPreferences("${namespace}_$name", mode)
        }
        val transactions = TransactionStore(isolated)
        val receipt = SmartReceiptEngine.parse("HÓA ĐƠN\nTrà sữa 27.000\nTổng cộng 27.000")
        val saved = runBlocking {
            transactions.load()
            SnapInboxStore(isolated).saveOrUpdateDraft(
                SnapDraftResult(
                    draftUuid = namespace,
                    accountKey = "local",
                    scanType = SmartSnapScanType.RECEIPT,
                    resolvedSourceType = SmartSnapSourceType.RECEIPT_SCAN,
                    analysisSource = AnalysisSource.QUICK_SCAN,
                    analysisStatus = AnalysisStatus.SUCCESS,
                    buddyState = BuddyState.RECOGNIZED_SUCCESS,
                    originalImagePath = File(directory, "missing.jpg").absolutePath,
                    merchantName = "Tên cửa hàng đã sửa",
                    transactionDateIso = "2026-12-10T18:07:00",
                    rawOcrPreview = receipt.rawText,
                    receiptAnalysis = receipt,
                    transactionItems = receipt.lineItems.map { it.toTransactionItem() },
                    receiptBreakdown = receipt.transactionBreakdown(),
                    confirmationState = DraftConfirmationState.SAVED_IN_INBOX,
                    userEditedFields = setOf(SmartSnapEditableField.AMOUNT, SmartSnapEditableField.MERCHANT)
                )
            )
        }
        val before = transactions.transactions.toList()
        var confirmedDraft: SnapDraftResult? = null
        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(LocalContext provides isolated, LocalTransactionStore provides transactions) {
                    ReceiptReviewScreen(
                        photoPath = saved.originalImagePath,
                        draftUuid = saved.draftUuid,
                        onBack = {},
                        onRetake = {},
                        onConfirmSmartSnap = { confirmedDraft = it }
                    )
                }
            }
        }
        compose.onNodeWithTag("review-merchant-input").performScrollTo()
        compose.onNodeWithText("Tên cửa hàng đã sửa").assertExists()
        compose.onNodeWithText("Xác nhận kết quả nháp").performScrollTo().performClick()
        compose.runOnIdle {
            val result = checkNotNull(confirmedDraft)
            assertEquals(saved.merchantName, result.merchantName)
            assertEquals(saved.receiptAnalysis, result.receiptAnalysis)
            assertEquals(saved.analysisStatus, result.analysisStatus)
            assertEquals(saved.transactionItems, result.transactionItems)
            assertEquals(saved.userEditedFields, result.userEditedFields)
            assertNull(result.suggestedAmount)
            assertEquals(AmountSource.UNKNOWN, result.amountSource)
            assertEquals(before, transactions.transactions.toList())
        }
        assertEquals(saved, runBlocking { SnapInboxStore(isolated).getDraft("local", saved.draftUuid) })
    }
}
