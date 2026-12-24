/** Màn hình quản lý danh mục thu chi và trạng thái lưu trữ. */
package com.moneylens.app.ui.screens.finance

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Category
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.*
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.DataMode
import com.moneylens.app.data.remote.NetworkMonitor
import com.moneylens.app.data.remote.rememberIsOnline
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.finance.remote.RemoteCategoriesContent
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesViewModel
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import kotlinx.coroutines.launch
import java.util.UUID

enum class CategorySourceTab {
    LOCAL,
    REMOTE
}

/**
 * Nhận callback điều hướng và ViewModel danh mục; nạp dữ liệu theo nguồn hiện hành,
 * lọc theo loại giao dịch rồi cho phép tạo, sửa hoặc lưu trữ danh mục.
 */
@Composable
fun ManHinhDanhMuc(
    onBack: () -> Unit,
    onLogin: () -> Unit = {},
    remoteViewModel: RemoteFinanceCategoriesViewModel = viewModel()
) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    val currentRemoteSession = AuthSessionStore.snapshotOrNull()
    val isLoggedIn = currentRemoteSession != null
    val isOnline by rememberIsOnline()
    val useRemote = NetworkMonitor.resolveDataMode(isLoggedIn, isOnline) == DataMode.REMOTE

    var type by rememberSaveable { mutableStateOf(TransactionTypeUi.EXPENSE) }
    var query by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(useRemote, currentRemoteSession?.loginId) {
        if (useRemote) {
            adding = false
            editorId = null
            remoteViewModel.checkSessionAndLoad()
        } else {
            remoteViewModel.closeEditor()
            remoteViewModel.dismissArchivePrompt()
            if (currentRemoteSession == null) {
                remoteViewModel.clearForLogout()
            }
        }
    }
    val categories = finance.state.allCategories(transactions.transactions)
    val visible = categories.filter { it.type == type && (showArchived || !it.archived) && it.name.contains(query, true) }

    MoneyLensBackground {
        Column(Modifier.fillMaxSize()) {
            Column(Modifier.padding(start = 22.dp, end = 22.dp, top = 24.dp, bottom = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Text("Quản lý danh mục", fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = if (!useRemote) {
                        "Tùy chỉnh danh mục thu và chi theo ý bạn"
                    } else {
                        "Tạo, sửa và lưu trữ danh mục thu/chi trên máy chủ"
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
                                    Text("${categories.count { it.type == type && !it.archived }} danh mục ${if (type == TransactionTypeUi.EXPENSE) "chi tiêu" else "thu nhập"}",
                                        fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold)
                                    Text("Theo dõi chi tiêu dễ dàng hơn", fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Icon(Icons.Default.Category, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                            }
                        }
                    }
                    item {
                        Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.padding(4.dp)) {
                                TransactionTypeUi.entries.reversed().forEach { option ->
                                    MoneyLensTextButton(onClick = { type = option }, modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.textButtonColors(containerColor = if (option == type) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
                                            contentColor = MaterialTheme.colorScheme.onSurface)) {
                                        Text(if (option == TransactionTypeUi.EXPENSE) "Chi tiêu" else "Thu nhập", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                    item {
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                            placeholder = { Text("Tìm kiếm danh mục...", fontSize = 12.sp) }, shape = RoundedCornerShape(14.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = showArchived, onCheckedChange = { showArchived = it })
                            Text("Hiện danh mục đã lưu trữ", fontSize = 11.sp)
                        }
                        Text("Danh mục của bạn", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    items(visible, key = { it.id }) { category ->
                        Surface(onClick = { editorId = category.id }, shape = RoundedCornerShape(17.dp), color = MaterialTheme.colorScheme.surface) {
                            Row(Modifier.fillMaxWidth().padding(11.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                CategoryBadge(category)
                                Column(Modifier.weight(1f)) {
                                    Text(category.name + if (category.archived) " · Đã lưu trữ" else "", fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                                    val count = transactions.transactions.count { it.type == category.type && it.category == category.name }
                                    Text("$count giao dịch" + if (finance.state.defaultExpenseCategoryId == category.id) " · Mặc định" else "",
                                        fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                FigmaAsset("49d69.svg", Modifier.size(17.dp))
                            }
                        }
                    }
                    if (visible.isEmpty()) item { MoneyLensCard(Modifier.fillMaxWidth()) { Text("Không có danh mục phù hợp.", fontSize = 13.sp) } }
                    item {
                        Button(onClick = { adding = true }, enabled = !finance.loading && finance.error == null && !transactions.loading && transactions.error == null,
                            modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) { Text("+  Thêm danh mục") }
                    }
                }
            } else {
                RemoteCategoriesContent(
                    viewModel = remoteViewModel,
                    onLogin = onLogin,
                    modifier = Modifier.weight(1f).padding(horizontal = 22.dp)
                )
            }
        }
    }
    if (!useRemote && (adding || editorId != null)) CategoryEditor(
        original = categories.find { it.id == editorId }, initialType = type,
        onDismiss = { adding = false; editorId = null })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CategoryEditor(original: FinanceCategory?, initialType: TransactionTypeUi, onDismiss: () -> Unit) {
    val finance = LocalFinanceStore.current ?: return
    val transactions = LocalTransactionStore.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf(original?.name.orEmpty()) }
    var type by rememberSaveable { mutableStateOf(original?.type ?: initialType) }
    var icon by rememberSaveable { mutableStateOf(original?.icon ?: "food") }
    var color by rememberSaveable { mutableIntStateOf(original?.color ?: 0) }
    var makeDefault by rememberSaveable { mutableStateOf(original?.id == finance.state.defaultExpenseCategoryId) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val draftId = rememberSaveable { original?.id ?: UUID.randomUUID().toString() }
    val used = original != null && transactions.transactions.any { it.category == original.name && it.type == original.type }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving || it != SheetValue.Hidden })
    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }, sheetState = sheetState) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (original == null) "Thêm danh mục" else "Sửa danh mục", fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("Tạo dấu ấn riêng cho giao dịch", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(name, { if (it.length <= 30) name = it }, Modifier.fillMaxWidth(), label = { Text("Tên danh mục") },
                singleLine = true, enabled = !used && !saving, shape = RoundedCornerShape(13.dp))
            Row {
                TransactionTypeUi.entries.reversed().forEach { option ->
                    FilterChip(selected = type == option, onClick = { type = option }, enabled = !used && !saving,
                        label = { Text(if (option == TransactionTypeUi.EXPENSE) "Chi tiêu" else "Thu nhập") }, modifier = Modifier.weight(1f))
                }
            }
            if (used) Text("Đã có giao dịch: tên và loại được giữ nguyên để bảo toàn lịch sử.", fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Chọn biểu tượng", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("food", "bag", "car", "home", "game", "other")) { choice ->
                    Surface(onClick = { icon = choice }, Modifier.size(48.dp),
                        shape = RoundedCornerShape(13.dp), color = categoryBackgrounds[color],
                        border = if (icon == choice) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null) {
                        Box(Modifier.semantics { contentDescription = "Biểu tượng $choice"; selected = icon == choice }, contentAlignment = Alignment.Center) {
                            FigmaAsset(categoryAsset(choice), Modifier.size(22.dp))
                        }
                    }
                }
            }
            Text("Màu sắc danh mục", fontSize = 12.sp, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                items(7) { choice ->
                    Surface(onClick = { color = choice }, Modifier.size(42.dp), shape = CircleShape,
                        color = categoryBackgrounds[choice], border = if (color == choice) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null) {
                        Box(Modifier.semantics { contentDescription = "Màu danh mục ${choice + 1}"; selected = color == choice })
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Dùng làm danh mục mặc định", Modifier.weight(1f), fontSize = 12.sp)
                Switch(checked = makeDefault && type == TransactionTypeUi.EXPENSE, enabled = type == TransactionTypeUi.EXPENSE && original?.archived != true,
                    onCheckedChange = { makeDefault = it })
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            Button(onClick = {
                saving = true
                scope.launch {
                    error = finance.saveCategory(FinanceCategory(draftId, name, type, icon, color, original?.archived ?: false), makeDefault, transactions.transactions)
                    saving = false
                    if (error == null) onDismiss()
                }
            }, enabled = !saving && !transactions.loading && transactions.error == null && finance.error == null,
                modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(16.dp)) {
                Text(if (saving) "Đang lưu..." else "Lưu danh mục")
            }
            if (original != null) MoneyLensTextButton(onClick = {
                saving = true
                scope.launch {
                    error = finance.archiveCategory(original.id, !original.archived, transactions.transactions)
                    saving = false
                    if (error == null) onDismiss()
                }
            }, enabled = !saving && !transactions.loading && transactions.error == null && finance.error == null, modifier = Modifier.fillMaxWidth()) {
                Text(if (original.archived) "Khôi phục danh mục" else "Lưu trữ danh mục")
            }
            MoneyLensTextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("Hủy") }
            Spacer(Modifier.height(12.dp))
        }
    }
}
