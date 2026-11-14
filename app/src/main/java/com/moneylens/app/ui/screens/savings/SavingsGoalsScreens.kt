package com.moneylens.app.ui.screens.savings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.*
import com.moneylens.app.ui.components.*
import com.moneylens.app.ui.screens.finance.FinanceHealth
import com.moneylens.app.ui.screens.finance.categoryBackgrounds
import kotlinx.coroutines.launch
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

private fun formatVnd(amount: Long): String {
    val symbols = DecimalFormatSymbols(Locale("vi", "VN"))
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
    val scope = rememberCoroutineScope()
    var filterTab by rememberSaveable { mutableIntStateOf(0) } // 0: All, 1: In Progress, 2: Completed

    val activeGoals = state.savingsGoals.filter { !it.archived }
    val filteredGoals = when (filterTab) {
        1 -> activeGoals.filter { it.status(state.savingsContributions) == GoalStatus.IN_PROGRESS }
        2 -> activeGoals.filter { it.status(state.savingsContributions) == GoalStatus.COMPLETED }
        else -> activeGoals
    }

    val totalTarget = activeGoals.sumOf { it.targetAmount }
    val totalSaved = activeGoals.sumOf { it.totalSaved(state.savingsContributions) }
    val overallProgress = if (totalTarget > 0) (totalSaved.toFloat() / totalTarget.toFloat()).coerceIn(0f, 1f) else 0f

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
                        Text("Theo dõi lộ trình tích lũy tài chính", fontSize = 11.sp, lineHeight = 17.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    FilledTonalButton(
                        onClick = onCreateGoal,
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
                                Text(formatVnd(totalSaved), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Tổng mục tiêu", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(formatVnd(totalTarget), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }

                        LinearProgressIndicator(
                            progress = { overallProgress },
                            modifier = Modifier.fillMaxWidth().height(8.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            drawStopIndicator = {}
                        )

                        Text(
                            text = "Tiến độ chung: ${(overallProgress * 100).toInt()}%",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Filter Chips
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = filterTab == 0,
                        onClick = { filterTab = 0 },
                        label = { Text("Tất cả (${activeGoals.size})", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = filterTab == 1,
                        onClick = { filterTab = 1 },
                        label = { Text("Đang tiết kiệm", fontSize = 12.sp) }
                    )
                    FilterChip(
                        selected = filterTab == 2,
                        onClick = { filterTab = 2 },
                        label = { Text("Hoàn thành", fontSize = 12.sp) }
                    )
                }
            }

            // Goals List
            if (filteredGoals.isEmpty()) {
                item {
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
                                "Chưa có mục tiêu tiết kiệm",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                "Hãy tạo mục tiêu đầu tiên để lập lộ trình tích lũy cho ước mơ của bạn!",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 16.dp),
                                lineHeight = 18.sp
                            )
                            Button(
                                onClick = onCreateGoal,
                                modifier = Modifier.padding(top = 8.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) {
                                Text("+ Tạo mục tiêu tiết kiệm")
                            }
                        }
                    }
                }
            } else {
                items(filteredGoals, key = { it.id }) { goal ->
                    val saved = goal.totalSaved(state.savingsContributions)
                    val progress = goal.progressPercentage(state.savingsContributions)
                    val status = goal.status(state.savingsContributions)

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
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (status == GoalStatus.COMPLETED) Color(0xFFE5F5ED) else MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        status.label,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (status == GoalStatus.COMPLETED) Color(0xFF1E6B43) else MaterialTheme.colorScheme.onSecondaryContainer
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
                                        Text("Còn thiếu: ${formatVnd(goal.remainingAmount(state.savingsContributions))}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

                            if (status == GoalStatus.IN_PROGRESS) {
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SavingsGoalFormScreen(
    goalId: String? = null,
    onBack: () -> Unit,
    onSaveSuccess: () -> Unit
) {
    val finance = LocalFinanceStore.current ?: return
    val state = finance.state
    val scope = rememberCoroutineScope()

    val existingGoal = remember(goalId, state.savingsGoals) {
        goalId?.let { id -> state.savingsGoals.find { it.id == id } }
    }

    var name by rememberSaveable { mutableStateOf(existingGoal?.name ?: "") }
    var targetAmountText by rememberSaveable { mutableStateOf(existingGoal?.targetAmount?.toString() ?: "") }
    var initialAmountText by rememberSaveable { mutableStateOf(existingGoal?.initialAmount?.toString() ?: "") }
    var targetDateText by rememberSaveable { mutableStateOf(existingGoal?.targetDate ?: LocalDate.now().plusMonths(6).toString()) }
    var selectedIcon by rememberSaveable { mutableStateOf(existingGoal?.icon ?: "target") }
    var selectedColor by rememberSaveable { mutableIntStateOf(existingGoal?.color ?: 0) }
    var note by rememberSaveable { mutableStateOf(existingGoal?.note ?: "") }
    var notice by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }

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
                        if (existingGoal != null) "Sửa mục tiêu tiết kiệm" else "Tạo mục tiêu mới",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            item {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tên mục tiêu (vd: Mua Macbook, Đổi xe...)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            item {
                OutlinedTextField(
                    value = targetAmountText,
                    onValueChange = { targetAmountText = it.filter { char -> char.isDigit() } },
                    label = { Text("Số tiền mục tiêu (đ)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            if (existingGoal == null) {
                item {
                    OutlinedTextField(
                        value = initialAmountText,
                        onValueChange = { initialAmountText = it.filter { char -> char.isDigit() } },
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
                    label = { Text("Hạn hoàn thành (YYYY-MM-DD)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    singleLine = true
                )
            }

            item {
                Text("Biểu tượng đại diện", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    icons.take(4).forEach { (iconKey, label) ->
                        Surface(
                            onClick = { selectedIcon = iconKey },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selectedIcon == iconKey) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            modifier = Modifier.weight(1f).height(50.dp)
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
                            onClick = { selectedColor = index },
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
                    label = { Text("Ghi chú / Động lực (tùy chọn)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 3
                )
            }

            item {
                Button(
                    onClick = {
                        val targetAmount = targetAmountText.toLongOrNull() ?: 0L
                        val initialAmount = initialAmountText.toLongOrNull() ?: 0L
                        if (name.isBlank()) {
                            notice = "Vui lòng nhập tên mục tiêu."
                            return@Button
                        }
                        if (targetAmount <= 0) {
                            notice = "Số tiền mục tiêu phải lớn hơn 0đ."
                            return@Button
                        }
                        try {
                            LocalDate.parse(targetDateText)
                        } catch (_: Exception) {
                            notice = "Ngày hoàn thành chưa hợp lệ (định dạng YYYY-MM-DD)."
                            return@Button
                        }

                        saving = true
                        scope.launch {
                            val goalToSave = SavingsGoal(
                                id = existingGoal?.id ?: UUID.randomUUID().toString(),
                                name = name.trim(),
                                targetAmount = targetAmount,
                                initialAmount = initialAmount,
                                targetDate = targetDateText,
                                icon = selectedIcon,
                                color = selectedColor,
                                note = note.trim()
                            )
                            val err = finance.saveSavingsGoal(goalToSave)
                            saving = false
                            if (err == null) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    onSaveSuccess()
                                }
                            } else {
                                notice = err
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = !saving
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
    val state = finance.state
    val scope = rememberCoroutineScope()
    var notice by remember { mutableStateOf<String?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }

    val goal = remember(goalId, state.savingsGoals) {
        state.savingsGoals.find { it.id == goalId }
    }

    if (goal == null) {
        MoneyLensBackground {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Không tìm thấy mục tiêu tiết kiệm.")
            }
        }
        return
    }

    val contributions = state.savingsContributions.filter { it.goalId == goal.id }
    val saved = goal.totalSaved(state.savingsContributions)
    val progress = goal.progressPercentage(state.savingsContributions)
    val status = goal.status(state.savingsContributions)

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
                    IconButton(onClick = { onEditGoal(goal.id) }) {
                        Icon(Icons.Default.Edit, contentDescription = "Sửa")
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = "Xóa", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }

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
                                color = if (status == GoalStatus.COMPLETED) Color(0xFFE5F5ED) else MaterialTheme.colorScheme.secondaryContainer
                            ) {
                                Text(
                                    status.label,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (status == GoalStatus.COMPLETED) Color(0xFF1E6B43) else MaterialTheme.colorScheme.onSecondaryContainer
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
                        }

                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().height(10.dp),
                            color = if (status == GoalStatus.COMPLETED) Color(0xFF2E8B57) else MaterialTheme.colorScheme.primary,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            drawStopIndicator = {}
                        )

                        if (status == GoalStatus.IN_PROGRESS) {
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
                items(contributions.sortedByDescending { it.date }, key = { it.id }) { contribution ->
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
                                        finance.deleteGoalContribution(contribution.id)
                                    }
                                },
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
                        if (err == null) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                onBack()
                            }
                        } else {
                            notice = err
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
    val state = finance.state
    val scope = rememberCoroutineScope()

    val goal = remember(goalId, state.savingsGoals) {
        state.savingsGoals.find { it.id == goalId }
    }

    var amountText by rememberSaveable { mutableStateOf("") }
    var dateText by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var note by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }

    if (goal == null) {
        MoneyLensBackground {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Không tìm thấy mục tiêu.")
            }
        }
        return
    }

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
                        Text("Mục tiêu: ${goal.name}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { char -> char.isDigit() } },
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
                    label = { Text("Ghi chú (vd: Thưởng quý, Tiền mừng...)") },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    maxLines = 2
                )
            }

            item {
                Button(
                    onClick = {
                        val amount = amountText.toLongOrNull() ?: 0L
                        if (amount <= 0) {
                            notice = "Vui lòng nhập số tiền đóng góp lớn hơn 0đ."
                            return@Button
                        }
                        try {
                            LocalDate.parse(dateText)
                        } catch (_: Exception) {
                            notice = "Ngày đóng góp chưa hợp lệ (định dạng YYYY-MM-DD)."
                            return@Button
                        }

                        submitting = true
                        scope.launch {
                            val contribution = GoalContribution(
                                id = UUID.randomUUID().toString(),
                                goalId = goal.id,
                                amount = amount,
                                date = dateText,
                                note = note.trim()
                            )
                            val err = finance.addGoalContribution(contribution)
                            submitting = false
                            if (err == null) {
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    onDepositSuccess()
                                }
                            } else {
                                notice = err
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp).padding(top = 10.dp),
                    shape = RoundedCornerShape(14.dp),
                    enabled = !submitting
                ) {
                    Text(if (submitting) "Đang lưu..." else "Xác nhận nạp tiền", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
    notice?.let { MoneyLensNotice(it) { notice = null } }
}
