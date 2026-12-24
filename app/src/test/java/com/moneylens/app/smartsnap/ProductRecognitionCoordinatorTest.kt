package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ProductRecognitionCoordinatorTest {
    private fun draft() = SnapDraftResult(
        "draft", "user_1", SmartSnapScanType.PRODUCT, SmartSnapSourceType.PRODUCT_SCAN,
        AnalysisSource.QUICK_SCAN, AnalysisStatus.PENDING, BuddyState.ANALYZING,
        "/private/selected.jpg", transactionDateIso = "2026-12-18T12:00:00", recognitionAttemptId = "attempt"
    )
    private fun evidence() = SemanticProductCandidate.SpatialInput(
        listOf(SemanticProductCandidate.SourceLine("L0", OcrLineBox("Trà sen", 20, 20, 300, 80), 0)),
        600, 600, "ROI_PIXELS"
    )

    @Test fun disabledProviderNeverCallsTransport() = runBlocking {
        var dispatches = 0
        val result = ProductRecognitionCoordinator({ evidence() }, {
            dispatches++
            error("must remain disabled")
        }).recognize(draft())
        assertEquals(0, dispatches)
        assertEquals("Trà sen", result.productName)
        assertNull(result.suggestedAmount)
        assertNull(result.categoryId)
        assertNull(result.merchantName)
        assertEquals("/private/selected.jpg", result.originalImagePath)
    }

    @Test fun missingEvidenceCannotInventIdentityOrPrice() = runBlocking {
        val result = ProductRecognitionCoordinator({ null }).recognize(draft())
        assertNull(result.productName)
        assertNull(result.productBrand)
        assertNull(result.categoryName)
        assertNull(result.suggestedAmount)
        assertEquals(AnalysisSource.MANUAL_ONLY, result.analysisSource)
    }

    @Test fun simulatedUnavailableResponsesFallBackOnce() = runBlocking {
        for (reason in listOf("503", "429", "TIMEOUT", "UNKNOWN")) {
            var calls = 0
            val result = ProductRecognitionCoordinator({ evidence() }, {
                calls++
                ProductProviderReply.Unavailable(reason)
            }).recognize(draft(), ProductProviderPolicy(true, true, true, true))
            assertEquals(1, calls)
            assertEquals("Trà sen", result.productName)
            assertNull(result.suggestedAmount)
        }
    }

    @Test fun everyConsentPrivacyAndQuotaGateMustPass() = runBlocking {
        for (policy in listOf(
            ProductProviderPolicy(false, true, true, true),
            ProductProviderPolicy(true, false, true, true),
            ProductProviderPolicy(true, true, false, true),
            ProductProviderPolicy(true, true, true, false)
        )) {
            ProductRecognitionCoordinator({ null }, { error("gate bypass") }).recognize(draft(), policy)
        }
    }

    @Test fun staleProviderResponseCannotReplaceSelectedImageOrAccount() = runBlocking {
        val stale = draft().copy(accountKey = "user_2", productName = "stale",
            analysisSource = AnalysisSource.HYBRID_GEMINI_ASSIST)
        val result = ProductRecognitionCoordinator({ evidence() }, {
            ProductProviderReply.Suggestion(stale)
        }).recognize(draft(), ProductProviderPolicy(true, true, true, true))
        assertEquals("user_1", result.accountKey)
        assertEquals("Trà sen", result.productName)
    }

    @Test fun cancellationDoesNotBecomeManualResult() = runBlocking {
        try {
            ProductRecognitionCoordinator({ throw CancellationException() }).recognize(draft())
            fail("cancelled attempt must not publish")
        } catch (_: CancellationException) { }
    }
}
