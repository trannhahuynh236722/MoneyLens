package com.moneylens.app.data.smartsnap

import android.graphics.Bitmap

/**
 * Shared SS-05 Smart Basket & Smart Product Focus object detection contract.
 * Note: detectionScore measures object localization confidence ONLY — never SKU identification confidence.
 */
data class DetectedProductObject(
    val objectId: String,
    val boundingBox: NormalizedProductRoi,
    val detectionScore: Float,
    val optionalCategory: String? = null
)

interface ProductObjectDetectorPort {
    val detectorVersion: String
    suspend fun detectProducts(bitmap: Bitmap): List<DetectedProductObject>
}
