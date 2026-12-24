package com.moneylens.app.data.smartsnap

import android.content.Context
import android.graphics.Bitmap
import com.moneylens.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.coroutines.resume

fun interface OcrTextDetectorPort {
    suspend fun recognizeText(bitmap: Bitmap): String
}

interface SpatialOcrTextDetectorPort : OcrTextDetectorPort {
    suspend fun recognizeLinesWithBoxes(bitmap: Bitmap): List<OcrLineBox>
}

fun interface BarcodeDetectorPort {
    suspend fun detectBarcodes(bitmap: Bitmap): List<BarcodeCandidate>
}

fun interface ImageLabelDetectorPort {
    suspend fun labelImage(bitmap: Bitmap): List<ImageLabelCandidate>
}

object MlKitOcrTextDetector : SpatialOcrTextDetectorPort {
    override suspend fun recognizeText(bitmap: Bitmap): String {
        val lines = recognizeLinesWithBoxes(bitmap)
        return lines.sortedWith(compareBy({ it.top / 18 }, { it.left })).joinToString("\n") { it.text }
    }

    internal suspend fun recognizeTextForCloudPrivacy(bitmap: Bitmap): String =
        recognizeLinesWithBoxes(bitmap, failClosed = true).joinToString("\n") { it.text }

    override suspend fun recognizeLinesWithBoxes(bitmap: Bitmap): List<OcrLineBox> =
        recognizeLinesWithBoxes(bitmap, failClosed = false)

    internal suspend fun recognizeForQa(
        bitmap: Bitmap, observe: (com.google.mlkit.vision.text.Text) -> Unit
    ): List<OcrLineBox> = recognizeLinesWithBoxes(bitmap, failClosed = false, observe)

    private suspend fun recognizeLinesWithBoxes(
        bitmap: Bitmap, failClosed: Boolean, observe: ((com.google.mlkit.vision.text.Text) -> Unit)? = null
    ): List<OcrLineBox> =
        suspendCancellableCoroutine { cont ->
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        cont.invokeOnCancellation { runCatching { recognizer.close() } }
        val input = InputImage.fromBitmap(bitmap, 0)
        recognizer.process(input)
            .addOnSuccessListener { visionText ->
                observe?.invoke(visionText)
                val lineList = mutableListOf<OcrLineBox>()
                for (block in visionText.textBlocks) {
                    for (line in block.lines) {
                        val box = line.boundingBox
                        lineList.add(
                            OcrLineBox(
                                text = line.text,
                                left = box?.left ?: 0,
                                top = box?.top ?: 0,
                                right = box?.right ?: bitmap.width,
                                bottom = box?.bottom ?: bitmap.height
                            )
                        )
                    }
                }
                if (lineList.isEmpty() && visionText.text.isNotBlank()) {
                    lineList.add(OcrLineBox(visionText.text, 0, 0, bitmap.width, bitmap.height))
                }
                runCatching { recognizer.close() }
                if (cont.isActive) cont.resume(lineList)
            }
            .addOnFailureListener { error ->
                runCatching { recognizer.close() }
                if (cont.isActive) {
                    if (failClosed) cont.resumeWith(Result.failure(error)) else cont.resume(emptyList())
                }
            }
    }
}

object MlKitBarcodeDetector : BarcodeDetectorPort {
    override suspend fun detectBarcodes(bitmap: Bitmap): List<BarcodeCandidate> =
        detectBarcodes(bitmap, failClosed = false)

    internal suspend fun detectBarcodes(bitmap: Bitmap, failClosed: Boolean): List<BarcodeCandidate> =
        suspendCancellableCoroutine { cont ->
        val scanner = BarcodeScanning.getClient()
        cont.invokeOnCancellation { runCatching { scanner.close() } }
        val input = InputImage.fromBitmap(bitmap, 0)
        scanner.process(input)
            .addOnSuccessListener { barcodes ->
                val mapped = barcodes.mapNotNull { bc ->
                    val raw = bc.rawValue?.trim().orEmpty()
                    if (raw.isBlank()) null
                    else BarcodeCandidate(rawValue = raw, formatLabel = formatName(bc.format))
                }
                runCatching { scanner.close() }
                if (cont.isActive) cont.resume(mapped)
            }
            .addOnFailureListener { error ->
                runCatching { scanner.close() }
                if (cont.isActive) {
                    if (failClosed) cont.resumeWith(Result.failure(error)) else cont.resume(emptyList())
                }
            }
    }

    private fun formatName(format: Int): String = when (format) {
        Barcode.FORMAT_EAN_13 -> "EAN-13"
        Barcode.FORMAT_EAN_8 -> "EAN-8"
        Barcode.FORMAT_UPC_A -> "UPC-A"
        Barcode.FORMAT_UPC_E -> "UPC-E"
        Barcode.FORMAT_QR_CODE -> "QR"
        Barcode.FORMAT_CODE_128 -> "CODE-128"
        else -> "BARCODE"
    }
}

object MlKitImageLabelDetector : ImageLabelDetectorPort {
    override suspend fun labelImage(bitmap: Bitmap): List<ImageLabelCandidate> = suspendCancellableCoroutine { cont ->
        val options = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(0.55f)
            .build()
        val labeler = ImageLabeling.getClient(options)
        cont.invokeOnCancellation { runCatching { labeler.close() } }
        val input = InputImage.fromBitmap(bitmap, 0)
        labeler.process(input)
            .addOnSuccessListener { labels ->
                val mapped = labels.mapNotNull { lbl ->
                    val name = lbl.text.trim()
                    if (name.isBlank()) null
                    else ImageLabelCandidate(label = name, rawScore = lbl.confidence)
                }
                runCatching { labeler.close() }
                if (cont.isActive) cont.resume(mapped)
            }
            .addOnFailureListener {
                runCatching { labeler.close() }
                if (cont.isActive) cont.resume(emptyList())
            }
    }
}

internal data class ProductLayoutComparison(
    val baseline: ProductScanExtraction,
    val candidate: ProductLayoutResult,
    val ocrMs: Double,
    val baselineParserMs: Double,
    val candidateParserMs: Double
)

data class CroppedPrivacyInspection(
    val ocrText: String,
    val barcodeValue: String?,
    val sanitization: CloudPrivacyTextSanitizer.SanitizationCheckResult
)

/**
 * Coordinates on-device Quick Scan across image preprocessing, ML Kit OCR,
 * Barcode Scanning, Image Labeling, Price Intelligence, and Category Suggestion.
 */
class QuickScanEngine(
    private val ocrDetector: OcrTextDetectorPort = MlKitOcrTextDetector,
    private val barcodeDetector: BarcodeDetectorPort = MlKitBarcodeDetector,
    private val imageLabelDetector: ImageLabelDetectorPort = MlKitImageLabelDetector,
    private val referencePriceProvider: ReferencePriceProvider = NoOpReferencePriceProvider,
    private val productDetector: ProductObjectDetectorPort? = null,
    private val productEmbedder: ProductImageEmbedderPort? = null
) {

    /**
     * Inspects ONLY the exact cropped bitmap prepared for cloud upload with ML Kit OCR & Barcode
     * so privacy checks evaluate what is actually inside the crop instead of stale full-frame hints.
     */
    suspend fun inspectCroppedBitmapForPrivacy(bitmap: Bitmap): CroppedPrivacyInspection = withContext(Dispatchers.Default) {
        coroutineScope {
            val ocrJob = async {
                runCatching {
                    if (ocrDetector === MlKitOcrTextDetector) MlKitOcrTextDetector.recognizeTextForCloudPrivacy(bitmap)
                    else ocrDetector.recognizeText(bitmap)
                }
            }
            val bcJob = async {
                runCatching {
                    if (barcodeDetector === MlKitBarcodeDetector) MlKitBarcodeDetector.detectBarcodes(bitmap, failClosed = true)
                    else barcodeDetector.detectBarcodes(bitmap)
                }
            }
            val ocr = ocrJob.await()
            val barcodes = bcJob.await()
            if (ocr.isFailure || barcodes.isFailure) {
                CroppedPrivacyInspection("", null, CloudPrivacyTextSanitizer.SanitizationCheckResult(
                    false, null, null, "Không kiểm tra được vùng ảnh. Hãy tiếp tục xử lý trên thiết bị."
                ))
            } else inspectCroppedSignalsForPrivacy(ocr.getOrThrow(), barcodes.getOrThrow())
        }
    }

    fun inspectCroppedSignalsForPrivacy(
        ocrText: String,
        barcodes: List<BarcodeCandidate>
    ): CroppedPrivacyInspection {
        val primaryBarcode = barcodes.firstOrNull()?.rawValue
        val sanitization = when {
            containsReceiptEvidence(ocrText) || barcodes.size > 1 ->
                CloudPrivacyTextSanitizer.SanitizationCheckResult(false, null, null,
                    "Vùng ảnh có dấu hiệu hóa đơn hoặc nhiều mã. Không thể gửi.")
            else -> CloudPrivacyTextSanitizer.evaluateForCloud(ocrText, primaryBarcode)
        }
        return CroppedPrivacyInspection(
            ocrText = ocrText,
            barcodeValue = primaryBarcode,
            sanitization = sanitization
        )
    }

    /**
     * Explicit QA/replay path. One OCR pass on a valid product ROI feeds both parsers.
     * The comparison does not mutate a draft or feed identity into Memory or routing.
     */
    internal suspend fun compareProductLayout(
        input: Bitmap,
        focus: ProductRoiEvidence
    ): ProductLayoutComparison? {
        val spatial = ocrDetector as? SpatialOcrTextDetectorPort ?: return null
        val roi = focus.roi ?: return null
        if (focus.state !in setOf(ProductFocusState.USER_SELECTED, ProductFocusState.DETECTED)) return null
        val crop = cropProductPixels(input, roi)
        try {
            val ocrStart = System.nanoTime()
            val boxes = spatial.recognizeLinesWithBoxes(crop)
            val ocrMs = (System.nanoTime() - ocrStart) / 1_000_000.0
            val text = boxes.sortedWith(compareBy({ it.top / 18 }, { it.left })).joinToString("\n") { it.text }
            if (containsReceiptEvidence(text)) return null

            val baselineStart = System.nanoTime()
            val scopedText = isolatedProductText(text)
            val baseline = ProductScanParser.parse(emptyList(), scopedText, emptyList())
                .withoutUnlinkedPrice().requireObservedPriceLabel(scopedText)
            val baselineParserMs = (System.nanoTime() - baselineStart) / 1_000_000.0
            val candidateStart = System.nanoTime()
            val candidate = ProductScanParser.parseLayoutCandidate(boxes, crop.width, crop.height)
            val candidateParserMs = (System.nanoTime() - candidateStart) / 1_000_000.0
            return ProductLayoutComparison(baseline, candidate, ocrMs, baselineParserMs, candidateParserMs)
        } finally {
            if (crop !== input) crop.recycle()
        }
    }

    suspend fun runQuickScan(
        context: Context,
        draftUuid: String,
        accountKey: String,
        scanType: SmartSnapScanType,
        originalImagePath: String,
        extraRotationDegrees: Float = 0f,
        availableCategories: List<CategoryCandidate> = emptyList(),
        historyLookup: PersonalPurchaseHistoryLookup? = null,
        productRoi: NormalizedProductRoi? = null,
        attemptId: String? = null,
        trace: ProductRecognitionTrace? = null,
        semanticShadowRequested: Boolean = false
    ): SnapDraftResult = withContext(Dispatchers.Default) {
        val productAttempt = if (scanType == SmartSnapScanType.PRODUCT)
            attemptId ?: ProductRecognitionTrace.newAttemptId() else null
        val qa = trace?.takeIf { productAttempt == it.attemptId }
        val totalStartNs = System.nanoTime()
        val sourceFile = File(originalImagePath)
        val draftDir = SmartSnapPrivacyStorage.draftDir(context.filesDir, accountKey, draftUuid)

        qa?.capture(sourceFile, extraRotationDegrees)
        val prepOutcome = ImagePreprocessor.preprocessForQuickScan(
            sourceFile = sourceFile,
            outputDir = draftDir,
            extraRotationDegrees = extraRotationDegrees
        )
        if (prepOutcome.isFailure) {
            qa?.record("PREPROCESSING", qa.firstInputHash(), emptyMap(), errorCode = "PREPROCESS_FAILED")
            return@withContext SnapDraftResult(
                recognitionAttemptId = productAttempt,
                draftUuid = draftUuid,
                accountKey = accountKey,
                scanType = scanType,
                resolvedSourceType = if (scanType == SmartSnapScanType.RECEIPT) SmartSnapSourceType.RECEIPT_SCAN else SmartSnapSourceType.PRODUCT_SCAN,
                analysisSource = AnalysisSource.QUICK_SCAN,
                analysisStatus = AnalysisStatus.ERROR,
                buddyState = BuddyState.IMAGE_NOT_CLEAR,
                originalImagePath = originalImagePath,
                transactionDateIso = defaultIsoNow(),
                evidenceNotes = listOf(prepOutcome.exceptionOrNull()?.message ?: "Không đọc được file ảnh.")
            )
        }

        val prep = prepOutcome.getOrThrow()
        var normalizedHash: String? = null
        qa?.safely {
            val image = qa.image(prep.colorBitmap, "EXIF_PLUS_DISPLAY_ROTATION")
            normalizedHash = image["sha256"] as String
            val exif = ImagePreprocessor.readExifRotationDegrees(sourceFile)
            qa.record("ORIENTATION", qa.firstInputHash(), mapOf("normalizedImage" to image,
                "exifRotationDegrees" to exif, "displayRotationDegrees" to extraRotationDegrees,
                "appliedRotationDegrees" to ((exif + extraRotationDegrees) % 360f),
                "captureRotationIndependentOfExif" to null), prep.durationMs)
        }
        var colorCrop: Bitmap? = null
        var ocrCrop: Bitmap? = null
        try {
            var ocrMs = 0L
            var barcodeMs = 0L
            var labelMs = 0L
            var focus: ProductRoiEvidence? = null
            var detectionScore: Float? = null
            if (scanType == SmartSnapScanType.PRODUCT) {
                val ownedDetector = if (productRoi == null && productDetector == null) LiteRtProductObjectDetector(context) else null
                val detector = productDetector ?: ownedDetector
                val detections = try {
                    if (productRoi == null) detector?.detectProducts(prep.colorBitmap).orEmpty() else emptyList()
                } finally {
                    ownedDetector?.close()
                }
                detectionScore = detections.singleOrNull()?.detectionScore
                focus = selectProductFocus(productRoi, detections, detector?.detectorVersion).copy(rotationDegrees = extraRotationDegrees)
                focus.roi?.let {
                    colorCrop = cropProductPixels(prep.colorBitmap, it)
                    ocrCrop = cropProductPixels(prep.ocrBitmap, it)
                }
            }
            val productColor = colorCrop
            val productOcr = ocrCrop
            var ocrInputHash: String? = null
            var labelInputHash: String? = null
            var ocrBoxes: List<OcrLineBox>? = null
            var engineText: String? = null
            var engineBlocks: List<Map<String, Any?>>? = null
            qa?.safely {
                val color = productColor?.let { qa.image(it, "ORIENTED_COLOR_ROI") }
                val enhanced = productOcr?.let { qa.image(it, "GRAYSCALE_CONTRAST_1.25_ROI") }
                ocrInputHash = enhanced?.get("sha256") as? String
                labelInputHash = color?.get("sha256") as? String
                qa.record("ROI", normalizedHash, mapOf("source" to when {
                    focus?.userSelected == true -> "MANUAL"
                    focus?.roi != null -> "DETECTOR"
                    else -> "NONE"
                }, "state" to focus?.state?.name, "rect" to focus?.roi,
                    "pixelRect" to focus?.roi?.let { productCropBounds(prep.colorBitmap.width, prep.colorBitmap.height, it) },
                    "detectorVersion" to focus?.detectorVersion, "candidateCount" to focus?.candidateCount,
                    "detectionConfidence" to detectionScore, "image" to color))
                qa.record("PREPROCESSING", normalizedHash, mapOf("ocrInput" to enhanced,
                    "labelingInput" to color, "barcodeInput" to color, "maximumDimension" to 1600), prep.durationMs)
            }
            val signals = coroutineScope {
                val ocrJob = async {
                    val t0 = System.nanoTime()
                    val text = runCatching {
                        if (scanType == SmartSnapScanType.PRODUCT) {
                            productOcr?.let {
                                if (qa != null && ocrDetector === MlKitOcrTextDetector) {
                                    MlKitOcrTextDetector.recognizeForQa(it) { vision ->
                                        qa.safely {
                                            engineText = vision.text
                                            engineBlocks = vision.textBlocks.map { block ->
                                                val box = block.boundingBox
                                                mapOf("text" to block.text,
                                                    "box" to box?.let { listOf(it.left, it.top, it.right, it.bottom) })

                                            }
                                        }
                                    }.also { boxes -> ocrBoxes = boxes }
                                        .sortedWith(compareBy({ box -> box.top / 18 }, { box -> box.left }))
                                        .joinToString("\n") { box -> box.text }
                                } else ocrDetector.recognizeText(it)
                            }.orEmpty()
                        } else if (scanType == SmartSnapScanType.RECEIPT && ocrDetector is SpatialOcrTextDetectorPort) {
                            receiptReadingOrder(ocrDetector.recognizeLinesWithBoxes(prep.ocrBitmap))
                        } else {
                            ocrDetector.recognizeText(prep.ocrBitmap)
                        }
                    }.getOrDefault("")
                    ocrMs = (System.nanoTime() - t0) / 1_000_000L
                    text
                }
                val barcodeJob = async {
                    if (productColor != null) {
                        val t0 = System.nanoTime()
                        val list = runCatching { barcodeDetector.detectBarcodes(productColor) }.getOrDefault(emptyList())
                        barcodeMs = (System.nanoTime() - t0) / 1_000_000L
                        list
                    } else emptyList()
                }
                val labelJob = async {
                    if (productColor != null) {
                        val t0 = System.nanoTime()
                        val list = runCatching { imageLabelDetector.labelImage(productColor) }.getOrDefault(emptyList())
                        labelMs = (System.nanoTime() - t0) / 1_000_000L
                        list
                    } else emptyList()
                }
                Triple(ocrJob.await(), barcodeJob.await(), labelJob.await())
            }

            var evidenceText = signals.first
            var evidenceBarcodes = signals.second.distinctBy { it.rawValue }
            if (focus != null) {
                val blocked = when {
                    containsReceiptEvidence(evidenceText) -> ProductFocusState.RECEIPT_TEXT
                    evidenceBarcodes.size > 1 -> ProductFocusState.MULTIPLE_BARCODES
                    else -> null
                }
                if (blocked != null) {
                    focus = focus.copy(state = blocked)
                    evidenceText = ""
                    evidenceBarcodes = emptyList()
                } else {
                    evidenceText = isolatedProductText(evidenceText)
                    if (productColor != null) {
                        val ownedEmbedder = if (productEmbedder == null) LiteRtProductImageEmbedder(context) else null
                        val embedder = productEmbedder ?: ownedEmbedder
                        val vector = try {
                            embedder?.embed(productColor)
                        } finally {
                            ownedEmbedder?.close()
                        }
                        if (vector != null) {
                            val candidates = ProductVisualMemoryRepository(context).findTopCandidates(accountKey, vector)
                            focus = focus.copy(
                                embeddingModelVersion = vector.modelVersion,
                                embeddingDimension = vector.values.size,
                                visualCandidates = candidates.map {
                                    ProductVisualCandidate(it.record.memoryId, it.record.productName, it.cosineSimilarity)
                                }
                            )
                        }
                    }
                }
            }
            qa?.safely {
                val normalizedText = ReceiptScanParser.normalizeAsciiUpper(evidenceText)
                qa.record("OCR", ocrInputHash, mapOf("engine" to "ML_KIT_LATIN_DEFAULT",
                    "rawEngineText" to engineText, "rawEngineTextSha256" to engineText?.let { ProductRecognitionTrace.hash(it) },
                    "blocks" to engineBlocks, "rawOcr" to signals.first, "rawOcrSha256" to ProductRecognitionTrace.hash(signals.first),
                    "boxes" to ocrBoxes, "blockConfidence" to null, "normalizedParserText" to normalizedText,
                    "normalizedSha256" to ProductRecognitionTrace.hash(normalizedText),
                    "filteredParserInput" to evidenceText, "filteredSha256" to ProductRecognitionTrace.hash(evidenceText),
                    "availability" to if (productOcr == null) "NO_ROI" else if (signals.first.isBlank()) "EMPTY_OR_UNAVAILABLE" else "TEXT"), ocrMs)
                if (BuildConfig.DEBUG && semanticShadowRequested && attemptId == qa.attemptId) {
                    val spatial = productOcr?.let { crop ->
                        ocrBoxes?.mapIndexed { index, box ->
                            SemanticProductCandidate.SourceLine("L$index", box, index)
                        }?.let { SemanticProductCandidate.SpatialInput(
                            it, crop.width, crop.height, "ROI_PIXELS", qa.attemptId, engineText
                        ) }
                    }
                    qa.shadowInput = ShadowOcrEvidence(qa.attemptId, engineText ?: signals.first, evidenceText,
                        spatial, qa.firstInputHash(), ocrInputHash, qa.outputHash("OCR"), qa.outputHash("ROI"))
                }
                qa.record("IMAGE_LABELING", labelInputHash, mapOf("engine" to "ML_KIT_DEFAULT",
                    "threshold" to 0.55, "labels" to signals.third, "roiAvailable" to (productColor != null)), labelMs)
            }
            val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L
            val diagnostics = QuickScanDiagnostics(
                preprocessMs = prep.durationMs,
                ocrMs = ocrMs,
                barcodeMs = barcodeMs,
                labelingMs = labelMs,
                totalMs = totalMs,
                targetWidth = prep.colorBitmap.width,
                targetHeight = prep.colorBitmap.height,
                estimatedBitmapBytes = prep.colorBitmap.allocationByteCount.toLong()
            )

            analyzeSignals(
                draftUuid = draftUuid,
                accountKey = accountKey,
                scanType = scanType,
                originalImagePath = originalImagePath,
                preprocessedImagePath = prep.normalizedFile.absolutePath,
                thumbnailPath = prep.thumbnailFile.absolutePath,
                quality = prep.quality,
                rawOcrText = evidenceText,
                barcodes = evidenceBarcodes,
                imageLabels = signals.third,
                availableCategories = availableCategories,
                historyLookup = historyLookup,
                diagnostics = diagnostics,
                productFocus = focus,
                productRawOcr = signals.first,
                recognitionAttemptId = productAttempt,
                trace = qa
            )
        } finally {
            colorCrop?.takeUnless { it === prep.colorBitmap }?.recycle()
            ocrCrop?.takeUnless { it === prep.ocrBitmap }?.recycle()
            runCatching { prep.colorBitmap.recycle() }
            runCatching { prep.ocrBitmap.recycle() }
        }
    }

    /**
     * Pure deterministic Quick Scan assembly from extracted signals.
     * Fully unit-testable on JVM without ML Kit native runtime.
     */
    suspend fun analyzeSignals(
        draftUuid: String,
        accountKey: String,
        scanType: SmartSnapScanType,
        originalImagePath: String,
        preprocessedImagePath: String? = null,
        thumbnailPath: String? = null,
        quality: ImageQualityAssessment,
        rawOcrText: String,
        barcodes: List<BarcodeCandidate>,
        imageLabels: List<ImageLabelCandidate>,
        availableCategories: List<CategoryCandidate>,
        historyLookup: PersonalPurchaseHistoryLookup? = null,
        diagnostics: QuickScanDiagnostics? = null,
        nowDateTime: LocalDateTime = LocalDateTime.now().withNano(0),
        productFocus: ProductRoiEvidence? = null,
        productRawOcr: String? = null,
        recognitionAttemptId: String? = null,
        trace: ProductRecognitionTrace? = null
    ): SnapDraftResult {
        val notes = mutableListOf<String>()
        if (!quality.isAcceptable && quality.reasonVi != null) {
            notes.add(quality.reasonVi)
        }

        return if (scanType == SmartSnapScanType.RECEIPT) {
            val analysis = SmartReceiptEngine.parse(rawOcrText)
            val receipt = analysis.toExtraction()
            val priceSuggestion = PriceIntelligenceEngine.resolveForReceipt(receipt)
            val categorySuggestion = com.moneylens.app.data.CategoryAutoMatcher.suggest(
                availableCategories = availableCategories,
                productName = receipt.itemSummaries.firstOrNull(),
                accountKey = accountKey
            )
            notes.addAll(receipt.evidenceNotes)
            priceSuggestion.evidenceNote?.let { if (!notes.contains(it)) notes.add(it) }
            categorySuggestion.evidenceNote?.let { notes.add(it) }

            val dateIso = resolveIsoDateTime(receipt.date, nowDateTime)
            val extractedTitle = receipt.merchant?.takeIf { it.isNotBlank() }
                ?: receipt.itemSummaries.firstOrNull()?.take(80)

            val buddy = when {
                !quality.isAcceptable && receipt.totalAmount == null && receipt.merchant == null -> BuddyState.IMAGE_NOT_CLEAR
                analysis.recognition == ReceiptRecognition.MATCHED && quality.isAcceptable -> BuddyState.RECOGNIZED_SUCCESS
                else -> BuddyState.NEEDS_USER_REVIEW
            }

            val status = when {
                !quality.isAcceptable && receipt.totalAmount == null -> AnalysisStatus.UNCLEAR_IMAGE
                analysis.recognition == ReceiptRecognition.MATCHED && quality.isAcceptable -> AnalysisStatus.SUCCESS
                else -> AnalysisStatus.PARTIAL
            }

            SnapDraftResult(
                draftUuid = draftUuid,
                accountKey = accountKey,
                scanType = SmartSnapScanType.RECEIPT,
                resolvedSourceType = SmartSnapSourceType.RECEIPT_SCAN,
                analysisSource = AnalysisSource.QUICK_SCAN,
                analysisStatus = status,
                buddyState = buddy,
                originalImagePath = originalImagePath,
                preprocessedImagePath = preprocessedImagePath,
                thumbnailPath = thumbnailPath,
                productName = null,
                merchantName = receipt.merchant,
                extractedTitle = extractedTitle,
                suggestedAmount = priceSuggestion.amount,
                amountSource = priceSuggestion.source,
                amountEvidenceNote = if (analysis.documentClass == ReceiptDocument.POSSIBLE) {
                    analysis.evidenceNotes.firstOrNull()
                } else priceSuggestion.evidenceNote,
                conflictingAmounts = priceSuggestion.conflictingCandidates,
                transactionDateIso = dateIso,
                categoryId = categorySuggestion.categoryId?.takeIf { analysis.isReceipt },
                categoryName = categorySuggestion.categoryName?.takeIf { analysis.isReceipt },
                categoryLowConfidence = categorySuggestion.isLowConfidence,
                note = receipt.itemSummaries.takeIf { it.isNotEmpty() }?.joinToString(", "),
                rawOcrPreview = rawOcrText,
                evidenceNotes = notes.distinct(),
                receiptSubtotal = receipt.subtotalAmount,
                receiptDiscount = receipt.discountAmount,
                receiptTax = receipt.taxAmount,
                receiptItemsSummary = receipt.itemSummaries.takeIf { it.isNotEmpty() }?.joinToString(", "),
                receiptAnalysis = analysis,
                transactionItems = analysis.lineItems.map { it.toTransactionItem() },
                receiptBreakdown = analysis.transactionBreakdown().takeIf { analysis.isReceipt },
                purchasePriceEvidence = analysis.purchaseEvidence(),
                diagnostics = diagnostics
            )
        } else {
            val parserStart = System.nanoTime()
            val extraction = ProductScanParser.parse(barcodes, rawOcrText, imageLabels)
            val product = extraction.withoutUnlinkedPrice()
                .let { if (productFocus != null) it.requireObservedPriceLabel(rawOcrText) else it }
            val comparison = trace?.shadowInput?.takeIf {
                BuildConfig.DEBUG && it.attemptId == recognitionAttemptId && it.filteredText == rawOcrText
            }?.let {
                currentCoroutineContext().ensureActive()
                try {
                    ShadowParserEvaluator.compare(it, extraction, barcodes, imageLabels)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            }
            if (comparison != null) currentCoroutineContext().ensureActive()
            trace?.shadowComparison = comparison
            trace?.safely {
                val name = product.productName
                val brand = product.brand
                trace.record("PARSER", ProductRecognitionTrace.hash(rawOcrText), mapOf(
                    "parser" to "V1", "revision" to "4A.3-P.1",
                    "productName" to name, "brand" to brand, "variant" to product.variant,
                    "packageSize" to product.packageSize, "numericConfidence" to null,
                    "review" to if (name == null && product.barcodeValue == null) "UNKNOWN" else "NEEDS_CONFIRMATION",
                    "candidates" to rawOcrText.lineSequence().filter { it.isNotBlank() }.distinct().map { line ->
                        mapOf("rawText" to line, "normalizedText" to ReceiptScanParser.normalizeAsciiUpper(line),
                            "role" to if (line.trim() == name) "TITLE_PROPOSAL" else "UNASSIGNED",
                            "evidence" to if (line.trim() == name) "V1_TITLE_SCORE" else "SCOPED_OCR",
                            "confidence" to null)
                    }.toList(),
                    "brandEvidence" to brand?.let { "BRAND_DICTIONARY" },
                    "unresolvedTitleCandidates" to product.unresolvedTitleCandidates
                ) + if (comparison == null) emptyMap() else mapOf("threeWayComparisonV1" to comparison),
                    (System.nanoTime() - parserStart) / 1_000_000L)
            }
            val priceSuggestion = PriceIntelligenceEngine.resolveForProduct(
                accountKey = accountKey,
                extraction = product,
                historyLookup = if (productFocus != null) historyLookup?.onlyExactProductHistory() else historyLookup,
                referencePriceProvider = referencePriceProvider
            )
            val categorySuggestion = com.moneylens.app.data.CategoryAutoMatcher.suggest(
                availableCategories = availableCategories,
                productName = product.productName,
                accountKey = accountKey
            )

            val focusNote = when (productFocus?.state) {
                ProductFocusState.MULTIPLE_OBJECTS, ProductFocusState.MULTIPLE_BARCODES -> "Có nhiều ứng viên. Hãy chọn vùng của một sản phẩm."
                ProductFocusState.RECEIPT_TEXT -> "Vùng chọn chứa chữ hóa đơn. Hãy chọn sát sản phẩm hoặc chụp gần hơn."
                ProductFocusState.NO_OBJECT -> "Chưa xác định được vùng sản phẩm. Hãy chọn vùng hoặc chụp gần hơn."
                else -> null
            }
            focusNote?.let(notes::add)
            notes.addAll(product.evidenceNotes)
            priceSuggestion.evidenceNote?.let { if (!notes.contains(it)) notes.add(it) }
            categorySuggestion.evidenceNote?.let { notes.add(it) }

            val resolvedSourceType = if (!product.barcodeValue.isNullOrBlank()) {
                SmartSnapSourceType.BARCODE_SCAN
            } else {
                SmartSnapSourceType.PRODUCT_SCAN
            }

            val multiple = productFocus?.state in setOf(ProductFocusState.MULTIPLE_OBJECTS, ProductFocusState.MULTIPLE_BARCODES)
            val buddy = when {
                multiple -> BuddyState.NEEDS_USER_REVIEW
                !quality.isAcceptable && product.productName == null && product.barcodeValue == null -> BuddyState.IMAGE_NOT_CLEAR
                product.productName == null && product.barcodeValue == null -> BuddyState.PRODUCT_NOT_IDENTIFIED
                priceSuggestion.conflictingCandidates.isNotEmpty() -> BuddyState.NEEDS_USER_REVIEW
                priceSuggestion.amount == null -> BuddyState.PRICE_NOT_IDENTIFIED
                !quality.isAcceptable || priceSuggestion.source == AmountSource.PERSONAL_HISTORY -> BuddyState.NEEDS_USER_REVIEW
                else -> BuddyState.NEEDS_USER_REVIEW
            }

            val status = when {
                multiple -> AnalysisStatus.PARTIAL
                !quality.isAcceptable && product.productName == null && product.barcodeValue == null -> AnalysisStatus.UNCLEAR_IMAGE
                product.productName == null && product.barcodeValue == null -> AnalysisStatus.NOT_IDENTIFIED
                priceSuggestion.amount == null || priceSuggestion.conflictingCandidates.isNotEmpty() -> AnalysisStatus.PARTIAL
                else -> AnalysisStatus.PARTIAL
            }

            val titleSuggestion = product.productName
                ?: product.barcodeValue?.let { "Sản phẩm mã $it" }

            val initialProvenance = buildMap {
                if (product.productName != null) {
                    put(SmartSnapEditableField.TITLE, FieldProvenance.LOCAL_OCR)
                }
                if (product.brand != null || product.brandHint != null) {
                    put(SmartSnapEditableField.MERCHANT, FieldProvenance.LOCAL_OCR)
                }
                if (priceSuggestion.amount != null && priceSuggestion.source != AmountSource.UNKNOWN) {
                    put(
                        SmartSnapEditableField.AMOUNT,
                        if (priceSuggestion.source == AmountSource.PERSONAL_HISTORY) FieldProvenance.PRODUCT_MEMORY
                        else FieldProvenance.LOCAL_OCR
                    )
                }
                if (categorySuggestion.categoryName != null) {
                    put(SmartSnapEditableField.CATEGORY, FieldProvenance.LOCAL_OCR)
                }
            }

            SnapDraftResult(
                draftUuid = draftUuid,
                accountKey = accountKey,
                scanType = SmartSnapScanType.PRODUCT,
                resolvedSourceType = resolvedSourceType,
                analysisSource = AnalysisSource.QUICK_SCAN,
                analysisStatus = status,
                buddyState = buddy,
                originalImagePath = originalImagePath,
                preprocessedImagePath = preprocessedImagePath,
                thumbnailPath = thumbnailPath,
                productName = product.productName,
                merchantName = product.brandHint,
                barcodeValue = product.barcodeValue,
                barcodeFormat = product.barcodeFormat,
                genericLabels = product.genericLabels,
                extractedTitle = titleSuggestion,
                suggestedAmount = priceSuggestion.amount,
                amountSource = priceSuggestion.source,
                amountEvidenceNote = focusNote ?: priceSuggestion.evidenceNote,
                historyHintAmount = if (priceSuggestion.source == AmountSource.PERSONAL_HISTORY) priceSuggestion.amount else null,
                historyHintDate = priceSuggestion.historyTimestampLabel,
                historyHintTitle = priceSuggestion.historyItemTitle,
                conflictingAmounts = priceSuggestion.conflictingCandidates,
                transactionDateIso = nowDateTime.format(ISO_FORMAT),
                categoryId = categorySuggestion.categoryId,
                categoryName = categorySuggestion.categoryName,
                categoryLowConfidence = categorySuggestion.isLowConfidence,
                note = buildProductNote(product),
                rawOcrPreview = rawOcrText,
                productFocus = productFocus,
                hybridState = productFocus?.let {
                    when {
                        multiple -> HybridRecognitionState.AMBIGUOUS
                        status == AnalysisStatus.UNCLEAR_IMAGE -> HybridRecognitionState.IMAGE_QUALITY_INSUFFICIENT
                        status == AnalysisStatus.NOT_IDENTIFIED -> HybridRecognitionState.UNKNOWN
                        else -> HybridRecognitionState.PARTIALLY_IDENTIFIED
                    }
                },
                productRawOcr = productRawOcr,
                recognitionAttemptId = recognitionAttemptId,
                unresolvedProductCandidates = product.unresolvedTitleCandidates,
                evidenceNotes = notes.distinct(),
                diagnostics = diagnostics,
                productBrand = product.brand,
                productVariant = product.variant,
                packageSize = product.packageSize,
                packageUnit = product.packageUnit,
                fieldProvenance = initialProvenance
            )
        }
    }

    private fun buildProductNote(product: ProductScanExtraction): String? {
        val parts = mutableListOf<String>()
        if (!product.barcodeValue.isNullOrBlank()) {
            parts.add("Barcode ${product.barcodeFormat ?: ""}: ${product.barcodeValue}".trim())
        }
        if (product.genericLabels.isNotEmpty()) {
            parts.add("Nhãn ảnh: ${product.genericLabels.take(3).joinToString(", ")}")
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    private fun resolveIsoDateTime(ddMmYyyy: String?, fallback: LocalDateTime): String {
        if (!ddMmYyyy.isNullOrBlank()) {
            val parsedDate = runCatching {
                LocalDate.parse(ddMmYyyy.trim(), DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            }.getOrNull()
            if (parsedDate != null) {
                return LocalDateTime.of(parsedDate, LocalTime.of(fallback.hour, fallback.minute, 0))
                    .format(ISO_FORMAT)
            }
        }
        return fallback.withNano(0).format(ISO_FORMAT)
    }

    companion object {
        private val ISO_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")

        private fun defaultIsoNow(): String =
            LocalDateTime.now().withNano(0).format(ISO_FORMAT)
    }
}

/** Join OCR fragments on the same baseline without merging lines from adjacent rows. */
internal fun receiptReadingOrder(boxes: List<OcrLineBox>): String {
    val rows = mutableListOf<MutableList<OcrLineBox>>()
    for (box in boxes.sortedBy { it.top }) {
        val row = rows.lastOrNull()
        val anchor = row?.firstOrNull()
        if (anchor != null && anchor.bottom > anchor.top && box.bottom > box.top && row.all { it.right <= box.left || box.right <= it.left } &&
            minOf(anchor.bottom, box.bottom) - maxOf(anchor.top, box.top) >=
                minOf(anchor.bottom - anchor.top, box.bottom - box.top).coerceAtLeast(1) * 0.6
        ) {
            row.add(box)
        } else {
            rows.add(mutableListOf(box))
        }
    }
    return rows.joinToString("\n") { row -> row.sortedBy { it.left }.joinToString("  ") { it.text } }
}
