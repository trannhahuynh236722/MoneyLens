package com.moneylens.app.ui.screens.home

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    homeScrollToTopSignal: Int = 0,
    onOpenCamera: () -> Unit = {},
    onAddTransaction: () -> Unit = {},
    onOpenGoals: () -> Unit = {},
    onOpenTransactions: () -> Unit = {},
    onQuickCategory: (String) -> Unit = { onAddTransaction() },
    onOpenCalendar: () -> Unit = {},
    onTransactionClick: (Long) -> Unit = { onOpenTransactions() },
    onOpenBudget: () -> Unit = {}
) {
    val store = LocalTransactionStore.current
    val today = LocalDate.now()
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()
    val expenseCategories = financeState.allCategories(store.transactions)
        .filter { it.type == com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE && !it.archived }
    val budget = financeState.overallBudget(java.time.YearMonth.from(today))
    val budgetReady = finance?.loading != true && finance?.error == null && store.error == null
    val summary = remember(store.transactions, today) { summarizeSpending(store.transactions, reportingRange(today, ReportingPeriod.MONTH)) }
    val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
    val week = summarizeSpending(store.transactions, DateRange(monday, monday.plusDays(7)))
    val state = rememberLazyListState()
    var lastSignal by rememberSaveable { mutableIntStateOf(homeScrollToTopSignal) }
    var customize by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val preferences = remember { context.getSharedPreferences("moneylens_home", android.content.Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    var categories by rememberSaveable { mutableStateOf(listOf("Ăn uống", "Di chuyển", "Mua sắm", "Giải trí")) }
    val quickCategories = categories.filter { name -> expenseCategories.any { it.name == name } }.take(5)
    var selectedDay by rememberSaveable { mutableStateOf<String?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val saved = withContext(Dispatchers.IO) { preferences.getString("quick_categories", null) }
        saved?.let { categories = it.split("|").filter(String::isNotBlank).distinct().take(5) }
    }
    LaunchedEffect(homeScrollToTopSignal) {
        if (homeScrollToTopSignal > lastSignal) state.animateScrollToItem(0)
        lastSignal = homeScrollToTopSignal
    }
    MoneyLensBackground {
        BoxWithConstraints {
            val compact = maxWidth < 380.dp
            LazyColumn(Modifier.fillMaxSize(), state = state,
                contentPadding = PaddingValues(start = 21.dp, end = 21.dp, top = 34.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Xin chào,", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 17.sp)
                            FigmaAsset("2a6da.svg", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("Bạn của MoneyLens!", fontSize = 25.sp,
                            lineHeight = 32.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                item {
                    Surface(onClick = onOpenBudget, shape = RoundedCornerShape(24.dp), color = MoneyLensDesign.colors.expense) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
                            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Chi tiêu tháng ${today.monthValue}, ${today.year}", fontSize = 13.sp, color = if (MoneyLensDesign.colors.isDark) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFF505B71))
                                Text(if (!budgetReady) "Chưa đọc được ngân sách" else if (budget == null) "Chưa có ngân sách"
                                    else "${(summary.expense.toDouble() / budget.limit * 100).toInt()}% ngân sách", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(if (store.error == null) money(summary.expense) else "—", fontSize = 30.sp, lineHeight = 40.sp,
                                fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 12.dp, bottom = 9.dp))
                            LinearProgressIndicator(progress = { if (budgetReady && budget != null) (summary.expense.toDouble() / budget.limit).toFloat().coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth().height(9.dp),
                                color = MaterialTheme.colorScheme.primary, trackColor = Color(0xFFEEEFE8),
                                drawStopIndicator = {})
                            FlowRow(Modifier.fillMaxWidth().padding(top = 9.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(if (!budgetReady) "Chưa đọc được ngân sách" else if (budget == null) "Chưa thiết lập ngân sách" else if (summary.expense > budget.limit) "Đã vượt ngân sách" else "Còn trong ngân sách",
                                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(if (!budgetReady) "Chưa xác định" else if (budget == null) "Chưa thiết lập"
                                    else money(kotlin.math.abs(budget.limit - summary.expense)), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Thêm nhanh", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        MoneyLensTextButton(onClick = { categories = quickCategories; customize = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                            Text("Tùy chỉnh", fontSize = 12.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        (quickCategories + if (quickCategories.size < 5) listOf("Thêm") else emptyList()).forEachIndexed { index, name ->
                            Column(Modifier.weight(1f).heightIn(min = 72.dp)
                                .clickable(role = Role.Button) { if (name == "Thêm") onAddTransaction() else onQuickCategory(name) },
                                horizontalAlignment = Alignment.CenterHorizontally) {
                                Surface(Modifier.size(45.dp), shape = RoundedCornerShape(14.dp),
                                    color = MoneyLensDesign.colors.quickColors[index % 5].copy(alpha = .5f)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        if (name == "Thêm") {
                                            Icon(
                                                imageVector = androidx.compose.material.icons.Icons.Default.Add,
                                                contentDescription = "Thêm giao dịch",
                                                modifier = Modifier.size(22.dp),
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        } else {
                                            val cat = expenseCategories.firstOrNull { it.name == name }
                                            val iconKey = cat?.icon ?: when (name) {
                                                "Ăn uống" -> "food"
                                                "Di chuyển" -> "car"
                                                "Mua sắm" -> "bag"
                                                "Giải trí" -> "game"
                                                else -> "other"
                                            }
                                            FigmaAsset(
                                                com.moneylens.app.ui.screens.finance.categoryAsset(iconKey),
                                                Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }
                                Text(name, fontSize = 11.sp, lineHeight = 16.sp, maxLines = 2,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 5.dp))
                            }
                        }
                    }
                }
                item {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("Lịch chi tiêu tuần", fontSize = if (compact) 15.sp else 17.sp,
                                fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            MoneyLensTextButton(onClick = onOpenCalendar, contentPadding = PaddingValues(0.dp)) { Text("Xem tháng ›", fontSize = 11.sp) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            repeat(7) { i ->
                                val day = monday.plusDays(i.toLong())
                                val amount = week.dailyExpenses[day] ?: 0
                                val max = week.dailyExpenses.values.maxOrNull() ?: 0
                                val selected = selectedDay == day.toString()
                                val heat = if (amount == 0L) MaterialTheme.colorScheme.surfaceVariant
                                    else if (amount <= max / 3.0) Color(0xFFE1EFDF)
                                    else if (amount <= max * 2.0 / 3) Color(0xFFFDE7D6) else Color(0xFFF5D3DC)
                                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (i == 6) "CN" else "T${i + 2}", fontSize = 10.sp, lineHeight = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Surface(onClick = { selectedDay = if (selected) null else day.toString() },
                                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(48.dp)
                                            .semantics { contentDescription = "${day.dayOfMonth}/${day.monthValue}: ${money(amount)}"; this.selected = selected },
                                        shape = RoundedCornerShape(11.dp), color = heat,
                                        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("${day.dayOfMonth}", fontWeight = FontWeight.Bold, fontSize = 13.sp,
                                                color = if (amount > 0) Color(0xFF292936) else MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                        }
                        Text(if (week.expense == 0L) "Chưa có chi tiêu trong tuần này"
                            else "Xanh: chi ít · Vàng: trung bình · Hồng: chi nhiều", fontSize = 10.sp, lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                        selectedDay?.let { day ->
                            val items = store.transactions.filter { it.localDate()?.toString() == day }
                            Text("${LocalDate.parse(day).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM"))} · ${money(week.dailyExpenses[LocalDate.parse(day)] ?: 0)} chi tiêu",
                                fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 10.dp))
                            if (items.isEmpty()) Text("Chưa có giao dịch trong ngày.", fontSize = 11.sp)
                            else items.forEach { item -> MoneyLensTextButton(onClick = { onTransactionClick(item.id) }) { Text(item.title, fontSize = 12.sp) } }
                        }
                    }
                }
                item {
                    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Giao dịch gần đây", fontSize = if (compact) 17.sp else 19.sp,
                            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        MoneyLensTextButton(onClick = onOpenTransactions, contentPadding = PaddingValues(0.dp)) { Text("Xem tất cả", fontSize = 12.sp) }
                    }
                    if (store.loading) CircularProgressIndicator()
                    else if (store.error != null) Text(store.error!!, color = MaterialTheme.colorScheme.error)
                    else if (store.transactions.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            store.transactions.sortedWith(compareByDescending<com.moneylens.app.ui.screens.transaction.TransactionUi> { it.localDate() }
                                .thenByDescending { it.id }).take(2).forEach { item -> TransactionRow(item, sourceStyle = true) { onTransactionClick(item.id) } }
                        }
                    } else MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text("Chưa có giao dịch", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Thêm khoản thu chi đầu tiên của bạn.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        MoneyLensTextButton(onClick = onAddTransaction) { Text("Thêm giao dịch", fontSize = 12.sp) }
                    }
                }
            }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
    if (customize) AlertDialog(onDismissRequest = { customize = false }, title = { Text("Danh mục thêm nhanh") },
        text = { Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
            Text("Chọn tối đa 5 danh mục", fontSize = 13.sp)
            expenseCategories.map { it.name }.forEach { name ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = name in categories, enabled = name in categories || categories.size < 5,
                        onCheckedChange = { checked -> categories = if (checked) categories + name else categories - name })
                    Text(name)
                }
            }
        } }, confirmButton = { MoneyLensTextButton(onClick = {
            scope.launch {
                val saved = withContext(Dispatchers.IO) { preferences.edit().putString("quick_categories", categories.joinToString("|")).commit() }
                if (saved) customize = false else notice = "Không lưu được tùy chỉnh. Vui lòng thử lại."
            }
        }) { Text("Xong") } })
}
