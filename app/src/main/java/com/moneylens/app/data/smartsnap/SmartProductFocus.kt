package com.moneylens.app.data.smartsnap

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Normalized [0f..1f] product region-of-interest override selected by the user when needed.
 */
data class NormalizedProductRoi(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
) {
    init {
        require(left in 0f..1f && right in 0f..1f && left < right) { "Invalid ROI horizontal bounds" }
        require(top in 0f..1f && bottom in 0f..1f && top < bottom) { "Invalid ROI vertical bounds" }
    }

    fun containsCenter(cx: Float, cy: Float): Boolean = cx in left..right && cy in top..bottom
}

/**
 * Pure JVM-safe OCR line with pixel bounding box for spatial foreground product focus.
 */
data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
)

data class ProductFocusResult(
    val focusedOcrText: String,
    val allOcrText: String,
    val primaryRoi: NormalizedProductRoi?,
    val filteredOutLineCount: Int,
    val focusAmbiguous: Boolean
)

data class RankedProductRoi(
    val detectionIndex: Int,
    val objectId: String,
    val roi: NormalizedProductRoi,
    val detectorScore: Float,
    val areaScore: Float,
    val centerProximity: Float,
    val ocrEvidenceScore: Float,
    val compositeScore: Float,
    val isUserSelected: Boolean
)

/**
 * Smart Product Focus (SS-04A + SS-05A V2):
 * Filters out neighboring shelf-product text and distant price tags using spatial prominence
 * (text height + soft center-proximity + horizontal foreground clustering) without applying
 * a rigid center crop, and supports multi-factor detector ROI ranking + explicit user ROI overrides.
 */
object SmartProductFocus {

    private val SHELF_NOISE_LINE = Regex(
        "^(?:[0-9]{1,4}[.,][0-9]{2}|[0-9]{1,3}%|\\d{1,2}|[.,:\\-_/]+)$"
    )

    fun focusProductOcr(
        lines: List<OcrLineBox>,
        imageWidth: Int,
        imageHeight: Int,
        userRoi: NormalizedProductRoi? = null
    ): ProductFocusResult {
        if (lines.isEmpty() || imageWidth <= 0 || imageHeight <= 0) {
            val joined = lines.joinToString("\n") { it.text }
            return ProductFocusResult(joined, joined, userRoi, 0, false)
        }

        val sortedAll = lines.sortedWith(compareBy({ it.top / 18 }, { it.left }))
        val allText = sortedAll.joinToString("\n") { it.text }

        // 1. Explicit user-selected product ROI override
        if (userRoi != null) {
            val inside = sortedAll.filter { line ->
                val cx = ((line.left + line.right) * 0.5f) / imageWidth
                val cy = ((line.top + line.bottom) * 0.5f) / imageHeight
                userRoi.containsCenter(cx, cy)
            }
            val focused = inside
            return ProductFocusResult(
                focusedOcrText = focused.joinToString("\n") { it.text },
                allOcrText = allText,
                primaryRoi = userRoi,
                filteredOutLineCount = sortedAll.size - focused.size,
                focusAmbiguous = false
            )
        }

        // 2. Score each line by visual prominence (height + area) and soft center-proximity
        //    (does NOT hard-crop edges; large foreground text off-center still scores high).
        val scored = sortedAll.map { line ->
            val w = max(1, line.right - line.left).toFloat()
            val h = max(1, line.bottom - line.top).toFloat()
            val cx = ((line.left + line.right) * 0.5f) / imageWidth
            val cy = ((line.top + line.bottom) * 0.5f) / imageHeight

            val normHeight = (h / imageHeight).coerceIn(0f, 1f)
            val normArea = ((w * h) / (imageWidth.toFloat() * imageHeight)).coerceIn(0f, 1f)
            val distFromCenter = kotlin.math.hypot((cx - 0.5f).toDouble(), (cy - 0.5f).toDouble()).toFloat()
            val centerWeight = (1f - 0.65f * distFromCenter).coerceIn(0.25f, 1f)

            val trimmed = line.text.trim()
            val isNoise = trimmed.length < 2 || SHELF_NOISE_LINE.matches(trimmed)
            val baseScore = if (isNoise) 0.01f else (normHeight * 3.0f + normArea * 4.0f) * centerWeight
            ScoredLine(line, cx, cy, normHeight, baseScore, isNoise)
        }

        val anchor = scored.filterNot { it.isNoise }.maxByOrNull { it.score }
            ?: return ProductFocusResult(allText, allText, null, 0, false)

        // Check for competing separated foreground cluster (ambiguity signal)
        val competing = scored.firstOrNull { cand ->
            !cand.isNoise &&
                abs(cand.cx - anchor.cx) > 0.38f &&
                cand.score >= anchor.score * 0.85f &&
                cand.normHeight >= anchor.normHeight * 0.80f
        }

        // Keep lines belonging to the primary foreground column/object:
        // - Horizontally aligned with the foreground anchor (±0.30 width) or overlapping horizontally, OR
        // - Large foreground text (>= 55% of anchor height) within central 75% band.
        val kept = scored.filter { s ->
            val horizNear = abs(s.cx - anchor.cx) <= 0.30f ||
                (s.line.right >= anchor.line.left && s.line.left <= anchor.line.right)
            val prominentCenter = s.normHeight >= anchor.normHeight * 0.55f && s.cx in 0.14f..0.86f
            val notExtremeTopShelfTag = !(s.cy < 0.14f && s.normHeight < anchor.normHeight * 0.60f && abs(s.cx - anchor.cx) > 0.18f)
            (horizNear || prominentCenter) && notExtremeTopShelfTag
        }

        val finalLines = if (kept.isNotEmpty()) kept.map { it.line } else sortedAll
        val minL = finalLines.minOf { it.left }.toFloat() / imageWidth
        val minT = finalLines.minOf { it.top }.toFloat() / imageHeight
        val maxR = finalLines.maxOf { it.right }.toFloat() / imageWidth
        val maxB = finalLines.maxOf { it.bottom }.toFloat() / imageHeight

        val inferredRoi = if (minL < maxR && minT < maxB) {
            NormalizedProductRoi(
                left = minL.coerceIn(0f, 0.99f),
                top = minT.coerceIn(0f, 0.99f),
                right = max(minL + 0.01f, maxR).coerceIn(0.01f, 1f),
                bottom = max(minT + 0.01f, maxB).coerceIn(0.01f, 1f)
            )
        } else null

        // Order focused lines by prominence-first then top-to-bottom so primary brand leads
        val orderedFocused = finalLines.sortedWith(compareBy({ it.top / 18 }, { it.left }))
        return ProductFocusResult(
            focusedOcrText = orderedFocused.joinToString("\n") { it.text },
            allOcrText = allText,
            primaryRoi = inferredRoi,
            filteredOutLineCount = sortedAll.size - orderedFocused.size,
            focusAmbiguous = competing != null
        )
    }

    /**
     * SS-05A Smart Product Focus V2:
     * Ranks product detector ROIs using composite score =
     * `detectorScore * areaWeight * centerProximity * ocrEvidenceScore`,
     * instead of naive `detections.first()`. Supports explicit user tap selection.
     */
    fun rankProductDetections(
        detections: List<DetectedProductObject>,
        ocrLines: List<OcrLineBox>,
        imageWidth: Int,
        imageHeight: Int,
        selectedIndex: Int? = null
    ): List<RankedProductRoi> {
        if (detections.isEmpty()) return emptyList()
        val wPx = max(1, imageWidth).toFloat()
        val hPx = max(1, imageHeight).toFloat()

        return detections.mapIndexed { idx, det ->
            val roi = det.boundingBox
            val area = ((roi.right - roi.left) * (roi.bottom - roi.top)).coerceIn(0f, 1f)
            val areaWeight = (area * 4.5f).coerceIn(0.15f, 1.0f)

            val cx = (roi.left + roi.right) * 0.5f
            val cy = (roi.top + roi.bottom) * 0.5f
            val dist = kotlin.math.hypot((cx - 0.5f).toDouble(), (cy - 0.5f).toDouble()).toFloat()
            val centerProximity = (1f - 0.65f * dist).coerceIn(0.25f, 1f)

            val matchingLines = ocrLines.count { line ->
                val trimmed = line.text.trim()
                val isNoise = trimmed.length < 2 || SHELF_NOISE_LINE.matches(trimmed)
                if (isNoise) return@count false
                val lcx = ((line.left + line.right) * 0.5f) / wPx
                val lcy = ((line.top + line.bottom) * 0.5f) / hPx
                roi.containsCenter(lcx, lcy)
            }
            val ocrEvidence = 1.0f + 0.30f * min(3, matchingLines)
            val isSelected = selectedIndex != null && idx == selectedIndex
            val composite = det.detectionScore * areaWeight * centerProximity * ocrEvidence

            RankedProductRoi(
                detectionIndex = idx,
                objectId = det.objectId,
                roi = roi,
                detectorScore = det.detectionScore,
                areaScore = areaWeight,
                centerProximity = centerProximity,
                ocrEvidenceScore = ocrEvidence,
                compositeScore = composite,
                isUserSelected = isSelected
            )
        }.sortedWith(
            compareByDescending<RankedProductRoi> { it.isUserSelected }
                .thenByDescending { it.compositeScore }
        )
    }

    private data class ScoredLine(
        val line: OcrLineBox,
        val cx: Float,
        val cy: Float,
        val normHeight: Float,
        val score: Float,
        val isNoise: Boolean
    )
}
