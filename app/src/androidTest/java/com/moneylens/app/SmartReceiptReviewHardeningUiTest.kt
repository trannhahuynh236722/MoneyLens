package com.moneylens.app

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.smartsnap.*
import java.io.File
import com.moneylens.app.ui.screens.camera.BuddyStatusCard
import com.moneylens.app.ui.screens.camera.SmartReceiptBreakdownCard
import com.moneylens.app.ui.theme.MoneyLensTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SmartReceiptReviewHardeningUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun editingReceiptLinePreservesQuantityPriceAndDiscount() {
        val result = mutableStateOf(SmartReceiptEngine.parse(
            "HOA DON\nBánh mì\n2 x 15.000 30.000\nTổng cộng 30.000"
        ))
        compose.setContent {
            MoneyLensTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SmartReceiptBreakdownCard(result.value, onReview = { result.value = it })
                }
            }
        }
        compose.onNodeWithText("Sửa dòng").performScrollTo().performClick()
        compose.onNodeWithText("Số lượng").assertExists()
        compose.onNodeWithText("Đơn giá (₫)").assertExists()
        compose.onNodeWithText("Thành tiền trước giảm giá (₫)").assertExists()
        compose.onNodeWithText("Giảm giá dòng (₫)").assertExists()
        val screenshot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val evidenceDir = File(
            InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),
            "qa/vision-09"
        ).apply { mkdirs() }
        File(evidenceDir, "receipt-edit-dialog.png").outputStream().use {
            screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
        screenshot.recycle()
        compose.onNodeWithText("Số lượng").performTextReplacement("3")
        compose.onNodeWithText("Đơn giá (₫)").performTextReplacement("15000")
        compose.onNodeWithText("Thành tiền trước giảm giá (₫)").performTextReplacement("45000")
        compose.onNodeWithText("Giảm giá dòng (₫)").performTextReplacement("5000")
        compose.onNodeWithText("Lưu dòng").performClick()
        compose.runOnIdle {
            val item = result.value.lineItems.single()
            assertEquals(3, item.quantity)
            assertEquals(3.toBigDecimal(), item.observedQuantity)
            assertEquals(15_000L, item.unitPriceVnd)
            assertEquals(45_000L, item.lineTotalVnd)
            assertEquals(5_000L, item.discountVnd)
            assertEquals(40_000L, item.netLineTotalVnd)
            assertEquals(10_000L, result.value.reconciliation.discrepancyVnd)
            assertEquals(ReceiptRecognition.TOTAL_MISMATCH, result.value.recognition)
        }
    }

    @Test fun mismatchOverridesLegacySuccessAndUncertainLineCanBeRemoved() {
        val result = mutableStateOf(SmartReceiptEngine.parse(
            "HOA DON\nTra sua 26.700\nl2l | 2.700\nTong cong 27.000"
        ))
        compose.setContent {
            MoneyLensTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BuddyStatusCard(BuddyState.RECOGNIZED_SUCCESS, receiptRecognition = result.value.recognition)
                    SmartReceiptBreakdownCard(result.value, onReview = { result.value = it })
                }
            }
        }
        compose.onNodeWithText("Tổng tiền không khớp").assertExists()
        compose.onNodeWithText(BuddyState.RECOGNIZED_SUCCESS.titleVi).assertDoesNotExist()
        compose.onNodeWithText(BuddyState.RECOGNIZED_SUCCESS.messageVi).assertDoesNotExist()
        compose.onNodeWithText("Cần xác minh · l2l | 2.700").assertExists()
        compose.onAllNodesWithText("Loại dòng")[1].performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(0L, result.value.uncertainSumVnd)
            assertEquals(26_700L, result.value.reconciliation.itemsSumVnd)
            assertEquals(27_000L, result.value.reconciliation.printedTotalVnd)
        }
    }
}
