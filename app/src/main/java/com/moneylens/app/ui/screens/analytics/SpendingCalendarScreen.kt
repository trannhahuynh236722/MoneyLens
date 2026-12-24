package com.moneylens.app.ui.screens.analytics

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.transaction.sortTransactionsNewestFirst
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun SpendingCalendarScreen(onBack: () -> Unit, onTransactionClick: (Long) -> Unit) {
    val activeState = useActiveTransactions()
    var monthValue by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var selectedValue by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val month = YearMonth.parse(monthValue)
    val selected = LocalDate.parse(selectedValue)
    val summary = remember(activeState.transactions, month) {
        summarizeSpending(activeState.transactions, DateRange(month.atDay(1), month.plusMonths(1).atDay(1)))
    }
    val dataAvailable = !activeState.loading && activeState.error == null && !summary.hasOverflow
    val max = if (dataAvailable) summary.dailyExpenses.values.maxOrNull() ?: 0L else 0L
    MoneyLensBackground {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(22.dp, 26.dp, 22.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onBack,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "Quay lại" },
                        contentPadding = PaddingValues(0.dp)
                    ) { Text("‹", fontSize = 30.sp) }
                    Column {
                        Text("Lịch chi tiêu", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("Xem chi tiêu theo từng ngày", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(
                            onClick = { monthValue = month.minusMonths(1).toString(); selectedValue = month.minusMonths(1).atDay(1).toString() },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Tháng trước" }
                        ) { Text("‹", fontSize = 24.sp) }
                        Text(
                            "Tháng ${month.monthValue}, ${month.year}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { monthValue = month.plusMonths(1).toString(); selectedValue = month.plusMonths(1).atDay(1).toString() },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = "Tháng sau" }
                        ) { Text("›", fontSize = 24.sp) }
                    }
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("Tổng chi trong tháng", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(if (dataAvailable) money(summary.expense) else "—", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    Text(
                        when {
                            summary.hasOverflow -> "Không thể tính tổng chi do vượt giới hạn số"
                            activeState.loading -> "Đang tải dữ liệu chi tiêu..."
                            !dataAvailable -> "Chưa đọc được dữ liệu chi tiêu"
                            else -> "${summary.dailyExpenses.size}/${month.lengthOfMonth()} ngày có chi tiêu"
                        },
                        fontSize = 11.sp
                    )
                    if (!activeState.loading && activeState.error == null && summary.invalidDateCount > 0) {
                        Text(
                            "${summary.invalidDateCount} giao dịch có ngày không hợp lệ chưa được tính.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("Chi tiêu mỗi ngày", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Row {
                        listOf("T2", "T3", "T4", "T5", "T6", "T7", "CN").forEach {
                            Text(
                                it,
                                Modifier.weight(1f),
                                textAlign = TextAlign.Center,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    val offset = month.atDay(1).dayOfWeek.value - 1
                    repeat((offset + month.lengthOfMonth() + 6) / 7) { row ->
                        Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(7) { col ->
                                val dayNumber = row * 7 + col - offset + 1
                                if (dayNumber !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(48.dp))
                                else {
                                    val day = month.atDay(dayNumber)
                                    val value = if (dataAvailable) summary.dailyExpenses[day] ?: 0L else 0L
                                    val active = day == selected
                                    val color = if (!dataAvailable || value == 0L) MaterialTheme.colorScheme.surfaceVariant
                                        else if (value <= max / 3.0) Color(0xFFE1EFDF)
                                        else if (value <= max * 2.0 / 3) Color(0xFFFDE7D6) else Color(0xFFF5D3DC)
                                    Surface(
                                        onClick = { selectedValue = day.toString() },
                                        Modifier.weight(1f).heightIn(min = 52.dp)
                                            .semantics {
                                                contentDescription = if (dataAvailable) {
                                                    "Ngày ${day.dayOfMonth}: ${money(value)}"
                                                } else {
                                                    "Ngày ${day.dayOfMonth}: Không khả dụng"
                                                }
                                                this.selected = active
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = color,
                                        border = if (active) BorderStroke(2.dp, Color(0xFF5B7A94)) else null
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 4.dp, horizontal = 2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            val textColor = if (dataAvailable && value > 0L) Color(0xFF292936) else MaterialTheme.colorScheme.onSurface
                                            Text("$dayNumber", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textColor, maxLines = 1)
                                            val amountLabel = when {
                                                !dataAvailable || value == 0L -> "—"
                                                value < 1000L -> "$value"
                                                value >= 1_000_000L -> String.format(java.util.Locale.US, "%.1ftr", value / 1_000_000.0).replace(".0tr", "tr")
                                                else -> "${value / 1000}k"
                                            }
                                            Text(
                                                amountLabel,
                                                fontSize = 9.sp,
                                                color = textColor,
                                                maxLines = 1,
                                                softWrap = false,
                                                textAlign = TextAlign.Center
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        when {
                            summary.hasOverflow -> "Không thể hiển thị mức chi tiêu do vượt giới hạn số"
                            activeState.loading -> "Đang tải lịch chi tiêu..."
                            activeState.error != null -> "Không thể đọc dữ liệu lịch chi tiêu"
                            summary.expense == 0L -> "Chưa có chi tiêu trong tháng này"
                            else -> "Xanh: chi ít · Vàng: trung bình · Hồng: chi nhiều"
                        },
                        fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    val selectedAmountText = if (dataAvailable) {
                        "${money(summary.dailyExpenses[selected] ?: 0)} chi tiêu"
                    } else {
                        "Không khả dụng"
                    }
                    Text(
                        "${selected.dayOfMonth}/${selected.monthValue} · $selectedAmountText",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val rows = if (!activeState.loading && activeState.error == null) {
                        sortTransactionsNewestFirst(activeState.transactions.filter { it.localDate() == selected })
                    } else {
                        emptyList()
                    }
                    if (activeState.loading) CircularProgressIndicator(Modifier.padding(top = 12.dp))
                    else if (activeState.error != null) Text(activeState.error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 12.dp))
                    else if (rows.isEmpty()) Text(
                        "Chưa có giao dịch trong ngày.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp)
                    )
                    else Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        rows.forEach { item -> TransactionRow(item, sourceStyle = true, expenseTint = true) { onTransactionClick(item.id) } }
                    }
                }
            }
        }
    }
}

