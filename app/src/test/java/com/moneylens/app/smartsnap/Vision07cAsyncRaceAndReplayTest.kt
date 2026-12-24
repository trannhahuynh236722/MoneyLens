package com.moneylens.app.smartsnap

import com.moneylens.app.data.remote.smartsnap.HybridAnalyzeResponseDto
import com.moneylens.app.data.smartsnap.AnalysisSource
import com.moneylens.app.data.smartsnap.AnalysisStatus
import com.moneylens.app.data.smartsnap.BuddyState
import com.moneylens.app.data.smartsnap.buddyStateForCloud
import com.moneylens.app.data.smartsnap.CategoryCandidate
import com.moneylens.app.data.smartsnap.CloudAnalysisPhase
import com.moneylens.app.data.smartsnap.DraftConfirmationState
import com.moneylens.app.data.smartsnap.FieldProvenance
import com.moneylens.app.data.smartsnap.GeminiStructuredOutputDto
import com.moneylens.app.data.smartsnap.HybridCloudOutcome
import com.moneylens.app.data.smartsnap.HybridRecognitionState
import com.moneylens.app.data.smartsnap.SmartSnapAutoCrop
import com.moneylens.app.data.smartsnap.SmartSnapCloudAnalysisCoordinator
import com.moneylens.app.data.smartsnap.SmartSnapEditableField
import com.moneylens.app.data.smartsnap.SmartSnapScanType
import com.moneylens.app.data.smartsnap.SmartSnapSessionDraftCache
import com.moneylens.app.data.smartsnap.SmartSnapSourceType
import com.moneylens.app.data.smartsnap.SnapDraftResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Vision07cAsyncRaceAndReplayTest {

    @Test
    fun `cloud Buddy states distinguish pending success unavailable and unknown`() {
        val local = BuddyState.PRODUCT_NOT_IDENTIFIED
        assertEquals("Đang phân tích", buddyStateForCloud(CloudAnalysisPhase.ANALYZING, false, local).titleVi)
        assertEquals("Nhận diện thành công", buddyStateForCloud(CloudAnalysisPhase.SUCCEEDED, true, local).titleVi)
        assertEquals("AI tạm thời không khả dụng", buddyStateForCloud(CloudAnalysisPhase.FAILED_FALLBACK, false, local).titleVi)
        assertEquals("Chưa nhận diện được sản phẩm", buddyStateForCloud(CloudAnalysisPhase.SUCCEEDED, false, local).titleVi)
    }

    @Test
    fun `replay preserves edited title category and amount and cannot dispatch twice`() {
        val draft = cocooPartialDraft("draft-edits")
        val deferred = CompletableDeferred<HybridCloudOutcome>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var calls = 0
        fun start() = SmartSnapCloudAnalysisCoordinator.startAnalysisWithRunner(
            draftSnapshot = draft, cropSha256 = "fixture", availableCategories = listOf(CategoryCandidate(11L, "Mua sắm")),
            runnerScope = scope
        ) { calls++; deferred.await() }
        start()
        SmartSnapSessionDraftCache.put(draft.copy(
            extractedTitle = "Tên tự nhập", categoryId = 12L, categoryName = "Danh mục tự chọn",
            suggestedAmount = 145000L,
            userEditedFields = setOf(SmartSnapEditableField.TITLE, SmartSnapEditableField.CATEGORY, SmartSnapEditableField.AMOUNT)
        ))
        deferred.complete(cocoonReplaySuccess())
        start()
        val result = SmartSnapSessionDraftCache.get("user_101", "draft-edits")!!
        assertEquals(1, calls)
        assertEquals("Tên tự nhập", result.extractedTitle)
        assertEquals(12L, result.categoryId)
        assertEquals(145000L, result.suggestedAmount)
    }

    @After
    fun tearDown() {
        SmartSnapCloudAnalysisCoordinator.clearForTest()
        SmartSnapSessionDraftCache.clearAll()
    }

    private fun cocooPartialDraft(draftUuid: String = "draft-v07c-1") = SnapDraftResult(
        draftUuid = draftUuid,
        accountKey = "user_101",
        scanType = SmartSnapScanType.PRODUCT,
        resolvedSourceType = SmartSnapSourceType.PRODUCT_SCAN,
        analysisSource = AnalysisSource.QUICK_SCAN,
        analysisStatus = AnalysisStatus.PARTIAL,
        buddyState = BuddyState.NEEDS_USER_REVIEW,
        originalImagePath = "/data/user/0/com.moneylens.app/files/cocoon.jpg",
        extractedTitle = "Nuớc tấy trang",
        productName = "Nuớc tấy trang",
        hybridState = HybridRecognitionState.PARTIALLY_IDENTIFIED,
        transactionDateIso = "2026-12-19T19:59:11",
        recognitionAttemptId = "attempt-v07c-1",
        productFocus = SmartSnapAutoCrop.buildProductFocus(null, null, 0f)
    )

    // Labeled offline fixture matching the validated Cocoon response schema (no raw body persisted on disk).
    private fun cocoonReplaySuccess(): HybridCloudOutcome.Success {
        val output = GeminiStructuredOutputDto(
            productName = "Nước tẩy trang sen Hậu Giang Cocoon",
            brand = "Cocoon",
            variant = "Sen Hậu Giang",
            observedText = listOf(
                "the cocoon",
                "ORIGINAL VIETNAM",
                "Nước tẩy trang",
                "sen Hậu Giang",
                "Hau Giang lotus",
                "soothing micellar water"
            ),
            productCategoryHint = "Mỹ phẩm",
            visiblePriceEvidence = null
        )
        return HybridCloudOutcome.Success(
            response = HybridAnalyzeResponseDto(
                requestId = 1001L,
                replayed = false,
                analysisMode = "DEEP_PRODUCT_CROP",
                requestStatus = "SUCCEEDED",
                providerType = "GEMINI",
                modelName = "gemini-3.5-flash-lite",
                structuredOutput = output,
                creditsRemaining = 9,
                projectRpdRemaining = 0
            ),
            output = output
        )
    }

    @Test
    fun `in-flight Gemini analysis survives navigation and auto-fills title brand category without inventing price`() = runBlocking {
        val draft = cocooPartialDraft("draft-nav-1")
        val categories = listOf(
            CategoryCandidate(categoryId = 11L, name = "Mua sắm"),
            CategoryCandidate(categoryId = 10L, name = "Ăn uống")
        )
        val deferred = CompletableDeferred<HybridCloudOutcome>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var dispatchCount = 0

        SmartSnapCloudAnalysisCoordinator.startAnalysisWithRunner(
            draftSnapshot = draft,
            cropSha256 = "35ba81f8fc97bf5e33cb612cc8c2e017966e63319b31e04d58cab02f2b7bae90",
            availableCategories = categories,
            runnerScope = scope
        ) {
            dispatchCount++
            deferred.await()
        }

        // Duplicate start while ANALYZING must not dispatch again
        SmartSnapCloudAnalysisCoordinator.startAnalysisWithRunner(
            draftSnapshot = draft,
            cropSha256 = "35ba81f8fc97bf5e33cb612cc8c2e017966e63319b31e04d58cab02f2b7bae90",
            availableCategories = categories,
            runnerScope = scope
        ) {
            dispatchCount++
            deferred.await()
        }

        assertEquals(1, dispatchCount)
        assertEquals(
            CloudAnalysisPhase.ANALYZING,
            SmartSnapCloudAnalysisCoordinator.current("user_101", "draft-nav-1")?.phase
        )

        // User already entered amount while AI was analyzing
        SmartSnapSessionDraftCache.put(
            draft.copy(
                suggestedAmount = 145_000L,
                userEditedFields = setOf(SmartSnapEditableField.AMOUNT)
            )
        )

        deferred.complete(cocoonReplaySuccess())

        val job = SmartSnapCloudAnalysisCoordinator.current("user_101", "draft-nav-1")
        assertEquals(CloudAnalysisPhase.SUCCEEDED, job?.phase)

        val fused = SmartSnapSessionDraftCache.get("user_101", "draft-nav-1")
        assertEquals("Nước tẩy trang sen Hậu Giang Cocoon", fused?.productName)
        assertEquals("Nước tẩy trang sen Hậu Giang Cocoon", fused?.extractedTitle)
        assertEquals("Cocoon", fused?.productBrand)
        assertEquals("Mua sắm", fused?.categoryName)
        assertEquals(11L, fused?.categoryId)
        assertEquals(FieldProvenance.GEMINI_ASSIST, fused?.fieldProvenance?.get(SmartSnapEditableField.TITLE))
        assertEquals(145_000L, fused?.suggestedAmount)
    }

    @Test
    fun `explicit skip and user-edited title prevent late Gemini response from overwriting user input`() = runBlocking {
        val draft = cocooPartialDraft("draft-skip-1")
        val categories = listOf(CategoryCandidate(categoryId = 11L, name = "Mua sắm"))
        val deferred = CompletableDeferred<HybridCloudOutcome>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        SmartSnapCloudAnalysisCoordinator.startAnalysisWithRunner(
            draftSnapshot = draft,
            cropSha256 = "35ba81f8fc97bf5e33cb612cc8c2e017966e63319b31e04d58cab02f2b7bae90",
            availableCategories = categories,
            runnerScope = scope
        ) {
            deferred.await()
        }

        // User edits title & explicitly skips AI analysis before late response arrives
        SmartSnapSessionDraftCache.put(
            draft.copy(
                extractedTitle = "Nước tẩy trang tự nhập",
                userEditedFields = setOf(SmartSnapEditableField.TITLE)
            )
        )
        SmartSnapCloudAnalysisCoordinator.skipAnalysis("user_101", "draft-skip-1")

        deferred.complete(cocoonReplaySuccess())

        assertEquals(
            CloudAnalysisPhase.SKIPPED,
            SmartSnapCloudAnalysisCoordinator.current("user_101", "draft-skip-1")?.phase
        )
        val preserved = SmartSnapSessionDraftCache.get("user_101", "draft-skip-1")
        assertEquals("Nước tẩy trang tự nhập", preserved?.extractedTitle)
        assertNull(preserved?.categoryId)
    }

    @Test
    fun `locked confirmed draft ignores late Gemini response`() = runBlocking {
        val draft = cocooPartialDraft("draft-locked-1")
        val deferred = CompletableDeferred<HybridCloudOutcome>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

        SmartSnapCloudAnalysisCoordinator.startAnalysisWithRunner(
            draftSnapshot = draft,
            cropSha256 = "35ba81f8fc97bf5e33cb612cc8c2e017966e63319b31e04d58cab02f2b7bae90",
            availableCategories = listOf(CategoryCandidate(11L, "Mua sắm")),
            runnerScope = scope
        ) {
            deferred.await()
        }

        SmartSnapSessionDraftCache.put(
            draft.copy(
                extractedTitle = "Đã xác nhận lưu",
                confirmationState = DraftConfirmationState.CONFIRMED
            )
        )

        deferred.complete(cocoonReplaySuccess())

        val preserved = SmartSnapSessionDraftCache.get("user_101", "draft-locked-1")
        assertEquals("Đã xác nhận lưu", preserved?.extractedTitle)
        assertEquals(DraftConfirmationState.CONFIRMED, preserved?.confirmationState)
    }
}
