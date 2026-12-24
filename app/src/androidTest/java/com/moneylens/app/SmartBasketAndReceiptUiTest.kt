package com.moneylens.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.smartsnap.BasketDraft
import com.moneylens.app.data.smartsnap.BasketItemDraft
import com.moneylens.app.data.smartsnap.BasketReviewState
import com.moneylens.app.data.smartsnap.NormalizedProductRoi
import com.moneylens.app.data.smartsnap.ProductDetection
import com.moneylens.app.data.smartsnap.ProductRecognitionEvidence
import com.moneylens.app.data.smartsnap.SmartReceiptEngine
import com.moneylens.app.ui.screens.camera.SmartBasketReviewCard
import com.moneylens.app.ui.screens.camera.SmartReceiptBreakdownCard
import androidx.compose.material3.Surface
import com.moneylens.app.ui.theme.MoneyLensTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class SmartBasketAndReceiptUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun renderSmartBasketUiAndCaptureScreenshot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bmp = Bitmap.createBitmap(640, 480, Bitmap.Config.ARGB_8888).apply {
            val canvas = Canvas(this)
            canvas.drawColor(Color.rgb(245, 240, 234))
            val p1 = Paint().apply { color = Color.rgb(66, 133, 244) }
            canvas.drawRect(80f, 90f, 260f, 380f, p1)
            val p2 = Paint().apply { color = Color.rgb(232, 111, 138) }
            canvas.drawRect(330f, 120f, 540f, 390f, p2)
        }

        val draft = BasketDraft(
            draftUuid = "qa-basket-01",
            accountKey = "local",
            items = listOf(
                BasketItemDraft(
                    itemId = "qa-basket-01_obj_0",
                    displayName = "Sữa tươi TH True Milk 1L",
                    quantity = 2,
                    unitPriceVnd = 32000L,
                    boundingBox = NormalizedProductRoi(0.12f, 0.18f, 0.41f, 0.79f),
                    detectionScore = 0.89f,
                    evidence = ProductRecognitionEvidence(sourceLabel = "On-device OCR", confidence = 0.89f),
                    needsReview = false
                ),
                BasketItemDraft(
                    itemId = "qa-basket-01_obj_1",
                    displayName = "Bánh Oreo Vanilla 133g",
                    quantity = 1,
                    unitPriceVnd = null,
                    boundingBox = NormalizedProductRoi(0.51f, 0.25f, 0.84f, 0.81f),
                    detectionScore = 0.81f,
                    evidence = ProductRecognitionEvidence(sourceLabel = "Visual Memory", confidence = 0.81f),
                    needsReview = true
                )
            ),
            detections = listOf(
                ProductDetection("obj_0", NormalizedProductRoi(0.12f, 0.18f, 0.41f, 0.79f), 0.89f, 0.85f, true),
                ProductDetection("obj_1", NormalizedProductRoi(0.51f, 0.25f, 0.84f, 0.81f), 0.81f, 0.74f, false)
            ),
            detectorVersion = "moneylens-product-detector-v2",
            usedFallbackSingleCrop = false,
            latencyMs = 54L,
            reviewState = BasketReviewState.PARTIAL_UNKNOWN_PRICE
        )

        composeRule.setContent {
            MoneyLensTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = androidx.compose.ui.graphics.Color(0xFFFFF8F6)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp)
                    ) {
                        SmartBasketReviewCard(
                            basketDraft = draft,
                            previewBitmap = bmp,
                            selectedObjectId = "obj_0",
                            isScanningBasket = false,
                            onRunBasketScan = {},
                            onSelectDetection = {},
                            onUpdateBasket = {},
                            onApplyBasketToTransaction = {}
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Smart Basket · Giỏ hàng AI").assertExists()
        composeRule.onNodeWithText("Còn 1 món: Chưa xác định").assertExists()

        val outFile = File(context.getExternalFilesDir(null), "ss05a_smart_basket_ui.png")
        FileOutputStream(outFile).use { fos ->
            composeRule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 95, fos)
        }
        assertTrue(outFile.exists() && outFile.length() > 1000L)
    }

    @Test
    fun renderSmartReceiptUiAndCaptureScreenshot() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val receipt = SmartReceiptEngine.parse(
            """
            WINMART+ NGUYEN TRAI
            Ngay: 06/12/2026
            Sua tuoi TH True Milk 1L
            2 x 32.000  64.000
            Banh mi sandwich   25.000
            -5.000
            Tam tinh: 84.000
            Giam gia: 4.000
            Da bao gom VAT: 6.400
            Tong cong: 80.000
            """.trimIndent()
        )

        composeRule.setContent {
            MoneyLensTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = androidx.compose.ui.graphics.Color(0xFFFFF8F6)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp)
                    ) {
                        SmartReceiptBreakdownCard(result = receipt)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithText("Chi tiết & Đối soát hóa đơn").assertExists()
        composeRule.onNodeWithText("Đã đối soát khớp giữa chi tiết món và tổng thanh toán.").assertExists()

        val outFile = File(context.getExternalFilesDir(null), "ss05a_smart_receipt_ui.png")
        FileOutputStream(outFile).use { fos ->
            composeRule.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 95, fos)
        }
        assertTrue(outFile.exists() && outFile.length() > 1000L)
    }
}
