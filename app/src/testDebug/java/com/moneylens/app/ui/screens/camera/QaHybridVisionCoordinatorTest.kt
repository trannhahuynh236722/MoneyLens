package com.moneylens.app.ui.screens.camera

import com.moneylens.app.data.smartsnap.OcrLineBox
import com.moneylens.app.data.smartsnap.SemanticProductCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QaHybridVisionCoordinatorTest {
    private val policy = QaRecognitionPolicy(true, true, true, true, true)
    private val boxes = listOf(OcrLineBox("LÁ", 40, 20, 140, 43), OcrLineBox("XANH", 40, 51, 145, 74),
        OcrLineBox("Trà sen", 41, 86, 151, 110))
    private val spatial = SemanticProductCandidate.SpatialInput(
        boxes.mapIndexed { index, box -> SemanticProductCandidate.SourceLine("L$index", box, index) },
        320, 240, "ROI_PIXELS"
    )

    private fun replay(title: String? = "Chuột", category: String? = "214", amount: Long? = null) =
        QaVisionResult(title, title, category, null, null, "HISTORICAL_RESPONSE_REPLAY", true,
            amount, null, null, null, "qa-draft")

    @Test fun validHistoricalProductSkipsOcr() = runBlocking {
        val result = QaHybridVisionCoordinator({ QaVisionOutcome.Available(replay()) }, { error("unexpected OCR") })
            .recognize("approved-digest", policy)
        assertEquals(QaRecognitionSource.GEMINI, result.source)
        assertEquals(QaVisionExecution.HISTORICAL_REPLAY, result.execution)
        assertNull(result.providerDraft?.amount)
        assertTrue(result.providerDraft?.needsUserReview == true)
    }

    @Test fun unavailableUsesP3Once() = localAfter(503, QaVisionFailure.PROVIDER_UNAVAILABLE)
    @Test fun rateLimitedUsesP3Once() = localAfter(429, QaVisionFailure.RATE_LIMITED)

    private fun localAfter(status: Int, reason: QaVisionFailure) = runBlocking {
        var fixtureCalls = 0
        var ocrCalls = 0
        val result = QaHybridVisionCoordinator({ fixtureCalls++; QaVisionOutcome.Failed(qaVisionHttpFailure(status)) },
            { ocrCalls++; spatial }).recognize("fixture", policy)
        assertEquals(1, fixtureCalls)
        assertEquals(1, ocrCalls)
        assertEquals(reason, result.providerFailure)
        assertEquals(QaRecognitionSource.LOCAL_P3, result.source)
        assertEquals(QaVisionExecution.ON_DEVICE, result.execution)
        assertEquals("Trà sen", result.localTitle)
        assertEquals("LÁ XANH", result.localBrand)
        assertNull(result.providerDraft)
    }

    @Test fun timeoutWithNoEvidencePreservesManualImage() = runBlocking {
        val result = QaHybridVisionCoordinator({ QaVisionOutcome.Failed(QaVisionFailure.TRANSPORT_TIMEOUT) }, { null })
            .recognize("fixture", policy)
        assertEquals(QaVisionFailure.TRANSPORT_TIMEOUT, result.providerFailure)
        assertEquals(QaRecognitionSource.MANUAL, result.source)
        assertTrue(result.retainImage)
    }

    @Test fun invalidJsonAndUnsafeDraftAbstain() = runBlocking {
        for (outcome in listOf(QaVisionOutcome.InvalidResponse, QaVisionOutcome.Available(replay(amount = 99)))) {
            val result = QaHybridVisionCoordinator({ outcome }, { null }).recognize("fixture", policy)
            assertEquals(QaVisionFailure.INVALID_PROVIDER_RESPONSE, result.providerFailure)
            assertEquals(QaRecognitionSource.MANUAL, result.source)
            assertNull(result.providerDraft)
        }
    }

    @Test fun unknownIsNotATransportFailure() = runBlocking {
        val unknown = replay(title = null, category = null)
        val result = QaHybridVisionCoordinator({ QaVisionOutcome.Available(unknown) }, { null })
            .recognize("fixture", policy)
        assertEquals(QaVisionFailure.UNKNOWN_PRODUCT, result.providerFailure)
        assertEquals(QaRecognitionSource.MANUAL, result.source)
    }

    @Test fun disabledProviderAndConsentDeniedNeverInvokeFixture() = runBlocking {
        val coordinator = QaHybridVisionCoordinator({ error("fixture called despite gate") }, { spatial })
        val disabled = coordinator.recognize("fixture", policy.copy(providerEnabled = false))
        val denied = coordinator.recognize("fixture", policy.copy(cloudConsentGranted = false))
        assertEquals(QaVisionFailure.PROVIDER_DISABLED, disabled.providerFailure)
        assertEquals(QaVisionFailure.CONSENT_REQUIRED, denied.providerFailure)
        assertEquals(QaRecognitionSource.LOCAL_P3, denied.source)
    }

    @Test fun policyCanPreventLocalProcessingAndImageRetention() = runBlocking {
        val coordinator = QaHybridVisionCoordinator({ error("fixture called despite privacy") }, { error("OCR called despite privacy") })
        val result = coordinator.recognize("fixture", policy.copy(cloudPrivacyAllowed = false,
            localProcessingAllowed = false, retainImage = false))
        assertEquals(QaVisionFailure.PRIVACY_BLOCKED, result.providerFailure)
        assertEquals(QaRecognitionSource.MANUAL, result.source)
        assertFalse(result.retainImage)
    }

    @Test fun failedOcrDoesNotProduceAProduct() = runBlocking {
        val result = QaHybridVisionCoordinator({ QaVisionOutcome.Offline }, { throw java.io.IOException() })
            .recognize("fixture", policy)
        assertEquals(QaVisionFailure.NETWORK_UNAVAILABLE, result.providerFailure)
        assertEquals(QaVisionFailure.LOCAL_OCR_FAILURE, result.localFailure)
        assertEquals(QaRecognitionSource.MANUAL, result.source)
    }

    @Test fun editedReviewUsesOnlyActiveAccountCategoryAndExplicitAmount() {
        val account = QaVisionAccount("USD", "America/Los_Angeles", "2026-12-17", listOf(
            QaExpenseCategory(310, "Đồ uống", "EXPENSE", "USER", true, false),
            QaExpenseCategory(214, "Archived", "EXPENSE", "USER", true, true)
        ), mapOf("drinks" to 310, "electronics" to 214))
        assertNull(account.categoryFor("electronics"))
        assertNull(account.categoryFor("ambiguous"))
        assertNull(qaExpenseReview("Trà sen", 310, "", account))
        assertNull(qaExpenseReview("Trà sen", 214, "2.50", account))
        val review = checkNotNull(qaExpenseReview("Trà đã sửa", 310, "2.50", account))
        assertEquals("USD", review.currency)
        assertEquals("2026-12-17", review.recordingDate)
        assertEquals("Trà đã sửa", review.title)
    }

    @Test fun cancelledProviderCannotStartFallback() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val coordinator = QaHybridVisionCoordinator({ entered.complete(Unit); release.await(); QaVisionOutcome.Offline },
            { error("OCR called after cancellation") })
        val attempt = async { coordinator.recognize("fixture", policy) }
        entered.await()
        attempt.cancel()
        release.complete(Unit)
        try {
            attempt.await()
            fail("Cancelled response escaped")
        } catch (_: CancellationException) {
            assertTrue(attempt.isCancelled)
        }
    }

    @Test fun authAndUnexpectedStatusAreDistinguished() {
        assertEquals(QaVisionFailure.AUTH_OR_CONFIGURATION_ERROR, qaVisionHttpFailure(401))
        assertEquals(QaVisionFailure.AUTH_OR_CONFIGURATION_ERROR, qaVisionHttpFailure(403))
        assertEquals(QaVisionFailure.PROVIDER_UNAVAILABLE, qaVisionHttpFailure(504))
        assertEquals(QaVisionFailure.INVALID_PROVIDER_RESPONSE, qaVisionHttpFailure(400))
    }
}
