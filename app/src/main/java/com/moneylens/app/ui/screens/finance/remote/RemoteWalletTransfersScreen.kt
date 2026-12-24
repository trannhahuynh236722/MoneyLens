package com.moneylens.app.ui.screens.finance.remote

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.MAX_WALLET_TRANSFER_NOTE_LENGTH
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteFinanceWallet
import com.moneylens.app.data.RemoteWalletTransfer
import com.moneylens.app.data.RemoteWalletWithBalance
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.money
import com.moneylens.app.ui.components.FigmaAsset
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSuccess
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class TransferScreenTab {
    CREATE,
    HISTORY
}

private enum class WalletPickerTarget {
    FROM,
    TO
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteWalletTransfersScreen(
    initialShowHistory: Boolean = false,
    onBack: () -> Unit,
    onLogin: () -> Unit = {},
    viewModel: RemoteWalletTransfersViewModel = viewModel()
) {
    val currentRemoteSession = AuthSessionStore.snapshotOrNull()
    val walletsState by viewModel.walletsState.collectAsState()
    val historyState by viewModel.historyState.collectAsState()
    val detailState by viewModel.detailState.collectAsState()
    val draft by viewModel.draft.collectAsState()
    val submissionState by viewModel.submissionState.collectAsState()

    var activeTab by rememberSaveable {
        mutableStateOf(if (initialShowHistory) TransferScreenTab.HISTORY else TransferScreenTab.CREATE)
    }
    var pickerTarget by remember { mutableStateOf<WalletPickerTarget?>(null) }

    LaunchedEffect(currentRemoteSession?.loginId) {
        if (currentRemoteSession == null) {
            viewModel.clearForLogout()
        } else {
            viewModel.checkSessionAndLoad()
        }
    }

    val allWalletsMap = remember(walletsState) {
        (walletsState as? RemoteTransferWalletsUiState.Ready)
            ?.allWallets
            ?.associateBy { it.metadata.walletId }
            ?: emptyMap()
    }

    MoneyLensBackground {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier
                                .size(40.dp)
                                .semantics { contentDescription = "Quay lại" }
                        ) {
                            FigmaAsset(
                                "2d88a.svg",
                                Modifier.size(9.dp, 18.dp),
                                MaterialTheme.colorScheme.onBackground
                            )
                        }
                        Text(
                            "Chuyển ví máy chủ",
                            fontSize = 22.sp,
                            lineHeight = 30.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = { viewModel.refreshAll() }) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Làm mới",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Default.Cloud,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Ví máy chủ · Bất biến & không ảnh hưởng ví cục bộ trên thiết bị",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = activeTab == TransferScreenTab.CREATE,
                        onClick = { activeTab = TransferScreenTab.CREATE },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        icon = {
                            Icon(
                                Icons.Default.SwapHoriz,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    ) {
                        Text("Chuyển tiền", fontSize = 12.sp)
                    }
                    SegmentedButton(
                        selected = activeTab == TransferScreenTab.HISTORY,
                        onClick = { activeTab = TransferScreenTab.HISTORY },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        icon = {
                            Icon(
                                Icons.Default.History,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    ) {
                        Text("Lịch sử", fontSize = 12.sp)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp)
            ) {
                when (activeTab) {
                    TransferScreenTab.CREATE -> TransferCreateTab(
                        walletsState = walletsState,
                        draft = draft,
                        submissionState = submissionState,
                        allWalletsMap = allWalletsMap,
                        onRefresh = { viewModel.refreshAll() },
                        onLogin = onLogin,
                        onPickFromWallet = { pickerTarget = WalletPickerTarget.FROM },
                        onPickToWallet = { pickerTarget = WalletPickerTarget.TO },
                        onAmountChange = { viewModel.updateAmountInput(it) },
                        onNoteChange = { viewModel.updateNoteInput(it) },
                        onRequestConfirmation = { viewModel.requestConfirmation() },
                        onReconcile = { viewModel.reconcileUncertainTransfer() },
                        onStartNewDraft = { viewModel.startNewDraft() },
                        onRegenerateUuid = { viewModel.regenerateClientUuid() },
                        onOpenHistory = { activeTab = TransferScreenTab.HISTORY }
                    )

                    TransferScreenTab.HISTORY -> TransferHistoryTab(
                        walletsState = walletsState,
                        historyState = historyState,
                        allWalletsMap = allWalletsMap,
                        onSelectWalletFilter = { viewModel.selectHistoryWalletFilter(it) },
                        onRefresh = { viewModel.refreshAll() },
                        onLogin = onLogin,
                        onOpenDetail = { viewModel.loadTransferDetail(it.transferId) }
                    )
                }
            }
        }
    }

    val activePicker = pickerTarget
    val readyWallets = walletsState as? RemoteTransferWalletsUiState.Ready
    if (activePicker != null && readyWallets != null) {
        RemoteTransferWalletPickerSheet(
            target = activePicker,
            activeWallets = readyWallets.activeWallets,
            balancesAvailable = readyWallets.balancesAvailable,
            selectedFromId = draft.fromWalletId,
            selectedToId = draft.toWalletId,
            onSelect = { walletId ->
                when (activePicker) {
                    WalletPickerTarget.FROM -> viewModel.selectFromWallet(walletId)
                    WalletPickerTarget.TO -> viewModel.selectToWallet(walletId)
                }
                pickerTarget = null
            },
            onDismiss = { pickerTarget = null }
        )
    }

    val pendingConfirmation = submissionState as? RemoteTransferSubmissionPhase.ConfirmationPending
    if (pendingConfirmation != null) {
        RemoteTransferConfirmationDialog(
            summary = pendingConfirmation.summary,
            onConfirm = { viewModel.confirmAndSendTransfer() },
            onDismiss = { viewModel.dismissConfirmation() }
        )
    }

    if (detailState !is RemoteTransferDetailUiState.Idle) {
        RemoteTransferDetailDialog(
            detailState = detailState,
            allWalletsMap = allWalletsMap,
            onRetry = { id -> viewModel.loadTransferDetail(id) },
            onLogin = onLogin,
            onDismiss = { viewModel.dismissTransferDetail() }
        )
    }
}

@Composable
private fun TransferCreateTab(
    walletsState: RemoteTransferWalletsUiState,
    draft: RemoteWalletTransferDraft,
    submissionState: RemoteTransferSubmissionPhase,
    allWalletsMap: Map<Long, RemoteWalletWithBalance>,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onPickFromWallet: () -> Unit,
    onPickToWallet: () -> Unit,
    onAmountChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onRequestConfirmation: () -> Unit,
    onReconcile: () -> Unit,
    onStartNewDraft: () -> Unit,
    onRegenerateUuid: () -> Unit,
    onOpenHistory: () -> Unit
) {
    when (walletsState) {
        RemoteTransferWalletsUiState.Idle,
        RemoteTransferWalletsUiState.Loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(color = MoneyLensPurple)
                    Text(
                        "Đang tải ví và số dư từ máy chủ...",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        RemoteTransferWalletsUiState.AuthenticationRequired -> {
            TransferCenterMessageCard(
                icon = Icons.Default.Lock,
                iconTint = MoneyLensPurple,
                title = "Yêu cầu đăng nhập",
                message = "Đăng nhập tài khoản để chuyển tiền giữa các ví trên máy chủ.",
                buttonLabel = "Đăng nhập",
                onAction = onLogin
            )
        }

        RemoteTransferWalletsUiState.SessionChanged -> {
            TransferCenterMessageCard(
                icon = Icons.Default.Warning,
                iconTint = MaterialTheme.colorScheme.error,
                title = "Phiên làm việc đã thay đổi",
                message = "Dữ liệu chuyển ví cũ đã được xóa để bảo vệ an toàn tài khoản.",
                buttonLabel = "Đăng nhập",
                onAction = onLogin
            )
        }

        RemoteTransferWalletsUiState.Forbidden -> {
            TransferCenterMessageCard(
                icon = Icons.Default.Warning,
                iconTint = MoneyLensError,
                title = "Từ chối truy cập",
                message = "Tài khoản không có quyền truy cập ví máy chủ.",
                buttonLabel = "Thử lại",
                onAction = onRefresh
            )
        }

        RemoteTransferWalletsUiState.NetworkError -> {
            TransferCenterMessageCard(
                icon = Icons.Default.WifiOff,
                iconTint = MaterialTheme.colorScheme.error,
                title = "Lỗi kết nối mạng",
                message = "Không thể tải danh sách ví và số dư từ máy chủ.",
                buttonLabel = "Thử lại",
                onAction = onRefresh
            )
        }

        is RemoteTransferWalletsUiState.ServerError -> {
            TransferCenterMessageCard(
                icon = Icons.Default.Warning,
                iconTint = MaterialTheme.colorScheme.error,
                title = "Lỗi máy chủ (${walletsState.statusCode})",
                message = "Máy chủ tạm thời không thể tải danh sách ví.",
                buttonLabel = "Thử lại",
                onAction = onRefresh
            )
        }

        RemoteTransferWalletsUiState.InvalidResponse -> {
            TransferCenterMessageCard(
                icon = Icons.Default.Warning,
                iconTint = MaterialTheme.colorScheme.error,
                title = "Dữ liệu ví không hợp lệ",
                message = "Phản hồi ví từ máy chủ không đúng định dạng hoặc vượt giới hạn VND.",
                buttonLabel = "Tải lại",
                onAction = onRefresh
            )
        }

        is RemoteTransferWalletsUiState.Ready -> {
            val isSending = submissionState is RemoteTransferSubmissionPhase.Sending
            val isCompleted = submissionState is RemoteTransferSubmissionPhase.ConfirmedSuccess ||
                (submissionState as? RemoteTransferSubmissionPhase.ExplicitlyReconciled)?.foundTransfer != null

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (walletsState.activeWallets.size < 2) {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text("Chưa đủ ví đang hoạt động", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            "Cần ít nhất 2 ví máy chủ đang hoạt động (chưa lưu trữ) để thực hiện chuyển tiền.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onRefresh) {
                                Text("Làm mới")
                            }
                            TextButton(onClick = onOpenHistory) {
                                Text("Xem lịch sử")
                            }
                        }
                    }
                } else {
                    if (!walletsState.balancesAvailable) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Default.Warning,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    "Số dư máy chủ chưa khả dụng. Vui lòng làm mới trước khi gửi lệnh chuyển tiền.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onRefresh) {
                                    Text("Tải lại", fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        val fromEntry = draft.fromWalletId?.let { allWalletsMap[it] }
                        val toEntry = draft.toWalletId?.let { allWalletsMap[it] }

                        WalletSelectorField(
                            label = "Ví nguồn",
                            entry = fromEntry,
                            balancesAvailable = walletsState.balancesAvailable,
                            enabled = !isSending,
                            onClick = onPickFromWallet
                        )

                        WalletSelectorField(
                            label = "Ví nhận",
                            entry = toEntry,
                            balancesAvailable = walletsState.balancesAvailable,
                            enabled = !isSending,
                            onClick = onPickToWallet
                        )

                        OutlinedTextField(
                            value = draft.amountInput,
                            onValueChange = onAmountChange,
                            enabled = !isSending,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Số tiền chuyển (VND)") },
                            placeholder = { Text("Ví dụ: 100000") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            shape = RoundedCornerShape(13.dp)
                        )

                        draft.amountInput.trim().toLongOrNull()?.takeIf { it > 0L }?.let { parsed ->
                            Text(
                                text = "Số tiền: ${money(parsed)}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MoneyLensPurple
                            )
                        }

                        OutlinedTextField(
                            value = draft.noteInput,
                            onValueChange = { if (it.length <= MAX_WALLET_TRANSFER_NOTE_LENGTH + 20) onNoteChange(it) },
                            enabled = !isSending,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Ghi chú (tùy chọn)") },
                            placeholder = { Text("Tối đa 500 ký tự") },
                            maxLines = 3,
                            shape = RoundedCornerShape(13.dp)
                        )
                        Text(
                            text = "${draft.noteInput.trim().length}/$MAX_WALLET_TRANSFER_NOTE_LENGTH ký tự · Mã đồng bộ: ${draft.clientUuid.take(12)}...",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        if (submissionState is RemoteTransferSubmissionPhase.DraftNotSubmitted &&
                            submissionState.validationError != null
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = submissionState.validationError,
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }

                        Button(
                            onClick = onRequestConfirmation,
                            enabled = !isSending && !isCompleted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp),
                            shape = RoundedCornerShape(15.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                        ) {
                            Text(
                                if (isSending) "Đang gửi lên máy chủ..." else "Kiểm tra & Xác nhận chuyển"
                            )
                        }
                    }

                    TransferSubmissionPhaseCard(
                        phase = submissionState,
                        allWalletsMap = allWalletsMap,
                        onReconcile = onReconcile,
                        onRetryConfirmation = onRequestConfirmation,
                        onStartNewDraft = onStartNewDraft,
                        onRegenerateUuid = onRegenerateUuid,
                        onRefreshBalances = onRefresh,
                        onLogin = onLogin
                    )
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun WalletSelectorField(
    label: String,
    entry: RemoteWalletWithBalance?,
    balancesAvailable: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        contentPadding = PaddingValues(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (entry == null) {
                    Text(
                        "Chọn ví máy chủ",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "${entry.metadata.name} (${entry.metadata.kind.label})",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val balanceText = when {
                        !balancesAvailable || entry.balance == null -> "Số dư: chưa tải được"
                        entry.balance.calculationStatus == RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT ->
                            "Số dư: không khả dụng (lẻ thập phân VND)"
                        entry.balance.calculationStatus == RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW ->
                            "Số dư: không khả dụng (vượt giới hạn)"
                        entry.balance.currentBalance != null ->
                            "Số dư khả dụng: ${money(entry.balance.currentBalance)}"
                        else -> "Số dư: không khả dụng"
                    }
                    Text(
                        balanceText,
                        fontSize = 11.sp,
                        color = if (entry.balance?.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                }
            }
            Text("⌄", fontSize = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun TransferSubmissionPhaseCard(
    phase: RemoteTransferSubmissionPhase,
    allWalletsMap: Map<Long, RemoteWalletWithBalance>,
    onReconcile: () -> Unit,
    onRetryConfirmation: () -> Unit,
    onStartNewDraft: () -> Unit,
    onRegenerateUuid: () -> Unit,
    onRefreshBalances: () -> Unit,
    onLogin: () -> Unit
) {
    when (phase) {
        is RemoteTransferSubmissionPhase.DraftNotSubmitted,
        is RemoteTransferSubmissionPhase.ConfirmationPending -> Unit

        is RemoteTransferSubmissionPhase.Sending -> {
            MoneyLensCard(Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), color = MoneyLensPurple)
                    Column {
                        Text("Đang xử lý chuyển tiền trên máy chủ...", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        Text(
                            "Mã đồng bộ: ${phase.clientUuid}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        is RemoteTransferSubmissionPhase.ConfirmedSuccess -> {
            val fromName = resolveWalletDisplayName(phase.transfer.fromWalletId, allWalletsMap)
            val toName = resolveWalletDisplayName(phase.transfer.toWalletId, allWalletsMap)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MoneyLensSuccess.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, MoneyLensSuccess.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MoneyLensSuccess)
                        Text(
                            if (phase.idempotencyReplayed) {
                                "Đã ghi nhận trước đó (Idempotent Replay)"
                            } else {
                                "Chuyển tiền thành công"
                            },
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = MoneyLensSuccess
                        )
                    }
                    Text("Mã chuyển ví: #${phase.transfer.transferId}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text("$fromName → $toName", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Text("Số tiền: ${money(phase.transfer.amount)}", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                    phase.transfer.note?.let {
                        Text("Ghi chú: $it", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    phase.transfer.createdAt?.let {
                        Text("Thời gian: ${formatTransferTimestamp(it)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (phase.balanceRefreshPending) {
                        Text(
                            "Đang đồng bộ lại số dư mới nhất từ máy chủ...",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    phase.balanceRefreshError?.let { err ->
                        Text(err, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = onRefreshBalances) {
                            Text("Tải lại số dư")
                        }
                    }
                    Button(
                        onClick = onStartNewDraft,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                    ) {
                        Text("Tạo giao dịch chuyển mới")
                    }
                }
            }
        }

        is RemoteTransferSubmissionPhase.UncertainOutcome -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        Text(
                            "Chưa xác định kết quả trên máy chủ",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(phase.message, fontSize = 12.sp)
                    Text(
                        "Mã đồng bộ giữ nguyên: ${phase.clientUuid}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = onReconcile,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                    ) {
                        Text("Kiểm tra lại trạng thái (GET)")
                    }
                    OutlinedButton(
                        onClick = onRetryConfirmation,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Thử gửi lại (cùng mã giao dịch)")
                    }
                    TextButton(onClick = onStartNewDraft, modifier = Modifier.fillMaxWidth()) {
                        Text("Hủy bản nháp / Tạo giao dịch mới")
                    }
                }
            }
        }

        is RemoteTransferSubmissionPhase.ExplicitlyReconciled -> {
            val found = phase.foundTransfer
            if (found != null) {
                val fromName = resolveWalletDisplayName(found.fromWalletId, allWalletsMap)
                val toName = resolveWalletDisplayName(found.toWalletId, allWalletsMap)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MoneyLensSuccess.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, MoneyLensSuccess.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Đã đối chiếu: Giao dịch đã thành công",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = MoneyLensSuccess
                        )
                        Text(phase.message, fontSize = 12.sp)
                        Text("Mã chuyển ví: #${found.transferId}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("$fromName → $toName · ${money(found.amount)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        phase.balanceRefreshError?.let { err ->
                            Text(err, fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                            OutlinedButton(onClick = onRefreshBalances) { Text("Tải lại số dư") }
                        }
                        Button(
                            onClick = onStartNewDraft,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                        ) {
                            Text("Tạo giao dịch chuyển mới")
                        }
                    }
                }
            } else {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text(
                        "Kết quả đối chiếu lịch sử",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                    Text(phase.message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onReconcile, modifier = Modifier.weight(1f)) {
                            Text("Kiểm tra lại", fontSize = 12.sp)
                        }
                        Button(
                            onClick = onRetryConfirmation,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                        ) {
                            Text("Gửi lại", fontSize = 12.sp)
                        }
                    }
                    TextButton(onClick = onStartNewDraft, modifier = Modifier.fillMaxWidth()) {
                        Text("Tạo bản nháp mới")
                    }
                }
            }
        }

        is RemoteTransferSubmissionPhase.ConfirmedRejected -> {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        buildString {
                            append("Máy chủ từ chối giao dịch")
                            phase.statusCode?.let { append(" ($it)") }
                        },
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(phase.message, fontSize = 12.sp)
                    if (phase.reason == TransferRejectionReason.AUTHENTICATION_REQUIRED) {
                        Button(onClick = onLogin) { Text("Đăng nhập lại") }
                    } else if (phase.allowSameUuidRetry) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = onReconcile, modifier = Modifier.weight(1f)) {
                                Text("Kiểm tra lịch sử", fontSize = 12.sp)
                            }
                            Button(
                                onClick = onRetryConfirmation,
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                            ) {
                                Text("Thử lại", fontSize = 12.sp)
                            }
                        }
                    } else if (phase.reason == TransferRejectionReason.CONFLICT) {
                        OutlinedButton(onClick = onRegenerateUuid) {
                            Text("Tạo mã giao dịch mới")
                        }
                    }
                }
            }
        }

        is RemoteTransferSubmissionPhase.SessionChanged -> {
            MoneyLensCard(Modifier.fillMaxWidth()) {
                Text("Phiên làm việc đã thay đổi", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(phase.message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = onLogin) { Text("Đăng nhập") }
            }
        }
    }
}

@Composable
private fun TransferHistoryTab(
    walletsState: RemoteTransferWalletsUiState,
    historyState: RemoteTransferHistoryUiState,
    allWalletsMap: Map<Long, RemoteWalletWithBalance>,
    onSelectWalletFilter: (Long?) -> Unit,
    onRefresh: () -> Unit,
    onLogin: () -> Unit,
    onOpenDetail: (RemoteWalletTransfer) -> Unit
) {
    val allWallets = (walletsState as? RemoteTransferWalletsUiState.Ready)?.allWallets.orEmpty()
    val currentFilterId = when (historyState) {
        is RemoteTransferHistoryUiState.Loaded -> historyState.selectedWalletId
        is RemoteTransferHistoryUiState.Empty -> historyState.selectedWalletId
        else -> null
    }

    Column(Modifier.fillMaxSize()) {
        if (allWallets.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 10.dp)
            ) {
                item {
                    FilterChip(
                        selected = currentFilterId == null,
                        onClick = { onSelectWalletFilter(null) },
                        label = { Text("Tất cả ví", fontSize = 12.sp) }
                    )
                }
                items(allWallets, key = { it.metadata.walletId }) { entry ->
                    val label = if (entry.metadata.archived) {
                        "${entry.metadata.name} (Lưu trữ)"
                    } else {
                        entry.metadata.name
                    }
                    FilterChip(
                        selected = currentFilterId == entry.metadata.walletId,
                        onClick = { onSelectWalletFilter(entry.metadata.walletId) },
                        label = { Text(label, fontSize = 12.sp) }
                    )
                }
            }
        }

        when (historyState) {
            RemoteTransferHistoryUiState.Idle,
            RemoteTransferHistoryUiState.Loading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MoneyLensPurple)
                }
            }

            RemoteTransferHistoryUiState.AuthenticationRequired -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Lock,
                    iconTint = MoneyLensPurple,
                    title = "Yêu cầu đăng nhập",
                    message = "Đăng nhập để xem lịch sử chuyển tiền giữa các ví trên máy chủ.",
                    buttonLabel = "Đăng nhập",
                    onAction = onLogin
                )
            }

            RemoteTransferHistoryUiState.SessionChanged -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MaterialTheme.colorScheme.error,
                    title = "Phiên làm việc đã thay đổi",
                    message = "Lịch sử chuyển ví cũ đã được xóa.",
                    buttonLabel = "Đăng nhập",
                    onAction = onLogin
                )
            }

            RemoteTransferHistoryUiState.Forbidden -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MoneyLensError,
                    title = "Truy cập bị từ chối",
                    message = "Tài khoản không có quyền xem lịch sử chuyển ví này.",
                    buttonLabel = "Thử lại",
                    onAction = onRefresh
                )
            }

            RemoteTransferHistoryUiState.NotFound -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MoneyLensError,
                    title = "Không tìm thấy ví hoặc lịch sử",
                    message = "Ví lọc không tồn tại hoặc không thuộc tài khoản hiện tại.",
                    buttonLabel = "Xem tất cả",
                    onAction = { onSelectWalletFilter(null) }
                )
            }

            is RemoteTransferHistoryUiState.ValidationError -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MoneyLensError,
                    title = "Tham số không hợp lệ",
                    message = historyState.message,
                    buttonLabel = "Tải lại",
                    onAction = onRefresh
                )
            }

            is RemoteTransferHistoryUiState.RateLimited -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MaterialTheme.colorScheme.error,
                    title = "Thao tác quá nhanh (429)",
                    message = historyState.message,
                    buttonLabel = "Thử lại",
                    onAction = onRefresh
                )
            }

            RemoteTransferHistoryUiState.NetworkError -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.WifiOff,
                    iconTint = MaterialTheme.colorScheme.error,
                    title = "Lỗi kết nối mạng",
                    message = "Không thể tải lịch sử chuyển ví từ máy chủ.",
                    buttonLabel = "Thử lại",
                    onAction = onRefresh
                )
            }

            is RemoteTransferHistoryUiState.ServerError -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MaterialTheme.colorScheme.error,
                    title = "Lỗi máy chủ (${historyState.statusCode})",
                    message = "Không thể tải lịch sử chuyển ví lúc này.",
                    buttonLabel = "Thử lại",
                    onAction = onRefresh
                )
            }

            RemoteTransferHistoryUiState.InvalidResponse -> {
                TransferCenterMessageCard(
                    icon = Icons.Default.Warning,
                    iconTint = MaterialTheme.colorScheme.error,
                    title = "Dữ liệu không hợp lệ",
                    message = "Dữ liệu lịch sử chuyển ví trả về không đúng định dạng VND.",
                    buttonLabel = "Tải lại",
                    onAction = onRefresh
                )
            }

            is RemoteTransferHistoryUiState.Empty -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text("Chưa có lịch sử chuyển ví", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(
                            if (historyState.selectedWalletId == null) {
                                "Chưa có giao dịch chuyển tiền nào giữa các ví máy chủ."
                            } else {
                                "Ví đã chọn chưa có giao dịch chuyển tiền nào."
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(onClick = onRefresh) { Text("Làm mới") }
                    }
                }
            }

            is RemoteTransferHistoryUiState.Loaded -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(historyState.transfers, key = { it.transferId }) { item ->
                        val fromName = resolveWalletDisplayName(item.fromWalletId, allWalletsMap)
                        val toName = resolveWalletDisplayName(item.toWalletId, allWalletsMap)
                        Surface(
                            onClick = { onOpenDetail(item) },
                            shape = RoundedCornerShape(18.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MoneyLensPurple.copy(alpha = 0.12f),
                                    modifier = Modifier.size(42.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Default.SwapHoriz,
                                            contentDescription = null,
                                            tint = MoneyLensPurple
                                        )
                                    }
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(
                                        "$fromName → $toName",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    item.note?.let { note ->
                                        Text(
                                            note,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        item.createdAt?.let(::formatTransferTimestamp)
                                            ?: "Giao dịch #${item.transferId}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Text(
                                        money(item.amount),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        "#${item.transferId}",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteTransferWalletPickerSheet(
    target: WalletPickerTarget,
    activeWallets: List<RemoteWalletWithBalance>,
    balancesAvailable: Boolean,
    selectedFromId: Long?,
    selectedToId: Long?,
    onSelect: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                if (target == WalletPickerTarget.FROM) "Chọn ví nguồn" else "Chọn ví nhận",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Chỉ hiển thị ví máy chủ đang hoạt động (chưa lưu trữ).",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.heightIn(max = 380.dp)
            ) {
                items(activeWallets, key = { it.metadata.walletId }) { entry ->
                    val wallet = entry.metadata
                    val isOtherSide = when (target) {
                        WalletPickerTarget.FROM -> wallet.walletId == selectedToId
                        WalletPickerTarget.TO -> wallet.walletId == selectedFromId
                    }
                    val balanceValue = entry.balance?.currentBalance
                    val balanceOk = balancesAvailable &&
                        entry.balance?.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
                        balanceValue != null

                    Surface(
                        onClick = { onSelect(wallet.walletId) },
                        enabled = !isOtherSide,
                        shape = RoundedCornerShape(14.dp),
                        color = if (isOtherSide) {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = if (isOtherSide) MaterialTheme.colorScheme.outline else MoneyLensPurple
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "${wallet.name} (${wallet.kind.label})",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    when {
                                        isOtherSide -> "Đang được chọn ở phía còn lại"
                                        balanceValue != null &&
                                            entry.balance?.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
                                            balancesAvailable -> "Số dư: ${money(balanceValue)}"
                                        else -> "Số dư: không khả dụng"
                                    },
                                    fontSize = 11.sp,
                                    color = if (balanceOk && !isOtherSide) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteTransferConfirmationDialog(
    summary: RemoteTransferConfirmationSummary,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Xác nhận chuyển tiền", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ví nguồn: ${summary.fromWallet.name} (Hiện có: ${money(summary.fromCurrentBalance)})", fontSize = 13.sp)
                Text("Ví nhận: ${summary.toWallet.name}", fontSize = 13.sp)
                Text(
                    "Số tiền chuyển: ${money(summary.amount)}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = MoneyLensPurple
                )
                summary.normalizedNote?.let {
                    Text("Ghi chú: $it", fontSize = 12.sp)
                }
                Text(
                    "Mã đồng bộ: ${summary.clientUuid}",
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "Giao dịch chuyển tiền trên máy chủ là bất biến (không thể sửa hoặc xóa) và không ảnh hưởng dữ liệu cục bộ.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
            ) {
                Text("Xác nhận chuyển")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun RemoteTransferDetailDialog(
    detailState: RemoteTransferDetailUiState,
    allWalletsMap: Map<Long, RemoteWalletWithBalance>,
    onRetry: (Long) -> Unit,
    onLogin: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chi tiết chuyển ví", fontWeight = FontWeight.Bold) },
        text = {
            when (detailState) {
                RemoteTransferDetailUiState.Idle -> Unit
                is RemoteTransferDetailUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), color = MoneyLensPurple)
                        Text("Đang tải chi tiết #${detailState.transferId}...", fontSize = 13.sp)
                    }
                }
                is RemoteTransferDetailUiState.Loaded -> {
                    val t = detailState.transfer
                    val fromName = resolveWalletDisplayName(t.fromWalletId, allWalletsMap)
                    val toName = resolveWalletDisplayName(t.toWalletId, allWalletsMap)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Mã giao dịch: #${t.transferId}", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Text("Từ ví: $fromName (#${t.fromWalletId})", fontSize = 12.sp)
                        Text("Đến ví: $toName (#${t.toWalletId})", fontSize = 12.sp)
                        Text("Số tiền: ${money(t.amount)}", fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
                        Text("Ghi chú: ${t.note ?: "Không có"}", fontSize = 12.sp)
                        t.createdAt?.let {
                            Text("Thời gian: ${formatTransferTimestamp(it)}", fontSize = 12.sp)
                        }
                        Text(
                            "Mã đồng bộ: ${t.clientUuid}",
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                RemoteTransferDetailUiState.AuthenticationRequired,
                RemoteTransferDetailUiState.SessionChanged -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Phiên đăng nhập đã thay đổi hoặc hết hạn.", fontSize = 13.sp)
                        Button(onClick = onLogin) { Text("Đăng nhập") }
                    }
                }
                RemoteTransferDetailUiState.Forbidden -> Text("Không có quyền xem giao dịch này.", fontSize = 13.sp)
                RemoteTransferDetailUiState.NotFound -> Text("Không tìm thấy giao dịch chuyển ví.", fontSize = 13.sp)
                RemoteTransferDetailUiState.NetworkError -> Text("Lỗi mạng khi tải chi tiết.", fontSize = 13.sp)
                is RemoteTransferDetailUiState.ServerError -> Text("Máy chủ lỗi (${detailState.statusCode}).", fontSize = 13.sp)
                RemoteTransferDetailUiState.InvalidResponse -> Text("Dữ liệu chi tiết trả về không hợp lệ.", fontSize = 13.sp)
            }
        },
        confirmButton = {
            if (detailState is RemoteTransferDetailUiState.NetworkError ||
                detailState is RemoteTransferDetailUiState.ServerError
            ) {
                TextButton(onClick = { onRetry(0L) }) { Text("Đóng") }
            } else {
                TextButton(onClick = onDismiss) { Text("Đóng") }
            }
        }
    )
}

@Composable
private fun TransferCenterMessageCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    message: String,
    buttonLabel: String,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        MoneyLensCard(Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(34.dp))
            Spacer(Modifier.height(6.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(message, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            Button(onClick = onAction) { Text(buttonLabel) }
        }
    }
}

private fun resolveWalletDisplayName(
    walletId: Long,
    allWalletsMap: Map<Long, RemoteWalletWithBalance>
): String {
    val wallet: RemoteFinanceWallet = allWalletsMap[walletId]?.metadata ?: return "Ví #$walletId"
    return if (wallet.archived) "${wallet.name} (Đã lưu trữ)" else wallet.name
}

private val TRANSFER_DATE_FORMATTER: DateTimeFormatter =
    DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss").withZone(ZoneId.systemDefault())

private fun formatTransferTimestamp(instant: Instant): String =
    runCatching { TRANSFER_DATE_FORMATTER.format(instant) }.getOrElse { instant.toString() }
