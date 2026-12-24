package com.moneylens.app.data.remote.smartsnap

import com.moneylens.app.data.smartsnap.GeminiStructuredOutputDto

data class HybridAnalyzeRequestDto(
    val analysisMode: String = "PRODUCT_DEEP_ANALYSIS",
    val croppedImageBase64: String,
    val ocrHint: String? = null,
    val barcodeHint: String? = null,
    val consent: CloudConsentAttestationDto,
    val clientRequestId: String? = null
)

data class CloudConsentAttestationDto(
    val cloudConsentAccepted: Boolean,
    val age18Confirmed: Boolean,
    val cropPreviewConfirmed: Boolean,
    val privacyNoticeAcknowledged: Boolean,
    val regionNotEeaUkChConfirmed: Boolean,
    val trainingConsentIncluded: Boolean = false,
    val privacyNoticeVersion: String? = null,
    val cropSha256: String? = null
)

data class HybridAnalyzeResponseDto(
    val requestId: Long,
    val replayed: Boolean,
    val analysisMode: String?,
    val requestStatus: String?,
    val providerType: String?,
    val modelName: String?,
    val structuredOutput: GeminiStructuredOutputDto?,
    val creditsRemaining: Int?,
    val projectRpdRemaining: Int?,
    val warnings: List<String>? = emptyList()
)

data class HybridStatusResponseDto(
    val hybridEnabled: Boolean,
    val providerReady: Boolean,
    val providerType: String?,
    val modelName: String?,
    val killSwitchActive: Boolean,
    val requiresConsentAndAge18: Boolean,
    val maxImageBytes: Int,
    val projectRpmLimit: Int,
    val projectRpdLimit: Int,
    val projectRpdRemaining: Int,
    val accountDailyRemaining: Int,
    val creditsRemaining: Int?,
    val noticeVi: String?
) {
    /**
     * Authoritative backend capability check: supports FAKE_QA and explicitly authorized GEMINI,
     * while remaining fail-closed for DISABLED, kill-switched, or quota-exhausted states.
     */
    fun isCloudProviderReady(): Boolean {
        if (!hybridEnabled || !providerReady || killSwitchActive) return false
        if (projectRpdRemaining <= 0 || accountDailyRemaining <= 0) return false
        if ((creditsRemaining ?: 1) <= 0) return false
        return providerType == "FAKE_QA" || providerType == "GEMINI"
    }
}

data class SmartSnapHybridErrorDto(
    @com.google.gson.annotations.SerializedName(value = "errorCode", alternate = ["code"])
    val code: String?,
    val message: String?
)
