package com.moneylens.app.data.smartsnap

import android.content.Context

/**
 * Deterministic auto-crop and manual ROI resolution for VISION-07 SmartSnap product scans.
 */
object SmartSnapAutoCrop {
    val DEFAULT_AUTO_ROI = NormalizedProductRoi(0.08f, 0.08f, 0.92f, 0.92f)

    fun resolveProductRoi(
        requestedRoi: NormalizedProductRoi?,
        detectedRoi: NormalizedProductRoi?
    ): NormalizedProductRoi = requestedRoi ?: detectedRoi ?: DEFAULT_AUTO_ROI

    fun buildProductFocus(
        requestedRoi: NormalizedProductRoi?,
        existingFocus: ProductRoiEvidence?,
        rotationDegrees: Float
    ): ProductRoiEvidence {
        val resolvedRoi = resolveProductRoi(requestedRoi, existingFocus?.roi)
        val detectorVersion = when {
            requestedRoi != null -> existingFocus?.detectorVersion ?: "USER_ROI"
            existingFocus?.roi != null -> existingFocus.detectorVersion ?: "AUTO_DETECTED_ROI"
            else -> "AUTO_CROP_V1"
        }
        return ProductRoiEvidence(
            roi = resolvedRoi,
            state = ProductFocusState.USER_SELECTED,
            detectorVersion = detectorVersion,
            candidateCount = (existingFocus?.candidateCount ?: 1).coerceAtLeast(1),
            userSelected = true,
            rotationDegrees = rotationDegrees,
            embeddingModelVersion = existingFocus?.embeddingModelVersion,
            embeddingDimension = existingFocus?.embeddingDimension,
            visualCandidates = existingFocus?.visualCandidates ?: emptyList()
        )
    }
}

data class ImmutableCropCacheKey(
    val draftUuid: String,
    val imagePath: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val rotationDegrees: Float
) {
    companion object {
        fun from(draft: SnapDraftResult, focus: ProductRoiEvidence): ImmutableCropCacheKey? {
            val roi = focus.roi ?: return null
            return ImmutableCropCacheKey(
                draftUuid = draft.draftUuid,
                imagePath = draft.originalImagePath,
                left = roi.left,
                top = roi.top,
                right = roi.right,
                bottom = roi.bottom,
                rotationDegrees = focus.rotationDegrees
            )
        }
    }
}

data class CachedImmutableCrop(
    val key: ImmutableCropCacheKey,
    val loginId: String,
    val focus: ProductRoiEvidence,
    val upload: PreparedCroppedUpload,
    val privacyInspection: CroppedPrivacyInspection
)

/**
 * Caches prepared sanitized crop bytes per immutable crop key & login session so consent, preview,
 * SHA-256, and backend dispatch always reference the exact same byte payload without re-cropping.
 */
class ImmutableCropCache {
    private var cached: CachedImmutableCrop? = null

    fun getOrNull(key: ImmutableCropCacheKey, loginId: String): CachedImmutableCrop? {
        val current = cached ?: return null
        return if (current.key == key && current.loginId == loginId) current else null
    }

    fun put(
        key: ImmutableCropCacheKey,
        loginId: String,
        focus: ProductRoiEvidence,
        upload: PreparedCroppedUpload,
        privacyInspection: CroppedPrivacyInspection
    ): CachedImmutableCrop {
        val previous = cached
        if (previous != null && previous.upload !== upload && !previous.upload.previewBitmap.isRecycled) {
            previous.upload.previewBitmap.recycle()
        }
        return CachedImmutableCrop(key, loginId, focus, upload, privacyInspection).also { cached = it }
    }

    fun clear() {
        val previous = cached
        cached = null
        if (previous != null && !previous.upload.previewBitmap.isRecycled) {
            previous.upload.previewBitmap.recycle()
        }
    }
}

data class SmartSnapCloudConsentState(
    val consentOptIn: Boolean = false,
    val consentAge18: Boolean = false,
    val consentCropSafe: Boolean = false,
    val consentRegion: Boolean = false,
    val privacyNoticeVersion: String = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION
) {
    fun isComplete(requiredNoticeVersion: String = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION): Boolean =
        consentOptIn && consentAge18 && consentCropSafe && consentRegion &&
            privacyNoticeVersion == requiredNoticeVersion
}

object SmartSnapCloudConsentStore {
    private const val PREFS_NAME = "moneylens_smartsnap_cloud_consent"

    private fun keyPrefix(accountKey: String) = "acct_${accountKey}_"

    fun load(context: Context, accountKey: String): SmartSnapCloudConsentState {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val p = keyPrefix(accountKey)
        return SmartSnapCloudConsentState(
            consentOptIn = prefs.getBoolean("${p}opt_in", false),
            consentAge18 = prefs.getBoolean("${p}age_18", false),
            consentCropSafe = prefs.getBoolean("${p}crop_safe", false),
            consentRegion = prefs.getBoolean("${p}region", false),
            privacyNoticeVersion = prefs.getString("${p}notice_ver", "") ?: ""
        )
    }

    fun save(context: Context, accountKey: String, state: SmartSnapCloudConsentState) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val p = keyPrefix(accountKey)
        prefs.edit()
            .putBoolean("${p}opt_in", state.consentOptIn)
            .putBoolean("${p}age_18", state.consentAge18)
            .putBoolean("${p}crop_safe", state.consentCropSafe)
            .putBoolean("${p}region", state.consentRegion)
            .putString("${p}notice_ver", state.privacyNoticeVersion)
            .apply()
    }
}

internal fun shouldAutoAnalyzeProduct(
    scanType: SmartSnapScanType,
    backendCloudAuthorized: Boolean,
    isOnline: Boolean,
    isProcessing: Boolean,
    isPreparingCloudCrop: Boolean,
    isRunningCloudAnalysis: Boolean,
    draft: SnapDraftResult?,
    locallyComplete: Boolean,
    eligibility: CloudEligibilityDecision,
    privacyTextAllowed: Boolean,
    cachedCrop: CachedImmutableCrop?,
    currentLoginId: String?,
    consentState: SmartSnapCloudConsentState,
    alreadyAttemptedForPayload: Boolean
): Boolean = shouldAutoAnalyzeProductCore(
    scanType = scanType,
    backendCloudAuthorized = backendCloudAuthorized,
    isOnline = isOnline,
    isProcessing = isProcessing,
    isPreparingCloudCrop = isPreparingCloudCrop,
    isRunningCloudAnalysis = isRunningCloudAnalysis,
    draft = draft,
    locallyComplete = locallyComplete,
    eligibility = eligibility,
    privacyTextAllowed = privacyTextAllowed,
    cachedLoginId = cachedCrop?.loginId,
    cachedFocus = cachedCrop?.focus,
    cachedPrivacyAllowed = cachedCrop?.privacyInspection?.sanitization?.isAllowed == true,
    currentLoginId = currentLoginId,
    consentState = consentState,
    alreadyAttemptedForPayload = alreadyAttemptedForPayload
)

internal fun shouldAutoAnalyzeProductCore(
    scanType: SmartSnapScanType,
    backendCloudAuthorized: Boolean,
    isOnline: Boolean,
    isProcessing: Boolean,
    isPreparingCloudCrop: Boolean,
    isRunningCloudAnalysis: Boolean,
    draft: SnapDraftResult?,
    locallyComplete: Boolean,
    eligibility: CloudEligibilityDecision,
    privacyTextAllowed: Boolean,
    cachedLoginId: String?,
    cachedFocus: ProductRoiEvidence?,
    cachedPrivacyAllowed: Boolean,
    currentLoginId: String?,
    consentState: SmartSnapCloudConsentState,
    alreadyAttemptedForPayload: Boolean
): Boolean {
    if (scanType != SmartSnapScanType.PRODUCT) return false
    if (!backendCloudAuthorized || !isOnline) return false
    if (isProcessing || isPreparingCloudCrop || isRunningCloudAnalysis) return false
    if (draft == null || !draft.hasSelectedCloudProduct()) return false
    if (draft.confirmationState.isLockedForPayloadEdits) return false
    if (draft.cloudProviderType != null) return false
    if (locallyComplete || !eligibility.shouldOfferCloud) return false
    if (!privacyTextAllowed) return false
    if (cachedLoginId == null || currentLoginId == null || cachedLoginId != currentLoginId) return false
    if (cachedFocus != draft.productFocus) return false
    if (!cachedPrivacyAllowed) return false
    if (!consentState.isComplete()) return false
    if (alreadyAttemptedForPayload) return false
    return true
}
