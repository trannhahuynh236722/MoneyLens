/** Màn hình quản lý ví, số dư và chuyển tiền. */
package com.moneylens.app.ui.screens.finance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.*
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.DataMode
import com.moneylens.app.data.remote.NetworkMonitor
import com.moneylens.app.data.remote.rememberIsOnline
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceWalletsViewModel
import com.moneylens.app.ui.screens.finance.remote.RemoteWalletsContent
import com.moneylens.app.ui.theme.MoneyLensDesign
import kotlinx.coroutines.launch
import java.util.UUID

enum class WalletSourceTab {
    LOCAL,
    REMOTE
}

/**
 * Nhận trạng thái mở chuyển tiền, callback điều hướng và ViewModel ví; đọc ví theo nguồn hiện hành,
 * cho phép sửa ví và khởi tạo hoặc xem lịch sử chuyển tiền.
 */
@Composable
fun ManHinhVi(
    onBack: () -> Unit,
    initialTransfer: Boolean = false,
    onLogin: () -> Unit = {},
    onOpenRemoteTransfer: () -> Unit = {},
    onOpenRemoteTransferHistory: () -> Unit = {},
    remoteViewModel: RemoteFinanceWalletsViewModel = viewModel()
) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    val currentRemoteSession = AuthSessionStore.snapshotOrNull()
    val isLoggedIn = currentRemoteSession != null
    val isOnline by rememberIsOnline()
    val useRemote = NetworkMonitor.resolveDataMode(isLoggedIn, isOnline) == DataMode.REMOTE

    var showArchived by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var transfer by rememberSaveable { mutableStateOf(initialTransfer) }
    var notice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(useRemote, currentRemoteSession?.loginId) {
        if (useRemote) {
            adding = false
            editorId = null
            transfer = false
            remoteViewModel.checkSessionAndLoad()
        } else {
            remoteViewModel.closeEditor()
            remoteViewModel.dismissArchivePrompt()
            remoteViewModel.closeWalletDetail()
            if (currentRemoteSession == null) {
                remoteViewModel.clearForLogout()
            }
        }
    }

    val state = finance.state
    val active = state.wallets.filterNot { it.archived }
    val visible = state.wallets.filter { showArchived || !it.archived }
    val transactionsReady = !transactions.loading && transactions.error == null
    val walletSummary = remember(state, transactions.transactions, transactionsReady) {
        buildWalletSummarySnapshot(state, transactions.transactions, transactionsReady)
    }
    val totalText = walletSummary.totalBalance?.let(::money) ?: "—"

    MoneyLensBackground {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Text("Quản lý ví", fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = if (!useRemote) {
                        "Theo dõi số dư của từng ví và tài khoản"
                    } else {
                        "Tạo, sửa, lưu trữ ví, xem số dư chính xác và chuyển tiền máy chủ"
                    },
                    fontSize = 11.sp,
                    lineHeight = 17.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp)
                )
                Spacer(Modifier.height(10.dp))
                DataModeStatusBanner(
                    isLoggedIn = isLoggedIn,
                    isOnline = isOnline,
                    onLogin = onLogin,
                    modifier = Modifier.padding(bottom = 0.dp)
                )
            }

            if (!useRemote) {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(22.dp, 0.dp, 22.dp, 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item { FinanceHealth(finance) }
                    item {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Tổng số dư hiện tại", fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                                    Text(totalText, fontSize = if (totalText.length > 15) 20.sp else 27.sp, lineHeight = 36.sp,
                                        fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 10.dp))
                                    Text("${active.size} ví đang sử dụng", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FigmaAsset("55c93.png", Modifier.size(110.dp))
                            }
                            if (walletSummary.hasOverflow) {
                                Text("Tổng số dư vượt giới hạn tính toán an toàn.", fontSize = 10.sp, lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.error)
                            } else if (state.wallets.any { it.archived }) {
                                Text("Tổng số dư bao gồm cả ví đã lưu trữ.", fontSize = 10.sp, lineHeight = 16.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    item {
                        Text("Danh sách ví", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        if (state.wallets.any { it.archived }) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(showArchived, { showArchived = it })
                            Text("Hiện ví đã lưu trữ", fontSize = 11.sp)
                        }
                    }
                    items(visible, key = { it.id }) { wallet ->
                        Surface(onClick = { editorId = wallet.id }, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.fillMaxWidth().heightIn(min = 83.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                WalletBadge(wallet)
                                Column(Modifier.weight(1f)) {
                                    Text(wallet.name, fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                                    Text(if (wallet.archived) "Đã lưu trữ" else if (state.defaultWalletId == wallet.id) "Ví mặc định" else wallet.kind.label,
                                        fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val balance = walletSummary.perWalletBalances[wallet.id]
                                Text(balance?.let(::money) ?: "—", fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    color = if (balance != null && balance < 0) MoneyLensDesign.colors.expenseText else MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("›", fontSize = 22.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    if (visible.isEmpty()) item {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Text("Chưa có ví", fontWeight = FontWeight.Bold)
                            Text("Tạo ví và nhập số dư ban đầu của bạn. Giao dịch cũ chưa được tự động gắn ví.", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item {
                        val unassigned = transactions.transactions.count { state.assignments[it.id] == null }
                        if (unassigned > 0) Text("$unassigned giao dịch chưa gắn ví. Mở Sửa giao dịch để chọn ví; tổng thu/chi vẫn được giữ nguyên.",
                            fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        transactions.error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                        Button(onClick = { adding = true }, enabled = !finance.loading && finance.error == null,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(54.dp), shape = RoundedCornerShape(17.dp)) { Text("+  Thêm ví mới") }
                        OutlinedButton(onClick = { transfer = true }, enabled = active.size >= 2 && !transactions.loading && transactions.error == null,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).height(48.dp), shape = RoundedCornerShape(17.dp)) { Text("Chuyển tiền giữa ví") }
                        Text("Chuyển tiền giữa các ví không tính là thu nhập hoặc chi tiêu mới. Ví được quản lý cục bộ, không kết nối ngân hàng.",
                            fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    }
                    if (state.transfers.isNotEmpty()) item {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Text("Chuyển ví gần đây", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            state.transfers.takeLast(5).reversed().forEach { record ->
                                val from = state.wallets.find { it.id == record.fromWallet }?.name.orEmpty()
                                val to = state.wallets.find { it.id == record.toWallet }?.name.orEmpty()
                                Text("$from → $to · ${money(record.amount)}", fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                                Text(record.date, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            } else {
                RemoteWalletsContent(
                    viewModel = remoteViewModel,
                    onLogin = onLogin,
                    onOpenRemoteTransfer = onOpenRemoteTransfer,
                    onOpenRemoteTransferHistory = onOpenRemoteTransferHistory,
                    modifier = Modifier.weight(1f).padding(horizontal = 22.dp)
                )
            }
        }
    }
    if (!useRemote && (adding || editorId != null)) WalletEditor(state.wallets.find { it.id == editorId }) { adding = false; editorId = null }
    if (!useRemote && transfer) TransferEditor(onDismiss = { transfer = false }, onSaved = {
        transfer = false; notice = "Đã chuyển tiền giữa hai ví. Tổng thu/chi không thay đổi."
    })
    notice?.let { MoneyLensNotice(it) { notice = null } }
}

@Composable
private fun WalletBadge(wallet: FinanceWallet) {
    if (wallet.icon != "wallet") {
        CategoryBadge(FinanceCategory(wallet.id, wallet.name, com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE, wallet.icon, 3), Modifier.size(48.dp))
        return
    }
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        when (wallet.kind) {
            WalletKind.CASH -> {
                FigmaAsset("840d9.svg", Modifier.size(48.dp))
                FigmaAsset("b9df8.svg", Modifier.size(28.dp, 22.dp))
                FigmaAsset("dcb29.svg", Modifier.offset(x = 8.dp, y = 1.dp).size(15.dp, 10.dp))
                FigmaAsset("41ac5.svg", Modifier.offset(x = 6.dp, y = 1.dp).size(3.dp))
            }
            WalletKind.BANK -> {
                FigmaAsset("d3dd5.svg", Modifier.size(48.dp))
                FigmaAsset("34670.svg", Modifier.offset(y = (-11).dp).size(32.dp, 11.dp))
                FigmaAsset("f9835.svg", Modifier.offset(y = (-4).dp).size(30.dp, 2.dp))
                listOf(-10, 0, 10).forEach { x -> FigmaAsset("53c83.svg", Modifier.offset(x.dp, 4.dp).size(2.dp, 15.dp)) }
                FigmaAsset("9d536.svg", Modifier.offset(y = 13.dp).size(34.dp, 2.dp))
            }
            WalletKind.EWALLET -> {
                FigmaAsset("4247e.svg", Modifier.size(48.dp))
                FigmaAsset("66411.svg", Modifier.size(28.dp, 23.dp))
                FigmaAsset("2dd09.svg", Modifier.offset(y = (-3).dp).size(26.dp, 2.dp))
                FigmaAsset("9955e.svg", Modifier.offset(x = (-5).dp, y = 5.dp).size(10.dp, 2.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WalletEditor(original: FinanceWallet?, onDismiss: () -> Unit) {
    val finance = LocalFinanceStore.current ?: return
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var opening by rememberSaveable { mutableStateOf(original?.openingBalance?.toString() ?: "0") }
    var kind by rememberSaveable { mutableStateOf(original?.kind ?: WalletKind.CASH) }
    var icon by rememberSaveable { mutableStateOf(original?.icon ?: "wallet") }
    var makeDefault by rememberSaveable { mutableStateOf(original != null && original.id == finance.state.defaultWalletId) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val draftId = rememberSaveable { original?.id ?: UUID.randomUUID().toString() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving || it != SheetValue.Hidden })
    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (original == null) "Thêm ví mới" else "Sửa ví", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Thiết lập ví để quản lý tiền chính xác hơn", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FigmaAsset("55c93.png", Modifier.size(60.dp))
            }
            OutlinedTextField(name, { if (it.length <= 50) name = it }, Modifier.fillMaxWidth(),
                label = { Text("Tên ví") }, singleLine = true, shape = RoundedCornerShape(13.dp))
            FinancePicker("Loại ví", kind, WalletKind.entries, { it.label }, { kind = it })
            OutlinedTextField(opening, { if (it.length <= 15 && it.all(Char::isDigit)) opening = it }, Modifier.fillMaxWidth(),
                label = { Text("Số dư ban đầu (VND)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true, shape = RoundedCornerShape(13.dp))
            Text("Số dư hiện tại = số dư ban đầu + thu − chi từ giao dịch gắn ví và chuyển ví.", fontSize = 10.sp, lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Biểu tượng", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(listOf("wallet", "bag", "food", "home", "car", "other")) { choice ->
                    Surface(onClick = { icon = choice }, modifier = Modifier.size(46.dp), color = categoryBackgrounds[3],
                        shape = RoundedCornerShape(12.dp), border = if (icon == choice) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null) {
                        Box(Modifier.semantics { contentDescription = "Biểu tượng ví $choice"; selected = icon == choice }, contentAlignment = Alignment.Center) {
                            FigmaAsset(categoryAsset(choice), Modifier.size(22.dp))
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = makeDefault, onCheckedChange = { makeDefault = it }, enabled = original?.archived != true)
                Text("Đặt làm ví mặc định", fontSize = 12.sp)
            }
            error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            Button(onClick = save@{
                val amount = opening.toLongOrNull()
                if (amount == null) { error = "Nhập số dư ban đầu hợp lệ."; return@save }
                saving = true
                scope.launch {
                    error = finance.saveWallet(FinanceWallet(draftId, name, kind, amount, icon, original?.archived ?: false), makeDefault)
                    saving = false
                    if (error == null) onDismiss()
                }
            }, modifier = Modifier.fillMaxWidth().height(52.dp), enabled = !saving, shape = RoundedCornerShape(16.dp)) { Text(if (saving) "Đang lưu..." else "Lưu ví") }
            if (original != null) MoneyLensTextButton(onClick = {
                saving = true
                scope.launch {
                    error = finance.archiveWallet(original.id, !original.archived)
                    saving = false
                    if (error == null) onDismiss()
                }
            }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text(if (original.archived) "Khôi phục ví" else "Lưu trữ ví") }
            MoneyLensTextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Hủy") }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransferEditor(onDismiss: () -> Unit, onSaved: () -> Unit) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    val wallets = finance.state.wallets.filterNot { it.archived }
    var from by rememberSaveable { mutableStateOf(wallets.firstOrNull()?.id.orEmpty()) }
    var to by rememberSaveable { mutableStateOf(wallets.getOrNull(1)?.id.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving || it != SheetValue.Hidden })
    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Chuyển tiền giữa ví", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Không tính là thu nhập hoặc chi tiêu mới.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (wallets.size < 2) Text("Cần ít nhất hai ví đang sử dụng. Hãy đóng bảng này và tạo thêm ví.", fontSize = 12.sp)
            val ids = wallets.map { it.id }
            fun walletLabel(id: String) = wallets.find { it.id == id }?.let { "${it.name} · ${money(finance.state.walletBalance(id, transactions.transactions))}" } ?: "Chọn ví"
            FinancePicker("Ví nguồn", from, ids, ::walletLabel, { from = it })
            FinancePicker("Ví nhận", to, ids, ::walletLabel, { to = it })
            OutlinedTextField(amount, { if (it.length <= 15 && it.all(Char::isDigit)) amount = it }, Modifier.fillMaxWidth(),
                label = { Text("Số tiền chuyển (VND)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                saving = true
                scope.launch {
                    error = finance.transfer(from, to, amount.toLongOrNull() ?: 0, transactions.transactions)
                    saving = false
                    if (error == null) onSaved()
                }
            }, modifier = Modifier.fillMaxWidth().height(52.dp), enabled = !saving && wallets.size >= 2 && !transactions.loading && transactions.error == null) {
                Text(if (saving) "Đang chuyển..." else "Xác nhận chuyển")
            }
            MoneyLensTextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Hủy") }
            Spacer(Modifier.height(12.dp))
        }
    }
}
