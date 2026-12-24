package com.moneylens.app.ui.screens.savings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.finance.FinanceHealth
import com.moneylens.app.ui.screens.finance.categoryBackgrounds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private fun formatVnd(amount: Long): String {
    val symbols = DecimalFormatSymbols(Locale.forLanguageTag("vi-VN"))
    return DecimalFormat("#,###đ", symbols).format(amount)
}

private fun formatDateVi(dateIso: String): String {
    return try {
        val date = LocalDate.parse(dateIso)
        date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
    } catch (_: Exception) {
        dateIso
    }
}

private fun goalAsset(icon: String) = when (icon) {
    "target" -> "232e6.svg"
    "house" -> "e52c3.svg"
    "car" -> "fd77d.svg"
    "travel" -> "bce62.svg"
    "study" -> "4d6dd.svg"
    "health" -> "0c385.svg"
    "wallet" -> "dbce8.svg"
    else -> "232e6.svg"
}

// ============================================================================
// 1. SAVINGS GOALS LIST SCREEN (68:311)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsGoalsScreen(
    onBack: () -> Unit,
    onCreateGoal: () -> Unit,
    onGoalClick: (String) -> Unit,
    onDepositClick: (String) -> Unit
) {
    val finance = LocalFinanceStore.current ?: return
    val state = finance.state
    var filterTab by rememberSaveable { mutableIntStateOf(0) } // 0: All, 1: In Progress, 2: Completed, 3: Archived
    val storeReady = !finance.loading && finance.error == null

    val activeGoals = remember(state.savingsGoals) { state.savingsGoals.filter { !it.archived } }
    val archivedGoals = remember(state.savingsGoals) { state.savingsGoals.filter { it.archived } }
    val filteredGoals = remember(filterTab, activeGoals, archivedGoals, state.savingsContributions) {
        when (filterTab) {
            1 -> activeGoals.filter { it.status(state.savingsContributions) == GoalStatus.IN_PROGRESS }
            2 -> activeGoals.filter { it.status(state.savingsContributions) == GoalStatus.COMPLETED }
            3 -> archivedGoals
            else -> activeGoals
        }
    }

    val overview = remember(state.savingsGoals, state.savingsContributions) {
        buildSavingsGoalOverview(state.savingsGoals, state.savingsContributions)
    }

    MoneyLensBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Top Bar
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }
                    ) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                        Text("Mục tiêu tiết kiệm", fontSize = 23.sp, lineHeight = 31.sp, fontWeight = FontWeight.Bold)
                        Text("Buddy: Chọn một mục tiêu để xem kế hoạch hôm nay.", fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(
                        onClick = onCreateGoal,
                        enabled = storeReady,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.secondary
                        )
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Tạo mới", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            // Health check
            item { FinanceHealth(finance) }

            // Overview Card
            item {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Surface(shape = CircleShape, color = Color(0xFFE5F5ED), modifier = Modifier.size(32.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    FigmaAsset("232e6.svg", Modifier.size(16.dp))
                                }
                            }
                            Text("Tổng quan tiết kiệm", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text("Đã tích lũy", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatVnd(overview.totalSaved), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Tổng mục tiêu", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatVnd(overview.totalTarget), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        LinearProgressIndicator(
                            progress = { overview.overallProgress },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            drawStopIndicator = {}
                        )

                        Text(
                            text = "Tiến độ chung: ${(overview.overallProgress * 100).toInt()}%",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Filter Chips
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = filterTab == 0,
                            onClick = { filterTab = 0 },
                            label = { Text("Tất cả (${activeGoals.size})", fontSize = 12.sp) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterTab == 1,
                            onClick = { filterTab = 1 },
                            label = { Text("Đang tiết kiệm", fontSize = 12.sp) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterTab == 2,
                            onClick = { filterTab = 2 },
                            label = { Text("Hoàn thành", fontSize = 12.sp) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = filterTab == 3,
                            onClick = { filterTab = 3 },
                            label = { Text("Đã lưu trữ (${archivedGoals.size})", fontSize = 12.sp) }
                        )
                    }
                }
            }

            // Goals List
            if (filteredGoals.isEmpty()) {
                item {
                    val emptyTitle = when (filterTab) {
                        1 -> if (activeGoals.isEmpty()) "Chưa có mục tiêu tiết kiệm" else "Chưa có mục tiêu đang tiết kiệm"
                        2 -> if (activeGoals.isEmpty()) "Chưa có mục tiêu tiết kiệm" else "Chưa có mục tiêu hoàn thành"
                        3 -> "Chưa có mục tiêu đã lưu trữ"
                        else -> "Chưa có mục tiêu tiết kiệm"
                    }
                    val emptyBody = when (filterTab) {
                        3 -> "Các mục tiêu bạn lưu trữ sẽ được giữ lại tại đây cùng lịch sử đóng góp."
                        else -> "Hãy tạo mục tiêu đầu tiên để lập lộ trình tích lũy cho ước mơ của bạn!"
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                Icons.Default.Savings,
                                contentDescription = null,
                                modifier = Modifier.size(52.dp),
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f)
                            )
                            Text(
                                emptyTitle,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                emptyBody,
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                                lineHeight = 18.sp
                            )
                            if (filterTab != 3) {
                                Button(
                                    onClick = onCreateGoal,
                                    enabled = storeReady,
                                    modifier = Modifier.padding(top = 8.dp),
                                    shape = RoundedCornerShape(14.dp)
                                ) {
                                    Text("+ Tạo mục tiêu tiết kiệm")
                                }
                            }
                        }
                    }
                }
            } else {
                items(filteredGoals, key = { it.id }) { goal ->
                    val saved = goal.totalSaved(state.savingsContributions)
                    val progress = goal.progressPercentage(state.savingsContributions)
                    val status = goal.status(state.savingsContributions)
                    val remaining = goal.remainingAmount(state.savingsContributions)
                    val plan = runCatching { calculateSavingsPlan(goal.targetAmount, saved, LocalDate.parse(goal.targetDate), LocalDate.now()) }.getOrNull()

                    Surface(
                        onClick = { onGoalClick(goal.id) },
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = categoryBackgrounds[goal.color.coerceIn(0, 6)],
                                    modifier = Modifier.size(44.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        FigmaAsset(goalAsset(goal.icon), Modifier.size(22.dp))
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(goal.name, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text("Hạn: ${formatDateVi(goal.targetDate)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (plan?.overdue == true) Text("Cần gia hạn", fontSize = 11.sp, color = MaterialTheme.colorScheme.error)
                                    else if (plan != null && !plan.completed) Text("Còn ${plan.daysRemaining} ngày", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = when (status) {
                                        GoalStatus.COMPLETED -> Color(0xFFE5F5ED)
                                        GoalStatus.ARCHIVED -> MaterialTheme.colorScheme.surfaceVariant
                                        GoalStatus.IN_PROGRESS -> MaterialTheme.colorScheme.secondaryContainer
                                    }
                                ) {
                                    Text(
                                        status.label,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = when (status) {
                                            GoalStatus.COMPLETED -> Color(0xFF1E6B43)
                                            GoalStatus.ARCHIVED -> MaterialTheme.colorScheme.onSurfaceVariant
                                            GoalStatus.IN_PROGRESS -> MaterialTheme.colorScheme.onSecondaryContainer
                                        }
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Bottom
                            ) {
                                Column {
                                    Text("${formatVnd(saved)} / ${formatVnd(goal.targetAmount)}", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    if (status == GoalStatus.IN_PROGRESS) {
                                        Text("Còn thiếu: ${formatVnd(remaining)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Text("${(progress * 100).toInt()}%", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }

                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth().height(6.dp),
                                color = if (status == GoalStatus.COMPLETED) Color(0xFF2E8B57) else MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                                drawStopIndicator = {}
                            )

                            if (status == GoalStatus.IN_PROGRESS && storeReady) {
                                OutlinedButton(
                                    onClick = { onDepositClick(goal.id) },
                                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Icon(Icons.Default.TrendingUp, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Thêm tiền tiết kiệm")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// 2. CREATE / EDIT SAVINGS GOAL FORM (68:414)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SavingsGoalFormScreen(
    goalId: String? = null,
    onBack: () -> Unit,
    onSaveSuccess: () -> Unit
) {
    val finance = LocalFinanceStore.current ?: return
    val context = LocalContext.current
    val state = finance.state
    val scope = rememberCoroutineScope()

    val draftGoalId = rememberSaveable { goalId ?: UUID.randomUUID().toString() }
    val defaultTargetDate = remember { LocalDate.now().plusMonths(6).toString() }

    var name by rememberSaveable { mutableStateOf("") }
    var targetAmountText by rememberSaveable { mutableStateOf("") }
    var initialAmountText by rememberSaveable { mutableStateOf("") }
    var targetDateText by rememberSaveable { mutableStateOf(defaultTargetDate) }
    var selectedIcon by rememberSaveable { mutableStateOf("target") }
    var selectedColor by rememberSaveable { mutableIntStateOf(0) }
    var note by rememberSaveable { mutableStateOf("") }
    var missingGoal by rememberSaveable { mutableStateOf(false) }
    var initialized by rememberSaveable { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveCompleted by rememberSaveable { mutableStateOf(false) }

    val editTargetPresent = goalId == null || state.savingsGoals.any { it.id == goalId }
    LaunchedEffect(finance.loading, goalId, editTargetPresent) {
        if (!finance.loading) {
            if (!initialized) {
                val loaded = loadSavingsGoalFormInitialState(
                    goalId = goalId,
                    goals = state.savingsGoals,
                    defaultTargetDate = defaultTargetDate
                )
                name = loaded.name
                targetAmountText = loaded.targetAmountText
                initialAmountText = loaded.initialAmountText
                targetDateText = loaded.targetDateText
                selectedIcon = loaded.selectedIcon
                selectedColor = loaded.selectedColor
                note = loaded.note
                missingGoal = loaded.missingGoal
                initialized = true
            } else if (goalId != null && !editTargetPresent && !saveCompleted) {
                missingGoal = true
            }
        }
    }

    val formReady = !finance.loading && finance.error == null && !missingGoal

    val icons = listOf(
        "target" to "Mục tiêu",
        "house" to "Nhà cửa",
        "car" to "Xe cộ",
        "travel" to "Du lịch",
        "study" to "Học tập",
        "health" to "Sức khỏe",
        "wallet" to "Quỹ tích lũy"
    )

    MoneyLensBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Text(
                        if (goalId != null) "Sửa mục tiêu tiết kiệm" else "Tạo mục tiêu mới",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            if (missingGoal) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Không tìm thấy mục tiêu tiết kiệm cần chỉnh sửa.", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                            Text("Mục tiêu này không còn tồn tại hoặc đã bị xóa. Không thể lưu thay đổi.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                            OutlinedButton(onClick = onBack) { Text("Quay lại") }
                        }
                    }
                }
            } else if (finance.error != null) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(finance.error!!, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                            OutlinedButton(onClick = onBack) { Text("Quay lại") }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 50) name = it },
                    enabled = formReady,
                    label = { Text("Tên mục tiêu (vd: Mua Macbook, Đổi xe...)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            item {
                OutlinedTextField(
                    value = targetAmountText,
                    onValueChange = { input ->
                        val digits = input.filter(Char::isDigit)
                        if (digits.length <= 15) targetAmountText = digits
                    },
                    enabled = formReady,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Số tiền mục tiêu (đ)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            if (goalId == null) {
                item {
                    OutlinedTextField(
                        value = initialAmountText,
                        onValueChange = { input ->
                            val digits = input.filter(Char::isDigit)
                            if (digits.length <= 15) initialAmountText = digits
                        },
                        enabled = formReady,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("Số tiền đã có sẵn (tùy chọn)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = targetDateText,
                    onValueChange = { targetDateText = it },
                    enabled = formReady,
                    label = { Text("Hạn hoàn thành (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            item {
                val existing = state.savingsGoals.find { it.id == goalId }
                val savedPreview = existing?.safeTotalSaved(state.savingsContributions) ?: if (initialAmountText.isBlank()) 0L else initialAmountText.toLongOrNull()
                val preview = runCatching {
                    calculateSavingsPlan(targetAmountText.toLong(), requireNotNull(savedPreview), LocalDate.parse(targetDateText), LocalDate.now())
                }.getOrNull()
                Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Kế hoạch của bạn", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text("Buddy: Điền mục tiêu và hạn hoàn thành để xem mức tiết kiệm phù hợp.", fontSize = 11.sp)
                        when {
                            preview == null -> Text("Nhập số tiền và thời hạn hợp lệ để xem kế hoạch.", fontSize = 12.sp)
                            preview.completed -> Text("Bạn đã đạt mục tiêu!", fontSize = 12.sp)
                            preview.overdue -> Text("Thời hạn đã qua. Hãy chọn ngày mới.", fontSize = 12.sp)
                            preview.daysRemaining == 0L -> Text("Cần ${formatVnd(preview.remaining)} trong hôm nay", fontSize = 12.sp)
                            else -> {
                                Text("Còn thiếu ${formatVnd(preview.remaining)} · ${preview.daysRemaining} ngày", fontSize = 12.sp)
                                Text("${formatVnd(preview.perDay)}/ngày · ${formatVnd(preview.perWeek)}/tuần", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            item {
                Text("Biểu tượng đại diện", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                FlowRow(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    icons.forEach { (iconKey, label) ->
                        Surface(
                            onClick = { if (formReady) selectedIcon = iconKey },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selectedIcon == iconKey) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            modifier = Modifier.size(width = 68.dp, height = 50.dp).semantics { contentDescription = label }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                FigmaAsset(goalAsset(iconKey), Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }

            item {
                Text("Màu thẻ", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    categoryBackgrounds.forEachIndexed { index, color ->
                        Surface(
                            onClick = { if (formReady) selectedColor = index },
                            shape = CircleShape,
                            color = color,
                            modifier = Modifier.size(36.dp)
                        ) {
                            if (selectedColor == index) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    enabled = formReady,
                    label = { Text("Ghi chú / Động lực (tùy chọn)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 3
                )
            }

            item {
                Button(
                    onClick = {
                        if (saving || saveCompleted || !formReady) return@Button
                        saving = true
                        scope.launch {
                            val outcome = saveSavingsGoalForm(
                                finance = finance,
                                goalId = goalId,
                                draftGoalId = draftGoalId,
                                name = name,
                                targetAmountText = targetAmountText,
                                initialAmountText = initialAmountText,
                                targetDateText = targetDateText,
                                selectedIcon = selectedIcon,
                                selectedColor = selectedColor,
                                note = note
                            )
                            withContext(Dispatchers.Main.immediate) {
                                when (outcome) {
                                    is SavingsGoalSaveOutcome.Saved -> {
                                        saveCompleted = true
                                        saving = false
                                        if (goalId == null) showSavingsBuddyReaction(context, "goal-created:${outcome.goal.id}", SavingsBuddyReaction.CREATED)
                                        delay(1000)
                                        onSaveSuccess()
                                    }
                                    is SavingsGoalSaveOutcome.ValidationError -> {
                                        saving = false
                                        notice = outcome.message
                                    }
                                    is SavingsGoalSaveOutcome.MissingGoal -> {
                                        saving = false
                                        missingGoal = true
                                    }
                                    is SavingsGoalSaveOutcome.StorageError -> {
                                        saving = false
                                        notice = outcome.message
                                        showSavingsBuddyReaction(context, "goal-error:${UUID.randomUUID()}", SavingsBuddyReaction.ERROR)
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = !saving && !saveCompleted && formReady
                ) {
                    Text(if (saving) "Đang lưu..." else "Lưu mục tiêu", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
}

// ============================================================================
// 3. SAVINGS GOAL DETAIL SCREEN (68:483)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsGoalDetailScreen(
    goalId: String,
    onBack: () -> Unit,
    onEditGoal: (String) -> Unit,
    onDepositClick: (String) -> Unit
) {
    val finance = LocalFinanceStore.current ?: return
    val context = LocalContext.current
    val state = finance.state
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmArchive by remember { mutableStateOf(false) }
    val storeReady = !finance.loading && finance.error == null

    val goal = remember(goalId, state.savingsGoals) {
        state.savingsGoals.find { it.id == goalId }
    }

    if (goal == null) {
        MoneyLensBackground {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Không tìm thấy mục tiêu tiết kiệm.", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onBack) { Text("Quay lại") }
            }
        }
        return
    }

    val contributions = remember(state.savingsContributions, goal.id) {
        sortGoalContributionsDescending(state.savingsContributions, goal.id)
    }
    val saved = goal.totalSaved(state.savingsContributions)
    val remaining = goal.remainingAmount(state.savingsContributions)
    val progress = goal.progressPercentage(state.savingsContributions)
    val status = goal.status(state.savingsContributions)
    val plan = runCatching {
        calculateSavingsPlan(goal.targetAmount, saved, LocalDate.parse(goal.targetDate), LocalDate.now())
    }.getOrNull()
    LaunchedEffect(goal.id, plan?.overdue, goal.targetDate) {
        if (plan?.overdue == true) showSavingsBuddyReaction(
            context, "goal-overdue:${goal.id}:${LocalDate.now()}", SavingsBuddyReaction.OVERDUE
        )
    }

    MoneyLensBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Text("Chi tiết mục tiêu", fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { onEditGoal(goal.id) }, enabled = storeReady) {
                        Icon(Icons.Default.Edit, contentDescription = "Sửa")
                    }
                    IconButton(onClick = { confirmArchive = true }, enabled = storeReady) {
                        Icon(
                            if (goal.archived) Icons.Default.Unarchive else Icons.Default.Archive,
                            contentDescription = if (goal.archived) "Khôi phục" else "Lưu trữ"
                        )
                    }
                    IconButton(onClick = { confirmDelete = true }, enabled = storeReady && finance !is com.moneylens.app.data.RemoteSavingsStore) {
                        Icon(Icons.Default.Delete, contentDescription = "Xóa", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

            item { FinanceHealth(finance) }

            // Header Progress Card
            item {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = categoryBackgrounds[goal.color.coerceIn(0, 6)],
                                modifier = Modifier.size(52.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    FigmaAsset(goalAsset(goal.icon), Modifier.size(26.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(goal.name, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                                Text("Hạn hoàn thành: ${formatDateVi(goal.targetDate)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = when (status) {
                                    GoalStatus.COMPLETED -> Color(0xFFE5F5ED)
                                    GoalStatus.ARCHIVED -> MaterialTheme.colorScheme.surfaceVariant
                                    GoalStatus.IN_PROGRESS -> MaterialTheme.colorScheme.secondaryContainer
                                }
                            ) {
                                Text(
                                    status.label,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = when (status) {
                                        GoalStatus.COMPLETED -> Color(0xFF1E6B43)
                                        GoalStatus.ARCHIVED -> MaterialTheme.colorScheme.onSurfaceVariant
                                        GoalStatus.IN_PROGRESS -> MaterialTheme.colorScheme.onSecondaryContainer
                                    }
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Đã tiết kiệm", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${(progress * 100).toInt()}%", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            Text(formatVnd(saved), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                            Text("Mục tiêu: ${formatVnd(goal.targetAmount)}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (goal.initialAmount > 0L) {
                                Text("Số tiền ban đầu: ${formatVnd(goal.initialAmount)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(
                                if (remaining == 0L) "Đã đạt mục tiêu!" else "Còn thiếu: ${formatVnd(remaining)}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (remaining == 0L) Color(0xFF1E6B43) else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(if (plan?.completed == true) "Buddy: Tuyệt lắm, bạn đã đạt mục tiêu!" else if (plan?.overdue == true) "Buddy: Hãy gia hạn để tiếp tục nhé." else "Buddy: Mỗi khoản đóng góp đều đưa bạn gần mục tiêu hơn.", fontSize = 11.sp, color = MaterialTheme.colorScheme.primary)
                            when {
                                plan == null -> Text("Dữ liệu kế hoạch chưa hợp lệ. Hãy chỉnh sửa mục tiêu.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                plan.overdue -> Text("Đã quá hạn. Hãy gia hạn để tính lại kế hoạch.", fontSize = 12.sp, color = MaterialTheme.colorScheme.error)
                                !plan.completed && plan.daysRemaining == 0L -> Text("Cần hoàn thành ${formatVnd(plan.remaining)} trong hôm nay", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                !plan.completed -> {
                                    Text("Còn ${plan.daysRemaining} ngày", fontSize = 12.sp)
                                    Text("Cần tiết kiệm ${formatVnd(plan.perDay)}/ngày · ${formatVnd(plan.perWeek)}/tuần", fontSize = 12.sp, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            if (goal.note.isNotBlank()) {
                                Text(goal.note, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }

                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(10.dp),
                            color = if (status == GoalStatus.COMPLETED) Color(0xFF2E8B57) else MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            drawStopIndicator = {}
                        )

                        if (status == GoalStatus.IN_PROGRESS && storeReady) {
                            Button(
                                onClick = { onDepositClick(goal.id) },
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Icon(Icons.Default.TrendingUp, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("+ Thêm tiền tiết kiệm", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Contribution History
            item {
                Text("Lịch sử đóng góp (${contributions.size})", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }

            if (contributions.isEmpty()) {
                item {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(modifier = Modifier.padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("Chưa có lượt đóng góp nào.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                items(contributions, key = { it.id }) { contribution ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(shape = CircleShape, color = Color(0xFFE5F5ED), modifier = Modifier.size(36.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.TrendingUp, contentDescription = null, tint = Color(0xFF1E6B43), modifier = Modifier.size(18.dp))
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text("+${formatVnd(contribution.amount)}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Color(0xFF1E6B43))
                                Text(
                                    if (contribution.note.isNotBlank()) "${formatDateVi(contribution.date)} · ${contribution.note}" else formatDateVi(contribution.date),
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch {
                                        val err = finance.deleteGoalContribution(contribution.id)
                                        if (err != null) {
                                            withContext(Dispatchers.Main.immediate) { notice = err }
                                        }
                                    }
                                },
                                enabled = storeReady,
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Xóa đóng góp", tint = MaterialTheme.colorScheme.error.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmArchive) {
        val archiving = !goal.archived
        AlertDialog(
            onDismissRequest = { confirmArchive = false },
            title = { Text(if (archiving) "Lưu trữ mục tiêu?" else "Khôi phục mục tiêu?") },
            text = {
                Text(
                    if (archiving) {
                        "Mục tiêu \"${goal.name}\" sẽ được chuyển sang Đã lưu trữ. Toàn bộ lịch sử đóng góp vẫn được giữ nguyên."
                    } else {
                        "Mục tiêu \"${goal.name}\" sẽ hiển thị lại trong danh sách đang hoạt động."
                    }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmArchive = false
                    scope.launch {
                        val err = finance.archiveSavingsGoal(goal.id, archiving)
                        if (err != null) {
                            withContext(Dispatchers.Main.immediate) { notice = err }
                        }
                    }
                }) {
                    Text(if (archiving) "Lưu trữ" else "Khôi phục", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmArchive = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Xóa mục tiêu tiết kiệm") },
            text = { Text("Bạn có chắc chắn muốn xóa mục tiêu \"${goal.name}\"? Tất cả lịch sử đóng góp liên quan cũng sẽ bị xóa.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        val err = finance.deleteSavingsGoal(goal.id)
                        withContext(Dispatchers.Main.immediate) {
                            if (err == null) {
                                onBack()
                            } else {
                                notice = err
                            }
                        }
                    }
                }) {
                    Text("Xóa", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Hủy")
                }
            }
        )
    }

    notice?.let { MoneyLensNotice(it) { notice = null } }
}

// ============================================================================
// 4. ADD MONEY TO GOAL DEPOSIT SCREEN (68:550)
// ============================================================================
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsGoalDepositScreen(
    goalId: String,
    onBack: () -> Unit,
    onDepositSuccess: () -> Unit
) {
    val finance = LocalFinanceStore.current ?: return
    val context = LocalContext.current
    val state = finance.state
    val scope = rememberCoroutineScope()

    val goal = remember(goalId, state.savingsGoals) {
        state.savingsGoals.find { it.id == goalId }
    }

    val draftContributionId = rememberSaveable { UUID.randomUUID().toString() }
    var amountText by rememberSaveable { mutableStateOf("") }
    var dateText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var note by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var submitted by rememberSaveable { mutableStateOf(false) }

    val goalUnavailableMessage = when {
        finance.error != null -> finance.error
        goal == null -> "Không tìm thấy mục tiêu tiết kiệm."
        goal.archived -> "Mục tiêu đã được lưu trữ. Khôi phục mục tiêu trước khi thêm đóng góp."
        else -> null
    }
    val formReady = !finance.loading && goalUnavailableMessage == null

    MoneyLensBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack, modifier = Modifier.size(40.dp).semantics { contentDescription = "Quay lại" }) {
                        FigmaAsset("2d88a.svg", Modifier.size(9.dp, 18.dp), MaterialTheme.colorScheme.onBackground)
                    }
                    Column(modifier = Modifier.padding(start = 4.dp)) {
                        Text("Nạp tiền tiết kiệm", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(
                            goal?.let { "Mục tiêu: ${it.name}" } ?: "Mục tiêu không khả dụng",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (goalUnavailableMessage != null) {
                item {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.errorContainer) {
                        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(goalUnavailableMessage, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                            OutlinedButton(onClick = onBack) { Text("Quay lại") }
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { input ->
                        val digits = input.filter(Char::isDigit)
                        if (digits.length <= 15) amountText = digits
                    },
                    enabled = formReady,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text("Số tiền đóng góp (đ)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            item {
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it },
                    enabled = formReady,
                    label = { Text("Ngày đóng góp (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            item {
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    enabled = formReady,
                    label = { Text("Ghi chú (vd: Thưởng quý, Tiền mừng...)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 2
                )
            }

            item {
                Button(
                    onClick = {
                        if (submitting || submitted || !formReady) return@Button
                        submitting = true
                        val savedBefore = goal?.safeTotalSaved(state.savingsContributions)
                        scope.launch {
                            val outcome = saveGoalContributionForm(
                                finance = finance,
                                goalId = goalId,
                                draftContributionId = draftContributionId,
                                amountText = amountText,
                                dateText = dateText,
                                note = note
                            )
                            withContext(Dispatchers.Main.immediate) {
                                when (outcome) {
                                    is GoalContributionSaveOutcome.Saved -> {
                                        submitted = true
                                        submitting = false
                                        if (goal != null && savedBefore != null) showSavingsBuddyReaction(
                                            context, "contribution:${outcome.contribution.id}",
                                            contributionReaction(goal.targetAmount, savedBefore, outcome.contribution.amount)
                                        )
                                        delay(1000)
                                        onDepositSuccess()
                                    }
                                    is GoalContributionSaveOutcome.ValidationError -> {
                                        submitting = false
                                        notice = outcome.message
                                    }
                                    is GoalContributionSaveOutcome.MissingOrArchivedGoal -> {
                                        submitting = false
                                        notice = outcome.message
                                    }
                                    is GoalContributionSaveOutcome.StorageError -> {
                                        submitting = false
                                        notice = outcome.message
                                        showSavingsBuddyReaction(context, "contribution-error:${UUID.randomUUID()}", SavingsBuddyReaction.ERROR)
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = !submitting && !submitted && formReady
                ) {
                    Text(if (submitting) "Đang lưu..." else "Xác nhận nạp tiền", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
}
