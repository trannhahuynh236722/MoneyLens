package com.moneylens.app.data.smartsnap

/** Local and cloud outcomes remain distinct even when the UI falls back to local results. */
enum class RecognitionDiagnostic {
    OCR_UNRECOGNIZED, CLOUD_DISABLED, AUTH_REQUIRED, CONSENT_REQUIRED,
    NETWORK_FAILURE, RATE_LIMITED, SERVICE_UNAVAILABLE, UNKNOWN, RECOGNIZED;

    companion object {
        fun cloud(httpStatus: Int?, providerCode: String? = null, networkFailure: Boolean = false): RecognitionDiagnostic =
            when {
                networkFailure -> NETWORK_FAILURE
                providerCode in setOf("HYBRID_PROVIDER_DISABLED", "GEMINI_NOT_CONFIGURED") -> CLOUD_DISABLED
                httpStatus == 401 -> AUTH_REQUIRED
                httpStatus == 403 -> CONSENT_REQUIRED
                httpStatus == 429 -> RATE_LIMITED
                httpStatus == 503 -> SERVICE_UNAVAILABLE
                httpStatus == 502 || httpStatus == 504 -> NETWORK_FAILURE
                else -> UNKNOWN
            }

        fun receipt(result: ReceiptRecognition?): RecognitionDiagnostic =
            when (result) {
                null -> UNKNOWN
                ReceiptRecognition.UNRECOGNIZED -> OCR_UNRECOGNIZED
                else -> RECOGNIZED
            }
    }
}
