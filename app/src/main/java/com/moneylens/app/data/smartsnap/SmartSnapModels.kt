package com.moneylens.app.data.smartsnap

import com.moneylens.app.data.auth.AuthSessionSnapshot
import java.util.Locale
import java.util.UUID

enum class SmartSnapScanType(val labelVi: String) {
    PRODUCT("Chụp sản phẩm"),
    RECEIPT("Quét hóa đơn")
}

enum class SmartSnapSourceType(val wireValue: String, val labelVi: String) {
    PRODUCT_SCAN("PRODUCT_SCAN", "Chụp sản phẩm"),
    BARCODE_SCAN("BARCODE_SCAN", "Quét mã vạch"),
    RECEIPT_SCAN("RECEIPT_SCAN", "Quét hóa đơn"),
    BASKET_SCAN("BASKET_SCAN", "Quét giỏ hàng")
}

enum class AnalysisSource(val labelVi: String) {
    QUICK_SCAN("Quick Scan trên thiết bị"),
    HYBRID_LOCAL_MEMORY("Quick Scan + Bộ nhớ sản phẩm"),
    HYBRID_GEMINI_ASSIST("Hybrid AI (Local + Gemini)"),
    MANUAL_ONLY("Nhập thủ công"),
    DEEP_ANALYSIS_RESERVED("Phân tích sâu AI (SS-03)")
}

enum class AmountSource(val labelVi: String) {
    RECEIPT_TOTAL("Tổng hóa đơn"),
    VISIBLE_PRICE("Giá nhìn thấy trên ảnh"),
    PERSONAL_HISTORY("Giá mua lần trước"),
    REFERENCE_ESTIMATE("Giá tham khảo"),
    UNKNOWN("Chưa xác định giá"),
    USER_ENTERED("Bạn đã nhập")
}

enum class AnalysisStatus {
    PENDING,
    ANALYZING,
    SUCCESS,
    PARTIAL,
    UNCLEAR_IMAGE,
    NOT_IDENTIFIED,
    ERROR
}

enum class DraftConfirmationState {
    DRAFT,
    SAVED_IN_INBOX,
    DEFINITELY_NOT_SENT,
    CONFIRMING,
    OUTCOME_UNKNOWN,
    MEDIA_FINALIZATION_PENDING,
    CONFIRMED,
    CONFIRM_FAILED_UNCERTAIN,
    DEFINITELY_REJECTED,
    FEATURE_DISABLED,
    REQUIRES_ONLINE_AUTH;

    val isOutcomeUnknown: Boolean
        get() = this == OUTCOME_UNKNOWN || this == CONFIRM_FAILED_UNCERTAIN

    val isLockedForPayloadEdits: Boolean
        get() = this == CONFIRMING || isOutcomeUnknown || this == MEDIA_FINALIZATION_PENDING || this == CONFIRMED
}

enum class BuddyState(val titleVi: String, val messageVi: String) {
    IMAGE_SELECTED(
        "Đã chọn ảnh",
        "Ảnh đã sẵn sàng. Buddy sẽ phân tích thông tin sản phẩm giúp bạn."
    ),
    ANALYZING(
        "Đang phân tích",
        "Buddy đang đọc nhanh thông tin từ ảnh trên thiết bị..."
    ),
    RECOGNIZED_SUCCESS(
        "Nhận diện thành công",
        "Buddy đã bóc tách xong, bạn kiểm tra lại trước khi lưu nhé!"
    ),
    PRODUCT_NOT_IDENTIFIED(
        "Chưa nhận diện được sản phẩm",
        "Buddy chưa nhận ra tên sản phẩm cụ thể. Bạn nhập thêm tên hoặc ghi chú giúp nhé."
    ),
    PRICE_NOT_IDENTIFIED(
        "Chưa xác định được giá",
        "Không thấy giá rõ trên ảnh. Hãy nhập số tiền thực tế bạn đã trả."
    ),
    IMAGE_NOT_CLEAR(
        "Ảnh chưa đủ rõ",
        "Ảnh hơi mờ hoặc thiếu sáng. Bạn có thể chụp lại hoặc nhập thông tin thủ công."
    ),
    CLOUD_AI_UNAVAILABLE(
        "AI tạm thời không khả dụng",
        "Không thể kết nối AI Cloud lúc này. Ảnh vẫn được giữ nguyên để bạn nhập thủ công."
    ),
    LOCAL_FALLBACK(
        "Nhận diện trên thiết bị",
        "AI Cloud tạm thời không khả dụng; Buddy đã dùng nhận diện cục bộ trên thiết bị."
    ),
    MANUAL_ENTRY(
        "Nhập thủ công",
        "Bạn có thể tự nhập tên sản phẩm, danh mục và số tiền thực tế."
    ),
    NEEDS_USER_REVIEW(
        "Cần người dùng kiểm tra",
        "Có thông tin chưa rõ ràng hoặc có nhiều mức giá, bạn xem kỹ giúp Buddy nhé."
    ),
    SAVED_SUCCESS(
        "Lưu thành công",
        "Giao dịch đã được lưu an toàn rồi!"
    )
}

enum class SmartSnapEditableField {
    TITLE,
    MERCHANT,
    AMOUNT,
    CATEGORY,
    WALLET,
    DATE,
    NOTE
}

data class BarcodeCandidate(
    val rawValue: String,
    val formatLabel: String
)

data class ImageLabelCandidate(
    val label: String,
    val rawScore: Float
)

data class ImageQualityAssessment(
    val isAcceptable: Boolean,
    val isBlurry: Boolean,
    val isTooDark: Boolean,
    val isTooBright: Boolean,
    val sharpnessScore: Double,
    val averageLuma: Double,
    val width: Int,
    val height: Int,
    val reasonVi: String?
)

data class PriceIntelligenceSuggestion(
    val amount: Long?,
    val source: AmountSource,
    val isUnitPriceOnly: Boolean = false,
    val historyTimestampLabel: String? = null,
    val historyItemTitle: String? = null,
    val conflictingCandidates: List<Long> = emptyList(),
    val evidenceNote: String? = null
)

data class CategoryCandidate(
    val categoryId: Long?,
    val name: String,
    val iconKey: String? = null
)

data class CategorySuggestion(
    val categoryId: Long?,
    val categoryName: String?,
    val isLowConfidence: Boolean,
    val evidenceNote: String? = null
)

data class QuickScanDiagnostics(
    val preprocessMs: Long = 0L,
    val ocrMs: Long = 0L,
    val barcodeMs: Long = 0L,
    val labelingMs: Long = 0L,
    val totalMs: Long = 0L,
    val targetWidth: Int = 0,
    val targetHeight: Int = 0,
    val estimatedBitmapBytes: Long = 0L
)

data class SnapDraftResult(
    val draftUuid: String,
    val accountKey: String,
    val scanType: SmartSnapScanType,
    val resolvedSourceType: SmartSnapSourceType,
    val analysisSource: AnalysisSource,
    val analysisStatus: AnalysisStatus,
    val buddyState: BuddyState,
    val originalImagePath: String,
    val preprocessedImagePath: String? = null,
    val thumbnailPath: String? = null,
    val productName: String? = null,
    val merchantName: String? = null,
    val barcodeValue: String? = null,
    val barcodeFormat: String? = null,
    val genericLabels: List<String> = emptyList(),
    val extractedTitle: String? = null,
    val suggestedAmount: Long? = null,
    val amountSource: AmountSource = AmountSource.UNKNOWN,
    val amountEvidenceNote: String? = null,
    val historyHintAmount: Long? = null,
    val historyHintDate: String? = null,
    val historyHintTitle: String? = null,
    val conflictingAmounts: List<Long> = emptyList(),
    val transactionDateIso: String,
    val categoryId: Long? = null,
    val categoryName: String? = null,
    val categoryLowConfidence: Boolean = true,
    val remoteWalletId: Long? = null,
    val localWalletId: String? = null,
    val note: String? = null,
    val rawOcrPreview: String = "",
    val evidenceNotes: List<String> = emptyList(),
    val receiptSubtotal: Long? = null,
    val receiptDiscount: Long? = null,
    val receiptTax: Long? = null,
    val receiptItemsSummary: String? = null,
    val userEditedFields: Set<SmartSnapEditableField> = emptySet(),
    val confirmationState: DraftConfirmationState = DraftConfirmationState.DRAFT,
    val pendingIdempotencyKey: String? = null,
    val confirmedTransactionId: Long? = null,
    val confirmedSnapId: Long? = null,
    val diagnostics: QuickScanDiagnostics? = null,
    val productBrand: String? = null,
    val productVariant: String? = null,
    val packageSize: String? = null,
    val packageUnit: String? = null,
    val hybridState: HybridRecognitionState? = null,
    val fieldProvenance: Map<SmartSnapEditableField, FieldProvenance> = emptyMap(),
    val matchedMemoryId: String? = null,
    val cloudProviderType: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val transactionItems: List<com.moneylens.app.ui.screens.transaction.TransactionItemUi>? = null,
    val productFocus: ProductRoiEvidence? = null,
    val productRawOcr: String? = null,
    val recognitionAttemptId: String? = null,
    val unresolvedProductCandidates: List<String>? = null,
    val receiptAnalysis: SmartReceiptResult? = null,
    val receiptBreakdown: com.moneylens.app.ui.screens.transaction.ReceiptBreakdownUi? = null,
    val purchasePriceEvidence: Map<Int, PurchasePriceEvidence>? = null
) {
    val isProcessedForInbox: Boolean
        get() = confirmationState == DraftConfirmationState.CONFIRMED ||
            (analysisStatus == AnalysisStatus.SUCCESS && suggestedAmount != null && suggestedAmount > 0L)

    companion object {
        fun newUuid(): String = UUID.randomUUID().toString().lowercase(Locale.ROOT)

        fun resolveAccountKey(session: AuthSessionSnapshot?): String {
            val uid = session?.userId?.trim().orEmpty()
            return if (uid.isNotEmpty()) "user_$uid" else "local"
        }
    }
}

// --- Future SS-03 / SS-04 / SS-05 Extension Interfaces (Never invoke cloud AI or credits in SS-02) ---

interface DeepAnalysisProvider {
    val isEnabled: Boolean
    suspend fun analyzeDeep(draft: SnapDraftResult): Result<SnapDraftResult>
}

object DisabledDeepAnalysisProvider : DeepAnalysisProvider {
    override val isEnabled: Boolean = false
    override suspend fun analyzeDeep(draft: SnapDraftResult): Result<SnapDraftResult> =
        Result.failure(UnsupportedOperationException("Phân tích sâu AI (SS-03) chưa được bật trong giai đoạn SS-02."))
}

interface ReferencePriceProvider {
    suspend fun lookupReferencePrice(query: String, barcode: String?): PriceIntelligenceSuggestion?
}

object NoOpReferencePriceProvider : ReferencePriceProvider {
    override suspend fun lookupReferencePrice(query: String, barcode: String?): PriceIntelligenceSuggestion? = null
}

interface SmartSnapBudgetGuard {
    fun canUseDeepAnalysis(accountKey: String): Boolean
}

object DisabledSmartSnapBudgetGuard : SmartSnapBudgetGuard {
    override fun canUseDeepAnalysis(accountKey: String): Boolean = false
}

interface BasketScanDetector {
    fun supportsMultiItemBasket(): Boolean = false
}
