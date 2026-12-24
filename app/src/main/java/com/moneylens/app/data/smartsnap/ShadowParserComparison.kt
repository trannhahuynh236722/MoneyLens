package com.moneylens.app.data.smartsnap

import com.google.gson.GsonBuilder
import kotlinx.coroutines.CancellationException

internal data class ShadowOcrEvidence(
    val attemptId: String,
    val rawText: String,
    val filteredText: String,
    val spatial: SemanticProductCandidate.SpatialInput?,
    val originalImageHash: String?,
    val ocrInputHash: String?,
    val ocrOutputHash: String?,
    val roiOutputHash: String?
)

internal data class ShadowParserResult(
    val parser: String,
    val status: String,
    val inputHash: String?,
    val fields: Map<String, String> = emptyMap(),
    val evidence: Any? = null
)

internal data class ShadowParserComparison(
    val attemptId: String,
    val evidenceHash: String,
    val source: ShadowOcrEvidence,
    val results: List<ShadowParserResult>
) {
    val status = if (results.all { it.status == "RAN" }) "COMPLETE" else "PARTIAL"
}

internal object ShadowParserEvaluator {
    private val gson = GsonBuilder().serializeNulls().create()

    fun compare(
        source: ShadowOcrEvidence,
        v1: ProductScanExtraction,
        barcodes: List<BarcodeCandidate>,
        labels: List<ImageLabelCandidate>,
        layoutParser: (List<OcrLineBox>, Int, Int) -> ProductLayoutResult = ProductLayoutParser::parse,
        semanticParser: (SemanticProductCandidate.SpatialInput) -> SemanticProductCandidate.Result =
            SemanticProductCandidate::parse
    ): ShadowParserComparison {
        val official = ShadowParserResult("V1", "RAN",
            fingerprint(listOf(source.filteredText, barcodes, labels)),
            fields(v1.brand, v1.productName, v1.variant, v1.packageSize),
            v1.unresolvedTitleCandidates)
        val spatial = source.spatial?.takeIf { input ->
            input.width > 0 && input.height > 0 && input.lines.isNotEmpty() &&
                input.lines.all {
                    val box = it.box
                    box.left >= 0 && box.top >= 0 && box.right > box.left && box.bottom > box.top &&
                        box.right <= input.width && box.bottom <= input.height
                }
        }
        val others = if (spatial == null) {
            listOf("V2", "P3").map { ShadowParserResult(it, "GEOMETRY_UNAVAILABLE", null) }
        } else {
            val boxes = spatial.lines.map { it.box }
            listOf(
                runParser("V2", fingerprint(listOf(boxes, spatial.width, spatial.height))) { hash ->
                    val result = layoutParser(boxes, spatial.width, spatial.height)
                    ShadowParserResult("V2", "RAN", hash,
                        fields(result.brand, result.productName, result.variant, result.packageSize?.packageSize,
                            review = result.review.name), result)
                },
                runParser("P3", fingerprint(spatial)) { hash ->
                    val result = semanticParser(spatial)
                    if (result.status != "RAN") ShadowParserResult("P3", result.status, hash)
                    else ShadowParserResult("P3", "RAN", hash,
                        fields(result.brand, result.productName, result.variant, result.packageSize,
                            result.roles.filter { it.role == "DESCRIPTOR" }
                                .joinToString(" · ") { it.displayText }.ifEmpty { "UNKNOWN" }), result)
                }
            )
        }
        return ShadowParserComparison(source.attemptId, fingerprint(source), source, listOf(official) + others)
    }

    fun fingerprint(value: Any): String = ProductRecognitionTrace.hash(gson.toJson(value))

    private fun runParser(
        parser: String, hash: String, run: (String) -> ShadowParserResult
    ): ShadowParserResult = try {
        run(hash)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        ShadowParserResult(parser, "FAILED", hash)
    }

    private fun fields(
        brand: String?, name: String?, variant: String?, size: String?,
        descriptor: String = "NOT_SUPPORTED", review: String = "NOT_SUPPORTED"
    ) = linkedMapOf("Thương hiệu" to (brand ?: "UNKNOWN"), "Tên sản phẩm" to (name ?: "UNKNOWN"),
        "Biến thể" to (variant ?: "UNKNOWN"), "Quy cách" to (size ?: "UNKNOWN"),
        "Mô tả" to descriptor, "Trạng thái xem xét" to review)
}
