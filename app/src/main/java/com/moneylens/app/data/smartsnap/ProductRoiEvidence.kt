package com.moneylens.app.data.smartsnap

import android.graphics.Bitmap
import kotlin.math.ceil
import kotlin.math.floor

enum class ProductFocusState { DETECTED, USER_SELECTED, MULTIPLE_OBJECTS, NO_OBJECT, RECEIPT_TEXT, MULTIPLE_BARCODES }

data class ProductVisualCandidate(val memoryId: String, val name: String, val cosineSimilarity: Float)

data class ProductRoiEvidence(
    val roi: NormalizedProductRoi?,
    val state: ProductFocusState,
    val detectorVersion: String?,
    val candidateCount: Int,
    val userSelected: Boolean = false,
    val rotationDegrees: Float = 0f,
    val embeddingModelVersion: String? = null,
    val embeddingDimension: Int? = null,
    val visualCandidates: List<ProductVisualCandidate> = emptyList()
)

internal fun selectProductFocus(
    selected: NormalizedProductRoi?,
    detections: List<DetectedProductObject>,
    detectorVersion: String?
): ProductRoiEvidence = when {
    selected != null -> ProductRoiEvidence(selected, ProductFocusState.USER_SELECTED, detectorVersion, detections.size, userSelected = true)
    detections.size == 1 -> ProductRoiEvidence(detections.single().boundingBox, ProductFocusState.DETECTED, detectorVersion, 1)
    detections.isEmpty() -> ProductRoiEvidence(null, ProductFocusState.NO_OBJECT, detectorVersion, 0)
    else -> ProductRoiEvidence(null, ProductFocusState.MULTIPLE_OBJECTS, detectorVersion, detections.size)
}

internal data class ProductCropBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

internal fun productCropBounds(width: Int, height: Int, roi: NormalizedProductRoi): ProductCropBounds {
    val x = floor(roi.left * width).toInt().coerceIn(0, width - 1)
    val y = floor(roi.top * height).toInt().coerceIn(0, height - 1)
    val right = ceil(roi.right * width).toInt().coerceIn(x + 1, width)
    val bottom = ceil(roi.bottom * height).toInt().coerceIn(y + 1, height)
    return ProductCropBounds(x, y, right, bottom)
}

internal fun cropProductPixels(bitmap: Bitmap, roi: NormalizedProductRoi): Bitmap {
    val box = productCropBounds(bitmap.width, bitmap.height, roi)
    return Bitmap.createBitmap(bitmap, box.left, box.top, box.right - box.left, box.bottom - box.top)
}

internal fun containsReceiptEvidence(text: String): Boolean {
    val roles = text.lineSequence().map(ReceiptScanParser::role).toSet()
    val fiscal = ReceiptScanParser.Role.RECEIPT_NUMBER in roles
    val settlement = roles.any {
        it == ReceiptScanParser.Role.TOTAL || it == ReceiptScanParser.Role.SUBTOTAL || it == ReceiptScanParser.Role.PAYMENT
    }
    return (ReceiptScanParser.Role.HEADER in roles && (fiscal || settlement || ReceiptScanParser.Role.DATE in roles)) ||
        (fiscal && settlement) || ReceiptScanParser.Role.PAYMENT in roles && ReceiptScanParser.Role.TOTAL in roles
}

internal fun isolatedProductText(text: String): String = text.lineSequence()
    .filterNot { line ->
        when (ReceiptScanParser.role(line)) {
            ReceiptScanParser.Role.HEADER, ReceiptScanParser.Role.RECEIPT_NUMBER, ReceiptScanParser.Role.DATE,
            ReceiptScanParser.Role.TIME, ReceiptScanParser.Role.TOTAL, ReceiptScanParser.Role.SUBTOTAL,
            ReceiptScanParser.Role.PAYMENT, ReceiptScanParser.Role.FOOTER -> true
            else -> false
        }
    }.joinToString("\n")
