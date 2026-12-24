package com.moneylens.app.data.smartsnap

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure JVM-testable fail-closed sanitizer checking OCR/barcode hints BEFORE
 * any cloud consent sheet or network upload can occur.
 *
 * NOTE: Heuristic PII/financial filtering is defense-in-depth only and NEVER claims 100% accuracy;
 * users MUST inspect the exact cropped image preview before consenting to upload.
 */
object CloudPrivacyTextSanitizer {

    const val PRIVACY_NOTICE_VERSION = "2026-12-v1"
    private const val MAX_OCR_HINT_CHARS = 450
    private const val MAX_BARCODE_HINT_CHARS = 64

    private val BANK_OR_CARD_REGEX = Regex(
        "(?:\\b\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{4}[\\s-]?\\d{3,4}\\b)|(?:\\b(?:STK|SO TAI KHOAN|ACCOUNT NO|IBAN|CVV|CVC)\\b)"
    )
    private val EMVCO_QR_REGEX = Regex("000201(?:01021[12]|.*5802VN)")
    private val PHONE_OR_ID_REGEX = Regex("(?:(?:\\+?84|0)[35789]\\d{8}\\b)|(?:\\b(?:CCCD|CMND|PASSPORT|HO CHIEU)\\b)")
    private val EMAIL_REGEX = Regex("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}")
    private val JWT_REGEX = Regex("eyJ[A-Za-z0-9_-]{8,}\\.eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]+")
    private val OTP_REGEX = Regex("\\b(?:OTP|MA XAC NHAN|VERIFICATION CODE)\\b")
    private val SENSITIVE_FINANCIAL_OR_RECEIPT_REGEX = Regex(
        "\\b(?:VIETCOMBANK|TECHCOMBANK|MBBANK|BIDV|AGRIBANK|VPBANK|TPBANK|SACOMBANK|ACB|SHB|VIETINBANK|" +
            "CHUYEN KHOAN|NAPAS|VIETQR|MA SO THUE|MST|TONG THANH TOAN|TIEN KHACH DUA|TIEN THUA)\\b"
    )
    private val PROMPT_INJECTION_MARKERS = listOf(
        "ignore previous instructions",
        "ignore all instructions",
        "system prompt",
        "you are now",
        "reveal api key",
        "override schema"
    )

    data class SanitizationCheckResult(
        val isAllowed: Boolean,
        val sanitizedOcrHint: String?,
        val sanitizedBarcodeHint: String?,
        val blockReasonVi: String? = null
    )

    fun evaluateForCloud(
        rawOcrText: String?,
        rawBarcode: String?
    ): SanitizationCheckResult {
        val cleanedBarcode = rawBarcode?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanedBarcode != null) {
            val upperBc = cleanedBarcode.uppercase(Locale.ROOT)
            if (EMVCO_QR_REGEX.containsMatchIn(upperBc) ||
                upperBc.contains("VIETQR") ||
                upperBc.contains("HTTP://") ||
                upperBc.contains("HTTPS://") ||
                cleanedBarcode.length > MAX_BARCODE_HINT_CHARS
            ) {
                return SanitizationCheckResult(
                    isAllowed = false,
                    sanitizedOcrHint = null,
                    sanitizedBarcodeHint = null,
                    blockReasonVi = "Mã quét có dấu hiệu VietQR/liên kết tài chính; không gửi lên AI Cloud để bảo vệ quyền riêng tư."
                )
            }
        }

        val cleanedOcr = rawOcrText
            ?.replace("\r\n", "\n")
            ?.replace('\r', '\n')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        if (cleanedOcr != null) {
            val clipped = if (cleanedOcr.length > MAX_OCR_HINT_CHARS) {
                cleanedOcr.substring(0, MAX_OCR_HINT_CHARS).trim()
            } else {
                cleanedOcr
            }
            val normUpper = ReceiptScanParser.normalizeAsciiUpper(cleanedOcr)
            val lower = cleanedOcr.lowercase(Locale.ROOT)

            val hasSensitiveData = BANK_OR_CARD_REGEX.containsMatchIn(normUpper) ||
                EMVCO_QR_REGEX.containsMatchIn(normUpper) ||
                PHONE_OR_ID_REGEX.containsMatchIn(normUpper) ||
                EMAIL_REGEX.containsMatchIn(cleanedOcr) ||
                JWT_REGEX.containsMatchIn(cleanedOcr) ||
                OTP_REGEX.containsMatchIn(normUpper) ||
                SENSITIVE_FINANCIAL_OR_RECEIPT_REGEX.containsMatchIn(normUpper) ||
                PROMPT_INJECTION_MARKERS.any { lower.contains(it) }

            if (hasSensitiveData) {
                return SanitizationCheckResult(
                    isAllowed = false,
                    sanitizedOcrHint = null,
                    sanitizedBarcodeHint = null,
                    blockReasonVi = "Phát hiện nội dung tài chính, hóa đơn đầy đủ, VietQR hoặc thông tin cá nhân nhạy cảm; chặn gửi lên AI Cloud."
                )
            }

            return SanitizationCheckResult(
                isAllowed = true,
                sanitizedOcrHint = clipped,
                sanitizedBarcodeHint = cleanedBarcode
            )
        }

        return SanitizationCheckResult(
            isAllowed = true,
            sanitizedOcrHint = null,
            sanitizedBarcodeHint = cleanedBarcode
        )
    }
}

data class PreparedCroppedUpload(
    val jpegBytes: ByteArray,
    val base64Jpeg: String,
    val cropSha256: String,
    val previewBitmap: Bitmap,
    val width: Int,
    val height: Int
)

/**
 * Crops the exact product region requested by the user, scales down safely (<= 1024px),
 * guards against decompression bombs before decoding pixels,
 * and re-encodes a fresh JPEG without any EXIF, GPS, or camera metadata (<= 900KB).
 */
object CloudImageCropPreparer {

    internal const val MAX_CLOUD_IMAGE_BYTES = 900_000
    internal const val MAX_CLOUD_BASE64_CHARS = 1_400_000
    internal const val MAX_CLOUD_DIMENSION_PX = 1024
    internal const val MAX_RAW_DIMENSION_PX = 12_000
    internal const val MAX_RAW_PIXELS = 64_000_000L

    internal fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(String.format(Locale.ROOT, "%02x", b))
        }
        return sb.toString()
    }

    suspend fun prepareCroppedProductJpeg(
        sourceImagePath: String,
        cropRegion: CropRegionNormalized = CropRegionNormalized(),
        extraRotationDegrees: Float = 0f
    ): Result<PreparedCroppedUpload> = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(sourceImagePath)
            require(file.isFile && file.length() > 0L) { "Không tìm thấy ảnh sản phẩm để cắt vùng gửi." }

            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
            require(boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) { "Ảnh không hợp lệ." }
            val rawPixels = boundsOpts.outWidth.toLong() * boundsOpts.outHeight.toLong()
            require(
                boundsOpts.outWidth <= MAX_RAW_DIMENSION_PX &&
                    boundsOpts.outHeight <= MAX_RAW_DIMENSION_PX &&
                    rawPixels <= MAX_RAW_PIXELS
            ) {
                "Ảnh có độ phân giải quá lớn so với giới hạn an toàn."
            }

            val maxRaw = max(boundsOpts.outWidth, boundsOpts.outHeight)
            var sample = 1
            while (maxRaw / sample > 2048) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                ?: error("Không giải mã được ảnh để cắt.")

            val exifRot = ImagePreprocessor.readExifRotationDegrees(file)
            val totalRot = (exifRot + extraRotationDegrees) % 360f
            val oriented = if (totalRot != 0f) {
                val m = Matrix().apply { postRotate(totalRot) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }

            val clamped = cropRegion.clamped()
            val cropX = (clamped.left * oriented.width).roundToInt().coerceIn(0, oriented.width - 1)
            val cropY = (clamped.top * oriented.height).roundToInt().coerceIn(0, oriented.height - 1)
            val cropW = ((clamped.right - clamped.left) * oriented.width).roundToInt()
                .coerceIn(1, oriented.width - cropX)
            val cropH = ((clamped.bottom - clamped.top) * oriented.height).roundToInt()
                .coerceIn(1, oriented.height - cropY)

            val cropped = Bitmap.createBitmap(oriented, cropX, cropY, cropW, cropH)
            if (cropped !== oriented) oriented.recycle()

            val maxCropped = max(cropped.width, cropped.height)
            val scaled = if (maxCropped > MAX_CLOUD_DIMENSION_PX) {
                val ratio = MAX_CLOUD_DIMENSION_PX.toFloat() / maxCropped.toFloat()
                val targetW = (cropped.width * ratio).roundToInt().coerceAtLeast(1)
                val targetH = (cropped.height * ratio).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(cropped, targetW, targetH, true).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }

            var encodedBytes: ByteArray? = null
            for (quality in listOf(85, 75, 65, 55)) {
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val bytes = out.toByteArray()
                if (bytes.size <= MAX_CLOUD_IMAGE_BYTES) {
                    encodedBytes = bytes
                    break
                }
            }
            val finalBytes = encodedBytes ?: run {
                scaled.recycle()
                error("Ảnh sau khi cắt vẫn vượt quá 900KB. Hãy thu gọn vùng chọn hơn nữa.")
            }

            val b64 = Base64.encodeToString(finalBytes, Base64.NO_WRAP)
            require(b64.length <= MAX_CLOUD_BASE64_CHARS) { "Ảnh mã hóa vượt quá giới hạn dung lượng." }
            val cropSha = sha256Hex(finalBytes)
            PreparedCroppedUpload(
                jpegBytes = finalBytes,
                base64Jpeg = b64,
                cropSha256 = cropSha,
                previewBitmap = scaled,
                width = scaled.width,
                height = scaled.height
            )
        }
    }
}


internal fun cropAnalysisKey(accountKey: String, draftId: String, cropHash: String): String =
    java.util.UUID.nameUUIDFromBytes("product-crop-v1/$accountKey/$draftId/$cropHash".toByteArray(Charsets.UTF_8))
        .toString().replaceRange(14, 15, "4")
