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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.MAX_REMOTE_WALLET_NAME_LENGTH
import com.moneylens.app.data.REMOTE_WALLET_ICON_OPTIONS
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteBalanceUnavailableReason
import com.moneylens.app.data.RemoteFinanceWallet
import com.moneylens.app.data.RemoteWalletBalance
import com.moneylens.app.data.RemoteWalletBalancesSummary
import com.moneylens.app.data.RemoteWalletKind
import com.moneylens.app.data.RemoteWalletWithBalance
import com.moneylens.app.data.money
import com.moneylens.app.ui.components.FigmaAsset
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.categoryAsset
import com.moneylens.app.ui.screens.finance.categoryBackgrounds
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSuccess
import com.moneylens.app.ui.theme.MoneyLensWarning
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun RemoteWalletsContent(
    viewModel: RemoteFinanceWalletsViewModel,
    onLogin: () -> Unit,
    onOpenRemoteTransfer: () -> Unit = {},
    onOpenRemoteTransferHistory: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsState()
    val detailState by viewModel.detailState.collectAsState()
    val editorDraft by viewModel.editorDraft.collectAsState()
    val pendingArchive by viewModel.pendingArchive.collectAsState()
    val mutationPhase by viewModel.mutationPhase.collectAsState()

    var showArchived by rememberSaveable { mutableStateOf(false) }

    val isSubmitting = mutationPhase is RemoteWalletMutationPhase.Submitting
    val isDark = MoneyLensDesign.colors.isDark
    val accentTint = if (isDark) Color(0xFFB7ADFF) else MoneyLensPurple

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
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
                    text = "Ví & số dư máy chủ · Không ghi đè dữ liệu trên thiết bị",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        if (editorDraft == null && detailState is RemoteWalletDetailUiState.Idle) {
            RemoteWalletMutationBanner(
                mutationPhase = mutationPhase,
                onLogin = onLogin,
                onRefresh = { viewModel.refresh() },
                onDismiss = { viewModel.clearMutationFeedback() }
            )
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val state = uiState) {
                RemoteFinanceWalletsUiState.Loading -> {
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

                RemoteFinanceWalletsUiState.AuthenticationRequired,
                RemoteFinanceWalletsUiState.Idle -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = accentTint,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("Yêu cầu đăng nhập", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            Text(
                                "Đăng nhập tài khoản để xem và quản lý ví, số dư chính xác trên máy chủ MoneyLens.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(8.dp))
                            Button(
                                onClick = onLogin,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MoneyLensPurple,
                                    contentColor = Color.White
                                )
                            ) {
                                Text("Đăng nhập ngay")
                            }
                        }
                    }
                }

                RemoteFinanceWalletsUiState.Forbidden -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Truy cập bị từ chối",
                        message = "Tài khoản hiện tại không có quyền xem ví và số dư máy chủ.",
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceWalletsUiState.NotFound -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Không tìm thấy dữ liệu",
                        message = "Máy chủ không tìm thấy tài nguyên ví được yêu cầu.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteFinanceWalletsUiState.ValidationError -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Yêu cầu không hợp lệ",
                        message = state.message ?: "Tham số truy vấn ví không được máy chủ chấp nhận.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceWalletsUiState.Conflict -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Xung đột dữ liệu",
                        message = "Trạng thái ví trên máy chủ vừa thay đổi. Hãy tải lại.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceWalletsUiState.NetworkError -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.WifiOff,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Lỗi kết nối mạng",
                        message = "Không thể kết nối tới máy chủ MoneyLens. Kiểm tra mạng và thử lại.",
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteFinanceWalletsUiState.ServerError -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Lỗi máy chủ (${state.statusCode})",
                        message = "Máy chủ đang gặp sự cố tạm thời. Dữ liệu trên thiết bị vẫn an toàn.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteFinanceWalletsUiState.InvalidResponse -> {
                    RemoteWalletErrorCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Dữ liệu không hợp lệ",
                        message = "Phản hồi ví hoặc số dư từ máy chủ không đúng định dạng hoặc vượt giới hạn VND.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteFinanceWalletsUiState.Empty -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Text("Chưa có ví trên máy chủ", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                            state.userEmail?.takeIf { it.isNotBlank() }?.let { email ->
                                Text("Tài khoản: $email", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Tài khoản này chưa có ví nào trên máy chủ. Bạn có thể tạo ví máy chủ mới; dữ liệu ví trên thiết bị vẫn được giữ nguyên.",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(10.dp))
                            Button(
                                onClick = { viewModel.openCreateEditor() },
                                enabled = !isSubmitting,
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MoneyLensPurple,
                                    contentColor = Color.White
                                )
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Thêm ví mới")
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { viewModel.retry() },
                                    enabled = !isSubmitting,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Làm mới", fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = onOpenRemoteTransferHistory,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Lịch sử chuyển", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                is RemoteFinanceWalletsUiState.BalancesUnavailable -> {
                    val activeWallets = remember(state.wallets) { state.wallets.filterNot { it.archived } }
                    val archivedWallets = remember(state.wallets) { state.wallets.filter { it.archived } }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        item {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "Số dư chưa khả dụng",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    TextButton(onClick = { viewModel.retry() }) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Thử lại", fontSize = 12.sp)
                                    }
                                }
                                Text(
                                    text = unavailableReasonMessage(state.reason),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "Ứng dụng không hiển thị 0đ thay thế và không tự cộng tổng số dư khi thiếu dữ liệu nhất quán từ máy chủ.",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { viewModel.openCreateEditor() },
                                        enabled = !isSubmitting,
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MoneyLensPurple,
                                            contentColor = Color.White
                                        )
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Thêm ví", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onOpenRemoteTransferHistory,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Lịch sử chuyển", fontSize = 12.sp)
                                    }
                                }
                            }
                        }

                        if (activeWallets.isNotEmpty()) {
                            item {
                                Text("Ví đang hoạt động (${activeWallets.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            items(activeWallets, key = { it.walletId }) { wallet ->
                                RemoteWalletItemCard(
                                    wallet = wallet,
                                    balance = null,
                                    balanceFetchFailed = true,
                                    enabled = !isSubmitting,
                                    onClick = { viewModel.openWalletDetail(wallet.walletId) },
                                    onEdit = { viewModel.openEditEditor(wallet, null) },
                                    onSetDefault = { viewModel.setDefaultWallet(wallet) },
                                    onArchiveToggle = { viewModel.requestArchiveToggle(wallet) }
                                )
                            }
                        }

                        if (archivedWallets.isNotEmpty()) {
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = showArchived, onCheckedChange = { showArchived = it })
                                    Text("Hiện ví đã lưu trữ (${archivedWallets.size})", fontSize = 11.sp)
                                }
                            }
                            if (showArchived) {
                                item {
                                    Text("Ví đã lưu trữ (${archivedWallets.size})", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                }
                                items(archivedWallets, key = { it.walletId }) { wallet ->
                                    RemoteWalletItemCard(
                                        wallet = wallet,
                                        balance = null,
                                        balanceFetchFailed = true,
                                        enabled = !isSubmitting,
                                        onClick = { viewModel.openWalletDetail(wallet.walletId) },
                                        onEdit = { viewModel.openEditEditor(wallet, null) },
                                        onSetDefault = { viewModel.setDefaultWallet(wallet) },
                                        onArchiveToggle = { viewModel.requestArchiveToggle(wallet) }
                                    )
                                }
                            }
                        }
                    }
                }

                is RemoteFinanceWalletsUiState.Success -> {
                    val activeItems = remember(state.items) { state.items.filterNot { it.metadata.archived } }
                    val archivedItems = remember(state.items) { state.items.filter { it.metadata.archived } }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        item {
                            RemoteWalletSummaryCard(
                                summary = state.summary,
                                activeCount = activeItems.size,
                                archivedCount = archivedItems.size,
                                userEmail = state.userEmail,
                                onRetry = { viewModel.retry() }
                            )
                        }

                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { viewModel.openCreateEditor() },
                                    enabled = !isSubmitting,
                                    modifier = Modifier.fillMaxWidth().height(50.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MoneyLensPurple,
                                        contentColor = Color.White
                                    )
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Thêm ví mới", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onOpenRemoteTransfer,
                                        enabled = activeItems.size >= 2 && !isSubmitting,
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Chuyển ví máy chủ", fontSize = 12.sp)
                                    }
                                    OutlinedButton(
                                        onClick = onOpenRemoteTransferHistory,
                                        modifier = Modifier.weight(1f).height(46.dp),
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Lịch sử chuyển", fontSize = 12.sp)
                                    }
                                }
                                if (activeItems.size < 2) {
                                    Text(
                                        text = "Cần ít nhất 2 ví máy chủ đang hoạt động để tạo lệnh chuyển tiền.",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        item {
                            Text(
                                text = "Ví đang hoạt động (${activeItems.size})",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        if (activeItems.isEmpty()) {
                            item {
                                MoneyLensCard(Modifier.fillMaxWidth()) {
                                    Text("Không có ví nào đang hoạt động. Tạo ví mới hoặc bật tùy chọn bên dưới để khôi phục ví đã lưu trữ.", fontSize = 12.sp)
                                }
                            }
                        } else {
                            items(activeItems, key = { it.metadata.walletId }) { entry ->
                                RemoteWalletItemCard(
                                    wallet = entry.metadata,
                                    balance = entry.balance,
                                    balanceFetchFailed = false,
                                    enabled = !isSubmitting,
                                    onClick = { viewModel.openWalletDetail(entry.metadata.walletId) },
                                    onEdit = { viewModel.openEditEditor(entry) },
                                    onSetDefault = { viewModel.setDefaultWallet(entry.metadata) },
                                    onArchiveToggle = { viewModel.requestArchiveToggle(entry.metadata) }
                                )
                            }
                        }

                        if (archivedItems.isNotEmpty()) {
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = showArchived, onCheckedChange = { showArchived = it })
                                    Text("Hiện ví đã lưu trữ (${archivedItems.size})", fontSize = 11.sp)
                                }
                            }
                            if (showArchived) {
                                item {
                                    Text(
                                        text = "Ví đã lưu trữ (${archivedItems.size})",
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                items(archivedItems, key = { it.metadata.walletId }) { entry ->
                                    RemoteWalletItemCard(
                                        wallet = entry.metadata,
                                        balance = entry.balance,
                                        balanceFetchFailed = false,
                                        enabled = !isSubmitting,
                                        onClick = { viewModel.openWalletDetail(entry.metadata.walletId) },
                                        onEdit = { viewModel.openEditEditor(entry) },
                                        onSetDefault = { viewModel.setDefaultWallet(entry.metadata) },
                                        onArchiveToggle = { viewModel.requestArchiveToggle(entry.metadata) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (detailState !is RemoteWalletDetailUiState.Idle && editorDraft == null) {
        RemoteWalletDetailSheet(
            detailState = detailState,
            mutationPhase = mutationPhase,
            onEdit = { wallet, balance -> viewModel.openEditEditor(wallet, balance) },
            onSetDefault = { wallet -> viewModel.setDefaultWallet(wallet) },
            onArchiveToggle = { wallet -> viewModel.requestArchiveToggle(wallet) },
            onRetry = { walletId -> viewModel.refreshWalletDetail(walletId) },
            onLogin = onLogin,
            onClearFeedback = { viewModel.clearMutationFeedback() },
            onDismiss = { viewModel.closeWalletDetail() }
        )
    }

    val currentDraft = editorDraft
    if (currentDraft != null) {
        val editingItem = currentDraft.walletId?.let { id ->
            (uiState as? RemoteFinanceWalletsUiState.Success)?.items?.find { it.metadata.walletId == id }
        }
        val editingWallet = editingItem?.metadata ?: currentDraft.walletId?.let { id ->
            (uiState as? RemoteFinanceWalletsUiState.BalancesUnavailable)?.wallets?.find { it.walletId == id }
        } ?: (detailState as? RemoteWalletDetailUiState.Loaded)?.item?.metadata
            ?: (detailState as? RemoteWalletDetailUiState.BalancesUnavailable)?.wallet

        RemoteWalletEditorSheet(
            draft = currentDraft,
            editingWallet = editingWallet,
            mutationPhase = mutationPhase,
            onNameChange = { viewModel.updateDraftName(it) },
            onKindChange = { viewModel.updateDraftKind(it) },
            onOpeningBalanceChange = { viewModel.updateDraftOpeningBalance(it) },
            onIconChange = { viewModel.updateDraftIcon(it) },
            onDefaultChange = { viewModel.updateDraftDefault(it) },
            onSave = { viewModel.submitEditor() },
            onArchiveToggle = { wallet -> viewModel.requestArchiveToggle(wallet) },
            onDismiss = { viewModel.closeEditor() }
        )
    }

    val archivePrompt = pendingArchive
    if (archivePrompt != null) {
        RemoteWalletArchiveConfirmDialog(
            prompt = archivePrompt,
            isSubmitting = isSubmitting,
            onConfirm = { viewModel.confirmArchiveToggle() },
            onDismiss = { viewModel.dismissArchivePrompt() }
        )
    }
}

@Composable
private fun RemoteWalletMutationBanner(
    mutationPhase: RemoteWalletMutationPhase,
    onLogin: () -> Unit,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    when (mutationPhase) {
        is RemoteWalletMutationPhase.Submitting -> {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                color = MoneyLensPurple
            )
        }
        is RemoteWalletMutationPhase.Success -> {
            val containerColor = if (mutationPhase.listRefreshFailed) {
                MoneyLensWarning.copy(alpha = 0.16f)
            } else {
                MoneyLensSuccess.copy(alpha = 0.14f)
            }
            val iconTint = if (mutationPhase.listRefreshFailed) MoneyLensWarning else MoneyLensSuccess
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = containerColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = if (mutationPhase.listRefreshFailed) Icons.Default.Warning else Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = iconTint,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (mutationPhase.listRefreshFailed) {
                        TextButton(onClick = onRefresh) {
                            Text("Làm mới", fontSize = 11.sp)
                        }
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("Đóng", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        is RemoteWalletMutationPhase.Rejected -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    if (mutationPhase.statusCode == 401) {
                        TextButton(onClick = onLogin) {
                            Text("Đăng nhập", fontSize = 11.sp)
                        }
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("Đóng", fontSize = 11.sp)
                        }
                    }
                }
            }
        }
        is RemoteWalletMutationPhase.NetworkError -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.WifiOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        is RemoteWalletMutationPhase.SessionChanged -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun RemoteWalletSummaryCard(
    summary: RemoteWalletBalancesSummary,
    activeCount: Int,
    archivedCount: Int,
    userEmail: String?,
    onRetry: () -> Unit
) {
    MoneyLensCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("Tổng số dư máy chủ", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                val accountPrefix = userEmail?.takeIf { it.isNotBlank() }?.let { "Tài khoản: $it · " } ?: ""
                Text(
                    text = "${accountPrefix}Đồng bộ trực tiếp với máy chủ",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = onRetry) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Làm mới", fontSize = 12.sp)
            }
        }

        if (summary.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
            summary.totalCurrentBalance != null
        ) {
            val totalText = money(summary.totalCurrentBalance)
            Text(
                text = totalText,
                fontSize = if (totalText.length > 15) 20.sp else 26.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.ExtraBold,
                color = if (summary.totalCurrentBalance < 0L) {
                    MoneyLensDesign.colors.expenseText
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                text = buildString {
                    append("$activeCount ví đang sử dụng")
                    if (archivedCount > 0) append(" · $archivedCount ví đã lưu trữ")
                },
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (summary.totalOpeningBalance != null &&
                summary.totalAssignedIncome != null &&
                summary.totalAssignedExpense != null
            ) {
                Text(
                    text = "Ban đầu: ${money(summary.totalOpeningBalance)} · Thu gắn ví: ${money(summary.totalAssignedIncome)} · Chi gắn ví: ${money(summary.totalAssignedExpense)}",
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (archivedCount > 0) {
                Text(
                    text = "Tổng số dư bao gồm cả ví đã lưu trữ.",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        } else {
            Text(
                text = "Không khả dụng",
                fontSize = 20.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 6.dp)
            )
            Text(
                text = aggregateUnavailableMessage(summary.calculationStatus, summary.unavailableWalletCount),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(top = 4.dp)
            )
            summary.totalOpeningBalance?.let { opening ->
                Text(
                    text = "Tổng số dư ban đầu tham khảo: ${money(opening)} · Ứng dụng không hiển thị 0đ thay thế cho tổng số dư hiện tại.",
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 8.dp)) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Thử lại")
            }
        }
    }
}

@Composable
private fun RemoteWalletItemCard(
    wallet: RemoteFinanceWallet,
    balance: RemoteWalletBalance?,
    balanceFetchFailed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onSetDefault: () -> Unit,
    onArchiveToggle: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isDark = MoneyLensDesign.colors.isDark
    val defaultChipBg = if (isDark) MoneyLensPurple.copy(alpha = 0.28f) else MoneyLensPurple.copy(alpha = 0.14f)
    val defaultChipText = if (isDark) Color(0xFFD5CEFF) else MoneyLensPurple

    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 86.dp)
                .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RemoteWalletBadge(kind = wallet.kind, iconKey = wallet.iconKey)

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = wallet.name,
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RemoteWalletBadgeChip(
                        label = wallet.kind.label,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    if (wallet.defaultWallet) {
                        RemoteWalletBadgeChip(
                            label = "Ví mặc định",
                            containerColor = defaultChipBg,
                            contentColor = defaultChipText
                        )
                    }
                    if (wallet.archived) {
                        RemoteWalletBadgeChip(
                            label = "Đã lưu trữ",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Text(
                    text = "Ban đầu: ${money(wallet.openingBalance)}",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when {
                    balanceFetchFailed || balance == null -> {
                        Text(
                            text = "Không tải được số dư hiện tại",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    balance.calculationStatus == RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT -> {
                        Text(
                            text = "Không tính được số dư: có giao dịch số lẻ thập phân VND",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    balance.calculationStatus == RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW -> {
                        Text(
                            text = "Không tính được số dư: vượt giới hạn số nguyên VND",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    else -> {
                        Text(
                            text = "${balance.assignedTransactionCount} giao dịch gắn ví",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                when {
                    balanceFetchFailed || balance == null -> {
                        Text(
                            text = "Chưa có số dư",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    balance.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
                        balance.currentBalance != null -> {
                        Text(
                            text = money(balance.currentBalance),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (balance.currentBalance < 0L) {
                                MoneyLensDesign.colors.expenseText
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                        )
                    }
                    else -> {
                        Text(
                            text = "Không khả dụng",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    enabled = enabled,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "Tùy chọn ví ${wallet.name}",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Xem chi tiết") },
                        onClick = {
                            menuExpanded = false
                            onClick()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Chỉnh sửa") },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        onClick = {
                            menuExpanded = false
                            onEdit()
                        }
                    )
                    if (!wallet.archived && !wallet.defaultWallet) {
                        DropdownMenuItem(
                            text = { Text("Đặt làm ví mặc định") },
                            leadingIcon = { Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuExpanded = false
                                onSetDefault()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (wallet.archived) "Khôi phục ví" else "Lưu trữ ví") },
                        leadingIcon = {
                            Icon(
                                imageVector = if (wallet.archived) Icons.Default.Unarchive else Icons.Default.Archive,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onArchiveToggle()
                        }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteWalletDetailSheet(
    detailState: RemoteWalletDetailUiState,
    mutationPhase: RemoteWalletMutationPhase,
    onEdit: (RemoteFinanceWallet, RemoteWalletBalance?) -> Unit,
    onSetDefault: (RemoteFinanceWallet) -> Unit,
    onArchiveToggle: (RemoteFinanceWallet) -> Unit,
    onRetry: (Long) -> Unit,
    onLogin: () -> Unit,
    onClearFeedback: () -> Unit,
    onDismiss: () -> Unit
) {
    val isSubmitting = mutationPhase is RemoteWalletMutationPhase.Submitting
    val isDark = MoneyLensDesign.colors.isDark
    val defaultChipBg = if (isDark) MoneyLensPurple.copy(alpha = 0.28f) else MoneyLensPurple.copy(alpha = 0.14f)
    val defaultChipText = if (isDark) Color(0xFFD5CEFF) else MoneyLensPurple
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isSubmitting || it != SheetValue.Hidden }
    )

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 22.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            RemoteWalletMutationBanner(
                mutationPhase = mutationPhase,
                onLogin = onLogin,
                onRefresh = {
                    val targetId = when (detailState) {
                        is RemoteWalletDetailUiState.Loaded -> detailState.item.metadata.walletId
                        is RemoteWalletDetailUiState.BalancesUnavailable -> detailState.wallet.walletId
                        is RemoteWalletDetailUiState.Loading -> detailState.walletId
                        is RemoteWalletDetailUiState.NetworkError -> detailState.walletId
                        is RemoteWalletDetailUiState.ServerError -> detailState.walletId
                        is RemoteWalletDetailUiState.InvalidResponse -> detailState.walletId
                        else -> null
                    }
                    if (targetId != null) onRetry(targetId)
                },
                onDismiss = onClearFeedback
            )

            when (detailState) {
                is RemoteWalletDetailUiState.Loading -> {
                    Text("Chi tiết ví máy chủ", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    detailState.preview?.let { preview ->
                        RemoteWalletDetailBody(
                            wallet = preview.metadata,
                            balance = preview.balance,
                            unavailableReason = null,
                            defaultChipBg = defaultChipBg,
                            defaultChipText = defaultChipText
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = MoneyLensPurple)
                        Spacer(Modifier.width(8.dp))
                        Text("Đang tải số dư mới nhất từ máy chủ...", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                is RemoteWalletDetailUiState.Loaded -> {
                    val wallet = detailState.item.metadata
                    val balance = detailState.item.balance
                    RemoteWalletDetailBody(
                        wallet = wallet,
                        balance = balance,
                        unavailableReason = null,
                        defaultChipBg = defaultChipBg,
                        defaultChipText = defaultChipText
                    )
                    RemoteWalletDetailActions(
                        wallet = wallet,
                        balance = balance,
                        isSubmitting = isSubmitting,
                        onEdit = onEdit,
                        onSetDefault = onSetDefault,
                        onArchiveToggle = onArchiveToggle
                    )
                }

                is RemoteWalletDetailUiState.BalancesUnavailable -> {
                    val wallet = detailState.wallet
                    RemoteWalletDetailBody(
                        wallet = wallet,
                        balance = null,
                        unavailableReason = detailState.reason,
                        defaultChipBg = defaultChipBg,
                        defaultChipText = defaultChipText
                    )
                    OutlinedButton(
                        onClick = { onRetry(wallet.walletId) },
                        enabled = !isSubmitting,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Tải lại số dư")
                    }
                    RemoteWalletDetailActions(
                        wallet = wallet,
                        balance = null,
                        isSubmitting = isSubmitting,
                        onEdit = onEdit,
                        onSetDefault = onSetDefault,
                        onArchiveToggle = onArchiveToggle
                    )
                }

                RemoteWalletDetailUiState.AuthenticationRequired -> {
                    Text("Phiên đăng nhập hết hạn", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Vui lòng đăng nhập lại để xem chi tiết ví.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(
                        onClick = onLogin,
                        colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple, contentColor = Color.White),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Đăng nhập")
                    }
                }

                RemoteWalletDetailUiState.Forbidden -> {
                    Text("Không có quyền truy cập", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Bạn không có quyền xem thông tin ví này.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                }

                RemoteWalletDetailUiState.NotFound -> {
                    Text("Không tìm thấy ví", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Ví này không còn tồn tại trên máy chủ hoặc không thuộc tài khoản hiện tại.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                is RemoteWalletDetailUiState.NetworkError -> {
                    Text("Lỗi kết nối mạng", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Không thể tải chi tiết ví từ máy chủ.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    Button(onClick = { onRetry(detailState.walletId) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Thử lại")
                    }
                }

                is RemoteWalletDetailUiState.ServerError -> {
                    Text("Lỗi máy chủ (${detailState.statusCode})", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Không thể tải chi tiết ví lúc này.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    Button(onClick = { onRetry(detailState.walletId) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Thử lại")
                    }
                }

                is RemoteWalletDetailUiState.InvalidResponse -> {
                    Text("Dữ liệu không hợp lệ", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text("Phản hồi chi tiết ví từ máy chủ không hợp lệ.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                    Button(onClick = { onRetry(detailState.walletId) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Tải lại")
                    }
                }

                RemoteWalletDetailUiState.Idle -> Unit
            }

            MoneyLensTextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Đóng")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RemoteWalletDetailBody(
    wallet: RemoteFinanceWallet,
    balance: RemoteWalletBalance?,
    unavailableReason: RemoteBalanceUnavailableReason?,
    defaultChipBg: Color,
    defaultChipText: Color
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RemoteWalletBadge(kind = wallet.kind, iconKey = wallet.iconKey)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(wallet.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RemoteWalletBadgeChip(
                    label = wallet.kind.label,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
                if (wallet.defaultWallet) {
                    RemoteWalletBadgeChip(
                        label = "Ví mặc định",
                        containerColor = defaultChipBg,
                        contentColor = defaultChipText
                    )
                }
                if (wallet.archived) {
                    RemoteWalletBadgeChip(
                        label = "Đã lưu trữ",
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    MoneyLensCard(Modifier.fillMaxWidth()) {
        Text("Số dư hiện tại (tính từ máy chủ)", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            unavailableReason != null -> {
                Text("Không khả dụng", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.error)
                Text(unavailableReasonMessage(unavailableReason), fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
            balance == null -> {
                Text("Chưa có dữ liệu số dư", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            balance.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
                balance.currentBalance != null -> {
                Text(
                    text = money(balance.currentBalance),
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (balance.currentBalance < 0L) MoneyLensDesign.colors.expenseText else MaterialTheme.colorScheme.onSurface
                )
            }
            else -> {
                Text("Không khả dụng", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.error)
                Text(
                    text = if (balance.calculationStatus == RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT) {
                        "Không thể tính số dư do giao dịch chứa số tiền lẻ thập phân VND."
                    } else {
                        "Số dư vượt quá giới hạn số nguyên VND được hỗ trợ."
                    },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        DetailMetricRow("Số dư ban đầu", money(wallet.openingBalance))
        if (balance != null && balance.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE) {
            balance.totalAssignedIncome?.let { DetailMetricRow("Thu nhập gắn ví", "+${money(it)}", MoneyLensDesign.colors.incomeText) }
            balance.totalAssignedExpense?.let { DetailMetricRow("Chi tiêu gắn ví", "-${money(it)}", MoneyLensDesign.colors.expenseText) }
            balance.totalIncomingTransfers?.let { DetailMetricRow("Chuyển tiền đến", "+${money(it)}", MoneyLensDesign.colors.incomeText) }
            balance.totalOutgoingTransfers?.let { DetailMetricRow("Chuyển tiền đi", "-${money(it)}", MoneyLensDesign.colors.expenseText) }
            DetailMetricRow("Giao dịch gắn ví", "${balance.assignedTransactionCount} giao dịch")
        }
        wallet.createdAt?.let { DetailMetricRow("Ngày tạo", formatRemoteInstant(it)) }
        wallet.updatedAt?.let { DetailMetricRow("Cập nhật lần cuối", formatRemoteInstant(it)) }
    }
}

@Composable
private fun DetailMetricRow(
    label: String,
    value: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = valueColor)
    }
}

@Composable
private fun RemoteWalletDetailActions(
    wallet: RemoteFinanceWallet,
    balance: RemoteWalletBalance?,
    isSubmitting: Boolean,
    onEdit: (RemoteFinanceWallet, RemoteWalletBalance?) -> Unit,
    onSetDefault: (RemoteFinanceWallet) -> Unit,
    onArchiveToggle: (RemoteFinanceWallet) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = { onEdit(wallet, balance) },
            enabled = !isSubmitting,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MoneyLensPurple,
                contentColor = Color.White
            )
        ) {
            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Chỉnh sửa ví")
        }
        if (!wallet.archived && !wallet.defaultWallet) {
            OutlinedButton(
                onClick = { onSetDefault(wallet) },
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Đặt làm ví mặc định")
            }
        }
        OutlinedButton(
            onClick = { onArchiveToggle(wallet) },
            enabled = !isSubmitting,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(14.dp),
            colors = if (wallet.archived) {
                ButtonDefaults.outlinedButtonColors(contentColor = MoneyLensPurple)
            } else {
                ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            }
        ) {
            Icon(
                imageVector = if (wallet.archived) Icons.Default.Unarchive else Icons.Default.Archive,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(6.dp))
            Text(if (wallet.archived) "Khôi phục ví" else "Lưu trữ ví")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteWalletEditorSheet(
    draft: RemoteWalletDraft,
    editingWallet: RemoteFinanceWallet?,
    mutationPhase: RemoteWalletMutationPhase,
    onNameChange: (String) -> Unit,
    onKindChange: (RemoteWalletKind) -> Unit,
    onOpeningBalanceChange: (String) -> Unit,
    onIconChange: (String) -> Unit,
    onDefaultChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onArchiveToggle: (RemoteFinanceWallet) -> Unit,
    onDismiss: () -> Unit
) {
    val isSubmitting = mutationPhase is RemoteWalletMutationPhase.Submitting
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isSubmitting || it != SheetValue.Hidden }
    )
    val parsedOpening = draft.openingBalanceInput.toLongOrNull()

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (draft.mode == RemoteWalletEditorMode.CREATE) {
                            "Thêm ví máy chủ"
                        } else {
                            "Sửa ví máy chủ"
                        },
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (draft.isArchived) {
                            "Ví này đang được lưu trữ trên máy chủ."
                        } else {
                            "Đồng bộ trực tiếp lên tài khoản MoneyLens của bạn."
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FigmaAsset("55c93.png", Modifier.size(56.dp))
            }

            OutlinedTextField(
                value = draft.name,
                onValueChange = { if (it.length <= MAX_REMOTE_WALLET_NAME_LENGTH) onNameChange(it) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Tên ví") },
                supportingText = {
                    Text("${draft.name.length}/$MAX_REMOTE_WALLET_NAME_LENGTH ký tự", fontSize = 11.sp)
                },
                singleLine = true,
                enabled = !isSubmitting,
                shape = RoundedCornerShape(13.dp)
            )

            Text("Loại ví", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RemoteWalletKind.entries.forEach { kindOption ->
                    val shortLabel = when (kindOption) {
                        RemoteWalletKind.CASH -> "Tiền mặt"
                        RemoteWalletKind.BANK -> "Ngân hàng"
                        RemoteWalletKind.EWALLET -> "Ví điện tử"
                    }
                    FilterChip(
                        selected = draft.kind == kindOption,
                        onClick = { onKindChange(kindOption) },
                        enabled = !isSubmitting,
                        label = { Text(shortLabel, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            OutlinedTextField(
                value = draft.openingBalanceInput,
                onValueChange = onOpeningBalanceChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Số dư ban đầu (VND)") },
                supportingText = {
                    Text(
                        text = if (parsedOpening != null) {
                            "Giá trị: ${money(parsedOpening)} (số nguyên VND)"
                        } else {
                            "Nhập số nguyên VND từ 0 đến 999.999.999.999.999"
                        },
                        fontSize = 11.sp
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                enabled = !isSubmitting,
                shape = RoundedCornerShape(13.dp)
            )

            if (draft.mode == RemoteWalletEditorMode.EDIT) {
                val balancePreview = when {
                    draft.serverBalanceStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
                        draft.serverCurrentBalance != null -> money(draft.serverCurrentBalance)
                    draft.serverBalanceStatus != null -> "Không khả dụng"
                    else -> "Được máy chủ tự động tính"
                }
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Số dư hiện tại trên máy chủ: $balancePreview",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Số dư hiện tại được máy chủ tính từ số dư ban đầu + thu/chi gắn ví + chuyển ví; không sửa trực tiếp số dư hiện tại.",
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Text(
                    text = "Số dư hiện tại sẽ được máy chủ tính từ số dư ban đầu + thu/chi gắn ví + chuyển ví.",
                    fontSize = 10.sp,
                    lineHeight = 15.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text("Biểu tượng ví", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(REMOTE_WALLET_ICON_OPTIONS) { choice ->
                    Surface(
                        onClick = { if (!isSubmitting) onIconChange(choice) },
                        modifier = Modifier.size(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        color = categoryBackgrounds[3],
                        border = if (draft.iconKey == choice) {
                            BorderStroke(2.dp, MaterialTheme.colorScheme.secondary)
                        } else {
                            null
                        }
                    ) {
                        Box(
                            modifier = Modifier.semantics {
                                contentDescription = "Biểu tượng ví máy chủ $choice"
                                selected = draft.iconKey == choice
                            },
                            contentAlignment = Alignment.Center
                        ) {
                            FigmaAsset(categoryAsset(choice), Modifier.size(22.dp))
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Đặt làm ví mặc định", fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    if (draft.isArchived) {
                        Text(
                            text = "Ví đã lưu trữ không thể đặt làm mặc định.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = draft.defaultWallet && !draft.isArchived,
                    enabled = !isSubmitting && !draft.isArchived,
                    onCheckedChange = onDefaultChange
                )
            }

            val inlineError = when (mutationPhase) {
                is RemoteWalletMutationPhase.ValidationError -> mutationPhase.message
                is RemoteWalletMutationPhase.Rejected -> mutationPhase.message
                is RemoteWalletMutationPhase.NetworkError -> mutationPhase.message
                is RemoteWalletMutationPhase.SessionChanged -> mutationPhase.message
                else -> null
            }
            inlineError?.let { msg ->
                Text(msg, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
            }

            Button(
                onClick = onSave,
                enabled = !isSubmitting,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MoneyLensPurple,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(if (isSubmitting) "Đang lưu..." else "Lưu ví")
            }

            if (draft.mode == RemoteWalletEditorMode.EDIT && editingWallet != null) {
                MoneyLensTextButton(
                    onClick = { onArchiveToggle(editingWallet) },
                    enabled = !isSubmitting,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = if (editingWallet.archived) "Khôi phục ví" else "Lưu trữ ví",
                        color = if (editingWallet.archived) MoneyLensPurple else MaterialTheme.colorScheme.error
                    )
                }
            }

            MoneyLensTextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Hủy")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RemoteWalletArchiveConfirmDialog(
    prompt: RemoteWalletArchivePrompt,
    isSubmitting: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        title = {
            Text(
                if (prompt.targetArchived) "Xác nhận lưu trữ ví?" else "Khôi phục ví?"
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Ví: \"${prompt.wallet.name}\"", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(
                    text = if (prompt.targetArchived) {
                        buildString {
                            append("Ví sẽ chuyển sang danh sách đã lưu trữ, không thể đặt làm mặc định hoặc gắn cho giao dịch mới. Toàn bộ giao dịch và lịch sử chuyển ví trước đó vẫn được giữ nguyên.")
                            if (prompt.wallet.defaultWallet) {
                                append(" Trạng thái ví mặc định hiện tại sẽ được gỡ bỏ.")
                            }
                        }
                    } else {
                        "Ví sẽ hoạt động trở lại trên máy chủ và có thể dùng cho giao dịch hoặc chuyển tiền giữa các ví."
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isSubmitting,
                colors = if (prompt.targetArchived) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors(
                        containerColor = MoneyLensPurple,
                        contentColor = Color.White
                    )
                }
            ) {
                Text(
                    when {
                        isSubmitting -> "Đang xử lý..."
                        prompt.targetArchived -> "Lưu trữ"
                        else -> "Khôi phục"
                    }
                )
            }
        },
        dismissButton = {
            MoneyLensTextButton(onClick = onDismiss, enabled = !isSubmitting) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun RemoteWalletBadgeChip(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(shape = RoundedCornerShape(6.dp), color = containerColor) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun RemoteWalletErrorCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    message: String,
    buttonLabel: String,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        MoneyLensCard(Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button(onClick = onAction) {
                Text(buttonLabel)
            }
        }
    }
}

@Composable
private fun RemoteWalletBadge(kind: RemoteWalletKind, iconKey: String?) {
    val normalized = iconKey?.trim()?.lowercase()
    if (normalized != null && normalized != "wallet") {
        Surface(
            modifier = Modifier.size(48.dp),
            shape = RoundedCornerShape(13.dp),
            color = categoryBackgrounds[3]
        ) {
            Box(contentAlignment = Alignment.Center) {
                FigmaAsset(remoteWalletAssetName(normalized), Modifier.size(22.dp))
            }
        }
        return
    }
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        when (kind) {
            RemoteWalletKind.CASH -> {
                FigmaAsset("840d9.svg", Modifier.size(48.dp))
                FigmaAsset("b9df8.svg", Modifier.size(28.dp, 22.dp))
                FigmaAsset("dcb29.svg", Modifier.offset(x = 8.dp, y = 1.dp).size(15.dp, 10.dp))
                FigmaAsset("41ac5.svg", Modifier.offset(x = 6.dp, y = 1.dp).size(3.dp))
            }
            RemoteWalletKind.BANK -> {
                FigmaAsset("d3dd5.svg", Modifier.size(48.dp))
                FigmaAsset("34670.svg", Modifier.offset(y = (-11).dp).size(32.dp, 11.dp))
                FigmaAsset("f9835.svg", Modifier.offset(y = (-4).dp).size(30.dp, 2.dp))
                listOf(-10, 0, 10).forEach { x ->
                    FigmaAsset("53c83.svg", Modifier.offset(x.dp, 4.dp).size(2.dp, 15.dp))
                }
                FigmaAsset("9d536.svg", Modifier.offset(y = 13.dp).size(34.dp, 2.dp))
            }
            RemoteWalletKind.EWALLET -> {
                FigmaAsset("4247e.svg", Modifier.size(48.dp))
                FigmaAsset("66411.svg", Modifier.size(28.dp, 23.dp))
                FigmaAsset("2dd09.svg", Modifier.offset(y = (-3).dp).size(26.dp, 2.dp))
                FigmaAsset("9955e.svg", Modifier.offset(x = (-5).dp, y = 5.dp).size(10.dp, 2.dp))
            }
        }
    }
}

private val detailDateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

private fun formatRemoteInstant(instant: Instant): String =
    detailDateTimeFormatter.format(instant.atZone(ZoneId.systemDefault()))

internal fun remoteWalletAssetName(iconKey: String?): String {
    return when (iconKey?.trim()?.lowercase()) {
        "food", "bag", "car", "home", "game", "health", "study", "wallet", "other" ->
            categoryAsset(iconKey.trim().lowercase())
        else -> categoryAsset("other")
    }
}

internal fun aggregateUnavailableMessage(
    status: RemoteBalanceCalculationStatus,
    unavailableWalletCount: Int
): String = when (status) {
    RemoteBalanceCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT ->
        "Không thể tính tổng số dư do có giao dịch chứa số tiền lẻ thập phân VND ($unavailableWalletCount ví). Ứng dụng không tự động làm tròn."
    RemoteBalanceCalculationStatus.UNAVAILABLE_OVERFLOW ->
        "Tổng số dư vượt quá giới hạn số nguyên VND được hỗ trợ."
    RemoteBalanceCalculationStatus.AVAILABLE ->
        "Tổng số dư hiện chưa khả dụng."
}

internal fun unavailableReasonMessage(reason: RemoteBalanceUnavailableReason): String = when (reason) {
    RemoteBalanceUnavailableReason.NetworkError ->
        "Không thể tải bảng số dư từ máy chủ do lỗi mạng."
    is RemoteBalanceUnavailableReason.ServerError ->
        "Máy chủ trả về lỗi (${reason.statusCode}) khi tính số dư ví."
    RemoteBalanceUnavailableReason.NotFound ->
        "Không tìm thấy dữ liệu số dư ví trên máy chủ."
    is RemoteBalanceUnavailableReason.ValidationError ->
        "Tham số truy vấn số dư không hợp lệ."
    RemoteBalanceUnavailableReason.Conflict ->
        "Trạng thái số dư ví đang xung đột trên máy chủ."
    RemoteBalanceUnavailableReason.InconsistentSnapshot ->
        "Danh sách ví và bảng số dư máy chủ không khớp cùng thời điểm. Vui lòng thử lại để lấy bản chụp nhất quán."
}
