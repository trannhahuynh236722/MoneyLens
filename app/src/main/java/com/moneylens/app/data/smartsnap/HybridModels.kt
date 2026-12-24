package com.moneylens.app.data.smartsnap

enum class HybridRecognitionState(val labelVi: String) {
    IDENTIFIED("Đủ bằng chứng nhận diện"),
    PARTIALLY_IDENTIFIED("Nhận diện một phần"),
    AMBIGUOUS("Có nhiều ứng viên"),
    UNKNOWN("Chưa nhận diện chắc chắn"),
    CLOUD_UNAVAILABLE("AI Cloud tạm thời không khả dụng"),
    IMAGE_QUALITY_INSUFFICIENT("Ảnh chưa đủ rõ")
}

enum class FieldProvenance(val labelVi: String) {
    BARCODE("Mã vạch"),
    PRODUCT_MEMORY("Bộ nhớ sản phẩm"),
    LOCAL_OCR("OCR trên thiết bị"),
    GEMINI_ASSIST("Gemini AI"),
    USER_ENTERED("Bạn đã nhập"),
    SYSTEM_DEFAULT("Mặc định")
}

enum class PackageUnitFamily {
    VOLUME,
    WEIGHT,
    COUNT
}

enum class UnitComparisonResult {
    COMPARABLE_EXACT,
    INCOMPATIBLE_OR_DIFFERENT_SIZE,
    UNKNOWN
}

data class ParsedPackageSize(
    val packageSize: String,
    val packageUnit: String,
    val unitFamily: PackageUnitFamily,
    val normalizedBaseQuantity: Double
)

data class CropRegionNormalized(
    val left: Float = 0.08f,
    val top: Float = 0.08f,
    val right: Float = 0.92f,
    val bottom: Float = 0.92f
) {
    fun clamped(): CropRegionNormalized {
        val l = left.coerceIn(0f, 0.85f)
        val t = top.coerceIn(0f, 0.85f)
        val r = right.coerceIn(l + 0.15f, 1f)
        val b = bottom.coerceIn(t + 0.15f, 1f)
        return CropRegionNormalized(l, t, r, b)
    }
}

enum class CloudEligibilityDecision(
    val labelVi: String,
    val shouldOfferCloud: Boolean
) {
    SKIP_LOCAL_SUFFICIENT("Đã nhận diện đủ rõ trên thiết bị, không cần gọi AI Cloud.", false),
    RECOMMENDED_INCOMPLETE("Thông tin sản phẩm chưa đầy đủ; bạn có thể hỏi Buddy kiểm tra kỹ hơn.", true),
    RECOMMENDED_AMBIGUOUS("Có nhiều biến thể hoặc dung tích; bạn có thể hỏi Buddy kiểm tra kỹ hơn.", true),
    BLOCKED_UNSELECTED_PRODUCT("Chọn một vùng chứa đúng một sản phẩm trước khi phân tích sâu.", false),
    BLOCKED_QUALITY_INSUFFICIENT("Ảnh quá mờ hoặc thiếu sáng; vui lòng chụp lại rõ nét hơn trước khi gửi AI.", false),
    BLOCKED_PRIVACY_SENSITIVE("Ảnh hoặc văn bản có dấu hiệu thông tin tài chính/cá nhân nhạy cảm; không gửi lên AI Cloud.", false),
    UNAVAILABLE_OFFLINE_OR_DISABLED("AI Cloud chưa bật hoặc đang ngoại tuyến; tiếp tục bằng AI cục bộ.", false)
}

data class GeminiVisiblePriceEvidenceDto(
    val amountVnd: Long? = null,
    val currency: String? = null,
    val rawPriceText: String? = null,
    val isUnitPriceOnly: Boolean = true
)

data class GeminiStructuredOutputDto(
    val productName: String? = null,
    val brand: String? = null,
    val variant: String? = null,
    val packageSize: String? = null,
    val packageUnit: String? = null,
    val observedText: List<String> = emptyList(),
    val productCategoryHint: String? = null,
    val visiblePriceEvidence: GeminiVisiblePriceEvidenceDto? = null,
    val evidence: List<String> = emptyList(),
    val uncertainty: List<String> = emptyList(),
    val warnings: List<String> = emptyList()
)

data class CloudConsentAttestation(
    val cloudConsentAccepted: Boolean,
    val age18Confirmed: Boolean,
    val cropPreviewConfirmed: Boolean,
    val privacyNoticeAcknowledged: Boolean,
    val regionNotEeaUkChConfirmed: Boolean,
    val trainingConsentIncluded: Boolean = false,
    val privacyNoticeVersion: String = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION,
    val cropSha256: String? = null
)

// --- Future SS-04 / SS-05 / SS-05A / SS-05B Extension Contracts (Strictly Disabled / Clean Stubs in SS-03 V2) ---

interface TrainingDatasetConsentPort {
    val isOptedInForTraining: Boolean
    fun canCollectDatasetContribution(accountKey: String): Boolean
}

object DisabledTrainingDatasetConsentPort : TrainingDatasetConsentPort {
    override val isOptedInForTraining: Boolean = false
    override fun canCollectDatasetContribution(accountKey: String): Boolean = false
}

interface CustomProductClassifierPort {
    val isModelLoaded: Boolean
    suspend fun classifyCroppedProduct(ocrHint: String?, barcodeHint: String?): String?
}

object DisabledCustomProductClassifierPort : CustomProductClassifierPort {
    override val isModelLoaded: Boolean = false
    override suspend fun classifyCroppedProduct(ocrHint: String?, barcodeHint: String?): String? = null
}

data class ParsedReceiptLineItem(
    val rawLine: String,
    val productName: String,
    val quantity: Int = 1,
    val lineAmountVnd: Long? = null
)

interface ReceiptLineItemParserPort {
    fun parseLineItems(rawReceiptText: String): List<ParsedReceiptLineItem>
}

interface SmartBasketEnginePort {
    fun supportsMultiProductBasket(): Boolean = false
}

data class PriceTrendSummary(
    val productIdentityKey: String,
    val latestPrice: Long,
    val averagePrice: Long,
    val deltaPercent: Double?
)

interface PriceTrendAnalyzerPort {
    fun summarizeTrend(entries: List<ProductMemoryEntry>): List<PriceTrendSummary>
}
