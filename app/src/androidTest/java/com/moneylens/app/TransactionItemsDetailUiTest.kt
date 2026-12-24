package com.moneylens.app

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.smartsnap.BasketDraft
import com.moneylens.app.data.smartsnap.BasketItemDraft
import com.moneylens.app.data.smartsnap.BasketReviewState
import com.moneylens.app.data.smartsnap.SmartReceiptEngine
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.detail.ManHinhChiTietGiaoDich
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TransactionItemsDetailUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun reloadsBasketAndReceiptAlongsideLegacyTransactionAndRendersUnknownPrices() {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val preferencesName = "qa_items_${UUID.randomUUID()}"
        val isolated = object : ContextWrapper(target) {
            override fun getSharedPreferences(name: String, mode: Int) =
                target.getSharedPreferences(preferencesName, mode)
        }
        val basket = BasketDraft(
            "qa", "local", listOf(
                BasketItemDraft(displayName = "Trà hoa nhài", quantity = 2, unitPriceVnd = 57500),
                BasketItemDraft(displayName = "Túi giấy")
            ), emptyList(), "qa", false, 0, BasketReviewState.PARTIAL_UNKNOWN_PRICE
        )
        val receipt = SmartReceiptEngine.parse(
            "CUA HANG\nHOA DON\nTao 0,500 kg x 240.000 120.000\nTong cong: 115.000"
        )
        val base = TransactionUi(1, "Giỏ hàng QA", "Mua sắm", 115000,
            TransactionTypeUi.EXPENSE, "10/12/2026", "08:00", iconKey = "shopping")
        try {
            val store = runBlocking {
                val writer = TransactionStore(isolated)
                writer.load()
                assertTrue(writer.insertNewTransaction(base.copy(items = basket.transactionItems())) is TransactionSaveResult.Inserted)
                val receiptItems = receipt.lineItems.map { it.toTransactionItem() }
                assertTrue(receiptItems.isNotEmpty())
                assertTrue(writer.insertNewTransaction(base.copy(id = 2, title = "Hóa đơn QA",
                    items = receiptItems, receiptBreakdown = receipt.transactionBreakdown())) is TransactionSaveResult.Inserted)
                assertTrue(writer.insertNewTransaction(base.copy(id = 3)) is TransactionSaveResult.Inserted)
                TransactionStore(isolated).also { it.load() }
            }
            assertEquals(listOf(0, 1, 2), store.transactions.map { it.items.size })
            assertEquals(115000L, store.transactions.last().amount)
            val transactionId = mutableLongStateOf(1L)
            compose.setContent {
                MoneyLensTheme {
                    CompositionLocalProvider(LocalTransactionStore provides store) {
                        key(transactionId.longValue) {
                            ManHinhChiTietGiaoDich(transactionId.longValue, onBack = {}, onEdit = {}, onDelete = {})
                        }
                    }
                }
            }
            compose.onNodeWithText("Túi giấy").performScrollTo().assertExists()
            compose.onNodeWithText("Đơn giá: Chưa xác định").assertExists()
            compose.onNodeWithText("Thành tiền: Chưa xác định").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Đơn giá: 57.500 ₫").assertExists()
            captureScreenshot(target.getExternalFilesDir(null), "ss05b_basket_detail.png")

            compose.runOnIdle { transactionId.longValue = 2L }
            compose.onNodeWithText("Số lượng: 0.5 kg").performScrollTo().assertExists()
            compose.onNodeWithText("Đơn giá: 240.000 ₫").assertExists()
            compose.onNodeWithText("Thành tiền: 120.000 ₫").assertExists()
            compose.onNodeWithText("Tổng các dòng hàng chênh lệch với số tiền đã xác nhận.")
                .performScrollTo().assertIsDisplayed()
            captureScreenshot(target.getExternalFilesDir(null), "ss05b_receipt_detail.png")
        } finally {
            target.deleteSharedPreferences(preferencesName)
        }
    }

    private fun captureScreenshot(directory: File?, name: String) {
        File(requireNotNull(directory), name).outputStream().use {
            assertTrue(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
