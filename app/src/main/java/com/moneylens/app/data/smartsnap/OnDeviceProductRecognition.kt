package com.moneylens.app.data.smartsnap

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Uses the existing bounded EXIF-aware preprocessor and bundled ML Kit OCR. No network port. */
internal suspend fun recognizeProductOnDevice(
    context: Context,
    draftUuid: String,
    accountKey: String,
    imagePath: String,
    rotation: Float,
    attemptId: String?
): SnapDraftResult = withContext(Dispatchers.Default) {
    val started = System.nanoTime()
    val base = SnapDraftResult(
        draftUuid, accountKey, SmartSnapScanType.PRODUCT, SmartSnapSourceType.PRODUCT_SCAN,
        AnalysisSource.MANUAL_ONLY, AnalysisStatus.NOT_IDENTIFIED, BuddyState.PRODUCT_NOT_IDENTIFIED,
        imagePath, transactionDateIso = LocalDateTime.now().toString(), recognitionAttemptId = attemptId
    )
    val prep = ImagePreprocessor.preprocessForQuickScan(
        File(imagePath), SmartSnapPrivacyStorage.draftDir(context.filesDir, accountKey, draftUuid), rotation
    ).getOrNull()
    currentCoroutineContext().ensureActive()
    if (prep == null) return@withContext mapLocalProductEvidence(base, null)
    try {
        var text = ""
        val result = ProductRecognitionCoordinator(localEvidence = {
            val boxes = MlKitOcrTextDetector.recognizeLinesWithBoxes(prep.ocrBitmap)
            text = boxes.joinToString("\n") { it.text }
            SemanticProductCandidate.SpatialInput(
                boxes.mapIndexed { index, box -> SemanticProductCandidate.SourceLine("L$index", box, index) },
                prep.ocrBitmap.width, prep.ocrBitmap.height, "ROI_PIXELS"
            )
        }).recognize(base)
        result.copy(
            rawOcrPreview = text, productRawOcr = text,
            preprocessedImagePath = prep.normalizedFile.absolutePath,
            thumbnailPath = prep.thumbnailFile.absolutePath,
            diagnostics = QuickScanDiagnostics(
                totalMs = (System.nanoTime() - started) / 1_000_000,
                targetWidth = prep.colorBitmap.width, targetHeight = prep.colorBitmap.height
            )
        )
    } finally {
        if (prep.ocrBitmap !== prep.colorBitmap) prep.ocrBitmap.recycle()
        prep.colorBitmap.recycle()
    }
}
