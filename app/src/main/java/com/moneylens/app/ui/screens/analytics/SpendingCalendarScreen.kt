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
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun SpendingCalendarScreen(onBack: () -> Unit, onTransactionClick: (Long) -> Unit) {
    val store = LocalTransactionStore.current
    var monthValue by rememberSaveable { mutableStateOf(YearMonth.now().toString()) }
    var selectedValue by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val month = YearMonth.parse(monthValue)
    val selected = LocalDate.parse(selectedValue)
    val summary = summarizeSpending(store.transactions, DateRange(month.atDay(1), month.plusMonths(1).atDay(1)))
    val max = summary.dailyExpenses.values.maxOrNull() ?: 0
    MoneyLensBackground {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp, 26.dp, 22.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onBack) { Text("‹", fontSize = 30.sp) }
                    Column {
                        Text("Lịch chi tiêu", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Text("Xem chi tiêu theo từng ngày", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { monthValue = month.minusMonths(1).toString(); selectedValue = month.minusMonths(1).atDay(1).toString() },
                            modifier = Modifier.semantics { contentDescription = "Tháng trước" }) { Text("‹", fontSize = 24.sp) }
                        Text("Tháng ${month.monthValue}, ${month.year}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        TextButton(onClick = { monthValue = month.plusMonths(1).toString(); selectedValue = month.plusMonths(1).atDay(1).toString() },
                            modifier = Modifier.semantics { contentDescription = "Tháng sau" }) { Text("›", fontSize = 24.sp) }
                    }
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("Tổng chi trong tháng", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(money(summary.expense), fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                    Text("${summary.dailyExpenses.size}/${month.lengthOfMonth()} ngày có chi tiêu", fontSize = 11.sp)
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("Chi tiêu mỗi ngày", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Row { listOf("T2","T3","T4","T5","T6","T7","CN").forEach { Text(it, Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 10.sp) } }
                    val offset = month.atDay(1).dayOfWeek.value - 1
                    repeat((offset + month.lengthOfMonth() + 6) / 7) { row ->
                        Row(Modifier.padding(top = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            repeat(7) { col ->
                                val dayNumber = row * 7 + col - offset + 1
                                if (dayNumber !in 1..month.lengthOfMonth()) Spacer(Modifier.weight(1f).height(48.dp))
                                else {
                                    val day = month.atDay(dayNumber)
                                    val value = summary.dailyExpenses[day] ?: 0
                                    val active = day == selected
                                    val color = if (value == 0L) MaterialTheme.colorScheme.surfaceVariant
                                        else if (value <= max / 3.0) Color(0xFFE1EFDF)
                                        else if (value <= max * 2.0 / 3) Color(0xFFFDE7D6) else Color(0xFFF5D3DC)
                                    Surface(onClick = { selectedValue = day.toString() }, Modifier.weight(1f).height(48.dp)
                                        .semantics { contentDescription = "Ngày ${day.dayOfMonth}: ${money(value)}"; this.selected = active },
                                        shape = RoundedCornerShape(10.dp), color = color,
                                        border = if (active) BorderStroke(2.dp, MaterialTheme.colorScheme.secondary) else null) {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                            val textColor = if (value > 0) Color(0xFF292936) else MaterialTheme.colorScheme.onSurface
                                            Text("$dayNumber", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = textColor)
                                            Text(if (value == 0L) "—" else if (value < 1000) "$value" else "${value / 1000}k",
                                                fontSize = 8.sp, color = textColor, maxLines = 1)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Text(if (summary.expense == 0L) "Chưa có chi tiêu trong tháng này"
                        else "Xanh: chi ít · Vàng: trung bình · Hồng: chi nhiều", fontSize = 9.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("${selected.dayOfMonth}/${selected.monthValue} · ${money(summary.dailyExpenses[selected] ?: 0)} chi tiêu",
                        fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    val rows = store.transactions.filter { it.localDate() == selected }
                    if (store.loading) CircularProgressIndicator()
                    else if (store.error != null) Text(store.error!!, color = MaterialTheme.colorScheme.error)
                    else if (rows.isEmpty()) Text("Chưa có giao dịch trong ngày.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                    else rows.forEach { item -> TransactionRow(item) { onTransactionClick(item.id) } }
                }
            }
        }
    }
}
