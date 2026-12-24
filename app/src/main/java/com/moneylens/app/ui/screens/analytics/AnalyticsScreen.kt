/** Màn hình thống kê thu chi theo kỳ, danh mục và xu hướng. */
package com.moneylens.app.ui.screens.analytics

import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.BuddyTaskEffect

import com.moneylens.app.buddy.ui.buddyAvoid
import com.moneylens.app.buddy.ui.BuddyProtectedText as Text
import androidx.compose.material.icons.filled.BarChart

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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.time.LocalDate
import java.util.Locale

import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesViewModel
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionListViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionUiState
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel

private val chartColors = listOf(Color(0xFFE9ACBB), Color(0xFFC9DCEB), Color(0xFF8FBC93), Color(0xFFFCEBBF), Color(0xFFB9A7F2))

internal fun formatDonutCenterTotal(amount: Long): Pair<String, String?> = when {
    amount >= 1_000_000_000L -> String.format(Locale.forLanguageTag("vi-VN"), "%.2f", amount / 1_000_000_000.0) to "tỷ đồng"
    amount >= 1_000_000L -> String.format(Locale.forLanguageTag("vi-VN"), "%.2f", amount / 1_000_000.0) to "triệu đồng"
    else -> money(amount) to null
}

internal fun formatNetCashFlowAmount(netCashFlow: Long?): String = when {
    netCashFlow == null || netCashFlow == Long.MIN_VALUE -> "—"
    netCashFlow >= 0L -> "+${money(netCashFlow)}"
    else -> "-${money(kotlin.math.abs(netCashFlow))}"
}

internal fun selectVisibleTrendLabels(
    trend: List<TrendPoint>,
    compact: Boolean,
    largeText: Boolean
): List<TrendPoint> {
    val step = when {
        trend.size > 12 -> 7
        trend.size >= 10 && (compact || largeText) -> 2
        else -> 1
    }
    return if (step == 1) trend else trend.filterIndexed { index, _ -> index % step == 0 || index == trend.lastIndex }
}

data class ActiveTransactionState(
    val transactions: List<TransactionUi>,
    val loading: Boolean,
    val error: String?
)

@Composable
fun useActiveTransactions(): ActiveTransactionState {
    val store = LocalTransactionStore.current
    val hasViewModelOwner = LocalViewModelStoreOwner.current != null
    val remoteViewModel: RemoteTransactionListViewModel? = if (hasViewModelOwner) viewModel() else null
    val remoteCategoriesVm: RemoteFinanceCategoriesViewModel? = if (hasViewModelOwner) viewModel() else null
    val currentRemoteSession = AuthSessionStore.snapshotOrNull()
    val isLoggedIn = currentRemoteSession != null

    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            remoteViewModel?.checkSessionAndLoad()
            remoteCategoriesVm?.checkSessionAndLoad()
        } else {
            remoteViewModel?.refresh() // force clear
            remoteCategoriesVm?.clearForLogout()
        }
    }

    val remoteUiState = remoteViewModel?.uiState?.collectAsState()?.value
    val remoteCategoriesState = remoteCategoriesVm?.uiState?.collectAsState()?.value

    return remember(isLoggedIn, store.transactions, store.loading, store.error, remoteUiState, remoteCategoriesState) {
        if (isLoggedIn) {
            when (remoteUiState) {
                is RemoteTransactionUiState.Success -> {
                    val cats = (remoteCategoriesState as? RemoteFinanceCategoriesUiState.Success)?.categories.orEmpty()
                    val mapped = remoteUiState.transactions.map { remoteTx ->
                        val cat = cats.find { it.categoryId == remoteTx.categoryId }
                        val type = if (remoteTx.transactionType.uppercase(Locale.ROOT) == "INCOME") TransactionTypeUi.INCOME else TransactionTypeUi.EXPENSE
                        val dateLabel = remoteTx.transactionDate.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                        val timeLabel = remoteTx.transactionDate.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                        TransactionUi(
                            id = remoteTx.transactionId,
                            title = remoteTx.title,
                            category = cat?.name ?: "Chưa phân loại",
                            amount = remoteTx.amount.toLong(),
                            type = type,
                            dateLabel = dateLabel,
                            time = timeLabel,
                            iconKey = cat?.iconKey ?: "shopping_cart",
                            hasImage = false,
                            note = remoteTx.note,
                            items = remoteTx.items,
                            receiptBreakdown = remoteTx.receiptBreakdown
                        )
                    }
                    ActiveTransactionState(mapped, loading = false, error = null)
                }
                is RemoteTransactionUiState.Loading -> ActiveTransactionState(emptyList(), loading = true, error = null)
                is RemoteTransactionUiState.ServerError, is RemoteTransactionUiState.NetworkError, is RemoteTransactionUiState.Forbidden -> 
                    ActiveTransactionState(emptyList(), loading = false, error = "Không thể tải dữ liệu từ máy chủ.")
                is RemoteTransactionUiState.Empty -> ActiveTransactionState(emptyList(), loading = false, error = null)
                else -> ActiveTransactionState(emptyList(), loading = true, error = null)
            }
        } else {
            ActiveTransactionState(store.transactions, store.loading, store.error)
        }
    }
}

/**
 * Đọc giao dịch từ kho cục bộ hoặc máy chủ, nhận callback mở lịch và tính tổng thu chi, phân bổ danh mục,
 * dòng tiền cùng xu hướng theo kỳ đang chọn.
 */
@Composable
fun ManHinhThongKe(onOpenCalendar: () -> Unit = {}) {
    val activeState = useActiveTransactions()
    val context = LocalContext.current
    var period by rememberSaveable { mutableStateOf(ReportingPeriod.MONTH) }
    var anchorValue by rememberSaveable { mutableStateOf(LocalDate.now().withDayOfMonth(1).toString()) }
    val anchor = LocalDate.parse(anchorValue)
    val summary = remember(activeState.transactions, anchor, period) {
        traceTabWork("Analytics.summary") { summarizeSpending(activeState.transactions, reportingRange(anchor, period)) }
    }
    val trendResult = remember(activeState.transactions, anchor, period) {
        traceTabWork("Analytics.trend") { safeSpendingTrend(activeState.transactions, anchor, period) }
    }
    val trend = trendResult.points
    val dataAvailable = !activeState.loading && activeState.error == null && !summary.hasOverflow
    BuddyTaskEffect(BuddyTaskScreen.ANALYTICS, when {
        activeState.loading -> BuddyTaskPhase.THINKING
        activeState.error != null || summary.hasOverflow -> BuddyTaskPhase.ERROR
        else -> null
    })
    val palette = MoneyLensDesign.colors
    val largeText = LocalDensity.current.fontScale > 1.2f

    MoneyLensBackground {
        BoxWithConstraints {
            val compact = maxWidth < 380.dp
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(22.dp, 26.dp, 22.dp, 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(Modifier.buddyAvoid().fillMaxWidth().padding(bottom = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Thống kê chi tiêu", fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
                            Text("Xem tiền của bạn đang đi đâu", fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Surface(shape = CircleShape, color = palette.lightBlueSurface.copy(alpha = 0.85f)) {
                            Icon(
                                androidx.compose.material.icons.Icons.Default.BarChart,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp).padding(10.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                item {
                    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .65f)) {
                        Row(Modifier.buddyAvoid().fillMaxWidth().padding(4.dp)) {
                            ReportingPeriod.entries.forEach { option ->
                                val active = option == period
                                MoneyLensTextButton(
                                    onClick = { period = option },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                        .semantics { selected = active },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.textButtonColors(
                                        containerColor = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                        contentColor = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                ) {
                                    Text(
                                        option.label,
                                        fontSize = 12.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    Row(Modifier.buddyAvoid().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        MoneyLensTextButton(
                            onClick = {
                                anchorValue = anchor.minusMonths(when (period) { ReportingPeriod.MONTH -> 1; ReportingPeriod.QUARTER -> 3; ReportingPeriod.YEAR -> 12 }.toLong()).toString()
                            },
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "Kỳ trước" },
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("‹", fontSize = 24.sp) }
                        Text(
                            periodLabel(anchor, period),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        MoneyLensTextButton(
                            onClick = {
                                anchorValue = anchor.plusMonths(when (period) { ReportingPeriod.MONTH -> 1; ReportingPeriod.QUARTER -> 3; ReportingPeriod.YEAR -> 12 }.toLong()).toString()
                            },
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "Kỳ sau" },
                            contentPadding = PaddingValues(0.dp)
                        ) { Text("›", fontSize = 24.sp) }
                        MoneyLensTextButton(
                            onClick = {
                                val report = "${periodLabel(anchor, period)}\nTổng thu: ${money(summary.income)}\nTổng chi: ${money(summary.expense)}\n" +
                                    "Chênh lệch thu - chi: ${formatNetCashFlowAmount(summary.netCashFlow)}\n" +
                                    summary.categories.entries.joinToString("\n") { "${it.key}: ${money(it.value)}" }
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, report) }, "Chia sẻ báo cáo"))
                            },
                            enabled = dataAvailable,
                            modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Chia sẻ báo cáo" },
                            contentPadding = PaddingValues(horizontal = 8.dp)
                        ) { Text("Báo cáo", fontSize = 11.sp, maxLines = 1, softWrap = false) }
                    }
                }
                item {
                    if (compact && largeText) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            SummaryCard("Thu nhập", if (dataAvailable) summary.income else null, palette.income, palette.incomeText, "Tổng thu trong kỳ", Modifier.buddyAvoid().fillMaxWidth(), "↗")
                            SummaryCard("Chi tiêu", if (dataAvailable) summary.expense else null, palette.summaryExpense, palette.expenseText, "Tổng chi trong kỳ", Modifier.buddyAvoid().fillMaxWidth(), "↘")
                        }
                    } else {
                        Row(Modifier.buddyAvoid(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SummaryCard("Thu nhập", if (dataAvailable) summary.income else null, palette.income, palette.incomeText, "Tổng thu trong kỳ", Modifier.weight(1f), "↗")
                            SummaryCard("Chi tiêu", if (dataAvailable) summary.expense else null, palette.summaryExpense, palette.expenseText, "Tổng chi trong kỳ", Modifier.weight(1f), "↘")
                        }
                    }
                    if (dataAvailable) {
                        Text(
                            "Chênh lệch thu - chi trong kỳ: ${formatNetCashFlowAmount(summary.netCashFlow)}",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp)
                        )
                    }
                }
                if (activeState.loading) item { LinearProgressIndicator(Modifier.buddyAvoid().fillMaxWidth()) }
                if (activeState.error != null) item { Text(activeState.error!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp) }
                if (summary.hasOverflow) item {
                    Text("Tổng số tiền vượt quá giới hạn tính toán an toàn. Dữ liệu gốc vẫn được giữ nguyên.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                }
                if (!activeState.loading && activeState.error == null && summary.invalidDateCount > 0) item {
                    Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                        Text(
                            "${summary.invalidDateCount} giao dịch có ngày không hợp lệ, chưa được tính vào biểu đồ.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.buddyAvoid().fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                item {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Row(Modifier.buddyAvoid().fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Phân bổ chi tiêu", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            Text("${summary.categories.size} nhóm", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.height(16.dp))
                        if (!dataAvailable) {
                            Text(
                                when {
                                    activeState.loading -> "Đang tải dữ liệu chi tiêu..."
                                    activeState.error != null -> "Không thể hiển thị biểu đồ do lỗi đọc dữ liệu."
                                    else -> "Không thể hiển thị biểu đồ do tổng chi tiêu vượt giới hạn an toàn."
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        } else if (summary.expense == 0L) {
                            Row(
                                Modifier.buddyAvoid().fillMaxWidth().padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(20.dp)
                            ) {
                                val track = MaterialTheme.colorScheme.surfaceVariant
                                Box(contentAlignment = Alignment.Center) {
                                    Canvas(Modifier.buddyAvoid().size(104.dp).semantics { contentDescription = "Biểu đồ trống: chưa có chi tiêu" }) {
                                        drawCircle(track, style = Stroke(18.dp.toPx()))
                                    }
                                    Text("0đ", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text("Chưa có chi tiêu trong kỳ này", fontSize = 13.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        "Giao dịch đã lưu sẽ tạo biểu đồ tại đây.",
                                        fontSize = 11.sp,
                                        lineHeight = 17.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                }
                            }
                        } else if (compact || largeText) {
                            Column(Modifier.buddyAvoid().fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Box(Modifier.buddyAvoid().fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    AnalyticsDonutChart(summary)
                                }
                                CategoryLegendList(summary, Modifier.buddyAvoid().fillMaxWidth())
                            }
                        } else {
                            Row(Modifier.buddyAvoid().fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                                AnalyticsDonutChart(summary)
                                CategoryLegendList(summary, Modifier.weight(1f))
                            }
                        }
                        HorizontalDivider(Modifier.padding(top = 16.dp, bottom = 5.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = .5f))
                        Text("Tỷ trọng chi tiêu theo danh mục", fontSize = 9.sp, lineHeight = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    Surface(onClick = onOpenCalendar, shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surface) {
                        Row(Modifier.buddyAvoid().fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        Text(
                            when (period) {
                                ReportingPeriod.MONTH -> "Theo ngày trong tháng"
                                ReportingPeriod.QUARTER -> "Theo tháng trong quý"
                                ReportingPeriod.YEAR -> "Theo tháng trong năm"
                            },
                            fontSize = 10.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (!dataAvailable || trendResult.hasOverflow) {
                            Text(
                                when {
                                    activeState.loading -> "Đang tải dữ liệu xu hướng..."
                                    activeState.error != null -> "Không thể hiển thị xu hướng do lỗi đọc dữ liệu."
                                    else -> "Không thể hiển thị xu hướng do vượt giới hạn số."
                                },
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp)
                            )
                        } else if (trend.all { it.amount == 0L }) {
                            Text(
                                "Chưa có dữ liệu để hiển thị xu hướng.",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 24.dp)
                            )
                        } else {
                            val max = trend.maxOfOrNull { it.amount }?.toDouble() ?: 0.0
                            Canvas(
                                Modifier.buddyAvoid().fillMaxWidth().height(92.dp).padding(top = 14.dp, bottom = 6.dp)
                                    .semantics { contentDescription = trend.joinToString { "${it.label}: ${money(it.amount)}" } }
                            ) {
                                if (max > 0.0) {
                                    val slot = size.width / trend.size
                                    trend.forEachIndexed { index, point ->
                                        val h = (point.amount / max * size.height).toFloat()
                                        if (point.amount > 0) drawRoundRect(
                                            chartColors[index % 5],
                                            Offset(index * slot + slot * .2f, size.height - h),
                                            Size(slot * .6f, h),
                                            androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
                                        )
                                    }
                                }
                            }
                            Row(Modifier.buddyAvoid().fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                val labels = selectVisibleTrendLabels(trend, compact = compact, largeText = largeText)
                                labels.forEach {
                                    Text(
                                        it.label,
                                        fontSize = 9.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 1,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyticsDonutChart(summary: SpendingSummary) {
    val (headline, unitLabel) = formatDonutCenterTotal(summary.expense)
    Box(Modifier.size(120.dp), contentAlignment = Alignment.Center) {
        Canvas(
            Modifier.buddyAvoid().size(102.dp).semantics {
                contentDescription = "Tổng chi ${money(summary.expense)}. " +
                    summary.categories.entries.joinToString { "${it.key}: ${money(it.value)}" }
            }
        ) {
            var start = -90f
            summary.categories.values.forEachIndexed { index, amount ->
                val sweep = (amount.toDouble() / summary.expense * 360).toFloat()
                drawArc(
                    chartColors[index % chartColors.size],
                    start,
                    sweep,
                    false,
                    style = Stroke(20.dp.toPx())
                )
                start += sweep
            }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                headline,
                fontSize = if (unitLabel != null) 18.sp else 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (unitLabel != null) Text(unitLabel, fontSize = 9.sp)
        }
    }
}

@Composable
private fun CategoryLegendList(summary: SpendingSummary, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        summary.categories.entries.forEachIndexed { index, entry ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(9.dp).background(chartColors[index % chartColors.size], CircleShape))
                Column(Modifier.weight(1f).padding(start = 6.dp, end = 6.dp)) {
                    Text(
                        entry.key,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "Chi: ${money(entry.value)}",
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    "${kotlin.math.round(entry.value.toDouble() / summary.expense * 100).toInt()}%",
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(title: String, amount: Long?, background: Color, foreground: Color, subtitle: String, modifier: Modifier, glyph: String) {
    Surface(modifier, shape = RoundedCornerShape(20.dp), color = background) {
        Column(Modifier.padding(14.dp)) {
            Text("$glyph  $title", fontSize = 11.sp, lineHeight = 17.sp, color = foreground, fontWeight = FontWeight.Bold)
            Text(
                amount?.let(::money) ?: "—",
                fontSize = 18.sp,
                lineHeight = 25.sp,
                color = foreground,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 12.dp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(subtitle, fontSize = 10.sp, lineHeight = 16.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

