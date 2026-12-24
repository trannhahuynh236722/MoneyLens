package com.moneylens.app

import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.screens.camera.ProductPriceHistory
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class AdvancedPriceHistoryUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun showsEmptyHistoryThenNormalizedPurchasesAndUpdatesAfterCorrectionAndDelete() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = java.nio.file.Files.createTempDirectory(context.cacheDir.toPath(), "qa-price-history-").toFile()
        val repository = ProductMemoryRepository(directory)
        val initial = ProductMemoryEntry("empty", "qa_local", "tea", productName = "Trà hoa nhài 180ml",
            packageSize = "180ml", lastConfirmedPrice = 0, averageConfirmedPrice = 0, observations = emptyList())
        val entry = mutableStateOf(initial)
        val all = mutableStateOf(listOf(initial))

        fun refresh() {
            all.value = runBlocking { repository.listEntries("qa_local") }
            entry.value = all.value.first { it.packageSize == "180ml" }
        }
        compose.setContent {
            MoneyLensTheme {
                ProductPriceHistory(entry.value, all.value, onEdit = { observation ->
                    runBlocking { repository.updateObservation(observation.accountKey, observation.memoryId,
                        observation.observationId, 17000.toBigDecimal()) }
                    refresh()
                }, onDelete = { observation ->
                    runBlocking { repository.deleteObservation(observation.accountKey, observation.memoryId,
                        observation.observationId) }
                    refresh()
                }, onDismiss = {})
            }
        }
        compose.onNodeWithText("Chưa có lịch sử giá").assertIsDisplayed()
        capture(File(context.getExternalFilesDir(null), "ss05b_phase2_before.png"))
        runBlocking {
            repository.learnConfirmedPurchase("qa_local", "Trà hoa nhài 180ml", 18000,
                transactionId = 1, purchaseQuantity = 1.toBigDecimal(), purchasedDateIso = "2026-12-10")
            repository.learnConfirmedPurchase("qa_local", "Trà hoa nhài 1L", 85000,
                transactionId = 2, purchaseQuantity = 1.toBigDecimal(), purchasedDateIso = "2026-12-10")
        }
        compose.runOnIdle { refresh() }
        compose.onNodeWithText("Giá tốt nhất theo đơn vị: 1L").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Người dùng xác nhận · Đã xác nhận hoặc sửa thủ công").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Xóa lần ghi giá").performScrollTo().assertIsDisplayed()
        capture(File(context.getExternalFilesDir(null), "ss05b_phase2_after.png"))
        compose.onNodeWithText("Sửa giá").performScrollTo().performClick()
        compose.onNodeWithText("Gần nhất: 17.000 ₫").assertExists()
        compose.onNodeWithText("Xóa lần ghi giá").performScrollTo().performClick()
        compose.onNodeWithText("Chưa có lịch sử giá").performScrollTo().assertIsDisplayed()
    }

    private fun capture(file: File) {
        file.outputStream().use {
            assertTrue(compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
