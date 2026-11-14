package com.moneylens.app.data.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

object ReceiptOcrEngine {

    suspend fun processReceiptImage(
        context: Context,
        photoPath: String,
        rotationDegrees: Float = 0f
    ): ReceiptOcrResult = withContext(Dispatchers.IO) {
        val file = File(photoPath)
        if (!file.exists() || file.length() == 0L) {
            return@withContext ReceiptOcrResult(
                merchant = null,
                date = null,
                amount = null,
                note = null,
                rawText = "",
                confidenceLabel = "File ảnh không tồn tại",
                isSuccess = false
            )
        }

        val bitmap = runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(photoPath, options)

            // Downsample if image dimensions are very large
            val sampleSize = calculateInSampleSize(options, 1920, 1920)
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val src = BitmapFactory.decodeFile(photoPath, decodeOptions) ?: return@runCatching null

            if (rotationDegrees != 0f) {
                val matrix = Matrix().apply { postRotate(rotationDegrees) }
                Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
            } else {
                src
            }
        }.getOrNull()

        if (bitmap == null) {
            return@withContext ReceiptOcrResult(
                merchant = null,
                date = null,
                amount = null,
                note = null,
                rawText = "",
                confidenceLabel = "Không đọc được file ảnh",
                isSuccess = false
            )
        }

        processBitmap(context, bitmap)
    }

    suspend fun processBitmap(context: Context, bitmap: Bitmap): ReceiptOcrResult = suspendCancellableCoroutine { continuation ->
        var recognizer: com.google.mlkit.vision.text.TextRecognizer? = null
        try {
            val image = InputImage.fromBitmap(bitmap, 0)
            recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

            val currentRecognizer = recognizer

            continuation.invokeOnCancellation {
                runCatching { currentRecognizer.close() }
            }

            currentRecognizer.process(image)
                .addOnSuccessListener { visionText ->
                    // Group lines into 18px horizontal line bands and sort left-to-right
                    val lineList = mutableListOf<Triple<Int, Int, String>>()
                    for (block in visionText.textBlocks) {
                        for (line in block.lines) {
                            val box = line.boundingBox
                            val topBand = (box?.top ?: 0) / 18
                            val left = box?.left ?: 0
                            lineList.add(Triple(topBand, left, line.text))
                        }
                    }
                    lineList.sortWith(compareBy({ it.first }, { it.second }))
                    val orderedText = if (lineList.isNotEmpty()) {
                        lineList.joinToString("\n") { it.third }
                    } else {
                        visionText.text
                    }

                    val result = ReceiptParser.parseText(orderedText)
                    runCatching { currentRecognizer.close() }
                    if (continuation.isActive) continuation.resume(result)
                }
                .addOnFailureListener { exception ->
                    val errorResult = ReceiptOcrResult(
                        merchant = null,
                        date = null,
                        amount = null,
                        note = null,
                        rawText = "",
                        confidenceLabel = "Lỗi nhận diện OCR: ${exception.localizedMessage ?: "Không xác định"}",
                        isSuccess = false
                    )
                    runCatching { currentRecognizer.close() }
                    if (continuation.isActive) continuation.resume(errorResult)
                }
        } catch (e: Exception) {
            runCatching { recognizer?.close() }
            val errorResult = ReceiptOcrResult(
                merchant = null,
                date = null,
                amount = null,
                note = null,
                rawText = "",
                confidenceLabel = "Lỗi khởi tạo OCR: ${e.localizedMessage ?: "Lỗi hệ thống"}",
                isSuccess = false
            )
            if (continuation.isActive) continuation.resume(errorResult)
        }
    }

    private fun calculateInSampleSize(options: BitmapFactory.Options, reqWidth: Int, reqHeight: Int): Int {
        val height = options.outHeight
        val width = options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight = height / 2
            val halfWidth = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }
}
