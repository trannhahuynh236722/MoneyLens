package com.moneylens.app.ui.screens.transaction

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import com.moneylens.app.data.localDate
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.moneylens.app.ui.components.*
import java.time.LocalDate
import com.moneylens.app.data.allCategories

@Composable
fun TransactionsScreen(onTransactionClick: (Long) -> Unit = {}, onAddTransaction: () -> Unit = {}, onOpenCamera: () -> Unit = {}) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("Tất cả") }
    var type by rememberSaveable { mutableStateOf("Mọi loại") }
    var sort by rememberSaveable { mutableStateOf("Mới nhất") }
    var sortMenu by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val store = com.moneylens.app.data.LocalTransactionStore.current
    val finance = com.moneylens.app.data.LocalFinanceStore.current
    val categoryNames = (finance?.state?.allCategories(store.transactions)?.filterNot { it.archived }?.map { it.name }.orEmpty()
        + store.transactions.map { it.category } + listOf("Ăn uống", "Di chuyển", "Mua sắm")).distinct()
    val filtered = store.transactions.filter {
        (type == "Mọi loại" || (it.type == TransactionTypeUi.INCOME) == (type == "Thu nhập")) &&
        (category == "Tất cả" || it.category == category) &&
        (query.isBlank() || it.title.contains(query, true) || it.category.contains(query, true) ||
            it.amount.toString().contains(query.filter(Char::isDigit).ifEmpty { query }))
    }.let { rows -> when (sort) {
        "Số tiền tăng" -> rows.sortedWith(compareBy<TransactionUi> { it.amount }.thenByDescending { it.id })
        "Số tiền giảm" -> rows.sortedWith(compareByDescending<TransactionUi> { it.amount }.thenByDescending { it.id })
        "Cũ nhất" -> rows.sortedWith(compareBy<TransactionUi> { it.localDate() }.thenBy { it.id })
        else -> rows.sortedWith(compareByDescending<TransactionUi> { it.localDate() }.thenByDescending { it.id })
    } }
    MoneyLensBackground {
        Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 22.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Giao dịch", fontSize = 25.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                FilledIconButton(onClick = onAddTransaction) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Default.Add,
                        contentDescription = "Thêm giao dịch",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onOpenCamera) {
                    Icon(
                        imageVector = androidx.compose.material.icons.Icons.Default.CameraAlt,
                        contentDescription = "Camera",
                        modifier = Modifier.size(22.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            OutlinedTextField(value = query, onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().testTag("transaction-search"), singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = "Tìm kiếm") },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                placeholder = { Text("Tìm giao dịch hoặc số tiền...", fontSize = 13.sp) },
                shape = RoundedCornerShape(17.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                    unfocusedBorderColor = androidx.compose.ui.graphics.Color.Transparent))
            LazyRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(listOf("Tất cả") + categoryNames) { name ->
                    FilterChip(selected = name == category, onClick = { category = name }, label = { Text(name, fontSize = 11.sp) },
                        shape = RoundedCornerShape(14.dp))
                }
            }
            LazyRow(Modifier.testTag("transaction-options"), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                items(listOf("Mọi loại", "Chi tiêu", "Thu nhập")) { name ->
                    FilterChip(modifier = Modifier.testTag("type-$name"), selected = type == name, onClick = { type = name; focus.clearFocus() },
                        label = { Text(name, fontSize = 11.sp) })
                }
                item {
                    Box {
                        TextButton(modifier = Modifier.testTag("transaction-sort"), onClick = { sortMenu = true; focus.clearFocus() }) { Text(sort, fontSize = 11.sp) }
                        DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                            listOf("Mới nhất", "Cũ nhất", "Số tiền tăng", "Số tiền giảm").forEach { name ->
                                DropdownMenuItem(text = { Text(name) }, onClick = { sort = name; sortMenu = false })
                            }
                        }
                    }
                }
            }
            Text("Tất cả thời gian · ${filtered.size} giao dịch", fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(16.dp))
            if (store.loading) CircularProgressIndicator()
            else if (store.error != null) Text(store.error!!, color = MaterialTheme.colorScheme.error)
            else if (filtered.isNotEmpty()) {
                LazyColumn(modifier = Modifier.weight(1f).testTag("transaction-list"), verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(filtered, key = { it.id }) { transaction ->
                        TransactionRow(transaction, sourceStyle = true, expenseTint = true) { focus.clearFocus(); onTransactionClick(transaction.id) }
                    }
                }
            } else MoneyLensCard(Modifier.fillMaxWidth()) {
                Text(if (query.isBlank() && category == "Tất cả" && type == "Mọi loại") "Chưa có giao dịch" else "Không tìm thấy giao dịch", fontWeight = FontWeight.Bold)
                Text("Giao dịch đã lưu sẽ hiển thị tại đây.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = onAddTransaction) { Text("Thêm giao dịch thủ công") }
            }
        }
    }
}
