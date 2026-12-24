package com.moneylens.app.data.smartsnap

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.max
import kotlin.math.min

data class ProductDetection(
    val objectId: String,
    val boundingBox: NormalizedProductRoi,
    val detectionScore: Float,
    val compositeScore: Float,
    val isSelected: Boolean = false
)

data class ProductRecognitionEvidence(
    val ocrText: String = "",
    val barcodeValue: String? = null,
    val visualSimilarity: Float? = null,
    val visualMatchName: String? = null,
    val memoryMatchName: String? = null,
    val sourceLabel: String = "On-device",
    val confidence: Float = 0f
)

data class BasketItemDraft(
    val itemId: String = UUID.randomUUID().toString(),
    val displayName: String,
    val brand: String? = null,
    val categoryName: String = "Mua sắm",
    val quantity: Int = 1,
    /** Null means "Chưa xác định" — never default unknown prices to 0 VND. */
    val unitPriceVnd: Long? = null,
    val boundingBox: NormalizedProductRoi? = null,
    val detectionScore: Float? = null,
    val evidence: ProductRecognitionEvidence = ProductRecognitionEvidence(),
    val isUserEdited: Boolean = false,
    val needsReview: Boolean = true,
    val priceSource: PriceObservationSource? = null,
    val identityConfirmedByEdit: Boolean = false
) {
    val lineTotalVnd: Long?
        get() = unitPriceVnd?.takeIf { it > 0L }?.let { it * quantity.coerceAtLeast(1) }
}

enum class BasketReviewState {
    REVIEWING,
    PARTIAL_UNKNOWN_PRICE,
    EMPTY_NO_DETECTIONS,
    READY_TO_SAVE
}

data class BasketDraft(
    val draftUuid: String,
    val accountKey: String,
    val items: List<BasketItemDraft>,
    val detections: List<ProductDetection>,
    val detectorVersion: String,
    val usedFallbackSingleCrop: Boolean,
    val latencyMs: Long,
    val reviewState: BasketReviewState
) {
    val totalQuantity: Int
        get() = items.sumOf { it.quantity.coerceAtLeast(1) }

    val knownTotalVnd: Long
        get() = items.mapNotNull { it.lineTotalVnd }.sum()

    val unknownPriceCount: Int
        get() = items.count { it.unitPriceVnd == null || it.unitPriceVnd <= 0L }

    val hasCompletePrices: Boolean
        get() = items.isNotEmpty() && unknownPriceCount == 0

    fun transactionItems() = items.map { item ->
        com.moneylens.app.ui.screens.transaction.TransactionItemUi(
            itemName = item.displayName,
            quantity = item.quantity.toBigDecimal(),
            unitPrice = item.unitPriceVnd?.takeIf { it > 0 }?.toBigDecimal(),
            lineTotal = item.lineTotalVnd?.toBigDecimal()
        )
    }

    fun purchasePriceEvidence(): Map<Int, PurchasePriceEvidence> = buildMap {
        items.forEachIndexed { index, item ->
            val price = item.unitPriceVnd ?: return@forEachIndexed
            val source = item.priceSource ?: return@forEachIndexed
            put(index, PurchasePriceEvidence(source,
                if (source == PriceObservationSource.USER_CONFIRMED) ReceiptFieldProvenance.USER_CONFIRMED
                else ReceiptFieldProvenance.OBSERVED,
                price.toBigDecimal(), item.identityConfirmedByEdit || item.evidence.visualMatchName == null))
        }
    }

    fun recomputeState(): BasketDraft {
        val nextState = when {
            items.isEmpty() -> BasketReviewState.EMPTY_NO_DETECTIONS
            unknownPriceCount > 0 -> BasketReviewState.PARTIAL_UNKNOWN_PRICE
            else -> BasketReviewState.READY_TO_SAVE
        }
        return copy(reviewState = nextState)
    }

    fun formatSummaryNote(): String {
        if (items.isEmpty()) return ""
        val lines = items.mapIndexed { idx, item ->
            val priceText = item.lineTotalVnd?.let { "${formatVndPlain(it)} đ" } ?: "Chưa xác định"
            "${idx + 1}. ${item.displayName} x${item.quantity} ($priceText)"
        }
        return "Giỏ hàng (${totalQuantity} sp):\n" + lines.joinToString("\n")
    }

    companion object {
        fun formatVndPlain(amount: Long): String =
            String.format(java.util.Locale.US, "%,d", amount).replace(',', '.')
    }
}

/**
 * SS-05A Smart Basket Engine:
 * Runs bounded-concurrency product detection + crop-level OCR/Visual Memory/Fusion
 * without blocking UI or sending data to cloud. Unknown prices remain null ("Chưa xác định").
 */
class SmartBasketEngine(
    private val maxConcurrentCrops: Int = 2,
    private val maxBasketDetections: Int = 10
) {

    /**
     * Pure JVM-safe assembly from pre-computed detections + per-crop evidence.
     */
    fun buildDraftFromEvidence(
        draftUuid: String,
        accountKey: String,
        rankedDetections: List<RankedProductRoi>,
        cropEvidences: Map<String, BasketCropRecognition>,
        detectorVersion: String,
        latencyMs: Long,
        fallbackItem: BasketItemDraft? = null
    ): BasketDraft {
        val detections = rankedDetections.take(maxBasketDetections).mapIndexed { index, r ->
            ProductDetection(
                objectId = r.objectId,
                boundingBox = r.roi,
                detectionScore = r.detectorScore,
                compositeScore = r.compositeScore,
                isSelected = index == 0 || r.isUserSelected
            )
        }

        val items = if (detections.isNotEmpty()) {
            detections.mapIndexed { idx, det ->
                val ev = cropEvidences[det.objectId]
                val name = ev?.suggestedName?.takeIf { it.isNotBlank() }
                    ?: "Sản phẩm #${idx + 1}"
                val unitPrice = ev?.suggestedPriceVnd?.takeIf { it > 0L }
                BasketItemDraft(
                    itemId = "${draftUuid}_${det.objectId}",
                    displayName = name,
                    brand = ev?.brand,
                    categoryName = ev?.categoryName ?: "Mua sắm",
                    quantity = 1,
                    unitPriceVnd = unitPrice,
                    boundingBox = det.boundingBox,
                    detectionScore = det.detectionScore,
                    evidence = ev?.evidence ?: ProductRecognitionEvidence(
                        sourceLabel = "Detector ($detectorVersion)",
                        confidence = det.detectionScore
                    ),
                    isUserEdited = false,
                    needsReview = unitPrice == null || ev?.suggestedName.isNullOrBlank(),
                    priceSource = ev?.priceSource
                )
            }
        } else {
            listOfNotNull(fallbackItem)
        }

        val state = when {
            items.isEmpty() -> BasketReviewState.EMPTY_NO_DETECTIONS
            items.any { it.unitPriceVnd == null || it.unitPriceVnd <= 0L } -> BasketReviewState.PARTIAL_UNKNOWN_PRICE
            else -> BasketReviewState.READY_TO_SAVE
        }

        return BasketDraft(
            draftUuid = draftUuid,
            accountKey = accountKey,
            items = items,
            detections = detections,
            detectorVersion = detectorVersion,
            usedFallbackSingleCrop = detections.isEmpty() && fallbackItem != null,
            latencyMs = latencyMs,
            reviewState = state
        )
    }

    /**
     * Android runtime pipeline: detects products, ranks ROIs via SmartProductFocus V2,
     * crops each ROI with bounded concurrency, runs OCR + Visual Memory + ProductScanParser,
     * and returns a [BasketDraft] ready for user review.
     */
    suspend fun analyzeBitmap(
        context: Context,
        bitmap: Bitmap,
        draftUuid: String,
        accountKey: String,
        detector: ProductObjectDetectorPort,
        ocrDetector: SpatialOcrTextDetectorPort = MlKitOcrTextDetector,
        visualMemoryRepo: ProductVisualMemoryRepository = ProductVisualMemoryRepository(context),
        embedder: ProductImageEmbedderPort? = null,
        productMemoryRepo: ProductMemoryRepository = ProductMemoryRepository(context)
    ): BasketDraft = withContext(Dispatchers.Default) {
        val t0 = System.nanoTime()
        val rawDetections = runCatching { detector.detectProducts(bitmap) }.getOrDefault(emptyList())
        val fullOcrLines = runCatching { ocrDetector.recognizeLinesWithBoxes(bitmap) }.getOrDefault(emptyList())
        val ranked = SmartProductFocus.rankProductDetections(
            detections = rawDetections,
            ocrLines = fullOcrLines,
            imageWidth = bitmap.width,
            imageHeight = bitmap.height
        ).take(maxBasketDetections)

        val semaphore = Semaphore(maxConcurrentCrops.coerceIn(1, 4))
        val cropResults: Map<String, BasketCropRecognition> = if (ranked.isNotEmpty()) {
            coroutineScope {
                ranked.map { roiInfo ->
                    async {
                        semaphore.withPermit {
                            val crop = cropBitmapNormalized(bitmap, roiInfo.roi)
                            try {
                                roiInfo.objectId to recognizeCrop(
                                    crop = crop,
                                    accountKey = accountKey,
                                    ocrDetector = ocrDetector,
                                    visualMemoryRepo = visualMemoryRepo,
                                    embedder = embedder,
                                    productMemoryRepo = productMemoryRepo
                                )
                            } finally {
                                if (crop !== bitmap) runCatching { crop.recycle() }
                            }
                        }
                    }
                }.awaitAll().toMap()
            }
        } else {
            emptyMap()
        }


        buildDraftFromEvidence(
            draftUuid, accountKey, ranked, cropResults, detector.detectorVersion,
            (System.nanoTime() - t0) / 1_000_000L
        )
    }

    private suspend fun recognizeCrop(
        crop: Bitmap,
        accountKey: String,
        ocrDetector: SpatialOcrTextDetectorPort,
        visualMemoryRepo: ProductVisualMemoryRepository,
        embedder: ProductImageEmbedderPort?,
        productMemoryRepo: ProductMemoryRepository
    ): BasketCropRecognition {
        val cropOcrText = runCatching { ocrDetector.recognizeText(crop) }.getOrDefault("")
        val containsReceipt = containsReceiptEvidence(cropOcrText)
        val parsed = ProductScanParser.parse(
            emptyList(), if (containsReceipt) "" else isolatedProductText(cropOcrText), emptyList()
        ).withoutUnlinkedPrice().requireObservedPriceLabel(cropOcrText)
        val match = productMemoryRepo.matchProduct(
            accountKey = accountKey,
            barcodeValue = null,
            productName = parsed.productName,
            brand = parsed.brand,
            variant = parsed.variant,
            packageSize = parsed.packageSize,
            unitFamily = parsed.unitFamily,
            normalizedUnitQuantityBase = parsed.normalizedUnitQuantityBase,
            requireExactIdentity = true
        )
        val matchedEntry = (match as? ProductMemoryMatchOutcome.ExactMatch)?.entry
        val visual = if (!containsReceipt) embedder?.embed(crop)?.let {
            visualMemoryRepo.findTopCandidates(accountKey, it, topK = 1).firstOrNull()
        } else null
        val visualName = visual?.record?.productName
        val visualSim = visual?.cosineSimilarity
        val resolvedName = matchedEntry?.productName ?: parsed.productName
        val resolvedPrice = parsed.visibleUnitPrice?.takeIf { it > 0L }
        val sourceLabel = when {
            containsReceipt -> "Vùng có chữ hóa đơn"
            matchedEntry != null -> "Product Memory"
            parsed.productName != null -> "On-device OCR"
            visualName != null -> "Có ứng viên trong Bộ nhớ hình ảnh"
            else -> "Detector ROI"
        }
        return BasketCropRecognition(
            suggestedName = resolvedName,
            brand = parsed.brand,
            categoryName = matchedEntry?.categoryName ?: "Mua sắm",
            suggestedPriceVnd = resolvedPrice,
            priceSource = resolvedPrice?.let { PriceObservationSource.SHELF_LABEL_OBSERVED },
            evidence = ProductRecognitionEvidence(
                ocrText = cropOcrText,
                visualSimilarity = visualSim,
                visualMatchName = visualName,
                memoryMatchName = matchedEntry?.productName,
                sourceLabel = sourceLabel,
                confidence = if (matchedEntry != null) 0.85f else if (parsed.productName != null) 0.6f else 0.35f
            )
        )
    }

    private fun cropBitmapNormalized(bitmap: Bitmap, roi: NormalizedProductRoi): Bitmap {
        val left = (roi.left * bitmap.width).toInt().coerceIn(0, max(0, bitmap.width - 2))
        val top = (roi.top * bitmap.height).toInt().coerceIn(0, max(0, bitmap.height - 2))
        val right = (roi.right * bitmap.width).toInt().coerceIn(left + 1, bitmap.width)
        val bottom = (roi.bottom * bitmap.height).toInt().coerceIn(top + 1, bitmap.height)
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }
}

data class BasketCropRecognition(
    val suggestedName: String? = null,
    val brand: String? = null,
    val categoryName: String? = null,
    val suggestedPriceVnd: Long? = null,
    val evidence: ProductRecognitionEvidence = ProductRecognitionEvidence(),
    val priceSource: PriceObservationSource? = null
)
