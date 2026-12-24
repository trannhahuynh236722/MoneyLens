package com.moneylens.app.ui.screens.finance.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.moneylens.app.data.CreateWalletTransferInput
import com.moneylens.app.data.MAX_WALLET_TRANSFER_NOTE_LENGTH
import com.moneylens.app.data.MAX_WALLET_TRANSFER_VND
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteBalanceUnavailableReason
import com.moneylens.app.data.RemoteFinanceWallet
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteFinanceWalletState
import com.moneylens.app.data.RemoteWalletTransfer
import com.moneylens.app.data.RemoteWalletTransferRepository
import com.moneylens.app.data.RemoteWalletWithBalance
import com.moneylens.app.data.WalletTransferReconciliationResult
import com.moneylens.app.data.WalletTransferResult
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.isValidCanonicalLowercaseUuidV4
import com.moneylens.app.data.money
import com.moneylens.app.data.newCanonicalTransferClientUuid
import com.moneylens.app.data.normalizeTransferNote
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.math.BigDecimal

sealed interface RemoteTransferWalletsUiState {
    data object Idle : RemoteTransferWalletsUiState
    data object Loading : RemoteTransferWalletsUiState
    data class Ready(
        val allWallets: List<RemoteWalletWithBalance>,
        val activeWallets: List<RemoteWalletWithBalance>,
        val balancesAvailable: Boolean,
        val unavailableReason: RemoteBalanceUnavailableReason? = null,
        val userEmail: String? = null
    ) : RemoteTransferWalletsUiState
    data object AuthenticationRequired : RemoteTransferWalletsUiState
    data object SessionChanged : RemoteTransferWalletsUiState
    data object Forbidden : RemoteTransferWalletsUiState
    data object NetworkError : RemoteTransferWalletsUiState
    data class ServerError(val statusCode: Int) : RemoteTransferWalletsUiState
    data object InvalidResponse : RemoteTransferWalletsUiState
}

sealed interface RemoteTransferHistoryUiState {
    data object Idle : RemoteTransferHistoryUiState
    data object Loading : RemoteTransferHistoryUiState
    data class Loaded(
        val transfers: List<RemoteWalletTransfer>,
        val selectedWalletId: Long? = null
    ) : RemoteTransferHistoryUiState
    data class Empty(val selectedWalletId: Long? = null) : RemoteTransferHistoryUiState
    data object AuthenticationRequired : RemoteTransferHistoryUiState
    data object SessionChanged : RemoteTransferHistoryUiState
    data object Forbidden : RemoteTransferHistoryUiState
    data object NotFound : RemoteTransferHistoryUiState
    data class ValidationError(val message: String) : RemoteTransferHistoryUiState
    data class RateLimited(val message: String) : RemoteTransferHistoryUiState
    data object NetworkError : RemoteTransferHistoryUiState
    data class ServerError(val statusCode: Int) : RemoteTransferHistoryUiState
    data object InvalidResponse : RemoteTransferHistoryUiState
}

sealed interface RemoteTransferDetailUiState {
    data object Idle : RemoteTransferDetailUiState
    data class Loading(val transferId: Long) : RemoteTransferDetailUiState
    data class Loaded(val transfer: RemoteWalletTransfer) : RemoteTransferDetailUiState
    data object AuthenticationRequired : RemoteTransferDetailUiState
    data object SessionChanged : RemoteTransferDetailUiState
    data object Forbidden : RemoteTransferDetailUiState
    data object NotFound : RemoteTransferDetailUiState
    data object NetworkError : RemoteTransferDetailUiState
    data class ServerError(val statusCode: Int) : RemoteTransferDetailUiState
    data object InvalidResponse : RemoteTransferDetailUiState
}

data class RemoteWalletTransferDraft(
    val fromWalletId: Long? = null,
    val toWalletId: Long? = null,
    val amountInput: String = "",
    val noteInput: String = "",
    val clientUuid: String = newCanonicalTransferClientUuid()
)

data class RemoteTransferConfirmationSummary(
    val fromWallet: RemoteFinanceWallet,
    val toWallet: RemoteFinanceWallet,
    val fromCurrentBalance: Long,
    val amount: Long,
    val normalizedNote: String?,
    val clientUuid: String
)

enum class TransferRejectionReason {
    VALIDATION_ERROR,
    CONFLICT,
    NOT_FOUND,
    FORBIDDEN,
    RATE_LIMITED,
    SERVER_ERROR,
    INVALID_RESPONSE,
    AUTHENTICATION_REQUIRED
}

/**
 * Explicit state machine for remote wallet transfer submission and idempotency lifecycle.
 */
sealed interface RemoteTransferSubmissionPhase {
    data class DraftNotSubmitted(val validationError: String? = null) : RemoteTransferSubmissionPhase
    data class ConfirmationPending(val summary: RemoteTransferConfirmationSummary) : RemoteTransferSubmissionPhase
    data class Sending(val clientUuid: String) : RemoteTransferSubmissionPhase
    data class ConfirmedSuccess(
        val transfer: RemoteWalletTransfer,
        val idempotencyReplayed: Boolean,
        val balanceRefreshPending: Boolean = false,
        val balanceRefreshError: String? = null
    ) : RemoteTransferSubmissionPhase
    data class ConfirmedRejected(
        val reason: TransferRejectionReason,
        val statusCode: Int? = null,
        val message: String,
        val allowSameUuidRetry: Boolean = false
    ) : RemoteTransferSubmissionPhase
    data class UncertainOutcome(
        val clientUuid: String,
        val message: String
    ) : RemoteTransferSubmissionPhase
    data class ExplicitlyReconciled(
        val clientUuid: String,
        val foundTransfer: RemoteWalletTransfer?,
        val message: String,
        val balanceRefreshError: String? = null
    ) : RemoteTransferSubmissionPhase
    data class SessionChanged(val message: String) : RemoteTransferSubmissionPhase
}

/**
 * ViewModel for authenticated remote Wallet Transfers (MVP-05E2A).
 * - Strictly isolates local FinanceStore and TransactionStore (never reads or mutates them).
 * - Enforces all 10 client-side financial validations before POST.
 * - Requires explicit user confirmation before POST and locks against double-submit.
 * - Preserves canonical lowercase UUID v4 on identical retry after uncertain outcome;
 *   generates a fresh UUID whenever source, destination, amount, or normalized note changes.
 * - Never auto-retries POST and provides explicit GET reconciliation after uncertain outcomes.
 * - Immediately wipes all in-memory state on logout or account switch.
 */
class RemoteWalletTransfersViewModel(
    private val transferRepository: RemoteWalletTransferRepository = RemoteWalletTransferRepository(),
    private val walletRepository: RemoteFinanceWalletRepository = RemoteFinanceWalletRepository(),
    private val sessionProvider: () -> AuthSessionSnapshot? = { AuthSessionStore.snapshotOrNull() },
    private val userEmailProvider: () -> String? = { AuthSessionStore.currentUser?.email },
    private val uuidGenerator: () -> String = ::newCanonicalTransferClientUuid,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _walletsState =
        MutableStateFlow<RemoteTransferWalletsUiState>(RemoteTransferWalletsUiState.Idle)
    val walletsState: StateFlow<RemoteTransferWalletsUiState> = _walletsState.asStateFlow()

    private val _historyState =
        MutableStateFlow<RemoteTransferHistoryUiState>(RemoteTransferHistoryUiState.Idle)
    val historyState: StateFlow<RemoteTransferHistoryUiState> = _historyState.asStateFlow()

    private val _detailState =
        MutableStateFlow<RemoteTransferDetailUiState>(RemoteTransferDetailUiState.Idle)
    val detailState: StateFlow<RemoteTransferDetailUiState> = _detailState.asStateFlow()

    private val _draft = MutableStateFlow(
        RemoteWalletTransferDraft(clientUuid = uuidGenerator())
    )
    val draft: StateFlow<RemoteWalletTransferDraft> = _draft.asStateFlow()

    private val _submissionState =
        MutableStateFlow<RemoteTransferSubmissionPhase>(RemoteTransferSubmissionPhase.DraftNotSubmitted())
    val submissionState: StateFlow<RemoteTransferSubmissionPhase> = _submissionState.asStateFlow()

    private data class AttemptSemanticSignature(
        val fromWalletId: Long?,
        val toWalletId: Long?,
        val amountInput: String,
        val normalizedNote: String?
    )

    private val submissionLock = Any()
    private var loadedSessionOwner: AuthSessionSnapshot? = null
    private var selectedHistoryWalletId: Long? = null
    private var lastAttemptSignature: AttemptSemanticSignature? = null
    private var completedDraftLocked: Boolean = false

    private var activeWalletsJob: Job? = null
    private var activeHistoryJob: Job? = null
    private var activeDetailJob: Job? = null
    private var activeSubmitJob: Job? = null
    private var activeReconcileJob: Job? = null

    private var sessionRevision = 0L
    private var walletsRequestToken = 0L
    private var historyRequestToken = 0L
    private var detailRequestToken = 0L

    fun checkSessionAndLoad(forceRefresh: Boolean = false) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        val alreadyReady = !forceRefresh &&
            loadedSessionOwner?.sameLogin(currentSession) == true &&
            _walletsState.value is RemoteTransferWalletsUiState.Ready &&
            (_historyState.value is RemoteTransferHistoryUiState.Loaded ||
                _historyState.value is RemoteTransferHistoryUiState.Empty)
        if (alreadyReady) return

        loadedSessionOwner = currentSession
        loadWalletsInternal(currentSession)
        loadHistoryInternal(currentSession, walletId = selectedHistoryWalletId)
    }

    fun refreshAll() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        loadedSessionOwner = currentSession
        loadWalletsInternal(currentSession)
        loadHistoryInternal(currentSession, walletId = selectedHistoryWalletId)
    }

    fun refreshWallets() {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        loadedSessionOwner = currentSession
        loadWalletsInternal(currentSession)
    }

    fun selectHistoryWalletFilter(walletId: Long?) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        selectedHistoryWalletId = walletId
        loadedSessionOwner = currentSession
        loadHistoryInternal(currentSession, walletId = walletId)
    }

    fun loadTransferDetail(transferId: Long) {
        val currentSession = sessionProvider()
        if (currentSession == null) {
            clearForLogout()
            return
        }
        if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
            clearForSessionSwitch()
        }
        if (transferId <= 0L) {
            _detailState.value = RemoteTransferDetailUiState.NotFound
            return
        }
        loadedSessionOwner = currentSession
        activeDetailJob?.cancel()
        val requestToken = ++detailRequestToken
        val capturedRevision = sessionRevision
        activeDetailJob = viewModelScope.launch(dispatcher) {
            _detailState.value = RemoteTransferDetailUiState.Loading(transferId)
            val result = transferRepository.getTransfer(transferId, boundSession = currentSession)
            if (requestToken != detailRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(currentSession)) {
                clearForSessionSwitch()
                return@launch
            }
            _detailState.value = when (result) {
                is WalletTransferResult.Success -> RemoteTransferDetailUiState.Loaded(result.data)
                WalletTransferResult.AuthenticationRequired -> RemoteTransferDetailUiState.AuthenticationRequired
                WalletTransferResult.SessionChanged -> RemoteTransferDetailUiState.SessionChanged
                WalletTransferResult.Forbidden -> RemoteTransferDetailUiState.Forbidden
                WalletTransferResult.NotFound -> RemoteTransferDetailUiState.NotFound
                WalletTransferResult.NetworkError -> RemoteTransferDetailUiState.NetworkError
                is WalletTransferResult.ServerError -> RemoteTransferDetailUiState.ServerError(result.statusCode)
                is WalletTransferResult.RateLimited -> RemoteTransferDetailUiState.ServerError(429)
                is WalletTransferResult.ValidationError,
                is WalletTransferResult.Conflict,
                is WalletTransferResult.UncertainOutcome,
                WalletTransferResult.InvalidResponse -> RemoteTransferDetailUiState.InvalidResponse
            }
        }
    }

    fun dismissTransferDetail() {
        detailRequestToken++
        activeDetailJob?.cancel()
        activeDetailJob = null
        _detailState.value = RemoteTransferDetailUiState.Idle
    }

    fun selectFromWallet(walletId: Long?) {
        updateDraftInternal { it.copy(fromWalletId = walletId) }
    }

    fun selectToWallet(walletId: Long?) {
        updateDraftInternal { it.copy(toWalletId = walletId) }
    }

    fun updateAmountInput(input: String) {
        updateDraftInternal { it.copy(amountInput = input) }
    }

    fun updateNoteInput(input: String) {
        updateDraftInternal { it.copy(noteInput = input) }
    }

    fun startNewDraft() {
        synchronized(submissionLock) {
            if (_submissionState.value is RemoteTransferSubmissionPhase.Sending) return
            val current = _draft.value
            lastAttemptSignature = null
            completedDraftLocked = false
            _draft.value = RemoteWalletTransferDraft(
                fromWalletId = current.fromWalletId,
                toWalletId = current.toWalletId,
                amountInput = "",
                noteInput = "",
                clientUuid = uuidGenerator()
            )
            _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted()
        }
    }

    fun regenerateClientUuid() {
        synchronized(submissionLock) {
            if (_submissionState.value is RemoteTransferSubmissionPhase.Sending) return
            lastAttemptSignature = null
            completedDraftLocked = false
            _draft.value = _draft.value.copy(clientUuid = uuidGenerator())
            _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted()
        }
    }

    private fun updateDraftInternal(transform: (RemoteWalletTransferDraft) -> RemoteWalletTransferDraft) {
        synchronized(submissionLock) {
            if (_submissionState.value is RemoteTransferSubmissionPhase.Sending) return
            val current = _draft.value
            val next = transform(current)
            val nextSignature = semanticSignature(next)
            val mustRotateUuid = completedDraftLocked ||
                (lastAttemptSignature != null && nextSignature != lastAttemptSignature)
            if (mustRotateUuid) {
                lastAttemptSignature = null
                completedDraftLocked = false
                _draft.value = next.copy(clientUuid = uuidGenerator())
                _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted()
            } else {
                _draft.value = next
                if (_submissionState.value is RemoteTransferSubmissionPhase.DraftNotSubmitted ||
                    _submissionState.value is RemoteTransferSubmissionPhase.ConfirmationPending
                ) {
                    _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted()
                }
            }
        }
    }

    fun requestConfirmation() {
        synchronized(submissionLock) {
            val currentSession = sessionProvider()
            if (currentSession == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !currentSession.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_submissionState.value is RemoteTransferSubmissionPhase.Sending) return
            if (completedDraftLocked ||
                _submissionState.value is RemoteTransferSubmissionPhase.ConfirmedSuccess ||
                (_submissionState.value as? RemoteTransferSubmissionPhase.ExplicitlyReconciled)?.foundTransfer != null
            ) {
                return
            }

            val currentDraft = ensureValidUuid(_draft.value)
            if (currentDraft != _draft.value) {
                _draft.value = currentDraft
            }

            when (val validation = validateDraftForSession(currentDraft)) {
                is DraftValidationResult.Invalid -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted(validation.error)
                }
                is DraftValidationResult.Valid -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmationPending(validation.summary)
                }
            }
        }
    }

    fun dismissConfirmation() {
        synchronized(submissionLock) {
            if (_submissionState.value is RemoteTransferSubmissionPhase.ConfirmationPending) {
                _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted()
            }
        }
    }

    fun confirmAndSendTransfer() {
        val currentSession: AuthSessionSnapshot
        val summary: RemoteTransferConfirmationSummary
        val currentDraftSnapshot: RemoteWalletTransferDraft
        val capturedRevision: Long

        synchronized(submissionLock) {
            val session = sessionProvider()
            if (session == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !session.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_submissionState.value is RemoteTransferSubmissionPhase.Sending) return
            if (completedDraftLocked) return

            val pending = _submissionState.value as? RemoteTransferSubmissionPhase.ConfirmationPending
                ?: return

            currentDraftSnapshot = _draft.value
            val revalidated = validateDraftForSession(currentDraftSnapshot)
            if (revalidated is DraftValidationResult.Invalid) {
                _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted(revalidated.error)
                return
            }

            summary = (revalidated as DraftValidationResult.Valid).summary
            if (summary.clientUuid != pending.summary.clientUuid) {
                _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted(
                    "Thông tin chuyển tiền vừa thay đổi. Vui lòng xác nhận lại."
                )
                return
            }

            currentSession = session
            loadedSessionOwner = session
            lastAttemptSignature = semanticSignature(currentDraftSnapshot)
            capturedRevision = sessionRevision
            _submissionState.value = RemoteTransferSubmissionPhase.Sending(summary.clientUuid)
        }

        activeSubmitJob = viewModelScope.launch(dispatcher) {
            val result = transferRepository.createTransfer(
                input = CreateWalletTransferInput(
                    fromWalletId = summary.fromWallet.walletId,
                    toWalletId = summary.toWallet.walletId,
                    amount = summary.amount,
                    clientUuid = summary.clientUuid,
                    note = summary.normalizedNote
                ),
                boundSession = currentSession
            )

            if (capturedRevision != sessionRevision) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(currentSession)) {
                clearForSessionSwitch()
                return@launch
            }

            when (result) {
                is WalletTransferResult.Success -> {
                    synchronized(submissionLock) {
                        completedDraftLocked = true
                        _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedSuccess(
                            transfer = result.data.transfer,
                            idempotencyReplayed = result.data.idempotencyReplayed,
                            balanceRefreshPending = true
                        )
                    }
                    reloadAfterCommittedTransfer(activeSession, isReconciliation = false)
                }
                is WalletTransferResult.UncertainOutcome -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.UncertainOutcome(
                        clientUuid = summary.clientUuid,
                        message = result.message
                    )
                }
                is WalletTransferResult.Conflict -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.CONFLICT,
                        statusCode = 409,
                        message = result.message
                            ?: "Máy chủ từ chối chuyển tiền do xung đột trạng thái ví hoặc số dư không đủ.",
                        allowSameUuidRetry = false
                    )
                    // Refresh authoritative balances/metadata in case server balance or archive status changed.
                    loadWalletsInternal(activeSession)
                }
                is WalletTransferResult.ValidationError -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.VALIDATION_ERROR,
                        statusCode = 400,
                        message = result.message ?: "Thông tin chuyển tiền không được máy chủ chấp nhận.",
                        allowSameUuidRetry = false
                    )
                }
                WalletTransferResult.NotFound -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.NOT_FOUND,
                        statusCode = 404,
                        message = "Không tìm thấy ví nguồn hoặc ví nhận trên máy chủ.",
                        allowSameUuidRetry = false
                    )
                }
                WalletTransferResult.Forbidden -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.FORBIDDEN,
                        statusCode = 403,
                        message = "Tài khoản không có quyền thực hiện chuyển tiền cho ví này.",
                        allowSameUuidRetry = false
                    )
                }
                WalletTransferResult.AuthenticationRequired -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.AUTHENTICATION_REQUIRED,
                        statusCode = 401,
                        message = "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại trước khi thực hiện giao dịch.",
                        allowSameUuidRetry = false
                    )
                }
                is WalletTransferResult.RateLimited -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.RATE_LIMITED,
                        statusCode = 429,
                        message = result.message
                            ?: "Bạn thao tác quá nhanh (429). Vui lòng chờ giây lát rồi thử lại.",
                        allowSameUuidRetry = true
                    )
                }
                is WalletTransferResult.ServerError -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.SERVER_ERROR,
                        statusCode = result.statusCode,
                        message = result.message
                            ?: "Máy chủ gặp lỗi (${result.statusCode}). Giao dịch chưa được xác nhận; hãy kiểm tra lịch sử trước khi thử lại.",
                        allowSameUuidRetry = true
                    )
                }
                WalletTransferResult.NetworkError -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.UncertainOutcome(
                        clientUuid = summary.clientUuid,
                        message = "Không thể hoàn tất kết nối trước khi nhận phản hồi từ máy chủ."
                    )
                }
                WalletTransferResult.InvalidResponse -> {
                    _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                        reason = TransferRejectionReason.INVALID_RESPONSE,
                        message = "Phản hồi từ máy chủ không hợp lệ. Vui lòng kiểm tra lại lịch sử chuyển ví.",
                        allowSameUuidRetry = true
                    )
                }
                WalletTransferResult.SessionChanged -> {
                    clearForSessionSwitch()
                }
            }
        }
    }

    fun reconcileUncertainTransfer() {
        val currentSession: AuthSessionSnapshot
        val targetUuid: String
        val capturedRevision: Long

        synchronized(submissionLock) {
            val session = sessionProvider()
            if (session == null) {
                clearForLogout()
                return
            }
            if (loadedSessionOwner != null && !session.sameLogin(loadedSessionOwner)) {
                clearForSessionSwitch()
                return
            }
            if (_submissionState.value is RemoteTransferSubmissionPhase.Sending) return
            targetUuid = when (val phase = _submissionState.value) {
                is RemoteTransferSubmissionPhase.UncertainOutcome -> phase.clientUuid
                is RemoteTransferSubmissionPhase.ExplicitlyReconciled -> {
                    if (phase.foundTransfer != null) return
                    phase.clientUuid
                }
                is RemoteTransferSubmissionPhase.ConfirmedRejected -> {
                    if (!phase.allowSameUuidRetry) return
                    _draft.value.clientUuid
                }
                else -> return
            }
            currentSession = session
            capturedRevision = sessionRevision
        }

        activeReconcileJob?.cancel()
        activeReconcileJob = viewModelScope.launch(dispatcher) {
            when (val res = transferRepository.reconcileTransferByClientUuid(targetUuid, boundSession = currentSession)) {
                is WalletTransferReconciliationResult.Found -> {
                    if (capturedRevision != sessionRevision) return@launch
                    val activeSession = sessionProvider()
                    if (activeSession == null) {
                        clearForLogout()
                        return@launch
                    }
                    if (!activeSession.sameLogin(currentSession)) {
                        clearForSessionSwitch()
                        return@launch
                    }
                    synchronized(submissionLock) {
                        completedDraftLocked = true
                        _submissionState.value = RemoteTransferSubmissionPhase.ExplicitlyReconciled(
                            clientUuid = targetUuid,
                            foundTransfer = res.transfer,
                            message = "Đã đối chiếu: máy chủ đã ghi nhận giao dịch chuyển ví này."
                        )
                    }
                    reloadAfterCommittedTransfer(activeSession, isReconciliation = true)
                }
                is WalletTransferReconciliationResult.NotFoundInHistory -> {
                    if (capturedRevision != sessionRevision) return@launch
                    val activeSession = sessionProvider()
                    if (activeSession == null) {
                        clearForLogout()
                        return@launch
                    }
                    if (!activeSession.sameLogin(currentSession)) {
                        clearForSessionSwitch()
                        return@launch
                    }
                    _submissionState.value = RemoteTransferSubmissionPhase.ExplicitlyReconciled(
                        clientUuid = targetUuid,
                        foundTransfer = null,
                        message = "Không tìm thấy giao dịch với mã đồng bộ này trong danh sách lịch sử hiện tại (${res.inspectedCount} bản ghi). Bạn có thể thử gửi lại với cùng mã giao dịch."
                    )
                    loadHistoryInternal(activeSession, walletId = selectedHistoryWalletId)
                }
                is WalletTransferReconciliationResult.Failed -> {
                    if (capturedRevision != sessionRevision) return@launch
                    val activeSession = sessionProvider()
                    if (activeSession == null) {
                        clearForLogout()
                        return@launch
                    }
                    if (!activeSession.sameLogin(currentSession)) {
                        clearForSessionSwitch()
                        return@launch
                    }
                    when (res.failure) {
                        WalletTransferResult.AuthenticationRequired -> {
                            _submissionState.value = RemoteTransferSubmissionPhase.ConfirmedRejected(
                                reason = TransferRejectionReason.AUTHENTICATION_REQUIRED,
                                statusCode = 401,
                                message = "Phiên đăng nhập đã hết hạn khi kiểm tra trạng thái. Vui lòng đăng nhập lại.",
                                allowSameUuidRetry = false
                            )
                        }
                        WalletTransferResult.SessionChanged -> clearForSessionSwitch()
                        else -> {
                            _submissionState.value = RemoteTransferSubmissionPhase.UncertainOutcome(
                                clientUuid = targetUuid,
                                message = "Không thể kiểm tra lịch sử từ máy chủ lúc này. Hãy thử đối chiếu lại."
                            )
                        }
                    }
                }
            }
        }
    }

    private suspend fun reloadAfterCommittedTransfer(
        activeSession: AuthSessionSnapshot,
        isReconciliation: Boolean
    ) {
        val capturedRevision = sessionRevision
        val walletResult = walletRepository.load(includeArchived = true)
        if (capturedRevision != sessionRevision) return
        val currentAfterWallets = sessionProvider()
        if (currentAfterWallets == null) {
            clearForLogout()
            return
        }
        if (!currentAfterWallets.sameLogin(activeSession)) {
            clearForSessionSwitch()
            return
        }

        val balanceRefreshError = applyWalletsResult(walletResult)

        if (isReconciliation) {
            val currentPhase = _submissionState.value
            if (currentPhase is RemoteTransferSubmissionPhase.ExplicitlyReconciled) {
                _submissionState.value = currentPhase.copy(balanceRefreshError = balanceRefreshError)
            }
        } else {
            val currentPhase = _submissionState.value
            if (currentPhase is RemoteTransferSubmissionPhase.ConfirmedSuccess) {
                _submissionState.value = currentPhase.copy(
                    balanceRefreshPending = false,
                    balanceRefreshError = balanceRefreshError
                )
            }
        }

        val historyResult = transferRepository.listTransfers(
            walletId = selectedHistoryWalletId,
            boundSession = activeSession
        )
        if (capturedRevision != sessionRevision) return
        val currentAfterHistory = sessionProvider()
        if (currentAfterHistory == null) {
            clearForLogout()
            return
        }
        if (!currentAfterHistory.sameLogin(activeSession)) {
            clearForSessionSwitch()
            return
        }
        applyHistoryResult(historyResult, selectedHistoryWalletId)
    }

    private fun loadWalletsInternal(session: AuthSessionSnapshot) {
        activeWalletsJob?.cancel()
        val requestToken = ++walletsRequestToken
        val capturedRevision = sessionRevision
        activeWalletsJob = viewModelScope.launch(dispatcher) {
            _walletsState.value = RemoteTransferWalletsUiState.Loading
            val result = walletRepository.load(includeArchived = true)
            if (requestToken != walletsRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(session)) {
                clearForSessionSwitch()
                return@launch
            }
            applyWalletsResult(result)
        }
    }

    private fun applyWalletsResult(result: RemoteFinanceWalletState): String? {
        var balanceError: String? = null
        _walletsState.value = when (result) {
            is RemoteFinanceWalletState.Success -> {
                val activeOnly = result.items.filter { it.metadata.active && !it.metadata.archived }
                RemoteTransferWalletsUiState.Ready(
                    allWallets = result.items,
                    activeWallets = activeOnly,
                    balancesAvailable = true,
                    userEmail = userEmailProvider()
                )
            }
            is RemoteFinanceWalletState.BalancesUnavailable -> {
                balanceError = "Không thể tải lại số dư chính xác từ máy chủ."
                val wrapped = result.wallets.map { RemoteWalletWithBalance(metadata = it, balance = null) }
                val activeOnly = wrapped.filter { it.metadata.active && !it.metadata.archived }
                RemoteTransferWalletsUiState.Ready(
                    allWallets = wrapped,
                    activeWallets = activeOnly,
                    balancesAvailable = false,
                    unavailableReason = result.reason,
                    userEmail = userEmailProvider()
                )
            }
            RemoteFinanceWalletState.AuthenticationRequired -> {
                balanceError = "Phiên đăng nhập hết hạn khi tải lại số dư."
                RemoteTransferWalletsUiState.AuthenticationRequired
            }
            RemoteFinanceWalletState.SessionChanged -> {
                balanceError = "Phiên làm việc đã thay đổi."
                RemoteTransferWalletsUiState.SessionChanged
            }
            RemoteFinanceWalletState.Forbidden -> {
                balanceError = "Không có quyền tải lại số dư."
                RemoteTransferWalletsUiState.Forbidden
            }
            RemoteFinanceWalletState.NetworkError -> {
                balanceError = "Mất kết nối khi tải lại số dư máy chủ."
                RemoteTransferWalletsUiState.NetworkError
            }
            is RemoteFinanceWalletState.ServerError -> {
                balanceError = "Máy chủ lỗi (${result.statusCode}) khi tải lại số dư."
                RemoteTransferWalletsUiState.ServerError(result.statusCode)
            }
            RemoteFinanceWalletState.InvalidResponse,
            is RemoteFinanceWalletState.ValidationError,
            RemoteFinanceWalletState.NotFound,
            RemoteFinanceWalletState.Conflict -> {
                balanceError = "Dữ liệu số dư trả về không hợp lệ."
                RemoteTransferWalletsUiState.InvalidResponse
            }
            RemoteFinanceWalletState.Idle,
            RemoteFinanceWalletState.Loading -> RemoteTransferWalletsUiState.Loading
        }
        return balanceError
    }

    private fun loadHistoryInternal(session: AuthSessionSnapshot, walletId: Long?) {
        activeHistoryJob?.cancel()
        val requestToken = ++historyRequestToken
        val capturedRevision = sessionRevision
        activeHistoryJob = viewModelScope.launch(dispatcher) {
            _historyState.value = RemoteTransferHistoryUiState.Loading
            val result = transferRepository.listTransfers(walletId = walletId, boundSession = session)
            if (requestToken != historyRequestToken || capturedRevision != sessionRevision) {
                return@launch
            }
            val activeSession = sessionProvider()
            if (activeSession == null) {
                clearForLogout()
                return@launch
            }
            if (!activeSession.sameLogin(session)) {
                clearForSessionSwitch()
                return@launch
            }
            applyHistoryResult(result, walletId)
        }
    }

    private fun applyHistoryResult(
        result: WalletTransferResult<List<RemoteWalletTransfer>>,
        walletId: Long?
    ) {
        _historyState.value = when (result) {
            is WalletTransferResult.Success -> {
                if (result.data.isEmpty()) {
                    RemoteTransferHistoryUiState.Empty(selectedWalletId = walletId)
                } else {
                    RemoteTransferHistoryUiState.Loaded(
                        transfers = result.data,
                        selectedWalletId = walletId
                    )
                }
            }
            WalletTransferResult.AuthenticationRequired -> RemoteTransferHistoryUiState.AuthenticationRequired
            WalletTransferResult.SessionChanged -> RemoteTransferHistoryUiState.SessionChanged
            WalletTransferResult.Forbidden -> RemoteTransferHistoryUiState.Forbidden
            WalletTransferResult.NotFound -> RemoteTransferHistoryUiState.NotFound
            is WalletTransferResult.ValidationError -> RemoteTransferHistoryUiState.ValidationError(
                result.message ?: "Tham số lọc lịch sử chuyển ví không hợp lệ."
            )
            is WalletTransferResult.RateLimited -> RemoteTransferHistoryUiState.RateLimited(
                result.message ?: "Quá nhiều yêu cầu tải lịch sử. Vui lòng thử lại sau."
            )
            WalletTransferResult.NetworkError -> RemoteTransferHistoryUiState.NetworkError
            is WalletTransferResult.ServerError -> RemoteTransferHistoryUiState.ServerError(result.statusCode)
            is WalletTransferResult.Conflict,
            is WalletTransferResult.UncertainOutcome,
            WalletTransferResult.InvalidResponse -> RemoteTransferHistoryUiState.InvalidResponse
        }
    }

    fun clearForLogout() {
        synchronized(submissionLock) {
            sessionRevision++
            walletsRequestToken++
            historyRequestToken++
            detailRequestToken++
            activeWalletsJob?.cancel()
            activeHistoryJob?.cancel()
            activeDetailJob?.cancel()
            activeSubmitJob?.cancel()
            activeReconcileJob?.cancel()
            activeWalletsJob = null
            activeHistoryJob = null
            activeDetailJob = null
            activeSubmitJob = null
            activeReconcileJob = null
            loadedSessionOwner = null
            selectedHistoryWalletId = null
            lastAttemptSignature = null
            completedDraftLocked = false
            transferRepository.clearInMemoryState()
            walletRepository.clearInMemoryState()
            _walletsState.value = RemoteTransferWalletsUiState.AuthenticationRequired
            _historyState.value = RemoteTransferHistoryUiState.AuthenticationRequired
            _detailState.value = RemoteTransferDetailUiState.AuthenticationRequired
            _draft.value = RemoteWalletTransferDraft(clientUuid = uuidGenerator())
            _submissionState.value = RemoteTransferSubmissionPhase.DraftNotSubmitted()
        }
    }

    private fun clearForSessionSwitch() {
        synchronized(submissionLock) {
            sessionRevision++
            walletsRequestToken++
            historyRequestToken++
            detailRequestToken++
            activeWalletsJob?.cancel()
            activeHistoryJob?.cancel()
            activeDetailJob?.cancel()
            activeSubmitJob?.cancel()
            activeReconcileJob?.cancel()
            activeWalletsJob = null
            activeHistoryJob = null
            activeDetailJob = null
            activeSubmitJob = null
            activeReconcileJob = null
            loadedSessionOwner = null
            selectedHistoryWalletId = null
            lastAttemptSignature = null
            completedDraftLocked = false
            transferRepository.clearInMemoryState()
            walletRepository.clearInMemoryState()
            _walletsState.value = RemoteTransferWalletsUiState.SessionChanged
            _historyState.value = RemoteTransferHistoryUiState.SessionChanged
            _detailState.value = RemoteTransferDetailUiState.SessionChanged
            _draft.value = RemoteWalletTransferDraft(clientUuid = uuidGenerator())
            _submissionState.value = RemoteTransferSubmissionPhase.SessionChanged(
                "Phiên đăng nhập đã thay đổi. Dữ liệu chuyển ví cũ đã được xóa để bảo vệ an toàn tài chính."
            )
        }
    }

    private fun ensureValidUuid(draft: RemoteWalletTransferDraft): RemoteWalletTransferDraft {
        val cleaned = draft.clientUuid.trim()
        return if (isValidCanonicalLowercaseUuidV4(cleaned)) {
            if (cleaned == draft.clientUuid) draft else draft.copy(clientUuid = cleaned)
        } else {
            draft.copy(clientUuid = uuidGenerator())
        }
    }

    private fun semanticSignature(draft: RemoteWalletTransferDraft): AttemptSemanticSignature =
        AttemptSemanticSignature(
            fromWalletId = draft.fromWalletId,
            toWalletId = draft.toWalletId,
            amountInput = draft.amountInput.trim(),
            normalizedNote = normalizeTransferNote(draft.noteInput)
        )

    private sealed interface DraftValidationResult {
        data class Valid(val summary: RemoteTransferConfirmationSummary) : DraftValidationResult
        data class Invalid(val error: String) : DraftValidationResult
    }

    /**
     * Enforces all 10 mandatory client-side financial validations before POST.
     */
    private fun validateDraftForSession(draft: RemoteWalletTransferDraft): DraftValidationResult {
        val walletsReady = _walletsState.value as? RemoteTransferWalletsUiState.Ready
            ?: return DraftValidationResult.Invalid(
                "Chưa tải được danh sách ví và số dư từ máy chủ. Hãy tải lại trước khi chuyển tiền."
            )

        // 1 & 2. Positive fromWalletId & toWalletId
        val fromId = draft.fromWalletId
        if (fromId == null || fromId <= 0L) {
            return DraftValidationResult.Invalid("Vui lòng chọn ví nguồn.")
        }
        val toId = draft.toWalletId
        if (toId == null || toId <= 0L) {
            return DraftValidationResult.Invalid("Vui lòng chọn ví nhận.")
        }

        // 3. Source != Destination
        if (fromId == toId) {
            return DraftValidationResult.Invalid("Ví nguồn và ví nhận phải khác nhau.")
        }

        // 4. Both belong to authenticated account (resolved from session-bound remote wallet list)
        val fromEntry = walletsReady.allWallets.firstOrNull { it.metadata.walletId == fromId }
            ?: return DraftValidationResult.Invalid("Ví nguồn không thuộc tài khoản hiện tại hoặc không còn tồn tại.")
        val toEntry = walletsReady.allWallets.firstOrNull { it.metadata.walletId == toId }
            ?: return DraftValidationResult.Invalid("Ví nhận không thuộc tài khoản hiện tại hoặc không còn tồn tại.")

        // 5. Both active and not archived
        if (!fromEntry.metadata.active || fromEntry.metadata.archived) {
            return DraftValidationResult.Invalid("Ví nguồn đã được lưu trữ, không thể thực hiện chuyển tiền.")
        }
        if (!toEntry.metadata.active || toEntry.metadata.archived) {
            return DraftValidationResult.Invalid("Ví nhận đã được lưu trữ, không thể nhận tiền.")
        }

        // 6 & 7. Positive whole-number VND amount <= 999_999_999_999_999L
        val rawAmount = draft.amountInput.trim()
        if (rawAmount.isEmpty()) {
            return DraftValidationResult.Invalid("Vui lòng nhập số tiền chuyển (VND).")
        }
        if (rawAmount.any { !it.isDigit() }) {
            return DraftValidationResult.Invalid(
                if (rawAmount.contains('.') || rawAmount.contains(',')) {
                    "Số tiền chuyển phải là số nguyên VND, không chứa phần thập phân."
                } else {
                    "Số tiền chuyển chỉ được phép nhập chữ số nguyên dương (VND)."
                }
            )
        }
        val parsedDecimal = runCatching { BigDecimal(rawAmount) }.getOrNull()
            ?: return DraftValidationResult.Invalid("Số tiền chuyển không hợp lệ.")
        if (parsedDecimal < BigDecimal.ONE) {
            return DraftValidationResult.Invalid("Số tiền chuyển phải lớn hơn 0đ.")
        }
        if (parsedDecimal > BigDecimal.valueOf(MAX_WALLET_TRANSFER_VND)) {
            return DraftValidationResult.Invalid("Số tiền chuyển không được vượt quá 999.999.999.999.999đ.")
        }
        val amount = parsedDecimal.longValueExact()

        // 8. Optional note length <= 500
        val normalizedNote = normalizeTransferNote(draft.noteInput)
        if (normalizedNote != null && normalizedNote.length > MAX_WALLET_TRANSFER_NOTE_LENGTH) {
            return DraftValidationResult.Invalid("Ghi chú không được vượt quá 500 ký tự.")
        }

        // 9. Source (and destination if known) calculationStatus == AVAILABLE
        val fromBalance = fromEntry.balance
        if (!walletsReady.balancesAvailable || fromBalance == null) {
            return DraftValidationResult.Invalid(
                "Số dư ví nguồn từ máy chủ hiện chưa khả dụng. Vui lòng làm mới số dư trước khi chuyển tiền."
            )
        }
        when (fromBalance.calculationStatus) {
            RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT ->
                return DraftValidationResult.Invalid(
                    "Ví nguồn đang có giao dịch số lẻ thập phân VND nên số dư không khả dụng. Không thể chuyển tiền."
                )
            RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW ->
                return DraftValidationResult.Invalid(
                    "Số dư ví nguồn đang vượt giới hạn tính toán VND nên không khả dụng. Không thể chuyển tiền."
                )
            RemoteBalanceCalculationStatus.AVAILABLE -> Unit
        }
        val currentSourceBalance = fromBalance.currentBalance
            ?: return DraftValidationResult.Invalid("Số dư ví nguồn hiện không khả dụng.")

        val toBalance = toEntry.balance
        if (toBalance != null) {
            when (toBalance.calculationStatus) {
                RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT ->
                    return DraftValidationResult.Invalid(
                        "Ví nhận đang có giao dịch số lẻ thập phân VND nên không thể nhận tiền."
                    )
                RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW ->
                    return DraftValidationResult.Invalid(
                        "Số dư ví nhận đang vượt giới hạn tính toán VND nên không thể nhận tiền."
                    )
                RemoteBalanceCalculationStatus.AVAILABLE -> Unit
            }
        }

        // 10. Source currentBalance >= amount & destination Long.MAX_VALUE overflow protection
        if (currentSourceBalance < amount) {
            return DraftValidationResult.Invalid(
                "Ví nguồn không đủ số dư (hiện có ${money(currentSourceBalance)})."
            )
        }
        val currentDestBalance = toBalance?.currentBalance
        if (currentDestBalance != null &&
            BigDecimal.valueOf(currentDestBalance).add(BigDecimal.valueOf(amount)) > BigDecimal.valueOf(Long.MAX_VALUE)
        ) {
            return DraftValidationResult.Invalid(
                "Số tiền chuyển sẽ làm vượt giới hạn số dư tối đa của ví nhận."
            )
        }

        return DraftValidationResult.Valid(
            RemoteTransferConfirmationSummary(
                fromWallet = fromEntry.metadata,
                toWallet = toEntry.metadata,
                fromCurrentBalance = currentSourceBalance,
                amount = amount,
                normalizedNote = normalizedNote,
                clientUuid = draft.clientUuid
            )
        )
    }

    override fun onCleared() {
        activeWalletsJob?.cancel()
        activeHistoryJob?.cancel()
        activeDetailJob?.cancel()
        activeSubmitJob?.cancel()
        activeReconcileJob?.cancel()
        super.onCleared()
    }
}
