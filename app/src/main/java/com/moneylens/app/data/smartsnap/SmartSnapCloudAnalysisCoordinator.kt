package com.moneylens.app.data.smartsnap

import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class CloudAnalysisPhase {
    IDLE,
    ANALYZING,
    SUCCEEDED,
    FAILED_FALLBACK,
    SKIPPED
}

data class CloudAnalysisJobState(
    val accountKey: String,
    val draftUuid: String,
    val recognitionAttemptId: String,
    val cropSha256: String,
    val phase: CloudAnalysisPhase,
    val providerType: String? = null,
    val modelName: String? = null,
    val statusMessageVi: String? = null,
    val buddyMessageVi: String? = null,
    val hasRecognizedProduct: Boolean = false,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

/** Cloud status takes precedence over local recognition while an attempt is active. */
fun buddyStateForCloud(phase: CloudAnalysisPhase?, hasRecognizedProduct: Boolean, local: BuddyState): BuddyState =
    when (phase) {
        CloudAnalysisPhase.ANALYZING -> BuddyState.ANALYZING
        CloudAnalysisPhase.SUCCEEDED -> if (hasRecognizedProduct) BuddyState.RECOGNIZED_SUCCESS else BuddyState.PRODUCT_NOT_IDENTIFIED
        CloudAnalysisPhase.FAILED_FALLBACK -> BuddyState.CLOUD_AI_UNAVAILABLE
        else -> local
    }

/**
 * Application-scoped coordinator for SmartSnap cloud product analysis so in-flight Gemini
 * requests survive navigation from ReceiptReviewScreen to AiConfirmationScreen, persist by
 * draft UUID, support explicit skip, and prevent stale responses from overwriting user edits.
 */
object SmartSnapCloudAnalysisCoordinator {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _jobs = MutableStateFlow<Map<String, CloudAnalysisJobState>>(emptyMap())
    val jobs: StateFlow<Map<String, CloudAnalysisJobState>> = _jobs.asStateFlow()

    internal fun jobKey(accountKey: String, draftUuid: String): String = "$accountKey::$draftUuid"

    fun observe(accountKey: String, draftUuid: String): Flow<CloudAnalysisJobState?> =
        _jobs.map { it[jobKey(accountKey, draftUuid)] }

    fun current(accountKey: String, draftUuid: String): CloudAnalysisJobState? =
        _jobs.value[jobKey(accountKey, draftUuid)]

    fun skipAnalysis(accountKey: String, draftUuid: String) {
        val key = jobKey(accountKey, draftUuid)
        _jobs.update { map ->
            val current = map[key] ?: return@update map
            map + (key to current.copy(
                phase = CloudAnalysisPhase.SKIPPED,
                statusMessageVi = "Đã bỏ qua phân tích AI Online; giữ thông tin bạn đang nhập.",
                updatedAtMillis = System.currentTimeMillis()
            ))
        }
    }

    internal fun clearForTest() {
        _jobs.value = emptyMap()
    }

    fun startAnalysis(
        draftSnapshot: SnapDraftResult,
        upload: PreparedCroppedUpload,
        consentState: SmartSnapCloudConsentState,
        availableCategories: List<CategoryCandidate>,
        matchedMemory: ProductMemoryEntry?,
        owner: AuthSessionSnapshot,
        hybridCloudRepo: HybridCloudAnalysisRepository,
        inboxStore: SnapInboxStore?,
        productMemory: ProductMemoryRepository? = null
    ) {
        startAnalysisWithRunner(
            draftSnapshot = draftSnapshot,
            cropSha256 = upload.cropSha256,
            availableCategories = availableCategories,
            matchedMemory = matchedMemory,
            productMemory = productMemory,
            owner = owner,
            inboxStore = inboxStore,
            sessionValidator = { owner.sameLogin(AuthSessionStore.snapshotOrNull()) }
        ) {
            hybridCloudRepo.analyzeCroppedProduct(
                croppedImageBase64 = upload.base64Jpeg,
                rawOcrHint = null,
                rawBarcodeHint = null,
                consent = CloudConsentAttestation(
                    cloudConsentAccepted = consentState.consentOptIn,
                    age18Confirmed = consentState.consentAge18,
                    cropPreviewConfirmed = consentState.consentCropSafe,
                    privacyNoticeAcknowledged = true,
                    regionNotEeaUkChConfirmed = consentState.consentRegion,
                    trainingConsentIncluded = false,
                    privacyNoticeVersion = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION,
                    cropSha256 = upload.cropSha256
                ),
                clientRequestId = draftSnapshot.draftUuid,
                idempotencyKey = cropAnalysisKey(
                    draftSnapshot.accountKey,
                    draftSnapshot.draftUuid,
                    upload.cropSha256
                )
            )
        }
    }

    internal fun startAnalysisWithRunner(
        draftSnapshot: SnapDraftResult,
        cropSha256: String,
        availableCategories: List<CategoryCandidate>,
        matchedMemory: ProductMemoryEntry? = null,
        productMemory: ProductMemoryRepository? = null,
        owner: AuthSessionSnapshot? = null,
        inboxStore: SnapInboxStore? = null,
        sessionValidator: () -> Boolean = { true },
        runnerScope: CoroutineScope = scope,
        analyzeBlock: suspend () -> HybridCloudOutcome
    ) {
        val key = jobKey(draftSnapshot.accountKey, draftSnapshot.draftUuid)
        val existing = _jobs.value[key]
        if (existing != null &&
            existing.recognitionAttemptId == draftSnapshot.recognitionAttemptId &&
            existing.cropSha256 == cropSha256 &&
            (existing.phase == CloudAnalysisPhase.ANALYZING || existing.phase == CloudAnalysisPhase.SUCCEEDED)
        ) {
            return
        }

        SmartSnapSessionDraftCache.put(draftSnapshot)
        _jobs.update {
            it + (key to CloudAnalysisJobState(
                accountKey = draftSnapshot.accountKey,
                draftUuid = draftSnapshot.draftUuid,
                recognitionAttemptId = draftSnapshot.recognitionAttemptId.orEmpty(),
                cropSha256 = cropSha256,
                phase = CloudAnalysisPhase.ANALYZING,
                statusMessageVi = "Đang hỏi Buddy AI Online…"
            ))
        }

        runnerScope.launch {
            runCatching {
                inboxStore?.saveOrUpdateDraft(
                    draftSnapshot.copy(confirmationState = DraftConfirmationState.SAVED_IN_INBOX)
                )
            }

            val outcome = runCatching { analyzeBlock() }.getOrElse {
                HybridCloudOutcome.FallbackToLocal(
                    code = "CLOUD_UNAVAILABLE",
                    reasonVi = "Không thể kết nối AI Online; tiếp tục dùng kết quả trên thiết bị."
                )
            }

            val jobAfterCall = _jobs.value[key]
            if (jobAfterCall == null ||
                jobAfterCall.phase == CloudAnalysisPhase.SKIPPED ||
                jobAfterCall.recognitionAttemptId != draftSnapshot.recognitionAttemptId ||
                !sessionValidator()
            ) {
                return@launch
            }

            val latestDraft = SmartSnapSessionDraftCache.get(draftSnapshot.accountKey, draftSnapshot.draftUuid)
                ?: runCatching { inboxStore?.getDraft(draftSnapshot.accountKey, draftSnapshot.draftUuid) }.getOrNull()
                ?: draftSnapshot

            if (latestDraft.recognitionAttemptId != draftSnapshot.recognitionAttemptId ||
                latestDraft.confirmationState.isLockedForPayloadEdits
            ) {
                return@launch
            }

            when (outcome) {
                is HybridCloudOutcome.Success -> {
                    val output = outcome.output
                    val memory = if (matchedMemory != null) matchedMemory else {
                        val size = listOfNotNull(output.packageSize, output.packageUnit).joinToString(" ")
                        (productMemory?.matchProduct(
                            draftSnapshot.accountKey, latestDraft.barcodeValue, output.productName,
                            output.brand, output.variant, size
                        ) as? ProductMemoryMatchOutcome.ExactMatch)?.entry
                    }
                    val safeMemory = memory?.takeIf {
                        SmartSnapEditableField.TITLE !in latestDraft.userEditedFields ||
                            ReceiptScanParser.normalizeAsciiUpper(latestDraft.extractedTitle.orEmpty().trim()) ==
                            ReceiptScanParser.normalizeAsciiUpper(it.productName.trim())
                    }
                    val fused = SmartResultFusion.fuseWithGemini(
                        existingDraft = latestDraft,
                        gemini = outcome.output.copy(visiblePriceEvidence = null),
                        availableCategories = availableCategories,
                        matchedMemory = safeMemory,
                        providerType = outcome.response.providerType
                    )
                    SmartSnapSessionDraftCache.put(fused)
                    runCatching { inboxStore?.saveOrUpdateDraft(fused) }

                    val isFakeQa = outcome.response.providerType == "FAKE_QA"
                    val buddyMsg = if (isFakeQa) {
                        "Dữ liệu mô phỏng đã trả về kết quả thử nghiệm. Hãy kiểm tra kỹ trước khi lưu!"
                    } else {
                        "Buddy AI Online (${outcome.response.modelName ?: "Gemini"}) đã nhận diện sản phẩm. Bạn kiểm tra và nhập số tiền để lưu nhé!"
                    }
                    val statusMsg = when {
                        fused.hybridState == HybridRecognitionState.AMBIGUOUS ->
                            "Kết quả khác thông tin trên thiết bị. Hãy kiểm tra các ứng viên."
                        outcome.output.productName.isNullOrBlank() ->
                            "AI Online chưa có đủ bằng chứng nhận diện."
                        else -> "Đã nhận đề xuất từ AI Online. Hãy nhập số tiền và kiểm tra trước khi lưu."
                    }
                    _jobs.update {
                        it + (key to jobAfterCall.copy(
                            phase = CloudAnalysisPhase.SUCCEEDED,
                            providerType = outcome.response.providerType,
                            modelName = outcome.response.modelName,
                            hasRecognizedProduct = !outcome.output.productName.isNullOrBlank(),
                            statusMessageVi = statusMsg,
                            buddyMessageVi = buddyMsg,
                            updatedAtMillis = System.currentTimeMillis()
                        ))
                    }
                }
                is HybridCloudOutcome.FallbackToLocal -> {
                    _jobs.update {
                        it + (key to jobAfterCall.copy(
                            phase = CloudAnalysisPhase.FAILED_FALLBACK,
                            statusMessageVi = outcome.reasonVi,
                            updatedAtMillis = System.currentTimeMillis()
                        ))
                    }
                }
                is HybridCloudOutcome.RateLimited -> {
                    _jobs.update {
                        it + (key to jobAfterCall.copy(
                            phase = CloudAnalysisPhase.FAILED_FALLBACK,
                            statusMessageVi = outcome.reasonVi,
                            updatedAtMillis = System.currentTimeMillis()
                        ))
                    }
                }
                is HybridCloudOutcome.ConsentOrPrivacyBlocked -> {
                    _jobs.update {
                        it + (key to jobAfterCall.copy(
                            phase = CloudAnalysisPhase.FAILED_FALLBACK,
                            statusMessageVi = outcome.reasonVi,
                            updatedAtMillis = System.currentTimeMillis()
                        ))
                    }
                }
                HybridCloudOutcome.AuthenticationRequired,
                HybridCloudOutcome.SessionChanged -> {
                    _jobs.update {
                        it + (key to jobAfterCall.copy(
                            phase = CloudAnalysisPhase.FAILED_FALLBACK,
                            statusMessageVi = "Phiên đăng nhập thay đổi hoặc hết hạn; giữ nguyên kết quả AI cục bộ.",
                            updatedAtMillis = System.currentTimeMillis()
                        ))
                    }
                }
            }
        }
    }
}
