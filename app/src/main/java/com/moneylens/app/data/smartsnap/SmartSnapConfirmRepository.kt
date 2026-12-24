package com.moneylens.app.data.smartsnap

import android.content.Context
import com.google.gson.Gson
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.auth.DefaultSessionRefreshCoordinator
import com.moneylens.app.data.auth.SessionRefreshResult
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionRequestDto
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionResponseDto
import com.moneylens.app.data.remote.smartsnap.SmartSnapScanApi
import com.moneylens.app.data.remote.smartsnap.SmartSnapScanErrorDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import retrofit2.Response
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

sealed interface ConfirmScanOutcome {
    data class Confirmed(
        val transactionId: Long,
        val snapId: Long,
        val replayed: Boolean,
        val response: ConfirmScanTransactionResponseDto
    ) : ConfirmScanOutcome

    data class MediaFinalizationPending(
        val transactionId: Long,
        val snapId: Long,
        val replayed: Boolean,
        val response: ConfirmScanTransactionResponseDto,
        val message: String
    ) : ConfirmScanOutcome

    data class FeatureDisabled(val message: String) : ConfirmScanOutcome
    data class ValidationError(val message: String) : ConfirmScanOutcome
    data class Conflict(val code: String?, val message: String) : ConfirmScanOutcome
    data class NotFound(val code: String?, val message: String) : ConfirmScanOutcome
    data class NetworkUncertain(val idempotencyKey: String, val message: String) : ConfirmScanOutcome
    data object AuthenticationRequired : ConfirmScanOutcome
    data object SessionChanged : ConfirmScanOutcome
    data class Forbidden(val message: String) : ConfirmScanOutcome
    data class ServerError(val statusCode: Int, val message: String) : ConfirmScanOutcome
}

/**
 * Handles remote transaction confirmation via `POST /api/v1/smart-snap/confirm-scan-transaction`.
 *
 * Security & durability invariants:
 * - Persists canonical confirmation record (accountKey, clientUuid, idempotencyKey, payload, SHA-256 fingerprint)
 *   BEFORE dispatching POST; aborts without sending if local persistence fails.
 * - Recovers stuck `CONFIRMING` records on restart into `OUTCOME_UNKNOWN`.
 * - Locks payload while `OUTCOME_UNKNOWN` so retries replay the exact key + canonical payload.
 * - Never auto-retries POST on IOException/timeout.
 * - Never falls back to MANUAL transaction creation when endpoint is disabled (503) or fails.
 * - Finalizes confirmed photo/thumbnail in [TransactionMediaRepository] BEFORE deleting the Snap Inbox draft;
 *   if media finalization fails, marks `MEDIA_FINALIZATION_PENDING` so retry finishes media without re-POSTing.
 */
class SmartSnapConfirmRepository private constructor(
    api: SmartSnapScanApi?,
    private val sessionProvider: () -> AuthSessionSnapshot?,
    private val sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
    private val nowMillisProvider: () -> Long,
    private val pendingStore: PendingConfirmationStore?,
    private val mediaRepository: TransactionMediaRepository?,
    private val priceJournal: PriceLearningJournal?,
    private val receiptImageUploader: suspend (AuthSessionSnapshot, Long, String) -> Boolean,
    @Suppress("UNUSED_PARAMETER") marker: Boolean
) {
    @JvmOverloads
    constructor(
        api: SmartSnapScanApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snap -> DefaultSessionRefreshCoordinator.refresh(snap) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        pendingStore = null,
        mediaRepository = null,
        priceJournal = null,
        receiptImageUploader = { _, _, _ -> true },
        marker = true
    )

    constructor(
        context: Context,
        api: SmartSnapScanApi? = null,
        sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() }
    ) : this(
        api = api,
        sessionProvider = sessionProvider,
        sessionRefresher = if (api == null) ({ snap -> DefaultSessionRefreshCoordinator.refresh(snap) }) else null,
        nowMillisProvider = { System.currentTimeMillis() },
        pendingStore = PendingConfirmationStore(context.applicationContext),
        mediaRepository = TransactionMediaRepository(context.applicationContext),
        priceJournal = PriceLearningJournal(context),
        receiptImageUploader = ReceiptImageStore::upload,
        marker = true
    )

    internal constructor(
        api: SmartSnapScanApi?,
        sessionProvider: () -> AuthSessionSnapshot?,
        sessionRefresher: (suspend (AuthSessionSnapshot) -> SessionRefreshResult)?,
        nowMillisProvider: () -> Long = { System.currentTimeMillis() },
        pendingStore: PendingConfirmationStore? = null,
        mediaRepository: TransactionMediaRepository? = null,
        priceJournal: PriceLearningJournal? = null,
        receiptImageUploader: suspend (AuthSessionSnapshot, Long, String) -> Boolean = { _, _, _ -> true }
    ) : this(api, sessionProvider, sessionRefresher, nowMillisProvider, pendingStore, mediaRepository,
        priceJournal, receiptImageUploader, true)

    private val api by lazy { api ?: ApiClient.smartSnapScanApi }
    private val gson = Gson()
    private val confirmMutex = Mutex()
    private val strictIsoFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss")
        .withResolverStyle(ResolverStyle.STRICT)

    suspend fun getDurableRecord(
        accountKey: String,
        draftUuid: String
    ): PendingConfirmationRecord? {
        val store = pendingStore ?: return null
        val normalized = ensureCanonicalUuid(draftUuid)
        return store.getRecord(accountKey, normalized, inFlightDraftUuids.toSet())
    }

    suspend fun retryPendingAction(
        draft: SnapDraftResult,
        inboxStore: SnapInboxStore? = null
    ): ConfirmScanOutcome {
        val owner = sessionProvider() ?: return ConfirmScanOutcome.AuthenticationRequired
        val expectedAccountKey = SnapDraftResult.resolveAccountKey(owner)
        if (draft.accountKey != expectedAccountKey) {
            return ConfirmScanOutcome.Forbidden("Bản nháp không thuộc tài khoản đang đăng nhập.")
        }
        val normalizedUuid = ensureCanonicalUuid(draft.draftUuid)
        val existingRecord = pendingStore?.getRecord(expectedAccountKey, normalizedUuid, inFlightDraftUuids.toSet())
        if (existingRecord != null) {
            val payload = existingRecord.canonicalPayload
            val txDate = runCatching { LocalDateTime.parse(payload.transactionDate, strictIsoFormatter) }
                .getOrElse { LocalDateTime.now().withNano(0) }
            return confirmScanTransaction(
                draft = draft.copy(
                    draftUuid = normalizedUuid,
                    confirmedSnapId = payload.snapId ?: draft.confirmedSnapId,
                    pendingIdempotencyKey = existingRecord.idempotencyKey
                ),
                title = payload.title,
                amount = payload.amount.setScale(2, RoundingMode.UNNECESSARY),
                transactionDate = txDate,
                categoryId = payload.categoryId,
                walletId = payload.walletId,
                merchantName = payload.merchantName,
                note = payload.note,
                inboxStore = inboxStore
            )
        }
        val fallbackAmount = draft.suggestedAmount?.takeIf { it > 0L }?.let { BigDecimal.valueOf(it).setScale(2) }
            ?: return ConfirmScanOutcome.ValidationError("Thiếu số tiền giao dịch để gửi lại.")
        val fallbackCategory = draft.categoryId?.takeIf { it > 0L }
            ?: return ConfirmScanOutcome.ValidationError("Thiếu danh mục chi tiêu để gửi lại.")
        val fallbackDate = runCatching { LocalDateTime.parse(draft.transactionDateIso, strictIsoFormatter) }
            .getOrElse { LocalDateTime.now().withNano(0) }
        return confirmScanTransaction(
            draft = draft,
            title = draft.extractedTitle?.ifBlank { null } ?: draft.merchantName ?: draft.scanType.labelVi,
            amount = fallbackAmount,
            transactionDate = fallbackDate,
            categoryId = fallbackCategory,
            walletId = draft.remoteWalletId,
            merchantName = draft.merchantName,
            note = draft.note,
            inboxStore = inboxStore
        )
    }

    suspend fun confirmScanTransaction(
        draft: SnapDraftResult,
        title: String,
        amount: BigDecimal,
        transactionDate: LocalDateTime,
        categoryId: Long,
        walletId: Long?,
        merchantName: String?,
        note: String?,
        inboxStore: SnapInboxStore? = null
    ): ConfirmScanOutcome = confirmMutex.withLock {
        val owner = sessionProvider() ?: return@withLock ConfirmScanOutcome.AuthenticationRequired
        val expectedAccountKey = SnapDraftResult.resolveAccountKey(owner)
        if (draft.accountKey != expectedAccountKey) {
            return@withLock ConfirmScanOutcome.Forbidden("Bản nháp không thuộc tài khoản đang đăng nhập.")
        }

        val normalizedUuid = ensureCanonicalUuid(draft.draftUuid)
        if (!inFlightDraftUuids.add(normalizedUuid)) {
            return@withLock ConfirmScanOutcome.Conflict(
                code = "CONFIRM_IN_PROGRESS",
                message = "Yêu cầu xác nhận cho bản nháp này đang được xử lý."
            )
        }

        try {
            val activeExcludingSelf = inFlightDraftUuids.filterTo(HashSet()) { it != normalizedUuid }
            val existingRecord = pendingStore?.getRecord(expectedAccountKey, normalizedUuid, activeExcludingSelf)

            // 1. If already fully confirmed, never spawn a second request.
            if (existingRecord?.state == ConfirmationLifecycleState.CONFIRMED) {
                inboxStore?.deleteDraft(expectedAccountKey, draft.draftUuid)
                return@withLock ConfirmScanOutcome.Conflict(
                    code = "SCAN_DRAFT_ALREADY_CONFIRMED",
                    message = "Giao dịch từ lần quét này đã được xác nhận trước đó."
                )
            }

            // 2. If server already succeeded and only media finalization was pending, NEVER re-POST!
            if (existingRecord?.state == ConfirmationLifecycleState.MEDIA_FINALIZATION_PENDING) {
                val txId = existingRecord.confirmedTransactionId
                val snapId = existingRecord.confirmedSnapId
                if (txId != null && txId > 0L && snapId != null && snapId > 0L) {
                    val syntheticResponse = ConfirmScanTransactionResponseDto(
                        transactionId = txId,
                        snapId = snapId,
                        clientUuid = existingRecord.canonicalPayload.clientUuid,
                        sourceType = existingRecord.canonicalPayload.sourceType,
                        transactionType = "EXPENSE",
                        title = existingRecord.canonicalPayload.title,
                        amount = existingRecord.canonicalPayload.amount,
                        merchantName = existingRecord.canonicalPayload.merchantName,
                        transactionDate = existingRecord.canonicalPayload.transactionDate,
                        categoryId = existingRecord.canonicalPayload.categoryId,
                        walletId = existingRecord.canonicalPayload.walletId,
                        note = existingRecord.canonicalPayload.note,
                        items = existingRecord.canonicalPayload.items
                    )
                    return@withLock finalizeMediaAndComplete(
                        accountKey = expectedAccountKey,
                        draft = draft.copy(
                            draftUuid = normalizedUuid,
                            pendingIdempotencyKey = existingRecord.idempotencyKey,
                            confirmedTransactionId = txId,
                            confirmedSnapId = snapId
                        ),
                        record = existingRecord,
                        responseBody = syntheticResponse,
                        replayed = true,
                        inboxStore = inboxStore
                    )
                }
            }

            // 3. Validate input fields before creating or checking payload lock.
            val trimmedTitle = title.trim()
            if (trimmedTitle.isEmpty() || trimmedTitle.length > 180) {
                return@withLock ConfirmScanOutcome.ValidationError("Tiêu đề giao dịch cần từ 1 đến 180 ký tự.")
            }
            if (amount <= BigDecimal.ZERO || amount > BigDecimal("9999999999999.99") || amount.scale() > 2) {
                return@withLock ConfirmScanOutcome.ValidationError("Số tiền phải lớn hơn 0 và tối đa 2 chữ số thập phân.")
            }
            if (categoryId <= 0L) {
                return@withLock ConfirmScanOutcome.ValidationError("Vui lòng chọn danh mục chi tiêu hợp lệ.")
            }
            if (draft.resolvedSourceType.wireValue == "MANUAL") {
                return@withLock ConfirmScanOutcome.ValidationError("Nguồn quét không hợp lệ.")
            }

            val formattedDate = transactionDate.withNano(0).format(strictIsoFormatter)
            val candidateRequest = ConfirmScanTransactionRequestDto(
                clientUuid = normalizedUuid,
                snapId = draft.confirmedSnapId,
                sourceType = draft.resolvedSourceType.wireValue,
                title = trimmedTitle,
                amount = amount.setScale(2, RoundingMode.UNNECESSARY),
                transactionDate = formattedDate,
                categoryId = categoryId,
                walletId = walletId?.takeIf { it > 0L },
                merchantName = merchantName?.trim()?.takeIf { it.isNotEmpty() }?.take(180),
                note = note?.trim()?.takeIf { it.isNotEmpty() },
                items = draft.transactionItems?.takeIf { it.isNotEmpty() },
                receiptBreakdown = draft.receiptBreakdown
            )
            val requestedFingerprint = SmartSnapConfirmPayloadFingerprint.compute(owner.userId, candidateRequest)

            // 4. Enforce payload lock during OUTCOME_UNKNOWN.
            val idempotencyKey: String
            val request: ConfirmScanTransactionRequestDto
            val payloadFingerprint: String
            if (existingRecord?.state == ConfirmationLifecycleState.OUTCOME_UNKNOWN) {
                if (existingRecord.payloadFingerprint != requestedFingerprint) {
                    return@withLock ConfirmScanOutcome.Conflict(
                        code = "PAYLOAD_LOCKED_OUTCOME_UNKNOWN",
                        message = "Bản nháp đang chờ đối soát kết quả nên dữ liệu đã bị khóa. Vui lòng gửi lại đúng yêu cầu cũ hoặc kiểm tra danh sách giao dịch."
                    )
                }
                idempotencyKey = existingRecord.idempotencyKey
                request = existingRecord.canonicalPayload
                payloadFingerprint = existingRecord.payloadFingerprint
            } else {
                idempotencyKey = if (existingRecord?.state == ConfirmationLifecycleState.DEFINITELY_REJECTED) {
                    UUID.randomUUID().toString().lowercase(Locale.ROOT)
                } else {
                    draft.pendingIdempotencyKey
                        ?.takeIf { isValidUuidV4(it) }
                        ?: UUID.randomUUID().toString().lowercase(Locale.ROOT)
                }
                request = candidateRequest
                payloadFingerprint = requestedFingerprint
            }

            if (existingRecord?.state != ConfirmationLifecycleState.OUTCOME_UNKNOWN &&
                priceJournal?.prepare(PendingPriceLearning(
                    expectedAccountKey, idempotencyKey, null, null, request.transactionDate, request.merchantName,
                    draft.reviewedPrices(request.items.orEmpty(), request.title, request.amount, request.categoryId),
                    remote = PriceCommitCorrelation(request.clientUuid, payloadFingerprint, request.sourceType, request.snapId)
                )) == false
            ) {
                return@withLock ConfirmScanOutcome.ServerError(500,
                    "Không thể lưu bằng chứng giá trước khi gửi xác nhận.")
            }

            // 5. Persist durable confirmation record BEFORE dispatching POST (abort if write fails).
            val nowMs = nowMillisProvider()
            val confirmingRecord = PendingConfirmationRecord(
                accountKey = expectedAccountKey,
                userId = owner.userId,
                draftUuid = normalizedUuid,
                idempotencyKey = idempotencyKey,
                canonicalPayload = request,
                payloadFingerprint = payloadFingerprint,
                state = ConfirmationLifecycleState.CONFIRMING,
                confirmedTransactionId = null,
                confirmedSnapId = null,
                lastErrorCode = null,
                lastErrorMessage = null,
                createdAtMillis = existingRecord?.createdAtMillis ?: nowMs,
                updatedAtMillis = nowMs
            )
            if (pendingStore != null) {
                val persisted = pendingStore.upsert(confirmingRecord)
                if (!persisted) {
                    return@withLock ConfirmScanOutcome.ServerError(
                        500,
                        "Không thể lưu trạng thái đối soát cục bộ trước khi gửi. Yêu cầu chưa được gửi lên máy chủ."
                    )
                }
            }

            val draftWithKey = draft.copy(
                pendingIdempotencyKey = idempotencyKey,
                confirmationState = DraftConfirmationState.CONFIRMING
            )
            inboxStore?.saveOrUpdateDraft(draftWithKey)

            return@withLock executeConfirmCall(
                owner = owner,
                expectedAccountKey = expectedAccountKey,
                draftWithKey = draftWithKey,
                confirmingRecord = confirmingRecord,
                inboxStore = inboxStore
            )
        } finally {
            inFlightDraftUuids.remove(normalizedUuid)
        }
    }

    private suspend fun executeConfirmCall(
        owner: AuthSessionSnapshot,
        expectedAccountKey: String,
        draftWithKey: SnapDraftResult,
        confirmingRecord: PendingConfirmationRecord,
        inboxStore: SnapInboxStore?
    ): ConfirmScanOutcome {
        val idempotencyKey = confirmingRecord.idempotencyKey
        val request = confirmingRecord.canonicalPayload

        return try {
            var activeOwner = owner
            if (activeOwner.isAccessExpired(nowMillisProvider())) {
                val refresher = sessionRefresher
                if (refresher == null || !activeOwner.hasRefreshToken()) {
                    markNotSentOrRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.REQUIRES_ONLINE_AUTH, "401", "Cần đăng nhập lại.")
                    return ConfirmScanOutcome.AuthenticationRequired
                }
                when (val refreshed = refresher(activeOwner)) {
                    is SessionRefreshResult.Refreshed -> {
                        if (!refreshed.snapshot.sameLogin(owner) || sessionProvider()?.sameLogin(owner) != true) {
                            markNotSentOrRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.SAVED_IN_INBOX, null, "Phiên đăng nhập đã thay đổi.")
                            return ConfirmScanOutcome.SessionChanged
                        }
                        activeOwner = refreshed.snapshot
                    }
                    SessionRefreshResult.SessionChanged -> {
                        markNotSentOrRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.SAVED_IN_INBOX, null, "Phiên đăng nhập đã thay đổi.")
                        return ConfirmScanOutcome.SessionChanged
                    }
                    SessionRefreshResult.AuthenticationRequired -> {
                        markNotSentOrRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.REQUIRES_ONLINE_AUTH, "401", "Phiên đăng nhập hết hạn.")
                        return ConfirmScanOutcome.AuthenticationRequired
                    }
                    SessionRefreshResult.NetworkError -> {
                        // Refresh failed BEFORE POST was sent -> not sent yet, unlock draft cleanly.
                        markNotSentOrRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.SAVED_IN_INBOX, null, "Mất kết nối khi xác thực phiên.")
                        return ConfirmScanOutcome.NetworkUncertain(
                            idempotencyKey = idempotencyKey,
                            message = "Mất kết nối khi xác thực phiên. Bản nháp vẫn được giữ trong Snap Inbox."
                        )
                    }
                    is SessionRefreshResult.ServerError -> {
                        markNotSentOrRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.SAVED_IN_INBOX, refreshed.statusCode.toString(), "Lỗi làm mới phiên.")
                        return ConfirmScanOutcome.ServerError(
                            refreshed.statusCode,
                            "Không thể làm mới phiên đăng nhập (${refreshed.statusCode})."
                        )
                    }
                }
            }

            var response = api.confirmScanTransaction("Bearer ${activeOwner.accessToken}", idempotencyKey, request)
            if (sessionProvider()?.sameLogin(owner) != true) {
                response.errorBody()?.close()
                // POST was already dispatched on the network; treat as uncertain for original owner.
                markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Phiên đăng nhập thay đổi trong lúc gửi.")
                return ConfirmScanOutcome.SessionChanged
            }

            if (response.code() == 401 && sessionRefresher != null && activeOwner.hasRefreshToken()) {
                response.errorBody()?.close()
                when (val refreshed = sessionRefresher.invoke(activeOwner)) {
                    is SessionRefreshResult.Refreshed -> {
                        if (!refreshed.snapshot.sameLogin(owner) || sessionProvider()?.sameLogin(owner) != true) {
                            markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Phiên đăng nhập đã thay đổi.")
                            return ConfirmScanOutcome.SessionChanged
                        }
                        activeOwner = refreshed.snapshot
                        response = api.confirmScanTransaction("Bearer ${activeOwner.accessToken}", idempotencyKey, request)
                        if (sessionProvider()?.sameLogin(owner) != true) {
                            response.errorBody()?.close()
                            markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Phiên đăng nhập thay đổi trong lúc gửi.")
                            return ConfirmScanOutcome.SessionChanged
                        }
                    }
                    SessionRefreshResult.SessionChanged -> {
                        markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Phiên đăng nhập đã thay đổi.")
                        return ConfirmScanOutcome.SessionChanged
                    }
                    SessionRefreshResult.AuthenticationRequired -> {
                        markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.REQUIRES_ONLINE_AUTH, "401", "Phiên đăng nhập hết hạn.")
                        return ConfirmScanOutcome.AuthenticationRequired
                    }
                    SessionRefreshResult.NetworkError -> {
                        markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Mất kết nối khi làm mới phiên.")
                        return ConfirmScanOutcome.NetworkUncertain(
                            idempotencyKey = idempotencyKey,
                            message = "Mất kết nối mạng. Bản nháp và khóa gửi vẫn được giữ nguyên."
                        )
                    }
                    is SessionRefreshResult.ServerError -> {
                        markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.DEFINITELY_REJECTED, refreshed.statusCode.toString(), "Lỗi làm mới phiên.")
                        return ConfirmScanOutcome.ServerError(
                            refreshed.statusCode,
                            "Lỗi máy chủ khi làm mới phiên (${refreshed.statusCode})."
                        )
                    }
                }
            }

            handleResponse(
                response = response,
                expectedAccountKey = expectedAccountKey,
                draftWithKey = draftWithKey,
                confirmingRecord = confirmingRecord,
                inboxStore = inboxStore
            )
        } catch (cancelled: CancellationException) {
            markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Yêu cầu bị gián đoạn trước khi nhận phản hồi.")
            throw cancelled
        } catch (_: IOException) {
            markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Kết nối gián đoạn khi xác nhận.")
            ConfirmScanOutcome.NetworkUncertain(
                idempotencyKey = idempotencyKey,
                message = "Kết nối gián đoạn khi xác nhận. Không tự động gửi lại; bản nháp được giữ trong Snap Inbox với cùng mã đối soát."
            )
        } catch (_: Exception) {
            markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, null, "Phản hồi máy chủ không hợp lệ.")
            ConfirmScanOutcome.ServerError(500, "Phản hồi máy chủ không hợp lệ. Bản nháp vẫn được giữ trong Snap Inbox.")
        }
    }

    private suspend fun handleResponse(
        response: Response<ConfirmScanTransactionResponseDto>,
        expectedAccountKey: String,
        draftWithKey: SnapDraftResult,
        confirmingRecord: PendingConfirmationRecord,
        inboxStore: SnapInboxStore?
    ): ConfirmScanOutcome {
        val code = response.code()
        val request = confirmingRecord.canonicalPayload
        val idempotencyKey = confirmingRecord.idempotencyKey

        if (code == 200 || code == 201) {
            val body = response.body()
            val txId = body?.transactionId
            val snapId = body?.snapId
            if (body == null || txId == null || txId <= 0L || snapId == null || snapId <= 0L) {
                markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, "INVALID_RESPONSE", "Máy chủ trả về thiếu transactionId/snapId.")
                return ConfirmScanOutcome.ServerError(500, "Máy chủ trả về dữ liệu thiếu transactionId/snapId.")
            }
            if (!body.clientUuid.isNullOrBlank() && !body.clientUuid.equals(request.clientUuid, ignoreCase = true)) {
                markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, "CLIENT_UUID_MISMATCH", "Phản hồi clientUuid không khớp yêu cầu.")
                return ConfirmScanOutcome.ServerError(500, "Phản hồi máy chủ không khớp định danh bản nháp.")
            }
            if (!body.sourceType.isNullOrBlank() && !body.sourceType.equals(request.sourceType, ignoreCase = true)) {
                markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, "SOURCE_TYPE_MISMATCH", "Phản hồi sourceType không khớp yêu cầu.")
                return ConfirmScanOutcome.ServerError(500, "Phản hồi máy chủ không khớp nguồn quét.")
            }

            val replayed = response.headers()["Idempotency-Replayed"]?.equals("true", ignoreCase = true) == true || code == 200
            return finalizeMediaAndComplete(
                accountKey = expectedAccountKey,
                draft = draftWithKey.copy(confirmedTransactionId = txId, confirmedSnapId = snapId),
                record = confirmingRecord,
                responseBody = body,
                replayed = replayed,
                inboxStore = inboxStore
            )
        }

        val errDto = parseError(response)
        val errCode = errDto?.code
        return when (code) {
            503 -> if (errCode == "SMART_SNAP_SCAN_TX_DISABLED") {
                markDefinitelyRejected(
                    confirmingRecord,
                    inboxStore,
                    draftWithKey,
                    DraftConfirmationState.FEATURE_DISABLED,
                    errCode ?: "503",
                    errDto?.message
                )
                ConfirmScanOutcome.FeatureDisabled(
                    "Tính năng xác nhận Smart Snap trên máy chủ đang tạm tắt (${errCode ?: "503"}). Bản nháp đã được giữ an toàn trong Snap Inbox."
                )
            } else {
                val message = if (errCode == "SCAN_TRANSACTION_STORAGE_UNAVAILABLE") {
                    "Kho dữ liệu giao dịch tạm thời không khả dụng. Bản nháp và mã đối soát đã được giữ."
                } else "Dịch vụ xác nhận tạm thời không khả dụng (HTTP 503). Bản nháp và mã đối soát đã được giữ."
                markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, errCode ?: "503", message)
                ConfirmScanOutcome.ServerError(503, message)
            }
            401 -> {
                markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.REQUIRES_ONLINE_AUTH, errCode ?: "401", errDto?.message)
                ConfirmScanOutcome.AuthenticationRequired
            }
            403 -> {
                markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.DEFINITELY_REJECTED, errCode ?: "403", errDto?.message)
                ConfirmScanOutcome.Forbidden(errDto?.message ?: "Tài khoản không có quyền thực hiện thao tác này.")
            }
            404 -> {
                markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.DEFINITELY_REJECTED, errCode ?: "404", errDto?.message)
                ConfirmScanOutcome.NotFound(errCode, errDto?.message ?: "Không tìm thấy danh mục, ví hoặc snap.")
            }
            409 -> {
                val msg = when (errCode) {
                    "WALLET_ARCHIVED" -> "Ví đã chọn đã bị lưu trữ. Vui lòng chọn ví khác hoặc bỏ chọn ví."
                    "SCAN_DRAFT_ALREADY_CONFIRMED", "SNAP_ALREADY_CONFIRMED" -> "Giao dịch từ lần quét này đã được xác nhận trước đó."
                    "IDEMPOTENCY_PAYLOAD_MISMATCH" -> "Dữ liệu xác nhận khác với lần gửi trước cho cùng mã đối soát."
                    else -> errDto?.message ?: "Xung đột dữ liệu xác nhận."
                }
                when (errCode) {
                    "WALLET_ARCHIVED" -> {
                        markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.DEFINITELY_REJECTED, errCode, msg)
                    }
                    "SCAN_DRAFT_ALREADY_CONFIRMED", "SNAP_ALREADY_CONFIRMED", "IDEMPOTENCY_PAYLOAD_MISMATCH" -> {
                        markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey, errCode, msg)
                    }
                    else -> {
                        markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.DEFINITELY_REJECTED, errCode, msg)
                    }
                }
                ConfirmScanOutcome.Conflict(errCode, msg)
            }
            400, 422 -> {
                markDefinitelyRejected(confirmingRecord, inboxStore, draftWithKey, DraftConfirmationState.DEFINITELY_REJECTED, errCode ?: code.toString(), errDto?.message)
                ConfirmScanOutcome.ValidationError(errDto?.message ?: "Dữ liệu giao dịch chưa hợp lệ.")
            }
            else -> {
                markOutcomeUnknown(confirmingRecord, inboxStore, draftWithKey.copy(pendingIdempotencyKey = idempotencyKey), errCode ?: code.toString(), errDto?.message)
                ConfirmScanOutcome.ServerError(code, errDto?.message ?: "Lỗi máy chủ ($code). Bản nháp vẫn được giữ trong Snap Inbox.")
            }
        }
    }

    private suspend fun finalizeMediaAndComplete(
        accountKey: String,
        draft: SnapDraftResult,
        record: PendingConfirmationRecord,
        responseBody: ConfirmScanTransactionResponseDto,
        replayed: Boolean,
        inboxStore: SnapInboxStore?
    ): ConfirmScanOutcome {
        val txId = requireNotNull(responseBody.transactionId)
        val snapId = requireNotNull(responseBody.snapId)
        val session = sessionProvider()
        if (draft.accountKey == accountKey && session?.let { SnapDraftResult.resolveAccountKey(it) } == accountKey) {
            priceJournal?.confirm(accountKey, record.idempotencyKey, txId, responseBody.items.orEmpty(),
                responseBody.title ?: record.canonicalPayload.title,
                responseBody.amount ?: record.canonicalPayload.amount
            ) { session?.sameLogin(sessionProvider()) == true }
        }

        val mediaPendingRecord = record.copy(
            state = ConfirmationLifecycleState.MEDIA_FINALIZATION_PENDING,
            confirmedTransactionId = txId,
            confirmedSnapId = snapId,
            lastErrorCode = null,
            lastErrorMessage = null
        )
        pendingStore?.upsert(mediaPendingRecord)
        inboxStore?.saveOrUpdateDraft(
            draft.copy(
                confirmationState = DraftConfirmationState.MEDIA_FINALIZATION_PENDING,
                confirmedTransactionId = txId,
                confirmedSnapId = snapId
            )
        )

        if (mediaRepository != null && draft.originalImagePath.isNotBlank()) {
            when (val mediaResult = mediaRepository.finalizeConfirmedMedia(
                accountKey = accountKey,
                transactionId = txId,
                snapId = snapId,
                clientUuid = record.canonicalPayload.clientUuid,
                scanType = draft.scanType,
                sourceType = draft.resolvedSourceType,
                isLocalOnly = false,
                sourceOriginalPath = draft.originalImagePath,
                sourceThumbnailPath = draft.thumbnailPath
            )) {
                is TransactionMediaFinalizeResult.Failure -> {
                    pendingStore?.upsert(mediaPendingRecord.copy(lastErrorMessage = mediaResult.reasonVi))
                    RemoteTransactionRepository.notifyMutation()
                    return ConfirmScanOutcome.MediaFinalizationPending(
                        transactionId = txId,
                        snapId = snapId,
                        replayed = replayed,
                        response = responseBody,
                        message = "Giao dịch máy chủ #$txId đã tạo thành công, nhưng chưa hoàn tất lưu ảnh: ${mediaResult.reasonVi}"
                    )
                }
                is TransactionMediaFinalizeResult.Success -> Unit
            }
        }

        if (draft.scanType == SmartSnapScanType.RECEIPT &&
            draft.resolvedSourceType == SmartSnapSourceType.RECEIPT_SCAN && draft.originalImagePath.isNotBlank()) {
            val owner = sessionProvider()
            val belongsToActiveAccount = owner != null &&
                SnapDraftResult.resolveAccountKey(owner) == accountKey && owner.sameLogin(sessionProvider())
            val uploaded = belongsToActiveAccount && runCatching {
                receiptImageUploader(requireNotNull(owner), txId, draft.originalImagePath)
            }.getOrDefault(false)
            if (!uploaded) {
                pendingStore?.upsert(mediaPendingRecord.copy(
                    lastErrorCode = "RECEIPT_IMAGE_UPLOAD_PENDING",
                    lastErrorMessage = "Không tải được ảnh hóa đơn lên máy chủ."
                ))
                RemoteTransactionRepository.notifyMutation()
                return ConfirmScanOutcome.MediaFinalizationPending(
                    transactionId = txId,
                    snapId = snapId,
                    replayed = replayed,
                    response = responseBody,
                    message = "Giao dịch đã lưu trên máy chủ; ảnh hóa đơn đang chờ tải lên."
                )
            }
        }

        // Media succeeded (or none to finalize): mark CONFIRMED before removing the Snap Inbox draft.
        pendingStore?.upsert(
            mediaPendingRecord.copy(
                state = ConfirmationLifecycleState.CONFIRMED,
                lastErrorCode = null,
                lastErrorMessage = null
            )
        )
        inboxStore?.deleteDraft(accountKey, draft.draftUuid)
        RemoteTransactionRepository.notifyMutation()

        return ConfirmScanOutcome.Confirmed(
            transactionId = txId,
            snapId = snapId,
            replayed = replayed,
            response = responseBody
        )
    }

    private suspend fun markOutcomeUnknown(
        record: PendingConfirmationRecord,
        inboxStore: SnapInboxStore?,
        draft: SnapDraftResult,
        errorCode: String?,
        errorMessage: String?
    ) {
        runCatching {
            pendingStore?.upsert(
                record.copy(
                    state = ConfirmationLifecycleState.OUTCOME_UNKNOWN,
                    lastErrorCode = errorCode,
                    lastErrorMessage = errorMessage
                )
            )
            inboxStore?.saveOrUpdateDraft(
                draft.copy(
                    confirmationState = DraftConfirmationState.OUTCOME_UNKNOWN,
                    pendingIdempotencyKey = record.idempotencyKey
                )
            )
        }
    }

    private suspend fun markDefinitelyRejected(
        record: PendingConfirmationRecord,
        inboxStore: SnapInboxStore?,
        draft: SnapDraftResult,
        draftState: DraftConfirmationState,
        errorCode: String?,
        errorMessage: String?
    ) {
        runCatching {
            pendingStore?.upsert(
                record.copy(
                    state = ConfirmationLifecycleState.DEFINITELY_REJECTED,
                    lastErrorCode = errorCode,
                    lastErrorMessage = errorMessage
                )
            )
            inboxStore?.saveOrUpdateDraft(
                draft.copy(
                    confirmationState = draftState,
                    pendingIdempotencyKey = null
                )
            )
        }
    }

    private suspend fun markNotSentOrRejected(
        record: PendingConfirmationRecord,
        inboxStore: SnapInboxStore?,
        draft: SnapDraftResult,
        draftState: DraftConfirmationState,
        errorCode: String?,
        errorMessage: String?
    ) {
        runCatching {
            pendingStore?.upsert(
                record.copy(
                    state = ConfirmationLifecycleState.DEFINITELY_NOT_SENT,
                    lastErrorCode = errorCode,
                    lastErrorMessage = errorMessage
                )
            )
            inboxStore?.saveOrUpdateDraft(
                draft.copy(
                    confirmationState = draftState,
                    pendingIdempotencyKey = record.idempotencyKey
                )
            )
        }
    }

    private fun parseError(response: Response<*>): SmartSnapScanErrorDto? {
        return runCatching {
            val raw = response.errorBody()?.string().orEmpty()
            if (raw.isBlank()) null else gson.fromJson(raw, SmartSnapScanErrorDto::class.java)
        }.getOrNull()
    }

    private fun ensureCanonicalUuid(raw: String): String {
        val trimmed = raw.trim().lowercase(Locale.ROOT)
        return if (isValidUuidV4(trimmed)) trimmed else UUID.randomUUID().toString().lowercase(Locale.ROOT)
    }

    private fun isValidUuidV4(value: String): Boolean =
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$").matches(value)

    private companion object {
        val inFlightDraftUuids: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }
}
