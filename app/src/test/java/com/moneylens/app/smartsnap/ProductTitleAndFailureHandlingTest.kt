package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.AnalysisSource
import com.moneylens.app.data.smartsnap.AnalysisStatus
import com.moneylens.app.data.smartsnap.BuddyState
import com.moneylens.app.data.smartsnap.HybridRecognitionState
import com.moneylens.app.data.smartsnap.OcrLineBox
import com.moneylens.app.data.smartsnap.ProductProviderPolicy
import com.moneylens.app.data.smartsnap.ProductProviderReply
import com.moneylens.app.data.smartsnap.ProductRecognitionCoordinator
import com.moneylens.app.data.smartsnap.SemanticProductCandidate
import com.moneylens.app.data.smartsnap.SmartSnapEditableField
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.data.smartsnap.SmartSnapSessionDraftCache
import com.moneylens.app.data.smartsnap.SmartSnapSourceType
import com.moneylens.app.data.smartsnap.SnapDraftResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ProductTitleAndFailureHandlingTest {

    @After
    fun tearDown() {
        SmartSnapSessionDraftCache.clearAll()
    }

    private fun baseProductDraft(attemptId: String = "attempt-1") = SnapDraftResult(
        draftUuid = "draft-title-1",
        accountKey = "101",
        scanType = SmartSnapScanType.PRODUCT,
        resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
        analysisSource = AnalysisSource.QUICK_SCAN,
        analysisStatus = AnalysisStatus.PARTIAL,
        buddyState = BuddyState.IMAGE_SELECTED,
        originalImagePath = "/data/user/0/com.moneylens.app/files/product.jpg",
        transactionDateIso = "2026-12-18T16:00:00",
        recognitionAttemptId = attemptId
    )

    @Test
    fun `user edited Vietnamese product title is preserved in session cache`() {
        val edited = baseProductDraft().copy(
            extractedTitle = "Nước tẩy trang Cocoon",
            productName = "Nước tẩy trang Cocoon",
            merchantName = null,
            suggestedAmount = 25000L,
            userEditedFields = setOf(SmartSnapEditableField.TITLE, SmartSnapEditableField.AMOUNT)
        )
        SmartSnapSessionDraftCache.put(edited)

        val restored = SmartSnapSessionDraftCache.get("101", "draft-title-1")
        assertNotNull(restored)
        assertEquals("Nước tẩy trang Cocoon", restored?.extractedTitle)
        assertEquals("Nước tẩy trang Cocoon", restored?.productName)
        assertEquals(25000L, restored?.suggestedAmount)
        assertEquals(SmartSnapSourceType.PRODUCT_SCAN, restored?.resolvedSourceType)
    }

    @Test
    fun `provider unavailability is never classified as confirmed unknown product and never auto-retries`() = runBlocking {
        var calls = 0
        val coordinator = ProductRecognitionCoordinator(
            localEvidence = { null },
            provider = {
                calls += 1
                ProductProviderReply.Unavailable("HTTP_429")
            }
        )
        val policy = ProductProviderPolicy(
            deploymentAuthorized = true,
            consentGranted = true,
            privacyAllowed = true,
            quotaAllowed = true
        )

        val result = coordinator.recognize(baseProductDraft(), policy)
        assertEquals(1, calls)
        assertEquals(BuddyState.CLOUD_AI_UNAVAILABLE, result.buddyState)
        assertEquals(HybridRecognitionState.CLOUD_UNAVAILABLE, result.hybridState)
        assertEquals(AnalysisStatus.NOT_IDENTIFIED, result.analysisStatus)
        assertEquals(baseProductDraft().originalImagePath, result.originalImagePath)
    }

    @Test
    fun `provider unavailability with local ocr uses LOCAL_FALLBACK state`() = runBlocking {
        val spatial = SemanticProductCandidate.SpatialInput(
            lines = listOf(
                SemanticProductCandidate.SourceLine(
                    id = "l1",
                    box = OcrLineBox("Vinamilk", 20, 40, 140, 65),
                    readingOrder = 0
                ),
                SemanticProductCandidate.SourceLine(
                    id = "l2",
                    box = OcrLineBox("Sữa tươi tiệt trùng", 20, 75, 190, 100),
                    readingOrder = 1
                ),
                SemanticProductCandidate.SourceLine(
                    id = "l3",
                    box = OcrLineBox("180 ml", 20, 110, 100, 135),
                    readingOrder = 2
                )
            ),
            width = 220,
            height = 220,
            frame = "ROI_PIXELS"
        )
        val coordinator = ProductRecognitionCoordinator(
            localEvidence = { spatial },
            provider = { ProductProviderReply.Unavailable("HTTP_503") }
        )
        val policy = ProductProviderPolicy(
            deploymentAuthorized = true,
            consentGranted = true,
            privacyAllowed = true,
            quotaAllowed = true
        )

        val result = coordinator.recognize(baseProductDraft(), policy)
        assertEquals(BuddyState.LOCAL_FALLBACK, result.buddyState)
        assertEquals(HybridRecognitionState.PARTIALLY_IDENTIFIED, result.hybridState)
        assertEquals(AnalysisSource.QUICK_SCAN, result.analysisSource)
    }

    @Test
    fun `stale provider response from previous attempt is rejected`() = runBlocking {
        val stale = baseProductDraft(attemptId = "old-attempt").copy(
            analysisSource = AnalysisSource.HYBRID_GEMINI_ASSIST,
            productName = "Wrong Old Product"
        )
        val coordinator = ProductRecognitionCoordinator(
            localEvidence = { null },
            provider = { ProductProviderReply.Suggestion(stale) }
        )
        val policy = ProductProviderPolicy(
            deploymentAuthorized = true,
            consentGranted = true,
            privacyAllowed = true,
            quotaAllowed = true
        )

        val result = coordinator.recognize(baseProductDraft(attemptId = "new-attempt"), policy)
        assertEquals(BuddyState.CLOUD_AI_UNAVAILABLE, result.buddyState)
        assertEquals(null, result.productName)
    }

    @Test
    fun `cancellation exception is propagated rather than swallowed`() = runBlocking {
        val coordinator = ProductRecognitionCoordinator(
            localEvidence = { null },
            provider = { throw CancellationException("User cancelled") }
        )
        val policy = ProductProviderPolicy(
            deploymentAuthorized = true,
            consentGranted = true,
            privacyAllowed = true,
            quotaAllowed = true
        )

        try {
            coordinator.recognize(baseProductDraft(), policy)
            fail("Expected CancellationException")
        } catch (_: CancellationException) {
            // Expected
        }
    }

    @Test
    fun `all required buddy states exist`() {
        val names = BuddyState.entries.map { it.name }.toSet()
        assertTrue(names.containsAll(setOf(
            "IMAGE_SELECTED",
            "ANALYZING",
            "RECOGNIZED_SUCCESS",
            "NEEDS_USER_REVIEW",
            "PRODUCT_NOT_IDENTIFIED",
            "CLOUD_AI_UNAVAILABLE",
            "LOCAL_FALLBACK",
            "MANUAL_ENTRY"
        )))
    }

    @Test
    fun `uri encode and decode preserves vietnamese unicode and reserved uri characters`() {
        val original = "Nước tẩy trang Cocoon 50% & 250ml?size=1+2#a/b"
        val encoded = java.net.URLEncoder.encode(original, "UTF-8")
        val decoded = java.net.URLDecoder.decode(encoded, "UTF-8")
        assertEquals(original, decoded)
    }

    @Test
    fun `cloud provider readiness supports DISABLED, FAKE_QA, and authorized GEMINI fail-closed`() {
        fun status(
            enabled: Boolean = true,
            ready: Boolean = true,
            type: String? = "GEMINI",
            killSwitch: Boolean = false,
            rpd: Int = 1,
            daily: Int = 1,
            credits: Int? = 1
        ) = com.moneylens.app.data.remote.smartsnap.HybridStatusResponseDto(
            hybridEnabled = enabled,
            providerReady = ready,
            providerType = type,
            modelName = "gemini-3.5-flash-lite",
            killSwitchActive = killSwitch,
            requiresConsentAndAge18 = true,
            maxImageBytes = 250_000,
            projectRpmLimit = 1,
            projectRpdLimit = 1,
            projectRpdRemaining = rpd,
            accountDailyRemaining = daily,
            creditsRemaining = credits,
            noticeVi = null
        )

        assertTrue(status(type = "GEMINI").isCloudProviderReady())
        assertTrue(status(type = "FAKE_QA").isCloudProviderReady())
        assertTrue(!status(type = "DISABLED").isCloudProviderReady())
        assertTrue(!status(enabled = false, type = "GEMINI").isCloudProviderReady())
        assertTrue(!status(ready = false, type = "GEMINI").isCloudProviderReady())
        assertTrue(!status(killSwitch = true, type = "GEMINI").isCloudProviderReady())
        assertTrue(!status(rpd = 0, type = "GEMINI").isCloudProviderReady())
        assertTrue(!status(daily = 0, type = "GEMINI").isCloudProviderReady())
        assertTrue(!status(credits = 0, type = "GEMINI").isCloudProviderReady())
    }
}
