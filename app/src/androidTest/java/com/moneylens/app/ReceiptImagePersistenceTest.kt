package com.moneylens.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

@RunWith(AndroidJUnit4::class)
class ReceiptImagePersistenceTest {

    private fun createDummyJpegFile(context: android.content.Context, filename: String): File {
        val bitmap = Bitmap.createBitmap(400, 600, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 28f
        }
        canvas.drawText("HOA DON KHANH HANG", 20f, 50f, paint)
        canvas.drawText("TONG CONG: 135.000", 20f, 100f, paint)

        val file = File(context.cacheDir, filename)
        FileOutputStream(file).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        return file
    }

    @Test
    fun testReceiptImagePersistenceCopyAndDecode(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        val txStore = TransactionStore(context)
        val financeStore = FinanceStore(context)
        txStore.load()
        financeStore.load()

        var wallet = financeStore.state.wallets.find { !it.archived }
        if (wallet == null) {
            val newWallet = FinanceWallet("w_img_test", "Ví Ví dụ", WalletKind.CASH, 500000L)
            financeStore.saveWallet(newWallet, makeDefault = true)
            wallet = newWallet
        }

        // 1. Create source photo in cacheDir
        val cachePhoto = createDummyJpegFile(context, "cache_receipt_test.jpg")
        assertTrue("Source photo must exist in cacheDir", cachePhoto.exists() && cachePhoto.length() > 0)

        // 2. Save transaction with photo
        val repo = ReceiptSaveRepository(txStore, financeStore, context)
        val draftId = 7777001L

        val result = repo.saveReceiptTransaction(
            draftId = draftId,
            amount = 135000L,
            title = "Siêu thị Co.opmart",
            categoryName = "Ăn uống",
            dateLabel = "08/11/2026",
            timeLabel = "14:30",
            merchantName = "Co.opmart",
            noteText = "Kiểm thử Ảnh Hóa Đơn",
            selectedWalletId = wallet.id,
            photoPath = cachePhoto.absolutePath
        )

        assertTrue(result is ReceiptSaveResult.Success)
        val savedTxId = (result as ReceiptSaveResult.Success).transactionId

        // 3. Verify persistent photo file in files/receipts/receipt_<savedTxId>.jpg
        val persistentPhoto = File(context.filesDir, "receipts/receipt_${savedTxId}.jpg")
        assertTrue("Persistent receipt photo file must exist", persistentPhoto.exists())
        assertTrue("Persistent photo size must be > 0 bytes", persistentPhoto.length() > 0)

        // 4. Verify bitmap decoding
        val decodedBitmap = BitmapFactory.decodeFile(persistentPhoto.absolutePath)
        assertNotNull("Decoded bitmap must not be null", decodedBitmap)
        assertEquals(400, decodedBitmap.width)
        assertEquals(600, decodedBitmap.height)

        // Cleanup
        txStore.delete(savedTxId)
        if (persistentPhoto.exists()) persistentPhoto.delete()
    }
}
