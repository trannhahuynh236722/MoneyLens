package com.moneylens.app.smartsnap

import com.moneylens.app.data.smartsnap.GeminiStructuredOutputDto
import com.moneylens.app.data.smartsnap.AnalysisSource
import com.moneylens.app.data.smartsnap.AnalysisStatus
import com.moneylens.app.data.smartsnap.BuddyState
import com.moneylens.app.data.smartsnap.CategoryCandidate
import com.moneylens.app.data.smartsnap.CloudEligibilityDecision
import com.moneylens.app.data.smartsnap.CloudPrivacyTextSanitizer
import com.moneylens.app.data.smartsnap.ImmutableCropCacheKey
import com.moneylens.app.data.smartsnap.NormalizedProductRoi
import com.moneylens.app.data.smartsnap.ProductFocusState
import com.moneylens.app.data.smartsnap.ProductRoiEvidence
import com.moneylens.app.data.smartsnap.SmartResultFusion
import com.moneylens.app.data.smartsnap.SmartSnapAutoCrop
import com.moneylens.app.data.smartsnap.SmartSnapCloudConsentState
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.data.smartsnap.SmartSnapSourceType
import com.moneylens.app.data.smartsnap.SnapDraftResult
import com.moneylens.app.data.smartsnap.hasSelectedCloudProduct
import com.moneylens.app.data.smartsnap.shouldAutoAnalyzeProductCore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Vision07AutoCropAndCacheTest {

    private fun baseDraft(focus: ProductRoiEvidence? = null) = SnapDraftResult(
        draftUuid = "draft-v07-1",
        accountKey = "101",
        scanType = SmartSnapScanType.PRODUCT,
        resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
        analysisSource = AnalysisSource.QUICK_SCAN,
        analysisStatus = AnalysisStatus.PARTIAL,
        buddyState = BuddyState.IMAGE_SELECTED,
        originalImagePath = "/data/user/0/com.moneylens.app/files/cocoon.jpg",
        transactionDateIso = "2026-12-19T14:00:00",
        recognitionAttemptId = "attempt-v07-1",
        productFocus = focus
    )

    @Test
    fun `auto crop supplies deterministic ROI when manual ROI is omitted and allows manual override`() {
        val autoFocus = SmartSnapAutoCrop.buildProductFocus(
            requestedRoi = null,
            existingFocus = null,
            rotationDegrees = 0f
        )
        assertEquals(SmartSnapAutoCrop.DEFAULT_AUTO_ROI, autoFocus.roi)
        assertEquals(ProductFocusState.USER_SELECTED, autoFocus.state)
        assertEquals("AUTO_CROP_V1", autoFocus.detectorVersion)
        assertTrue(baseDraft(autoFocus).hasSelectedCloudProduct())

        val manualRoi = NormalizedProductRoi(0.2f, 0.1f, 0.8f, 0.9f)
        val manualFocus = SmartSnapAutoCrop.buildProductFocus(
            requestedRoi = manualRoi,
            existingFocus = autoFocus,
            rotationDegrees = 90f
        )
        assertEquals(manualRoi, manualFocus.roi)
        assertEquals(90f, manualFocus.rotationDegrees)
    }

    @Test
    fun `immutable crop cache key stays identical across repeated checks and invalidates on ROI or rotation change`() {
        val focus1 = SmartSnapAutoCrop.buildProductFocus(null, null, 0f)
        val draft1 = baseDraft(focus1)
        val key1 = ImmutableCropCacheKey.from(draft1, focus1)
        val key1Repeat = ImmutableCropCacheKey.from(draft1, focus1)
        assertEquals(key1, key1Repeat)

        val focusRotated = SmartSnapAutoCrop.buildProductFocus(null, focus1, 90f)
        val keyRotated = ImmutableCropCacheKey.from(draft1, focusRotated)
        assertNotEquals(key1, keyRotated)

        val focusManual = SmartSnapAutoCrop.buildProductFocus(
            NormalizedProductRoi(0.15f, 0.15f, 0.85f, 0.85f),
            focus1,
            0f
        )
        val keyManual = ImmutableCropCacheKey.from(draft1, focusManual)
        assertNotEquals(key1, keyManual)
    }

    @Test
    fun `auto analyze gating requires authorized backend, valid consent, privacy pass, and single attempt`() {
        val focus = SmartSnapAutoCrop.buildProductFocus(null, null, 0f)
        val draft = baseDraft(focus)
        val validConsent = SmartSnapCloudConsentState(
            consentOptIn = true,
            consentAge18 = true,
            consentCropSafe = true,
            consentRegion = true,
            privacyNoticeVersion = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION
        )

        assertTrue(
            shouldAutoAnalyzeProductCore(
                scanType = SmartSnapScanType.PRODUCT,
                backendCloudAuthorized = true,
                isOnline = true,
                isProcessing = false,
                isPreparingCloudCrop = false,
                isRunningCloudAnalysis = false,
                draft = draft,
                locallyComplete = false,
                eligibility = CloudEligibilityDecision.RECOMMENDED_INCOMPLETE,
                privacyTextAllowed = true,
                cachedLoginId = "101",
                cachedFocus = focus,
                cachedPrivacyAllowed = true,
                currentLoginId = "101",
                consentState = validConsent,
                alreadyAttemptedForPayload = false
            )
        )

        // Blocked when backend is DISABLED
        assertFalse(
            shouldAutoAnalyzeProductCore(
                scanType = SmartSnapScanType.PRODUCT,
                backendCloudAuthorized = false,
                isOnline = true,
                isProcessing = false,
                isPreparingCloudCrop = false,
                isRunningCloudAnalysis = false,
                draft = draft,
                locallyComplete = false,
                eligibility = CloudEligibilityDecision.RECOMMENDED_INCOMPLETE,
                privacyTextAllowed = true,
                cachedLoginId = "101",
                cachedFocus = focus,
                cachedPrivacyAllowed = true,
                currentLoginId = "101",
                consentState = validConsent,
                alreadyAttemptedForPayload = false
            )
        )

        // Blocked when consent is incomplete
        assertFalse(
            shouldAutoAnalyzeProductCore(
                scanType = SmartSnapScanType.PRODUCT,
                backendCloudAuthorized = true,
                isOnline = true,
                isProcessing = false,
                isPreparingCloudCrop = false,
                isRunningCloudAnalysis = false,
                draft = draft,
                locallyComplete = false,
                eligibility = CloudEligibilityDecision.RECOMMENDED_INCOMPLETE,
                privacyTextAllowed = true,
                cachedLoginId = "101",
                cachedFocus = focus,
                cachedPrivacyAllowed = true,
                currentLoginId = "101",
                consentState = validConsent.copy(consentRegion = false),
                alreadyAttemptedForPayload = false
            )
        )

        // Blocked after single attempt (no auto-retry)
        assertFalse(
            shouldAutoAnalyzeProductCore(
                scanType = SmartSnapScanType.PRODUCT,
                backendCloudAuthorized = true,
                isOnline = true,
                isProcessing = false,
                isPreparingCloudCrop = false,
                isRunningCloudAnalysis = false,
                draft = draft,
                locallyComplete = false,
                eligibility = CloudEligibilityDecision.RECOMMENDED_INCOMPLETE,
                privacyTextAllowed = true,
                cachedLoginId = "101",
                cachedFocus = focus,
                cachedPrivacyAllowed = true,
                currentLoginId = "101",
                consentState = validConsent,
                alreadyAttemptedForPayload = true
            )
        )
    }

    @Test
    fun `gemini fusion auto fills supported title and category while keeping price blank without evidence`() = runBlocking {
        val focus = SmartSnapAutoCrop.buildProductFocus(null, null, 0f)
        val draft = baseDraft(focus)
        val categories = listOf(
            CategoryCandidate(categoryId = 12L, name = "Mua sắm"),
            CategoryCandidate(categoryId = 1L, name = "Ăn uống")
        )
        val geminiDto = GeminiStructuredOutputDto(
            productName = "Nước tẩy trang Cocoon Bí Đao",
            brand = "Cocoon",
            productCategoryHint = "Mỹ phẩm",
            visiblePriceEvidence = null
        )

        val fused = SmartResultFusion.fuseWithGemini(
            existingDraft = draft,
            gemini = geminiDto,
            availableCategories = categories,
            providerType = "GEMINI"
        )

        assertEquals("Nước tẩy trang Cocoon Bí Đao", fused.productName)
        assertEquals("Mua sắm", fused.categoryName)
        assertEquals(12L, fused.categoryId)
        assertNull(fused.suggestedAmount)
    }
}
