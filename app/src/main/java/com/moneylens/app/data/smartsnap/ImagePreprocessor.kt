package com.moneylens.app.data.smartsnap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min

data class PreprocessedImageOutput(
    val colorBitmap: Bitmap,
    val ocrBitmap: Bitmap,
    val normalizedFile: File,
    val thumbnailFile: File,
    val quality: ImageQualityAssessment,
    val durationMs: Long
)

/**
 * Off-main-thread image preprocessing:
 * - EXIF orientation normalization + user rotation
 * - Bounded power-of-2 downsampling (max 1600px) to avoid OOM
 * - Grayscale contrast-stretched copy for ML Kit OCR
 * - Pure local blur & brightness quality check (variance of Laplacian + luma)
 */
object ImagePreprocessor {

    private const val MAX_ANALYSIS_DIMENSION = 1600
    private const val THUMB_DIMENSION = 256
    private const val QUALITY_SAMPLE_DIM = 160

    suspend fun preprocessForQuickScan(
        sourceFile: File,
        outputDir: File,
        extraRotationDegrees: Float = 0f
    ): Result<PreprocessedImageOutput> = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        runCatching {
            require(sourceFile.isFile && sourceFile.length() > 0L) { "File ảnh không tồn tại hoặc rỗng." }

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(sourceFile.absolutePath, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Không giải mã được kích thước ảnh." }

            val sampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, MAX_ANALYSIS_DIMENSION, MAX_ANALYSIS_DIMENSION)
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val rawBitmap = BitmapFactory.decodeFile(sourceFile.absolutePath, decodeOptions)
                ?: error("Không giải mã được nội dung ảnh.")

            val exifRotation = readExifRotationDegrees(sourceFile)
            val totalRotation = (exifRotation + extraRotationDegrees) % 360f
            val oriented = applyRotationAndBound(rawBitmap, totalRotation, MAX_ANALYSIS_DIMENSION)
            if (oriented !== rawBitmap) rawBitmap.recycle()

            val qualitySample = Bitmap.createScaledBitmap(
                oriented,
                min(QUALITY_SAMPLE_DIM, oriented.width).coerceAtLeast(16),
                min(QUALITY_SAMPLE_DIM, oriented.height).coerceAtLeast(16),
                true
            )
            val quality = assessBitmapQuality(qualitySample, oriented.width, oriented.height)
            if (qualitySample !== oriented) qualitySample.recycle()

            val ocrBitmap = enhanceContrastForOcr(oriented)

            if (!outputDir.exists()) outputDir.mkdirs()
            val normalizedFile = File(outputDir, "normalized.jpg")
            writeJpegAtomically(oriented, normalizedFile, 88)

            val thumbBitmap = scaleDown(oriented, THUMB_DIMENSION)
            val thumbFile = File(outputDir, "thumb.jpg")
            writeJpegAtomically(thumbBitmap, thumbFile, 82)
            if (thumbBitmap !== oriented) thumbBitmap.recycle()

            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            PreprocessedImageOutput(
                colorBitmap = oriented,
                ocrBitmap = ocrBitmap,
                normalizedFile = normalizedFile,
                thumbnailFile = thumbFile,
                quality = quality,
                durationMs = elapsedMs
            )
        }
    }

    internal fun readExifRotationDegrees(file: File): Float {
        return runCatching {
            val exif = ExifInterface(file.absolutePath)
            when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
    }

    internal fun applyRotationAndBound(bitmap: Bitmap, rotationDegrees: Float, maxDim: Int): Bitmap {
        val normalizedDeg = ((rotationDegrees % 360f) + 360f) % 360f
        val maxSide = max(bitmap.width, bitmap.height)
        val scale = if (maxSide > maxDim) maxDim.toFloat() / maxSide.toFloat() else 1f
        if (normalizedDeg == 0f && scale == 1f) return bitmap

        val matrix = Matrix().apply {
            if (scale < 1f) postScale(scale, scale)
            if (normalizedDeg != 0f) postRotate(normalizedDeg)
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val maxSide = max(bitmap.width, bitmap.height)
        if (maxSide <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxSide.toFloat()
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    internal fun enhanceContrastForOcr(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val grayMatrix = ColorMatrix().apply { setSaturation(0f) }
        val contrast = 1.25f
        val translate = (-0.5f * contrast + 0.5f) * 255f
        val contrastMatrix = ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, translate,
                0f, contrast, 0f, 0f, translate,
                0f, 0f, contrast, 0f, translate,
                0f, 0f, 0f, 1f, 0f
            )
        )
        grayMatrix.postConcat(contrastMatrix)
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(grayMatrix) }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun assessBitmapQuality(sample: Bitmap, fullWidth: Int, fullHeight: Int): ImageQualityAssessment {
        val w = sample.width
        val h = sample.height
        val pixels = IntArray(w * h)
        sample.getPixels(pixels, 0, w, 0, 0, w, h)
        val luma = IntArray(pixels.size) { idx ->
            val p = pixels[idx]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (299 * r + 587 * g + 114 * b) / 1000
        }
        return assessLumaQuality(luma, w, h, fullWidth, fullHeight)
    }

    /**
     * Pure Kotlin image quality assessment (100% JVM unit-testable without Android runtime).
     * Uses 4x4 regional 90th-percentile Laplacian variance so crisp receipts/products on clean white
     * backgrounds pass while uniformly out-of-focus or extremely dark/overexposed photos fail cleanly.
     */
    fun assessLumaQuality(
        luma: IntArray,
        sampleWidth: Int,
        sampleHeight: Int,
        fullWidth: Int = sampleWidth,
        fullHeight: Int = sampleHeight
    ): ImageQualityAssessment {
        if (luma.isEmpty() || sampleWidth < 8 || sampleHeight < 8) {
            return ImageQualityAssessment(
                isAcceptable = false,
                isBlurry = true,
                isTooDark = false,
                isTooBright = false,
                sharpnessScore = 0.0,
                averageLuma = 0.0,
                width = fullWidth,
                height = fullHeight,
                reasonVi = "Kích thước ảnh quá nhỏ để đọc thông tin."
            )
        }

        var sumLuma = 0.0
        for (v in luma) sumLuma += v
        val avgLuma = sumLuma / luma.size.toDouble()

        val gridCols = 4
        val gridRows = 4
        val cellW = (sampleWidth - 2) / gridCols
        val cellH = (sampleHeight - 2) / gridRows
        val cellVariances = mutableListOf<Double>()

        if (cellW >= 2 && cellH >= 2) {
            for (gr in 0 until gridRows) {
                for (gc in 0 until gridCols) {
                    val startX = 1 + gc * cellW
                    val startY = 1 + gr * cellH
                    val endX = if (gc == gridCols - 1) sampleWidth - 1 else startX + cellW
                    val endY = if (gr == gridRows - 1) sampleHeight - 1 else startY + cellH
                    var sum = 0.0
                    var sumSq = 0.0
                    var count = 0
                    for (y in startY until endY) {
                        val rowOffset = y * sampleWidth
                        for (x in startX until endX) {
                            val idx = rowOffset + x
                            val lap = (-4 * luma[idx] +
                                luma[idx - 1] + luma[idx + 1] +
                                luma[idx - sampleWidth] + luma[idx + sampleWidth]).toDouble()
                            sum += lap
                            sumSq += lap * lap
                            count++
                        }
                    }
                    if (count > 0) {
                        val mean = sum / count
                        val variance = (sumSq / count) - (mean * mean)
                        cellVariances.add(variance.coerceAtLeast(0.0))
                    }
                }
            }
        }

        val sortedVars = cellVariances.sorted()
        val p85Idx = ((sortedVars.size - 1) * 0.85).toInt().coerceIn(0, (sortedVars.size - 1).coerceAtLeast(0))
        val regionalSharpness = sortedVars.getOrNull(p85Idx) ?: 0.0

        val tooSmall = fullWidth < 120 || fullHeight < 120
        val isTooDark = avgLuma < 32.0
        val isTooBright = avgLuma > 253.5 && regionalSharpness < 40.0
        val isBlurry = regionalSharpness < 35.0 || tooSmall

        val reason = when {
            tooSmall -> "Ảnh có độ phân giải quá thấp."
            isTooDark -> "Ảnh quá tối, chưa nhìn rõ chữ hoặc sản phẩm."
            isTooBright -> "Ảnh bị chói sáng, chưa nhận rõ chi tiết."
            isBlurry -> "Ảnh hơi mờ, chưa đủ sắc nét để đọc nhanh."
            else -> null
        }

        return ImageQualityAssessment(
            isAcceptable = !isBlurry && !isTooDark && !isTooBright,
            isBlurry = isBlurry,
            isTooDark = isTooDark,
            isTooBright = isTooBright,
            sharpnessScore = regionalSharpness,
            averageLuma = avgLuma,
            width = fullWidth,
            height = fullHeight,
            reasonVi = reason
        )
    }

    internal fun calculateInSampleSize(width: Int, height: Int, reqWidth: Int, reqHeight: Int): Int {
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

    private fun writeJpegAtomically(bitmap: Bitmap, target: File, quality: Int) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
            out.fd.sync()
        }
        if (target.exists()) target.delete()
        check(tmp.renameTo(target)) { "Không ghi được file ảnh chuẩn hóa." }
    }
}
