package com.moneylens.app.ui.screens.transaction.form

import android.app.DatePickerDialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*
import com.moneylens.app.R
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.finance.CategoryBadge
import com.moneylens.app.ui.screens.transaction.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionFormScreen(transactionId: Long? = null, initialCategory: String = "", onBack: () -> Unit, onSave: () -> Unit,
                          onTransfer: (() -> Unit)? = null, onManageWallets: (() -> Unit)? = null) {
    val store = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()
    val categories = financeState.allCategories(store.transactions)
    val draftId = rememberSaveable { transactionId ?: System.currentTimeMillis() }
    var selectedWalletId by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseWallet by rememberSaveable { mutableStateOf(false) }
    var recordTime by rememberSaveable { mutableStateOf("00:00") }
    var recordIcon by rememberSaveable { mutableStateOf("restaurant") }
    var missingTransaction by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dateFormat = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    var title by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var type by rememberSaveable { mutableStateOf(TransactionTypeUi.EXPENSE) }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().format(dateFormat)) }
    var note by rememberSaveable { mutableStateOf("") }
    var initialized by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var chooseCategory by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(store.loading, finance?.loading, transactionId) {
        if (!store.loading && finance?.loading != true && !initialized) {
            if (transactionId != null) {
                val item = store.transactions.find { it.id == transactionId }
                if (item != null) {
                    title = item.title; amount = item.amount.toString(); category = item.category
                    type = item.type; date = item.dateLabel; note = item.merchant.orEmpty()
                    recordTime = item.time; recordIcon = item.iconKey
                    selectedWalletId = financeState.assignments[item.id]
                } else { missingTransaction = true; error = "Không tìm thấy giao dịch cần chỉnh sửa." }
            } else {
                if (initialCategory.isBlank()) category = financeState.defaultExpenseName(store.transactions)
                selectedWalletId = financeState.defaultWalletId?.takeIf { id -> financeState.wallets.any { it.id == id && !it.archived } }
            }
            initialized = true
        }
    }
    MoneyLensBackground {
        Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, contentPadding = PaddingValues(0.dp), modifier = Modifier.semantics { contentDescription = "Quay lại" }) { Text("‹", fontSize = 30.sp) }
                Text(if (transactionId == null) "Thêm giao dịch" else "Sửa giao dịch", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Image(painterResource(R.drawable.moneylens_form_cat), null, Modifier.size(48.dp))
            }
            Text("Nhập tay, không cần chụp hóa đơn", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Surface(shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().padding(5.dp)) {
                    listOf("Chi tiêu", "Thu nhập", "Chuyển tiền").forEachIndexed { i, label ->
                        val selected = (i == 0 && type == TransactionTypeUi.EXPENSE) || (i == 1 && type == TransactionTypeUi.INCOME)
                        TextButton(onClick = {
                            when (i) {
                                0 -> {
                                    type = TransactionTypeUi.EXPENSE
                                    if (categories.none { it.type == type && it.name == category && !it.archived }) category = financeState.defaultExpenseName(store.transactions)
                                }
                                1 -> {
                                    type = TransactionTypeUi.INCOME
                                    if (categories.none { it.type == type && it.name == category && !it.archived })
                                        category = categories.firstOrNull { it.type == type && !it.archived }?.name ?: "Thu nhập"
                                }
                                else -> onTransfer?.invoke() ?: run { error = "Mở Quản lý ví để chuyển tiền giữa hai ví." }
                            }
                        }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.textButtonColors(containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)) {
                            Text(label, fontSize = 11.sp, maxLines = 1)
                        }
                    }
                }
            }
            Surface(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SỐ TIỀN", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(value = amount, onValueChange = { amount = it.filter { c -> c.isDigit() } },
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp),
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = LocalTextStyle.current.copy(fontSize = 28.sp, fontWeight = FontWeight.Bold),
                        placeholder = { Text("0", fontSize = 28.sp, fontWeight = FontWeight.Bold) },
                        suffix = { Text("đ", fontSize = 20.sp, fontWeight = FontWeight.Bold) })
                    Text("Đơn vị: Việt Nam Đồng (VND)", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Tên giao dịch") },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), singleLine = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(onClick = { chooseCategory = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Danh mục", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(category.ifBlank { "Chọn danh mục" }, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                Surface(onClick = { chooseWallet = true }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Ví thanh toán", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(financeState.wallets.find { it.id == selectedWalletId }?.name ?: "Chưa gắn ví", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(onClick = {
                    val parsed = runCatching { LocalDate.parse(date, dateFormat) }.getOrDefault(LocalDate.now())
                    DatePickerDialog(context, { _, year, month, dayOfMonth ->
                        date = LocalDate.of(year, month + 1, dayOfMonth).format(dateFormat)
                    }, parsed.year, parsed.monthValue - 1, parsed.dayOfMonth).show()
                }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Ngày", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(date, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
                Surface(modifier = Modifier.weight(1f), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Phương thức", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Thủ công", fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Ghi chú") },
                modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), maxLines = 3)
            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(14.dp)) {
                    Text("Đính kèm ảnh (tùy chọn)", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Text("Chọn ảnh từ thư viện hoặc chụp mới", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                }
            }
            Button(onClick = {
                val parsedAmount = amount.toLongOrNull() ?: 0L
                if (title.isBlank() || parsedAmount <= 0L) { error = "Nhập tên giao dịch và số tiền lớn hơn 0."; return@Button }
                saving = true
                scope.launch {
                    val savedItem = TransactionUi(draftId, title.trim(), category, parsedAmount, type, date, recordTime, note.trim().ifBlank { null }, recordIcon)
                    val result = store.save(savedItem)
                    if (result is TransactionSaveResult.Inserted || result is TransactionSaveResult.Updated) {
                        val assignErr = finance?.assignTransaction(draftId, selectedWalletId)
                        saving = false
                        if (assignErr != null) error = "Đã lưu giao dịch, nhưng chưa cập nhật được ví: $assignErr"
                        else onSave()
                    } else { saving = false; error = "Không lưu được giao dịch. Vui lòng thử lại." }
                }
            }, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp), enabled = !saving) {
                Text(if (saving) "Đang lưu…" else "Lưu giao dịch", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
    error?.let { MoneyLensNotice(it) { error = null } }
    if (chooseCategory) ModalBottomSheet(onDismissRequest = { chooseCategory = false }) {
        Column(Modifier.fillMaxWidth().padding(22.dp)) {
            Text("Chọn danh mục", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            categories.filter { it.type == type && !it.archived }.forEach { item ->
                Surface(onClick = { category = item.name; chooseCategory = false }, shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        CategoryBadge(item, Modifier.size(36.dp))
                        Text(item.name, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
    if (chooseWallet) ModalBottomSheet(onDismissRequest = { chooseWallet = false }) {
        Column(Modifier.fillMaxWidth().padding(22.dp)) {
            Text("Chọn ví thanh toán", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Surface(onClick = { selectedWalletId = null; chooseWallet = false }, shape = RoundedCornerShape(12.dp)) {
                Text("Chưa gắn ví", Modifier.padding(vertical = 12.dp), fontWeight = FontWeight.SemiBold)
            }
            financeState.wallets.filter { !it.archived }.forEach { wallet ->
                Surface(onClick = { selectedWalletId = wallet.id; chooseWallet = false }, shape = RoundedCornerShape(12.dp)) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(wallet.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text(formatVnd(financeState.walletBalance(wallet.id, store.transactions)), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (financeState.wallets.none { !it.archived }) {
                Text("Bạn chưa có ví đang sử dụng.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
            MoneyLensTextButton(onClick = { chooseWallet = false; onManageWallets?.invoke() }, modifier = Modifier.padding(top = 8.dp)) {
                Text("Quản lý ví", fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(18.dp))
        }
    }
}
private fun formatVnd(amount: Long): String = String.format(java.util.Locale("vi", "VN"), "%,dđ", amount)
