package com.moneylens.app.data.smartsnap

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Transport adapters must retain server consent, privacy, ownership and quota enforcement. */
internal sealed interface ProductProviderReply {
    data class Suggestion(val draft: SnapDraftResult) : ProductProviderReply
    data class Unavailable(val reason: String) : ProductProviderReply
}

/** All gates default closed. Normal application integration supplies no provider transport. */
internal data class ProductProviderPolicy(
    val deploymentAuthorized: Boolean = false,
    val consentGranted: Boolean = false,
    val privacyAllowed: Boolean = false,
    val quotaAllowed: Boolean = false
) {
    val canDispatch get() = deploymentAuthorized && consentGranted && privacyAllowed && quotaAllowed
}

internal class ProductRecognitionCoordinator(
    private val localEvidence: suspend () -> SemanticProductCandidate.SpatialInput?,
    private val provider: suspend () -> ProductProviderReply = {
        ProductProviderReply.Unavailable("PROVIDER_DISABLED")
    }
) {
    suspend fun recognize(base: SnapDraftResult, policy: ProductProviderPolicy = ProductProviderPolicy()): SnapDraftResult {
        require(base.scanType == SmartSnapScanType.PRODUCT)
        currentCoroutineContext().ensureActive()
        var providerUnavailableReason: String? = null
        if (policy.canDispatch) {
            val reply = try {
                provider()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ProductProviderReply.Unavailable("TRANSPORT_UNAVAILABLE")
            }
            currentCoroutineContext().ensureActive()
            if (reply is ProductProviderReply.Suggestion) {
                val draft = reply.draft
                // Never accept a response belonging to a previous image, account or attempt.
                if (draft.accountKey == base.accountKey && draft.draftUuid == base.draftUuid &&
                    draft.originalImagePath == base.originalImagePath &&
                    draft.recognitionAttemptId == base.recognitionAttemptId &&
                    draft.productName?.isNotBlank() == true &&
                    draft.analysisSource == AnalysisSource.HYBRID_GEMINI_ASSIST) {
                    return draft.copy(suggestedAmount = null, amountSource = AmountSource.UNKNOWN,
                        categoryId = null, categoryName = null, categoryLowConfidence = true)
                }
                providerUnavailableReason = "INVALID_PROVIDER_RESPONSE"
            } else if (reply is ProductProviderReply.Unavailable) {
                providerUnavailableReason = reply.reason
            }
        }
        val evidence = try {
            localEvidence()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        return mapLocalProductEvidence(base, evidence, providerUnavailableReason)
    }
}

/** Frozen P3 supplies observed identity only. Category, merchant and price require user input. */
internal fun mapLocalProductEvidence(
    base: SnapDraftResult,
    evidence: SemanticProductCandidate.SpatialInput?,
    providerUnavailableReason: String? = null
): SnapDraftResult {
    val candidate = SemanticProductCandidate.parse(evidence)
    val title = candidate.productName?.takeIf { name ->
        candidate.status == "RAN" && name.isNotBlank() && name.length <= 120 &&
            candidate.roles.any { it.role == "PRODUCT_NAME" && it.displayText == name }
    }
    val cloudUnavailable = providerUnavailableReason != null
    val buddyState = when {
        cloudUnavailable && title != null -> BuddyState.LOCAL_FALLBACK
        cloudUnavailable && title == null -> BuddyState.CLOUD_AI_UNAVAILABLE
        title != null -> BuddyState.NEEDS_USER_REVIEW
        else -> BuddyState.PRODUCT_NOT_IDENTIFIED
    }
    val hybridState = when {
        title != null -> HybridRecognitionState.PARTIALLY_IDENTIFIED
        cloudUnavailable -> HybridRecognitionState.CLOUD_UNAVAILABLE
        else -> HybridRecognitionState.UNKNOWN
    }
    val cloudNote = if (cloudUnavailable) {
        "AI Cloud tạm thời không khả dụng ($providerUnavailableReason). Ảnh vẫn được giữ nguyên."
    } else {
        "AI Online chưa được bật. Ảnh được xử lý trên thiết bị."
    }
    return base.copy(
        analysisSource = if (title == null) AnalysisSource.MANUAL_ONLY else AnalysisSource.QUICK_SCAN,
        analysisStatus = if (title == null) AnalysisStatus.NOT_IDENTIFIED else AnalysisStatus.PARTIAL,
        buddyState = buddyState,
        productName = title, extractedTitle = title, productBrand = candidate.brand.takeIf { title != null },
        merchantName = null, suggestedAmount = null, amountSource = AmountSource.UNKNOWN,
        categoryId = null, categoryName = null, categoryLowConfidence = true,
        hybridState = hybridState,
        fieldProvenance = if (title == null) emptyMap() else mapOf(SmartSnapEditableField.TITLE to FieldProvenance.LOCAL_OCR),
        amountEvidenceNote = when {
            cloudUnavailable && title == null ->
                "AI Cloud tạm thời không khả dụng. Bạn nhập tên, danh mục và số tiền thực tế nhé!"
            title == null ->
                "Mình chưa đọc đủ thông tin sản phẩm. Bạn nhập tên, danh mục và số tiền thực tế nhé!"
            else -> "Mình đã đọc thông tin trên thiết bị bằng OCR/P3. Bạn kiểm tra và nhập số tiền thực tế nhé!"
        },
        evidenceNotes = listOf("LOCAL_OCR_P3", cloudNote)
    )
}
