package com.moneylens.app.ui.screens.camera

import android.graphics.Bitmap
import com.moneylens.app.data.smartsnap.MlKitOcrTextDetector
import com.moneylens.app.data.smartsnap.SemanticProductCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class QaVisionFailure {
    PROVIDER_UNAVAILABLE, RATE_LIMITED, NETWORK_UNAVAILABLE, TRANSPORT_TIMEOUT,
    AUTH_OR_CONFIGURATION_ERROR, INVALID_PROVIDER_RESPONSE, UNKNOWN_PRODUCT,
    PROVIDER_DISABLED, CONSENT_REQUIRED, PRIVACY_BLOCKED, LOCAL_OCR_FAILURE
}

internal enum class QaRecognitionSource { GEMINI, LOCAL_P3, MANUAL }
internal enum class QaVisionExecution { HISTORICAL_REPLAY, SYNTHETIC_FIXTURE, ON_DEVICE, MANUAL_ENTRY }

internal data class QaRecognitionPolicy(
    val providerEnabled: Boolean,
    val cloudConsentGranted: Boolean,
    val cloudPrivacyAllowed: Boolean,
    val localProcessingAllowed: Boolean,
    val retainImage: Boolean
)

internal data class QaRecognitionDecision(
    val source: QaRecognitionSource,
    val execution: QaVisionExecution,
    val providerFailure: QaVisionFailure? = null,
    val localFailure: QaVisionFailure? = null,
    val providerDraft: QaVisionResult? = null,
    val localTitle: String? = null,
    val localBrand: String? = null,
    val retainImage: Boolean
) {
    val message: String get() = when (source) {
        QaRecognitionSource.GEMINI -> "Mình đã nhận ra sản phẩm rồi!"
        QaRecognitionSource.LOCAL_P3 -> "Mình đã đọc được thông tin trên sản phẩm. Bạn kiểm tra lại giúp mình nhé!"
        QaRecognitionSource.MANUAL -> if (providerFailure == QaVisionFailure.UNKNOWN_PRODUCT)
            "Mình chưa nhận ra sản phẩm này. Bạn có thể chụp lại hoặc nhập thông tin nhé!"
        else "Mình chưa thể nhận diện lúc này. Bạn vẫn có thể nhập thông tin chi tiêu nhé!"
    }
}

/** QA accepts only the existing digest/fixture adapter and on-device spatial evidence. */
internal class QaHybridVisionCoordinator(
    private val readFixture: suspend (String) -> QaVisionOutcome,
    private val localEvidence: suspend () -> SemanticProductCandidate.SpatialInput?
) {
    suspend fun recognize(fixture: String, policy: QaRecognitionPolicy): QaRecognitionDecision {
        currentCoroutineContext().ensureActive()
        val failure = when {
            !policy.cloudConsentGranted -> QaVisionFailure.CONSENT_REQUIRED
            !policy.cloudPrivacyAllowed -> QaVisionFailure.PRIVACY_BLOCKED
            !policy.providerEnabled -> QaVisionFailure.PROVIDER_DISABLED
            else -> {
                val response = readFixture(fixture)
                currentCoroutineContext().ensureActive()
                when (response) {
                    is QaVisionOutcome.Available -> {
                        val result = response.result
                        if (!result.usableQaResponse()) QaVisionFailure.INVALID_PROVIDER_RESPONSE
                        else if (result.title == null) QaVisionFailure.UNKNOWN_PRODUCT
                        else return QaRecognitionDecision(
                            QaRecognitionSource.GEMINI,
                            if (result.source == "HISTORICAL_RESPONSE_REPLAY") QaVisionExecution.HISTORICAL_REPLAY
                            else QaVisionExecution.SYNTHETIC_FIXTURE,
                            providerDraft = result, retainImage = policy.retainImage
                        )
                    }
                    is QaVisionOutcome.Failed -> response.reason
                    QaVisionOutcome.Offline -> QaVisionFailure.NETWORK_UNAVAILABLE
                    QaVisionOutcome.ProviderError -> QaVisionFailure.PROVIDER_UNAVAILABLE
                    QaVisionOutcome.InvalidResponse -> QaVisionFailure.INVALID_PROVIDER_RESPONSE
                    QaVisionOutcome.SessionChanged -> throw CancellationException("QA login changed")
                }
            }
        }
        if (!policy.localProcessingAllowed) return manual(failure, policy)
        val candidate = try {
            val evidence = localEvidence()
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.Default) { SemanticProductCandidate.parse(evidence) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return manual(failure, policy, QaVisionFailure.LOCAL_OCR_FAILURE)
        }
        currentCoroutineContext().ensureActive()
        val title = candidate.productName?.takeIf { it.length in 1..120 && it.isNotBlank() }
        if (candidate.status != "RAN" || title == null ||
            candidate.roles.none { it.role == "PRODUCT_NAME" && it.displayText == title }
        ) return manual(failure, policy)
        // P3 does not assign account categories or amounts. The review starts with both fields empty.
        return QaRecognitionDecision(
            QaRecognitionSource.LOCAL_P3, QaVisionExecution.ON_DEVICE, providerFailure = failure,
            localTitle = title, localBrand = candidate.brand, retainImage = policy.retainImage
        )
    }

    private fun manual(failure: QaVisionFailure, policy: QaRecognitionPolicy, localFailure: QaVisionFailure? = null) =
        QaRecognitionDecision(QaRecognitionSource.MANUAL, QaVisionExecution.MANUAL_ENTRY,
            providerFailure = failure, localFailure = localFailure, retainImage = policy.retainImage)
}

internal fun qaVisionHttpFailure(status: Int): QaVisionFailure = when (status) {
    429 -> QaVisionFailure.RATE_LIMITED
    401, 403 -> QaVisionFailure.AUTH_OR_CONFIGURATION_ERROR
    502 -> QaVisionFailure.INVALID_PROVIDER_RESPONSE // Existing QA contract rejection.
    in 500..599 -> QaVisionFailure.PROVIDER_UNAVAILABLE
    else -> QaVisionFailure.INVALID_PROVIDER_RESPONSE
}

internal suspend fun qaVisionLocalEvidence(bitmap: Bitmap?): SemanticProductCandidate.SpatialInput? {
    if (bitmap == null || bitmap.isRecycled || bitmap.width < 2 || bitmap.height < 2) return null
    // The QA review supplies the user-selected frame. Reuse the same on-device detector as Quick Scan.
    val completed = java.util.concurrent.atomic.AtomicBoolean()
    val boxes = MlKitOcrTextDetector.recognizeForQa(bitmap) { completed.set(true) }
    currentCoroutineContext().ensureActive()
    if (!completed.get()) throw java.io.IOException("Local spatial OCR failed")
    return SemanticProductCandidate.SpatialInput(
        boxes.mapIndexed { index, box -> SemanticProductCandidate.SourceLine("L$index", box, index) },
        bitmap.width, bitmap.height, "ROI_PIXELS"
    )
}

internal const val qaVisionRecognizing = "Đợi mình một chút, mình đang nhận diện sản phẩm nhé!"
