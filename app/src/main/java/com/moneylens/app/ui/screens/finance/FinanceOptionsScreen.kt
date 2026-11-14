package com.moneylens.app.ui.screens.finance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import kotlinx.coroutines.launch

@Composable
fun FinanceOptionsScreen(onBack: () -> Unit, onWallets: () -> Unit, onBudgets: () -> Unit, onCategories: () -> Unit) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    var choice by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val state = finance.state
    FinancePage("Tùy chọn tài chính", "Thiết lập tiền tệ, ngân sách và giao dịch", onBack) {
        item { FinanceHealth(finance) }
        item {
            MoneyLensCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Tiền bạc theo cách của bạn", fontSize = 15.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
                        Text("Thiết lập cách hiển thị và theo dõi giao dịch.", fontSize = 11.sp, lineHeight = 17.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FigmaAsset("3945e.png", Modifier.size(94.dp))
                }
            }
        }
        item { Text("Đơn vị & thời gian", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        item { FinanceOption("Đơn vị tiền tệ", "VND", "wallet") { notice = "Hiện ứng dụng hỗ trợ Việt Nam Đồng (VND), chưa hỗ trợ quy đổi tiền tệ." } }
        item { FinanceOption("Định dạng số", "1.000.000đ", "other") { notice = "Số tiền hiển thị theo định dạng Việt Nam: dấu chấm phân tách hàng nghìn." } }
        item { FinanceOption("Bắt đầu tuần", "Thứ Hai", "home") { notice = "Lịch chi tiêu hiện bắt đầu từ Thứ Hai." } }
        item { FinanceOption("Chu kỳ ngân sách", "Tháng, từ ngày 01", "other") { onBudgets() } }
        item { Text("Mặc định giao dịch", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        item { FinanceOption("Danh mục mặc định", state.defaultExpenseName(transactions.transactions), "bag", testTag = "option-default-category") { choice = "category" } }
        item { FinanceOption("Ví mặc định", state.wallets.find { it.id == state.defaultWalletId && !it.archived }?.name ?: "Chưa chọn", "wallet", testTag = "option-default-wallet") {
            if (state.wallets.none { !it.archived }) onWallets() else choice = "wallet"
        } }
        item { Text("Quản lý tài chính", fontSize = 16.sp, fontWeight = FontWeight.Bold) }
        item { FinanceOption("Ngân sách", "Giới hạn tổng và theo danh mục từng tháng", "other", testTag = "option-budgets", onClick = onBudgets) }
        item { FinanceOption("Quản lý ví", "${state.wallets.count { !it.archived }} ví đang sử dụng", "wallet", testTag = "option-wallets", onClick = onWallets) }
        item { FinanceOption("Danh mục chi tiêu", "Tùy chỉnh danh mục thu và chi", "bag", testTag = "option-categories", onClick = onCategories) }
        item { Text("Các lựa chọn được lưu trên thiết bị. Định dạng và mốc thời gian hiện cố định như trên.",
            fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
    if (choice != null) AlertDialog(onDismissRequest = { if (!saving) choice = null },
        title = { Text(if (choice == "category") "Danh mục mặc định" else "Ví mặc định") },
        text = {
            Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                if (choice == "category") state.allCategories(transactions.transactions)
                    .filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }.forEach { category ->
                        MoneyLensTextButton(onClick = {
                            saving = true
                            scope.launch {
                                val error = finance.saveCategory(category, true, transactions.transactions)
                                saving = false
                                if (error == null) choice = null else notice = error
                            }
                        }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text(category.name) }
                    }
                else state.wallets.filterNot { it.archived }.forEach { wallet ->
                    MoneyLensTextButton(onClick = {
                        saving = true
                        scope.launch {
                            val error = finance.saveWallet(wallet, true)
                            saving = false
                            if (error == null) choice = null else notice = error
                        }
                    }, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text(wallet.name) }
                }
            }
        }, confirmButton = { MoneyLensTextButton(onClick = { choice = null }, enabled = !saving) { Text("Đóng") } })
    notice?.let { MoneyLensNotice(it) { notice = null } }
}
