package com.moneylens.app.ui.screens.transaction.remote

import com.moneylens.app.ui.screens.transaction.detail.TransactionItemsSection

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.RemoteBalanceCalculationStatus
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.money
import com.moneylens.app.data.smartsnap.SnapDraftResult
import com.moneylens.app.data.smartsnap.TransactionMediaEvents
import com.moneylens.app.data.smartsnap.TransactionMediaRecord
import com.moneylens.app.data.smartsnap.TransactionMediaRepository
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSuccess
import java.io.File
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteTransactionDetailScreen(
    transactionId: Long,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onDelete: () -> Unit,
    onLogin: () -> Unit = {},
    onOpenRemoteWallets: () -> Unit = {},
    viewModel: RemoteTransactionCrudViewModel = viewModel(),
    walletViewModel: RemoteTransactionWalletViewModel = viewModel()
) {
    val context = LocalContext.current
    val currentSession = AuthSessionStore.snapshotOrNull()
    val accountKey = remember(currentSession?.userId) {
        SnapDraftResult.resolveAccountKey(currentSession)
    }
    val mediaRepository = remember(context) { TransactionMediaRepository(context) }
    val mediaRevision by TransactionMediaEvents.revision.collectAsState()
    var localMediaRecord by remember { mutableStateOf<TransactionMediaRecord?>(null) }

    LaunchedEffect(transactionId, currentSession?.loginId) {
        viewModel.checkSession()
        viewModel.loadDetail(transactionId)
        walletViewModel.checkSession()
        walletViewModel.loadAssignment(transactionId)
    }

    LaunchedEffect(transactionId, currentSession?.userId, mediaRevision) {
        localMediaRecord = if (currentSession != null) {
            mediaRepository.getMediaForTransaction(accountKey, transactionId)
        } else {
            null
        }
    }

    val detailState by viewModel.detailState.collectAsState()
    val mutationState by viewModel.mutationState.collectAsState()
    val walletAssignmentState by walletViewModel.assignmentState.collectAsState()
    val walletOptionsState by walletViewModel.walletOptionsState.collectAsState()
    val walletMutationState by walletViewModel.mutationState.collectAsState()

    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var showWalletPickerSheet by remember { mutableStateOf(false) }
    var alertNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(mutationState) {
        when (val state = mutationState) {
            is RemoteMutationUiState.Success -> {
                viewModel.resetMutationState()
                onDelete()
            }
            is RemoteMutationUiState.ValidationError -> alertNotice = state.message
            is RemoteMutationUiState.NetworkError -> alertNotice = "Lỗi kết nối mạng khi thực hiện thao tác."
            is RemoteMutationUiState.ServerError -> alertNotice = "Máy chủ phản hồi lỗi (${state.statusCode})."
            is RemoteMutationUiState.NonManualEditRejected -> alertNotice = "Chỉ giao dịch NHẬP TAY (MANUAL) mới có thể chỉnh sửa."
            else -> {}
        }
    }

    LaunchedEffect(walletMutationState) {
        when (val state = walletMutationState) {
            is RemoteWalletAssignmentMutationUiState.Success -> {
                alertNotice = state.message
            }
            is RemoteWalletAssignmentMutationUiState.Conflict -> {
                alertNotice = state.message
            }
            is RemoteWalletAssignmentMutationUiState.ValidationError -> {
                alertNotice = state.message
            }
            RemoteWalletAssignmentMutationUiState.NotFound -> {
                alertNotice = "Không tìm thấy giao dịch hoặc ví trên máy chủ."
            }
            RemoteWalletAssignmentMutationUiState.Forbidden -> {
                alertNotice = "Bạn không có quyền thay đổi liên kết ví cho giao dịch này."
            }
            RemoteWalletAssignmentMutationUiState.AuthenticationRequired,
            RemoteWalletAssignmentMutationUiState.SessionChanged -> {
                showWalletPickerSheet = false
                alertNotice = "Phiên đăng nhập đã hết hạn hoặc thay đổi. Vui lòng đăng nhập lại."
            }
            is RemoteWalletAssignmentMutationUiState.ServerError -> {
                if (!state.allowReconcile) {
                    alertNotice = "Máy chủ phản hồi lỗi (${state.statusCode})."
                }
            }
            RemoteWalletAssignmentMutationUiState.InvalidResponse -> {
                alertNotice = "Phản hồi liên kết ví từ máy chủ không hợp lệ."
            }
            else -> {}
        }
    }

    alertNotice?.let { notice ->
        MoneyLensNotice(notice) {
            alertNotice = null
            viewModel.resetMutationState()
            walletViewModel.dismissMutationFeedback()
        }
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            title = { Text("Xóa giao dịch trên máy chủ?") },
            text = { Text("Giao dịch này sẽ bị xóa mềm khỏi tài khoản máy chủ MoneyLens của bạn. Thao tác này không thể hoàn tác.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmDialog = false
                        viewModel.deleteTransaction(
                            id = transactionId,
                            onConfirmedDelete = {
                                if (currentSession != null) {
                                    mediaRepository.deleteMediaForTransaction(accountKey, transactionId)
                                }
                            }
                        )
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MoneyLensError)
                ) {
                    Text("Xóa", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    val txForDialog = (detailState as? RemoteDetailUiState.Success)?.transaction
    when (val confirmState = walletMutationState) {
        is RemoteWalletAssignmentMutationUiState.ConfirmingAssign -> {
            val isReassign = confirmState.currentAssignment.assigned
            val currentName = confirmState.currentAssignment.walletName
            AlertDialog(
                onDismissRequest = { walletViewModel.dismissConfirmation() },
                title = {
                    Text(if (isReassign) "Đổi ví cho giao dịch?" else "Gắn ví cho giao dịch?")
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (txForDialog != null) {
                            Text(
                                "${txForDialog.title} · ${formatRemoteAmount(txForDialog.amount)}",
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                        Text(
                            text = if (isReassign && !currentName.isNullOrBlank()) {
                                "Chuyển liên kết từ ví \"$currentName\" sang ví \"${confirmState.targetWallet.name}\" (${confirmState.targetWallet.kind.label})."
                            } else {
                                "Gắn giao dịch vào ví \"${confirmState.targetWallet.name}\" (${confirmState.targetWallet.kind.label})."
                            },
                            fontSize = 13.sp
                        )
                        Text(
                            "Số dư ví máy chủ sẽ được cập nhật theo giao dịch này. Dữ liệu trên thiết bị không bị thay đổi.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { walletViewModel.confirmAssign(transactionId) },
                        colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                    ) {
                        Text("Xác nhận", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { walletViewModel.dismissConfirmation() }) {
                        Text("Hủy")
                    }
                }
            )
        }

        is RemoteWalletAssignmentMutationUiState.ConfirmingUnassign -> {
            val currentName = confirmState.currentAssignment.walletName ?: "đã chọn"
            AlertDialog(
                onDismissRequest = { walletViewModel.dismissConfirmation() },
                title = { Text("Bỏ gắn ví khỏi giao dịch?") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Giao dịch sẽ được gỡ khỏi ví \"$currentName\" trên máy chủ và không còn tính vào số dư ví này.",
                            fontSize = 13.sp
                        )
                        if (confirmState.currentAssignment.walletArchived == true) {
                            Text(
                                "Lưu ý: Ví \"$currentName\" hiện đã lưu trữ nên bạn sẽ không thể gắn lại vào ví này sau khi gỡ.",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { walletViewModel.confirmUnassign(transactionId) },
                        colors = ButtonDefaults.textButtonColors(contentColor = MoneyLensError)
                    ) {
                        Text("Bỏ gắn ví", fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { walletViewModel.dismissConfirmation() }) {
                        Text("Hủy")
                    }
                }
            )
        }

        else -> {}
    }

    if (showWalletPickerSheet) {
        val currentAssignedWalletId = (walletAssignmentState as? RemoteTransactionWalletUiState.Loaded)
            ?.assignment
            ?.takeIf { it.assigned }
            ?.walletId
        val isMutationBusy = walletMutationState is RemoteWalletAssignmentMutationUiState.InProgress

        ModalBottomSheet(
            onDismissRequest = { if (!isMutationBusy) showWalletPickerSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ) {
            RemoteWalletPickerSheetContent(
                optionsState = walletOptionsState,
                currentAssignedWalletId = currentAssignedWalletId,
                isBusy = isMutationBusy,
                onSelectWallet = { option ->
                    showWalletPickerSheet = false
                    walletViewModel.requestAssignConfirmation(option.wallet)
                },
                onRetry = { walletViewModel.loadActiveWalletOptions(forceRefresh = true) },
                onLogin = {
                    showWalletPickerSheet = false
                    onLogin()
                },
                onOpenRemoteWallets = {
                    showWalletPickerSheet = false
                    onOpenRemoteWallets()
                },
                onDismiss = { showWalletPickerSheet = false }
            )
        }
    }

    MoneyLensBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Text("Chi tiết giao dịch máy chủ", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Quay lại")
                        }
                    },
                    actions = {
                        if (detailState is RemoteDetailUiState.Success) {
                            val tx = (detailState as RemoteDetailUiState.Success).transaction
                            val isManual = tx.sourceType == "MANUAL"
                            IconButton(
                                onClick = {
                                    if (isManual) {
                                        onEdit(tx.transactionId)
                                    } else {
                                        alertNotice = "Chỉ giao dịch NHẬP TAY (MANUAL) mới có thể chỉnh sửa."
                                    }
                                }
                            ) {
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Chỉnh sửa",
                                    tint = if (isManual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                )
                            }
                            IconButton(onClick = { showDeleteConfirmDialog = true }) {
                                Icon(
                                    Icons.Default.DeleteOutline,
                                    contentDescription = "Xóa",
                                    tint = MoneyLensError
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        ) { innerPadding ->
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(horizontal = 20.dp)
            ) {
                when (val state = detailState) {
                    is RemoteDetailUiState.Loading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = MoneyLensPurple)
                        }
                    }

                    is RemoteDetailUiState.AuthenticationRequired -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Text("Yêu cầu đăng nhập", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Vui lòng đăng nhập để xem chi tiết giao dịch này.", fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = onLogin) { Text("Đăng nhập") }
                            }
                        }
                    }

                    is RemoteDetailUiState.NotFound -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Text("Không tìm thấy giao dịch", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Giao dịch không tồn tại, đã bị xóa hoặc thuộc tài khoản khác.", fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(onClick = onBack) { Text("Quay lại") }
                            }
                        }
                    }

                    is RemoteDetailUiState.NetworkError -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Text("Lỗi kết nối", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Không thể tải thông tin từ máy chủ. Vui lòng thử lại.", fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = { viewModel.loadDetail(transactionId) }) { Text("Thử lại") }
                            }
                        }
                    }

                    is RemoteDetailUiState.Forbidden -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Text("Từ chối truy cập", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Bạn không có quyền truy cập giao dịch này.", fontSize = 13.sp)
                            }
                        }
                    }

                    is RemoteDetailUiState.ServerError -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Text("Lỗi máy chủ (${state.statusCode})", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Máy chủ tạm thời không thể xử lý yêu cầu.", fontSize = 13.sp)
                            }
                        }
                    }

                    is RemoteDetailUiState.SessionChanged -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            MoneyLensCard(Modifier.fillMaxWidth()) {
                                Text("Phiên làm việc đã thay đổi", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                                Text("Tài khoản đã đăng xuất hoặc thay đổi.", fontSize = 13.sp)
                                Spacer(Modifier.height(8.dp))
                                Button(onClick = onLogin) { Text("Đăng nhập") }
                            }
                        }
                    }

                    is RemoteDetailUiState.Success -> {
                        val tx = state.transaction
                        RemoteTransactionDetailBody(
                            tx = tx,
                            localMedia = localMediaRecord,
                            walletAssignmentState = walletAssignmentState,
                            walletMutationState = walletMutationState,
                            onRetryAssignmentLoad = { walletViewModel.loadAssignment(tx.transactionId, forceRefresh = true) },
                            onOpenWalletPicker = {
                                walletViewModel.openWalletPicker(forceRefresh = true)
                                showWalletPickerSheet = true
                            },
                            onRequestUnassign = { walletViewModel.requestUnassignConfirmation() },
                            onReconcileStatus = { walletViewModel.reconcileAfterUncertainMutation(tx.transactionId) },
                            onLogin = onLogin
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteTransactionDetailBody(
    tx: RemoteTransaction,
    localMedia: TransactionMediaRecord?,
    walletAssignmentState: RemoteTransactionWalletUiState,
    walletMutationState: RemoteWalletAssignmentMutationUiState,
    onRetryAssignmentLoad: () -> Unit,
    onOpenWalletPicker: () -> Unit,
    onRequestUnassign: () -> Unit,
    onReconcileStatus: () -> Unit,
    onLogin: () -> Unit
) {
    val isIncome = tx.transactionType == "INCOME"
    val amountColor = if (isIncome) MoneyLensSuccess else MoneyLensError
    val prefix = if (isIncome) "+" else "-"
    val mediaPath = localMedia?.preferredDisplayPath
    val mediaBitmap by produceState<ImageBitmap?>(initialValue = null, mediaPath) {
        value = if (mediaPath.isNullOrBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val file = File(mediaPath)
                    if (!file.isFile || file.length() == 0L) return@runCatching null
                    val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                    BitmapFactory.decodeFile(file.absolutePath, opts)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.Cloud, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text("Bản ghi máy chủ (Đã xác thực)", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }

        if (mediaBitmap != null) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Image(
                        bitmap = mediaBitmap!!,
                        contentDescription = tx.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    )
                    Text(
                        text = "Ảnh chứng từ lưu trên thiết bị · Giao dịch máy chủ",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = prefix + formatRemoteAmount(tx.amount),
                    fontSize = 28.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = amountColor
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = tx.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (isIncome) MoneyLensSuccess.copy(alpha = 0.12f) else MoneyLensError.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = if (isIncome) "Thu nhập" else "Chi tiêu",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = amountColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                DetailRowItem("Mã giao dịch máy chủ", "#${tx.transactionId}")
                val dateStr = try {
                    tx.transactionDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss"))
                } catch (_: Exception) {
                    tx.transactionDate.toString()
                }
                DetailRowItem("Thời gian", dateStr)
                DetailRowItem("Danh mục", if (tx.categoryId != null) "#${tx.categoryId}" else "Không có danh mục")
                DetailRowItem("Nguồn giao dịch", tx.sourceType ?: "MANUAL")
                if (!tx.merchantName.isNullOrBlank()) {
                    DetailRowItem("Đơn vị / Cửa hàng", tx.merchantName)
                }
                if (!tx.note.isNullOrBlank()) {
                    DetailRowItem("Ghi chú", tx.note)
                }
                TransactionItemsSection(tx.items, tx.itemTotalWarning, tx.receiptBreakdown)
            }
        }

        RemoteTransactionWalletSection(
            assignmentState = walletAssignmentState,
            mutationState = walletMutationState,
            onRetryLoad = onRetryAssignmentLoad,
            onOpenWalletPicker = onOpenWalletPicker,
            onRequestUnassign = onRequestUnassign,
            onReconcileStatus = onReconcileStatus,
            onLogin = onLogin
        )

        if (tx.sourceType != "MANUAL") {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        "Giao dịch tạo từ ${tx.sourceType} được bảo vệ tính toàn vẹn chứng từ và không thể sửa nội dung. Bạn vẫn có thể gắn ví máy chủ.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun RemoteTransactionWalletSection(
    assignmentState: RemoteTransactionWalletUiState,
    mutationState: RemoteWalletAssignmentMutationUiState,
    onRetryLoad: () -> Unit,
    onOpenWalletPicker: () -> Unit,
    onRequestUnassign: () -> Unit,
    onReconcileStatus: () -> Unit,
    onLogin: () -> Unit
) {
    val isMutationBusy = mutationState is RemoteWalletAssignmentMutationUiState.InProgress

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.AccountBalanceWallet,
                        contentDescription = null,
                        tint = MoneyLensPurple,
                        modifier = Modifier.size(20.dp)
                    )
                    Text("Ví máy chủ", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
                if (isMutationBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MoneyLensPurple
                    )
                }
            }

            Text(
                "Liên kết trực tiếp với ví trên máy chủ. Không tự gắn ví mặc định và không ghi vào ví cục bộ.",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Uncertain mutation / reload pending banner with explicit GET reconciliation
            val reconcileMessage: String? = when (mutationState) {
                is RemoteWalletAssignmentMutationUiState.UncertainTimeout -> mutationState.message
                is RemoteWalletAssignmentMutationUiState.PostMutationReloadPending -> mutationState.message
                is RemoteWalletAssignmentMutationUiState.ServerError ->
                    if (mutationState.allowReconcile) {
                        "Máy chủ phản hồi lỗi (${mutationState.statusCode}) khi cập nhật ví. Hãy kiểm tra lại trạng thái thay vì gửi lại tự động."
                    } else null
                else -> null
            }

            if (reconcileMessage != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            reconcileMessage,
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        OutlinedButton(
                            onClick = onReconcileStatus,
                            enabled = !isMutationBusy,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Kiểm tra lại trạng thái", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            when (assignmentState) {
                RemoteTransactionWalletUiState.Idle,
                RemoteTransactionWalletUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MoneyLensPurple)
                        Text("Đang tải trạng thái ví...", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }

                RemoteTransactionWalletUiState.AuthenticationRequired,
                RemoteTransactionWalletUiState.SessionChanged -> {
                    Text(
                        "Phiên đăng nhập đã hết hạn hoặc thay đổi.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    Button(
                        onClick = onLogin,
                        colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                    ) {
                        Text("Đăng nhập")
                    }
                }

                RemoteTransactionWalletUiState.NotFound -> {
                    Text(
                        "Không tìm thấy thông tin gắn ví cho giao dịch này trên máy chủ.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = onRetryLoad) {
                        Text("Thử lại")
                    }
                }

                RemoteTransactionWalletUiState.Forbidden -> {
                    Text(
                        "Bạn không có quyền xem thông tin ví của giao dịch này.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                RemoteTransactionWalletUiState.NetworkError -> {
                    Text(
                        "Lỗi kết nối mạng khi tải ví gắn với giao dịch.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = onRetryLoad) {
                        Text("Thử lại")
                    }
                }

                is RemoteTransactionWalletUiState.ServerError -> {
                    Text(
                        "Máy chủ phản hồi lỗi (${assignmentState.statusCode}) khi tải trạng thái ví.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = onRetryLoad) {
                        Text("Thử lại")
                    }
                }

                RemoteTransactionWalletUiState.InvalidResponse -> {
                    Text(
                        "Dữ liệu liên kết ví từ máy chủ không hợp lệ.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedButton(onClick = onRetryLoad) {
                        Text("Thử lại")
                    }
                }

                is RemoteTransactionWalletUiState.Loaded -> {
                    val assignment = assignmentState.assignment
                    if (assignment.assigned) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = assignment.walletName.orEmpty(),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (assignment.walletArchived == true) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.errorContainer
                                        ) {
                                            Text(
                                                "Ví đã lưu trữ",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = assignment.walletKind?.label ?: "Ví máy chủ",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onOpenWalletPicker,
                                enabled = !isMutationBusy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                            ) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Đổi ví", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            OutlinedButton(
                                onClick = onRequestUnassign,
                                enabled = !isMutationBusy,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MoneyLensError)
                            ) {
                                Text("Bỏ gắn ví", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    } else {
                        Text(
                            "Chưa gắn ví",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Giao dịch này chưa được gán vào ví máy chủ nào.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onOpenWalletPicker,
                            enabled = !isMutationBusy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                        ) {
                            Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Gắn ví máy chủ", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RemoteWalletPickerSheetContent(
    optionsState: RemoteWalletOptionsUiState,
    currentAssignedWalletId: Long?,
    isBusy: Boolean,
    onSelectWallet: (RemoteAssignableWalletOption) -> Unit,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    onOpenRemoteWallets: () -> Unit,
    onDismiss: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Chọn ví máy chủ đang hoạt động", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text(
            "Chỉ hiển thị các ví đang hoạt động trên máy chủ. Ví đã lưu trữ không thể được chọn để gắn mới.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        when (optionsState) {
            RemoteWalletOptionsUiState.Idle,
            RemoteWalletOptionsUiState.Loading -> {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = MoneyLensPurple)
                }
            }

            RemoteWalletOptionsUiState.AuthenticationRequired,
            RemoteWalletOptionsUiState.SessionChanged -> {
                Text("Phiên đăng nhập đã hết hạn hoặc thay đổi.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                Button(onClick = onLogin) { Text("Đăng nhập") }
            }

            RemoteWalletOptionsUiState.Forbidden -> {
                Text("Bạn không có quyền xem danh sách ví máy chủ.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
            }

            RemoteWalletOptionsUiState.NetworkError -> {
                Text("Lỗi kết nối mạng khi tải danh sách ví.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("Thử lại") }
            }

            is RemoteWalletOptionsUiState.ServerError -> {
                Text("Lỗi máy chủ (${optionsState.statusCode}) khi tải ví.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("Thử lại") }
            }

            RemoteWalletOptionsUiState.InvalidResponse -> {
                Text("Dữ liệu danh sách ví từ máy chủ không hợp lệ.", fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = onRetry) { Text("Thử lại") }
            }

            RemoteWalletOptionsUiState.Empty -> {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("Không có ví đang hoạt động", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Text(
                        "Tài khoản hiện không có ví máy chủ nào đang hoạt động để gắn.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(onClick = onOpenRemoteWallets) {
                        Text("Xem ví máy chủ")
                    }
                }
            }

            is RemoteWalletOptionsUiState.Ready -> {
                if (!optionsState.balancesAvailable) {
                    Text(
                        "Số dư ví hiện chưa khả dụng — bạn vẫn có thể chọn ví theo thông tin ví máy chủ.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(optionsState.options, key = { it.wallet.walletId }) { option ->
                        val isCurrent = currentAssignedWalletId == option.wallet.walletId
                        val balanceText = when {
                            option.balance == null -> "—"
                            option.balance.calculationStatus == RemoteBalanceCalculationStatus.AVAILABLE &&
                                option.balance.currentBalance != null -> money(option.balance.currentBalance)
                            else -> "—"
                        }
                        Surface(
                            onClick = { if (!isCurrent && !isBusy) onSelectWallet(option) },
                            enabled = !isCurrent && !isBusy,
                            shape = RoundedCornerShape(14.dp),
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        option.wallet.name,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val subtitle = buildString {
                                        append(option.wallet.kind.label)
                                        if (option.wallet.defaultWallet) append(" · Mặc định")
                                        if (isCurrent) append(" · Đang gắn")
                                    }
                                    Text(
                                        subtitle,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                val balanceColor = when {
                                    option.balance?.currentBalance != null &&
                                        option.balance.currentBalance < 0L -> MoneyLensDesign.colors.expenseText
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                                Text(
                                    balanceText,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = balanceColor
                                )
                            }
                        }
                    }
                }
            }
        }

        TextButton(
            onClick = onDismiss,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Đóng")
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun DetailRowItem(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}
