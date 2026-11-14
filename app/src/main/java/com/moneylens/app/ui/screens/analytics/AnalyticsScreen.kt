package com.moneylens.app.ui.screens.analytics

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.time.LocalDate

private val chartColors = listOf(Color(0xFFE9ACBB), Color(0xFFC9DCEB), Color(0xFF8FBC93), Color(0xFFFCEBBF), Color(0xFFB9A7F2))

@Composable
fun AnalyticsScreen(onOpenCalendar: () -> Unit = {}) {
    val store = LocalTransactionStore.current
    val context = LocalContext.current
    var period by rememberSaveable { mutableStateOf(ReportingPeriod.MONTH) }
    var anchorValue by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    val anchor = LocalDate.parse(anchorValue)
    val summary = remember(store.transactions, anchor, period) { summarizeSpending(store.transactions, reportingRange(anchor, period)) }
    val trend = remember(store.transactions, anchor, period) { spendingTrend(store.transactions, anchor, period) }
    val palette = MoneyLensDesign.colors
    MoneyLensBackground {
        DashboardArtwork()
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(22.dp, 26.dp, 22.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.fillMaxWidth().padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Thống kê chi tiêu", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
                        Text("Xem tiền của bạn đang đi đâu", fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Surface(shape = CircleShape, color = Color(0xFFECE4FC).copy(alpha = .6f)) {
                        FigmaAsset("dd4fc.png", Modifier.size(48.dp))
                    }
                }
            }
            item {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .65f)) {
                    Row(Modifier.fillMaxWidth().padding(4.dp)) {
                        ReportingPeriod.entries.forEach { option ->
                            val active = option == period
                            MoneyLensTextButton(onClick = { period = option }, modifier = Modifier.weight(1f).height(40.dp)
                                .semantics { selected = active },
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.textButtonColors(
                                    containerColor = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)) {
                                Text(option.label, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    MoneyLensTextButton(onClick = {
                        anchorValue = anchor.minusMonths(when (period) { ReportingPeriod.MONTH -> 1; ReportingPeriod.QUARTER -> 3; ReportingPeriod.YEAR -> 12 }.toLong()).toString()
                    }, modifier = Modifier.size(48.dp).semantics { contentDescription = "Kỳ trước" }, contentPadding = PaddingValues(0.dp)) { Text("‹", fontSize = 24.sp) }
                    Text(periodLabel(anchor, period), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    MoneyLensTextButton(onClick = {
                        anchorValue = anchor.plusMonths(when (period) { ReportingPeriod.MONTH -> 1; ReportingPeriod.QUARTER -> 3; ReportingPeriod.YEAR -> 12 }.toLong()).toString()
                    }, modifier = Modifier.size(48.dp).semantics { contentDescription = "Kỳ sau" }, contentPadding = PaddingValues(0.dp)) { Text("›", fontSize = 24.sp) }
                    MoneyLensTextButton(onClick = {
                        val report = "${periodLabel(anchor, period)}\nTổng thu: ${money(summary.income)}\nTổng chi: ${money(summary.expense)}\n" +
                            summary.categories.entries.joinToString("\n") { "${it.key}: ${money(it.value)}" }
                        context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report) }, "Chia sẻ báo cáo"))
                    }, enabled = !store.loading && store.error == null) { Text("Báo cáo", fontSize = 10.sp) }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SummaryCard("Thu nhập", summary.income, palette.income, palette.incomeText, "Tổng thu trong kỳ", Modifier.weight(1f), "↗")
                    SummaryCard("Chi tiêu", summary.expense, palette.summaryExpense, palette.expenseText, "Tổng chi trong kỳ", Modifier.weight(1f), "↘")
                }
            }
            if (store.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (store.error != null) item { Text(store.error!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
            if (summary.invalidDateCount > 0) item {
                Text("${summary.invalidDateCount} giao dịch có ngày không hợp lệ, chưa được tính vào biểu đồ.", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Phân bổ chi tiêu", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("${summary.categories.size} nhóm", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Spacer(Modifier.height(16.dp))
                    if (summary.expense == 0L) {
                        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            val track = MaterialTheme.colorScheme.surfaceVariant
                            Box(contentAlignment = Alignment.Center) {
                                Canvas(Modifier.size(104.dp).semantics { contentDescription = "Biểu đồ trống: chưa có chi tiêu" }) {
                                    drawCircle(track, style = Stroke(18.dp.toPx()))
                                }
                                Text("0đ", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(Modifier.weight(1f)) {
                                Text("Chưa có chi tiêu trong kỳ này", fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                                Text("Giao dịch đã lưu sẽ tạo biểu đồ tại đây.", fontSize = 11.sp, lineHeight = 17.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                            Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
                                Canvas(Modifier.size(102.dp).semantics { contentDescription = "Tổng chi ${money(summary.expense)}. " + summary.categories.entries.joinToString { "${it.key}: ${money(it.value)}" } }) {
                                    var start = -90f
                                    summary.categories.values.forEachIndexed { index, amount ->
                                        val sweep = (amount.toDouble() / summary.expense * 360).toFloat()
                                        drawArc(chartColors[index % chartColors.size], start, sweep, false,
                                            style = Stroke(20.dp.toPx()))
                                        start += sweep
                                    }
                                }
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(if (summary.expense >= 1_000_000) String.format(java.util.Locale.forLanguageTag("vi-VN"), "%.2f", summary.expense / 1_000_000.0) else money(summary.expense),
                                        fontSize = if (summary.expense >= 1_000_000) 19.sp else 13.sp, fontWeight = FontWeight.Bold)
                                    if (summary.expense >= 1_000_000) Text("triệu đồng", fontSize = 9.sp)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                summary.categories.entries.forEachIndexed { index, entry ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(9.dp).background(chartColors[index % chartColors.size], CircleShape))
                                        Text(entry.key, Modifier.weight(1f).padding(start = 6.dp), fontSize = 10.sp, lineHeight = 14.sp)
                                        Text("${kotlin.math.round(entry.value.toDouble() / summary.expense * 100).toInt()}%", fontSize = 10.sp, lineHeight = 14.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 5.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .5f))
                    Text("Tỷ trọng chi tiêu theo danh mục", fontSize = 9.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                Surface(onClick = onOpenCalendar, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                            FigmaAsset("a0a15.svg", Modifier.size(48.dp))
                            FigmaAsset("a7092.svg", Modifier.offset(y = (-1.5).dp).size(25.dp, 27.dp))
                            FigmaAsset("7acf5.svg", Modifier.offset(y = (-7).dp).size(25.dp, 1.8.dp))
                            listOf(-5, 7).forEach { x ->
                                FigmaAsset("ec001.svg", Modifier.offset(x = x.dp, y = (-15).dp).size(2.5.dp, 9.dp))
                            }
                            listOf(-6, 2, 10).forEach { x -> listOf(0, 7).forEach { y ->
                                FigmaAsset("6ef1f.svg", Modifier.offset(x.dp, y.dp).size(3.3.dp))
                            } }
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Lịch chi tiêu", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("Xem số tiền đã chi từng ngày", fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("›", fontSize = 24.sp, color = MaterialTheme.colorScheme.secondary)
                    }
                }
            }
            item {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text("Xu hướng chi tiêu", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Text(when (period) { ReportingPeriod.MONTH -> "Theo ngày trong tháng"; ReportingPeriod.QUARTER -> "Theo tháng trong quý"; ReportingPeriod.YEAR -> "Theo tháng trong năm" },
                        fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (trend.all { it.amount == 0L }) Text("Chưa có dữ liệu để hiển thị xu hướng.", fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 24.dp))
                    else {
                        val max = trend.maxOf { it.amount }.toDouble()
                        Canvas(Modifier.fillMaxWidth().height(92.dp).padding(top = 14.dp, bottom = 6.dp)
                            .semantics { contentDescription = trend.joinToString { "${it.label}: ${money(it.amount)}" } }) {
                            val slot = size.width / trend.size
                            trend.forEachIndexed { index, point ->
                                val h = (point.amount / max * size.height).toFloat()
                                if (point.amount > 0) drawRoundRect(chartColors[index % 5], Offset(index * slot + slot * .2f, size.height - h),
                                    Size(slot * .6f, h), androidx.compose.ui.geometry.CornerRadius(4.dp.toPx()))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val labels = if (trend.size > 12) trend.filterIndexed { index, _ -> index % 7 == 0 || index == trend.lastIndex } else trend
                            labels.forEach { Text(it.label, fontSize = 9.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }
}
@Composable
private fun SummaryCard(title: String, amount: Long, background: Color, foreground: Color, subtitle: String, modifier: Modifier, glyph: String) {
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = background) {
        Column(Modifier.padding(14.dp)) {
            Text("$glyph  $title", fontSize = 11.sp, lineHeight = 17.sp, color = foreground, fontWeight = FontWeight.Bold)
            Text(money(amount), fontSize = 18.sp, lineHeight = 25.sp, color = foreground, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp), maxLines = 2)
            Text(subtitle, fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
