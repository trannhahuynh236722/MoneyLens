/** Màn hình xem và chỉnh sửa ngân sách theo tháng. */
package com.moneylens.app.ui.screens.finance

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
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
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsContent
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsViewModel
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import kotlinx.coroutines.launch
import java.time.YearMonth

enum class BudgetSourceTab {
    LOCAL,
    REMOTE
}

/**
 * Nhận callback điều hướng và ViewModel ngân sách; chọn nguồn theo phiên và mạng, sau đó đọc
 * hoặc lưu hạn mức tháng cho kho dữ liệu tương ứng.
 */
@Composable
fun ManHinhNganSach(
    onBack: () -> Unit,
    onLogin: () -> Unit = {},
    remoteViewModel: RemoteMonthlyBudgetsViewModel = viewModel()
) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    val currentRemoteSession = AuthSessionStore.snapshotOrNull()
    val isLoggedIn = currentRemoteSession != null
    val isOnline by rememberIsOnline()
    val useRemote = NetworkMonitor.resolveDataMode(isLoggedIn, isOnline) == DataMode.REMOTE

    var monthText by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var overallEditor by rememberSaveable { mutableStateOf(true) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(useRemote, currentRemoteSession?.loginId) {
        if (useRemote) {
            editing = false
            remoteViewModel.checkSessionAndLoad()
        } else if (currentRemoteSession == null) {
            remoteViewModel.clearForLogout()
        }
    }

    val month = YearMonth.parse(monthText)
    val summary = remember(transactions.transactions, month) {
        summarizeSpending(transactions.transactions, DateRange(month.atDay(1), month.plusMonths(1).atDay(1)))
    }
    val transactionsReady = !transactions.loading && transactions.error == null && !summary.hasOverflow
    val state = finance.state
    val overall = state.overallBudget(month)
    val overallEval = overall?.let {
        evaluateBudget(it.limit, if (transactionsReady) summary.expense else null, hasOverflow = summary.hasOverflow)
    }
    val categories = state.allCategories(transactions.transactions)
    val limits = state.budgets.filter { it.month == monthText && it.categoryId != null }

    MoneyLensBackground {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Text("Ngân sách", fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = if (!useRemote) {
                        "Đặt giới hạn và theo dõi chi tiêu thực tế trên thiết bị"
                    } else {
                        "Theo dõi ngân sách tháng và tổng hợp chi tiêu từ máy chủ"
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
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                            MoneyLensTextButton(onClick = { monthText = month.minusMonths(1).toString() },
                                modifier = Modifier.semantics { contentDescription = "Ngân sách tháng trước" }) { Text("‹", fontSize = 24.sp) }
                            Text("Tháng ${month.monthValue}, ${month.year}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            MoneyLensTextButton(onClick = { monthText = month.plusMonths(1).toString() },
                                modifier = Modifier.semantics { contentDescription = "Ngân sách tháng sau" }) { Text("›", fontSize = 24.sp) }
                        }
                    }
                    item {
                        Surface(onClick = { overallEditor = true; categoryId = null; editing = true }, shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surface) {
                            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Ngân sách tháng ${month.monthValue}", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(if (transactionsReady) money(summary.expense) else "—", fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                                if (overall == null || overallEval == null) {
                                    Text("Chưa thiết lập ngân sách tổng", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text("Thiết lập ngân sách tháng ›", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                                } else if (!overallEval.isAvailable) {
                                    Text(
                                        if (summary.hasOverflow) "Tổng chi tiêu vượt giới hạn an toàn · Giới hạn ${money(overall.limit)}"
                                        else "Chưa đọc được chi tiêu để đối chiếu · Giới hạn ${money(overall.limit)}",
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    LinearProgressIndicator(progress = { 0f },
                                        modifier = Modifier.fillMaxWidth().height(8.dp), color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {})
                                    Text("Chạm để chỉnh sửa", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                } else {
                                    val remaining = overallEval.remaining
                                    Text(
                                        when {
                                            remaining == null -> "Giới hạn ${money(overall.limit)}"
                                            remaining >= 0 -> "Còn ${money(remaining)} để chi · Giới hạn ${money(overall.limit)}"
                                            else -> "Vượt ${overallEval.overspentAmount?.let(::money) ?: "—"} · Giới hạn ${money(overall.limit)}"
                                        },
                                        fontSize = 12.sp,
                                        color = if (overallEval.isOverspent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    LinearProgressIndicator(progress = { overallEval.progressFraction },
                                        modifier = Modifier.fillMaxWidth().height(8.dp), color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {})
                                    if (overallEval.isNearLimit) {
                                        Text("Đã sử dụng ${overallEval.usagePercent}% ngân sách",
                                            fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                                    }
                                    Text("Chạm để chỉnh sửa", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    item {
                        Text("Danh mục chi tiêu", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                        transactions.error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
                        if (summary.hasOverflow) {
                            Text("Tổng chi tiêu vượt giới hạn tính toán an toàn.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    items(limits, key = { it.categoryId!! }) { budget ->
                        val category = categories.find { it.id == budget.categoryId }
                        if (category != null) {
                            val spent = if (transactionsReady) summary.categories[category.name] ?: 0L else null
                            val catEval = evaluateBudget(budget.limit, spent, hasOverflow = summary.hasOverflow)
                            Surface(onClick = { overallEditor = false; categoryId = category.id; editing = true },
                                shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                                Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    CategoryBadge(category, Modifier.size(45.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(Modifier.fillMaxWidth()) {
                                            Text(category.name, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                                            Text(
                                                if (catEval.isAvailable) "${catEval.usagePercent}%" else "—",
                                                fontSize = 11.sp,
                                                color = if (catEval.isOverspent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            "${catEval.spent?.let(::money) ?: "—"} / ${money(budget.limit)}",
                                            fontSize = 11.sp, lineHeight = 17.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        LinearProgressIndicator(progress = { catEval.progressFraction },
                                            modifier = Modifier.fillMaxWidth().padding(top = 5.dp).height(7.dp), drawStopIndicator = {},
                                            color = categoryBackgrounds[category.color], trackColor = MaterialTheme.colorScheme.surfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                    if (limits.isEmpty()) item {
                        MoneyLensCard(Modifier.fillMaxWidth()) {
                            Text("Chưa có ngân sách theo danh mục", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("Thêm hạn mức cho các nhóm chi tiêu bạn muốn theo dõi.", fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item {
                        Button(onClick = { overallEditor = false; categoryId = null; editing = true },
                            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(17.dp),
                            enabled = !finance.loading && finance.error == null) { Text("+  Thêm danh mục") }
                        Text("Ngân sách áp dụng cho tháng đang chọn. Chưa hỗ trợ tự động chuyển phần dư hoặc gửi thông báo theo lịch.",
                            fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            } else {
                RemoteMonthlyBudgetsContent(
                    viewModel = remoteViewModel,
                    onLogin = onLogin,
                    modifier = Modifier.weight(1f).padding(horizontal = 22.dp)
                )
            }
        }
    }
    if (!useRemote && editing) BudgetEditor(month, overallEditor, categoryId) { editing = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BudgetEditor(month: YearMonth, overall: Boolean, initialCategoryId: String?, onDismiss: () -> Unit) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    val categories = finance.state.allCategories(transactions.transactions).filter { it.type == TransactionTypeUi.EXPENSE }
    var categoryId by rememberSaveable { mutableStateOf(if (overall) null else initialCategoryId
        ?: categories.firstOrNull { !it.archived && finance.state.budgets.none { budget -> budget.month == month.toString() && budget.categoryId == it.id } }?.id
        ?: categories.firstOrNull { !it.archived }?.id) }
    val original = finance.state.budgets.find { it.month == month.toString() && it.categoryId == categoryId }
    var limit by rememberSaveable { mutableStateOf(original?.limit?.toString().orEmpty()) }
    var note by rememberSaveable { mutableStateOf(original?.note.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(categoryId) {
        val existing = finance.state.budgets.find { it.month == month.toString() && it.categoryId == categoryId }
        limit = existing?.limit?.toString().orEmpty()
        note = existing?.note.orEmpty()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving || it != SheetValue.Hidden })
    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Thiết lập ngân sách", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Text("Tháng ${month.monthValue}, ${month.year}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(Icons.Default.AccountBalanceWallet, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
            }
            if (overall) Text("Ngân sách tổng trong tháng", fontSize = 14.sp, fontWeight = FontWeight.Bold)
            else FinancePicker("Danh mục", categoryId.orEmpty(),
                categories.filter { !it.archived || it.id == categoryId }.map { it.id },
                { id -> categories.find { it.id == id }?.name ?: "Chọn danh mục" }, { categoryId = it })
            OutlinedTextField(limit, { if (it.length <= 15 && it.all(Char::isDigit)) limit = it }, Modifier.fillMaxWidth(),
                label = { Text("Ngân sách mục tiêu (VND)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), shape = RoundedCornerShape(13.dp))
            OutlinedTextField(note, { if (it.length <= 140) note = it }, Modifier.fillMaxWidth(),
                label = { Text("Ghi chú") }, shape = RoundedCornerShape(13.dp))
            Text("Chu kỳ: tháng đang chọn · Bắt đầu ngày 01. Cảnh báo trong ứng dụng khi dùng từ 80%.",
                fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            Button(onClick = {
                if (!overall && categoryId == null) error = "Chọn danh mục chi tiêu."
                else {
                    saving = true
                    scope.launch {
                        error = finance.saveBudget(month.toString(), categoryId, limit.toLongOrNull() ?: 0, note, transactions.transactions)
                        saving = false
                        if (error == null) onDismiss()
                    }
                }
            }, modifier = Modifier.fillMaxWidth().height(52.dp), enabled = !saving, shape = RoundedCornerShape(16.dp)) { Text(if (saving) "Đang lưu..." else "Lưu ngân sách") }
            if (original != null) MoneyLensTextButton(onClick = { confirmDelete = true }, enabled = !saving,
                modifier = Modifier.fillMaxWidth()) { Text("Xóa ngân sách", color = MaterialTheme.colorScheme.error) }
            MoneyLensTextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Hủy") }
            Spacer(Modifier.height(12.dp))
        }
    }
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text("Xóa ngân sách?") }, text = { Text("Chỉ xóa hạn mức của tháng này. Giao dịch vẫn được giữ nguyên.") },
        confirmButton = { MoneyLensTextButton(onClick = {
            confirmDelete = false
            saving = true
            scope.launch {
                error = finance.removeBudget(month.toString(), categoryId)
                saving = false
                if (error == null) onDismiss()
            }
        }) { Text("Xóa") } },
        dismissButton = { MoneyLensTextButton(onClick = { confirmDelete = false }) { Text("Hủy") } })
}
