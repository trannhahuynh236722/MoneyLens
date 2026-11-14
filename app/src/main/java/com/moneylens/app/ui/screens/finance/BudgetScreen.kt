package com.moneylens.app.ui.screens.finance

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
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import kotlinx.coroutines.launch
import java.time.YearMonth

@Composable
fun BudgetScreen(onBack: () -> Unit) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    var monthText by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var overallEditor by rememberSaveable { mutableStateOf(true) }
    var categoryId by rememberSaveable { mutableStateOf<String?>(null) }
    val month = YearMonth.parse(monthText)
    val summary = summarizeSpending(transactions.transactions, DateRange(month.atDay(1), month.plusMonths(1).atDay(1)))
    val state = finance.state
    val overall = state.overallBudget(month)
    val categories = state.allCategories(transactions.transactions)
    val limits = state.budgets.filter { it.month == monthText && it.categoryId != null }
    FinancePage("Ngân sách", "Đặt giới hạn và theo dõi chi tiêu thực tế", onBack) {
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
                    Text(money(summary.expense), fontSize = 27.sp, fontWeight = FontWeight.ExtraBold)
                    if (overall == null) {
                        Text("Chưa thiết lập ngân sách tổng", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Thiết lập ngân sách tháng ›", fontSize = 12.sp, color = MaterialTheme.colorScheme.secondary)
                    } else {
                        val remaining = overall.limit - summary.expense
                        Text(if (remaining >= 0) "Còn ${money(remaining)} để chi · Giới hạn ${money(overall.limit)}"
                            else "Vượt ${money(-remaining)} · Giới hạn ${money(overall.limit)}",
                            fontSize = 12.sp, color = if (remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        LinearProgressIndicator(progress = { (summary.expense.toDouble() / overall.limit).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(8.dp), color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {})
                        if (summary.expense >= overall.limit * .8) Text("Đã sử dụng ${(summary.expense.toDouble() / overall.limit * 100).toInt()}% ngân sách",
                            fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                        Text("Chạm để chỉnh sửa", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        item {
            Text("Danh mục chi tiêu", fontSize = 19.sp, fontWeight = FontWeight.Bold)
            transactions.error?.let { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.error) }
        }
        items(limits, key = { it.categoryId!! }) { budget ->
            val category = categories.find { it.id == budget.categoryId }
            if (category != null) {
                val spent = summary.categories[category.name] ?: 0L
                Surface(onClick = { overallEditor = false; categoryId = category.id; editing = true },
                    shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CategoryBadge(category, Modifier.size(45.dp))
                        Column(Modifier.weight(1f)) {
                            Row(Modifier.fillMaxWidth()) {
                                Text(category.name, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold)
                                Text("${(spent.toDouble() / budget.limit * 100).toInt()}%", fontSize = 11.sp,
                                    color = if (spent > budget.limit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text("${money(spent)} / ${money(budget.limit)}", fontSize = 11.sp, lineHeight = 17.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            LinearProgressIndicator(progress = { (spent.toDouble() / budget.limit).toFloat().coerceIn(0f, 1f) },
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
    if (editing) BudgetEditor(month, overallEditor, categoryId) { editing = false }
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
                FigmaAsset("96b1e.png", Modifier.size(60.dp))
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
