package com.moneylens.app.ui.screens.finance.remote

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.BudgetMutationAction
import com.moneylens.app.data.MAX_MONTHLY_BUDGET_NOTE_LENGTH
import com.moneylens.app.data.MAX_MONTHLY_BUDGET_VND
import com.moneylens.app.data.MonthlyBudgetResult
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import com.moneylens.app.data.RemoteBudgetScope
import com.moneylens.app.data.RemoteCategoryBudgetSummary
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteMonthlyBudget
import com.moneylens.app.data.RemoteMonthlyBudgetSummary
import com.moneylens.app.data.RemoteOverallBudgetSummary
import com.moneylens.app.data.money
import com.moneylens.app.ui.components.FigmaAsset
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.FinancePicker
import com.moneylens.app.ui.theme.MoneyLensError
import com.moneylens.app.ui.theme.MoneyLensPurple
import com.moneylens.app.ui.theme.MoneyLensSuccess
import java.math.BigDecimal
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun RemoteMonthlyBudgetsContent(
    viewModel: RemoteMonthlyBudgetsViewModel,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedMonth by viewModel.selectedMonth.collectAsState()
    val uiState by viewModel.uiState.collectAsState()
    val categoriesState by viewModel.categoriesState.collectAsState()
    val detailState by viewModel.detailState.collectAsState()
    val editorDraft by viewModel.editorDraft.collectAsState()
    val mutationPhase by viewModel.mutationPhase.collectAsState()

    val isSubmitting = mutationPhase is RemoteBudgetMutationPhase.Submitting
    val loadedState = uiState as? RemoteMonthlyBudgetsUiState.Loaded
    val categoryVisuals = remember(categoriesState) { viewModel.categoryVisualMap() }
    val eligibleCategories = remember(categoriesState, uiState, selectedMonth) {
        viewModel.eligibleExpenseCategoriesForCreate(selectedMonth)
    }

    Column(modifier = modifier.fillMaxSize()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    Icons.Default.Cloud,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "Ngân sách máy chủ · Không ghi đè dữ liệu trên thiết bị",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.Medium
                )
            }
        }

        RemoteBudgetMonthSelector(
            selectedMonth = selectedMonth,
            userEmail = loadedState?.userEmail,
            isLoading = uiState is RemoteMonthlyBudgetsUiState.Loading || isSubmitting,
            onPreviousMonth = { viewModel.previousMonth() },
            onNextMonth = { viewModel.nextMonth() },
            onRefresh = { viewModel.refresh() }
        )

        Spacer(Modifier.height(8.dp))

        RemoteBudgetMutationBanner(
            mutationPhase = mutationPhase,
            onDismiss = { viewModel.clearMutationFeedback() }
        )

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (val state = uiState) {
                RemoteMonthlyBudgetsUiState.Idle,
                RemoteMonthlyBudgetsUiState.AuthenticationRequired -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Lock,
                        iconTint = MoneyLensPurple,
                        title = "Yêu cầu đăng nhập",
                        message = "Đăng nhập tài khoản để xem ngân sách tháng, tổng hợp chi tiêu chính xác từ máy chủ và quản lý hạn mức.",
                        buttonLabel = "Đăng nhập ngay",
                        onAction = onLogin
                    )
                }

                RemoteMonthlyBudgetsUiState.SessionChanged -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Phiên đăng nhập đã thay đổi",
                        message = "Dữ liệu ngân sách máy chủ của phiên trước đã được xóa để bảo vệ an toàn tài khoản.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.checkSessionAndLoad(forceRefresh = true) }
                    )
                }

                is RemoteMonthlyBudgetsUiState.Loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = MoneyLensPurple)
                            Text(
                                "Đang tải ngân sách tháng ${state.month.monthValue}/${state.month.year} từ máy chủ...",
                                fontSize = 13.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                RemoteMonthlyBudgetsUiState.Forbidden -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Truy cập bị từ chối",
                        message = "Tài khoản hiện tại không có quyền xem ngân sách máy chủ.",
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteMonthlyBudgetsUiState.NotFound -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Không tìm thấy dữ liệu",
                        message = "Máy chủ không tìm thấy tài nguyên ngân sách được yêu cầu.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteMonthlyBudgetsUiState.ValidationError -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MoneyLensError,
                        title = "Tháng không hợp lệ",
                        message = state.message,
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteMonthlyBudgetsUiState.RateLimited -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Thao tác quá nhanh (429)",
                        message = state.message,
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteMonthlyBudgetsUiState.NetworkError -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.WifiOff,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Lỗi kết nối mạng",
                        message = "Không thể kết nối tới máy chủ MoneyLens. Dữ liệu trên thiết bị vẫn an toàn.",
                        buttonLabel = "Thử lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteMonthlyBudgetsUiState.ServerError -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Lỗi máy chủ (${state.statusCode})",
                        message = "Máy chủ đang gặp sự cố tạm thời. Dữ liệu trên thiết bị vẫn an toàn.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                RemoteMonthlyBudgetsUiState.InvalidResponse -> {
                    RemoteBudgetCenterCard(
                        icon = Icons.Default.Warning,
                        iconTint = MaterialTheme.colorScheme.error,
                        title = "Phản hồi không hợp lệ",
                        message = "Dữ liệu ngân sách từ máy chủ không đúng định dạng hoặc không nhất quán.",
                        buttonLabel = "Tải lại",
                        onAction = { viewModel.retry() }
                    )
                }

                is RemoteMonthlyBudgetsUiState.Loaded -> {
                    RemoteMonthlyBudgetsLoadedList(
                        state = state,
                        categoriesState = categoriesState,
                        eligibleCategories = eligibleCategories,
                        categoryVisuals = categoryVisuals,
                        isSubmitting = isSubmitting,
                        onRetry = { viewModel.refresh() },
                        onSetupOverall = { viewModel.openCreateOverallEditor() },
                        onAddCategoryBudget = { viewModel.openCreateCategoryEditor() },
                        onOpenDetail = { viewModel.loadBudgetDetail(it) },
                        onEditOverallSummary = { viewModel.openEditOverall(it) },
                        onEditBudget = { viewModel.openEditEditor(it) },
                        onEditCategorySummary = { viewModel.openEditCategory(it) },
                        onDeleteBudget = { budgetId, scopeLabel, categoryId, limit ->
                            viewModel.requestDeleteConfirmation(
                                budgetId = budgetId,
                                scopeLabel = scopeLabel,
                                month = state.month,
                                categoryId = categoryId,
                                limitAmount = limit
                            )
                        }
                    )
                }
            }
        }
    }

    val currentDraft = editorDraft
    if (currentDraft != null) {
        RemoteBudgetEditorSheet(
            draft = currentDraft,
            eligibleCategories = eligibleCategories,
            categoriesState = categoriesState,
            mutationPhase = mutationPhase,
            onSelectCategory = { viewModel.selectEditorCategory(it) },
            onLimitChange = { viewModel.updateEditorLimitInput(it) },
            onNoteChange = { viewModel.updateEditorNoteInput(it) },
            onRequestSave = { viewModel.requestSaveConfirmation() },
            onDismiss = { viewModel.closeEditor() }
        )
    }

    when (val phase = mutationPhase) {
        is RemoteBudgetMutationPhase.ConfirmationPending -> {
            RemoteBudgetConfirmationDialog(
                pending = phase,
                onConfirm = { viewModel.confirmPendingMutation() },
                onDismiss = { viewModel.dismissConfirmation() }
            )
        }

        is RemoteBudgetMutationPhase.UncertainCreate -> {
            AlertDialog(
                onDismissRequest = {},
                icon = {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                },
                title = { Text("Chưa rõ kết quả tạo ngân sách") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(phase.message, fontSize = 13.sp)
                        Text(
                            "Vì yêu cầu tạo ngân sách không có khóa idempotency, ứng dụng không tự động gửi lại để tránh tạo trùng hoặc sai lệch. Hãy kiểm tra trạng thái thực tế trên máy chủ.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { viewModel.reconcileUncertainCreate() }) {
                        Text("Kiểm tra trên máy chủ")
                    }
                },
                dismissButton = {
                    MoneyLensTextButton(onClick = { viewModel.clearMutationFeedback() }) {
                        Text("Đóng")
                    }
                }
            )
        }

        is RemoteBudgetMutationPhase.ReconciledCreateFound -> {
            AlertDialog(
                onDismissRequest = { viewModel.clearMutationFeedback() },
                icon = {
                    Icon(
                        if (phase.matchesSubmittedValues) Icons.Default.CheckCircle else Icons.Default.Info,
                        contentDescription = null,
                        tint = if (phase.matchesSubmittedValues) MoneyLensSuccess else MoneyLensPurple
                    )
                },
                title = { Text("Kết quả đối chiếu máy chủ") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(phase.message, fontSize = 13.sp)
                        Text("ID máy chủ: #${phase.budget.budgetId}", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Text("Tháng: ${phase.budget.month}", fontSize = 12.sp)
                        Text(
                            "Phạm vi: ${phase.budget.categoryName ?: "Ngân sách tổng"}",
                            fontSize = 12.sp
                        )
                        Text("Hạn mức: ${money(phase.budget.limitAmount)}", fontSize = 12.sp)
                        phase.budget.note?.let { Text("Ghi chú: $it", fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    Button(onClick = { viewModel.clearMutationFeedback() }) {
                        Text("Đã hiểu")
                    }
                }
            )
        }

        is RemoteBudgetMutationPhase.ReconciledCreateNotFound -> {
            AlertDialog(
                onDismissRequest = { viewModel.clearMutationFeedback() },
                icon = {
                    Icon(Icons.Default.Info, contentDescription = null, tint = MoneyLensPurple)
                },
                title = { Text("Chưa thấy ngân sách trên máy chủ") },
                text = {
                    Text(phase.message, fontSize = 13.sp)
                },
                confirmButton = {
                    Button(onClick = { viewModel.refresh() }) {
                        Text("Tải lại")
                    }
                },
                dismissButton = {
                    MoneyLensTextButton(onClick = { viewModel.clearMutationFeedback() }) {
                        Text("Đóng")
                    }
                }
            )
        }

        is RemoteBudgetMutationPhase.UncertainModifyOrDelete -> {
            val actionLabel = if (phase.action == BudgetMutationAction.DELETE) "xóa" else "cập nhật"
            AlertDialog(
                onDismissRequest = {},
                icon = {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                },
                title = { Text("Chưa rõ kết quả $actionLabel") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(phase.message, fontSize = 13.sp)
                        Text(
                            "Ứng dụng không tự động gửi lại yêu cầu. Hãy tải lại trạng thái mới nhất từ máy chủ trước khi quyết định thao tác tiếp.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { viewModel.refreshAfterUncertainMutation() }) {
                        Text("Tải lại trạng thái máy chủ")
                    }
                },
                dismissButton = {
                    MoneyLensTextButton(onClick = { viewModel.clearMutationFeedback() }) {
                        Text("Đóng")
                    }
                }
            )
        }

        else -> Unit
    }

    if (detailState !is RemoteBudgetDetailUiState.Idle) {
        RemoteBudgetDetailDialog(
            detailState = detailState,
            isSubmitting = isSubmitting,
            onLogin = onLogin,
            onEdit = { budget ->
                viewModel.dismissBudgetDetail()
                viewModel.openEditEditor(budget)
            },
            onDelete = { budget ->
                viewModel.dismissBudgetDetail()
                val scopeLabel = if (budget.scope == RemoteBudgetScope.OVERALL) {
                    "Ngân sách tổng tháng ${budget.month}"
                } else {
                    "Danh mục \"${budget.categoryName ?: "#${budget.categoryId}"}\" (${budget.month})"
                }
                viewModel.requestDeleteConfirmation(
                    budgetId = budget.budgetId,
                    scopeLabel = scopeLabel,
                    month = YearMonth.parse(budget.month),
                    categoryId = budget.categoryId,
                    limitAmount = budget.limitAmount
                )
            },
            onDismiss = { viewModel.dismissBudgetDetail() }
        )
    }
}

@Composable
private fun RemoteBudgetMonthSelector(
    selectedMonth: YearMonth,
    userEmail: String?,
    isLoading: Boolean,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onRefresh: () -> Unit
) {
    MoneyLensCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            MoneyLensTextButton(
                onClick = onPreviousMonth,
                enabled = !isLoading,
                modifier = Modifier.semantics { contentDescription = "Ngân sách máy chủ tháng trước" }
            ) {
                Text("‹", fontSize = 24.sp)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "Tháng ${selectedMonth.monthValue}, ${selectedMonth.year}",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
                userEmail?.takeIf { it.isNotBlank() }?.let { email ->
                    Text(
                        text = email,
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            MoneyLensTextButton(
                onClick = onNextMonth,
                enabled = !isLoading,
                modifier = Modifier.semantics { contentDescription = "Ngân sách máy chủ tháng sau" }
            ) {
                Text("›", fontSize = 24.sp)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onRefresh, enabled = !isLoading) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Làm mới", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RemoteBudgetMutationBanner(
    mutationPhase: RemoteBudgetMutationPhase,
    onDismiss: () -> Unit
) {
    when (mutationPhase) {
        is RemoteBudgetMutationPhase.Submitting -> {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                color = MoneyLensPurple
            )
        }
        is RemoteBudgetMutationPhase.Success -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MoneyLensSuccess.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MoneyLensSuccess,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        is RemoteBudgetMutationPhase.Rejected -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        is RemoteBudgetMutationPhase.SessionChanged -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = mutationPhase.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onDismiss) {
                        Text("Đóng", fontSize = 11.sp)
                    }
                }
            }
        }
        else -> Unit
    }
}

@Composable
private fun RemoteMonthlyBudgetsLoadedList(
    state: RemoteMonthlyBudgetsUiState.Loaded,
    categoriesState: RemoteBudgetCategoriesUiState,
    eligibleCategories: List<RemoteFinanceCategory>,
    categoryVisuals: Map<Long, RemoteFinanceCategory>,
    isSubmitting: Boolean,
    onRetry: () -> Unit,
    onSetupOverall: () -> Unit,
    onAddCategoryBudget: () -> Unit,
    onOpenDetail: (Long) -> Unit,
    onEditOverallSummary: (RemoteOverallBudgetSummary) -> Unit,
    onEditBudget: (RemoteMonthlyBudget) -> Unit,
    onEditCategorySummary: (RemoteCategoryBudgetSummary) -> Unit,
    onDeleteBudget: (budgetId: Long, scopeLabel: String, categoryId: Long?, limitAmount: Long) -> Unit
) {
    val summary = state.summary
    val overallFromList = remember(state.budgets) {
        state.budgets.firstOrNull { it.scope == RemoteBudgetScope.OVERALL }
    }
    val categoryBudgetsFromList = remember(state.budgets) {
        state.budgets.filter { it.scope == RemoteBudgetScope.CATEGORY }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        if (summary == null) {
            item {
                RemoteSummaryUnavailableBanner(
                    month = state.month,
                    reason = state.summaryUnavailableReason,
                    onRetry = onRetry
                )
            }
            item {
                if (overallFromList == null) {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text(
                            "Ngân sách tổng tháng ${state.month.monthValue}/${state.month.year}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Chưa thiết lập ngân sách tổng trên máy chủ.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(6.dp))
                        OutlinedButton(onClick = onSetupOverall, enabled = !isSubmitting) {
                            Text("Thiết lập ngân sách tháng")
                        }
                    }
                } else {
                    RemoteConfiguredBudgetFallbackCard(
                        budget = overallFromList,
                        visual = null,
                        isSubmitting = isSubmitting,
                        onDetail = { onOpenDetail(overallFromList.budgetId) },
                        onEdit = { onEditBudget(overallFromList) },
                        onDelete = {
                            onDeleteBudget(
                                overallFromList.budgetId,
                                "Ngân sách tổng tháng ${overallFromList.month}",
                                null,
                                overallFromList.limitAmount
                            )
                        }
                    )
                }
            }
            item {
                Text(
                    "Ngân sách theo danh mục (${categoryBudgetsFromList.size})",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Phạm vi riêng theo từng danh mục chi tiêu, không cộng dồn vào ngân sách tổng.",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (categoryBudgetsFromList.isEmpty()) {
                item {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text("Chưa có ngân sách danh mục nào cho tháng này.", fontSize = 13.sp)
                    }
                }
            } else {
                items(categoryBudgetsFromList, key = { it.budgetId }) { budget ->
                    RemoteConfiguredBudgetFallbackCard(
                        budget = budget,
                        visual = budget.categoryId?.let { categoryVisuals[it] },
                        isSubmitting = isSubmitting,
                        onDetail = { onOpenDetail(budget.budgetId) },
                        onEdit = { onEditBudget(budget) },
                        onDelete = {
                            onDeleteBudget(
                                budget.budgetId,
                                "Danh mục \"${budget.categoryName ?: "#${budget.categoryId}"}\" (${budget.month})",
                                budget.categoryId,
                                budget.limitAmount
                            )
                        }
                    )
                }
            }
        } else {
            item {
                RemoteOverallBudgetCard(
                    month = state.month,
                    summary = summary,
                    isSubmitting = isSubmitting,
                    onSetupOverall = onSetupOverall,
                    onOpenDetail = { summary.overallBudget?.let { onOpenDetail(it.budgetId) } },
                    onEditOverall = { summary.overallBudget?.let(onEditOverallSummary) },
                    onDeleteOverall = { overall ->
                        onDeleteBudget(
                            overall.budgetId,
                            "Ngân sách tổng tháng ${overall.month}",
                            null,
                            overall.limitAmount
                        )
                    }
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Ngân sách theo danh mục (${summary.categoryBudgets.size})",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mỗi danh mục là phạm vi độc lập, không cộng tổng hạn mức danh mục thành ngân sách tổng.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (summary.categoryBudgets.isEmpty()) {
                item {
                    MoneyLensCard(Modifier.fillMaxWidth()) {
                        Text(
                            text = if (state.isEmptyMonth) {
                                "Tháng ${state.month.monthValue}/${state.month.year} chưa có ngân sách trên máy chủ"
                            } else {
                                "Chưa có ngân sách theo danh mục"
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Bạn có thể thêm hạn mức cho từng danh mục chi tiêu máy chủ để theo dõi chi tiết.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(summary.categoryBudgets, key = { it.budgetId }) { catBudget ->
                    RemoteCategoryBudgetCard(
                        item = catBudget,
                        visual = categoryVisuals[catBudget.categoryId],
                        isSubmitting = isSubmitting,
                        onOpenDetail = { onOpenDetail(catBudget.budgetId) },
                        onEdit = { onEditCategorySummary(catBudget) },
                        onDelete = {
                            onDeleteBudget(
                                catBudget.budgetId,
                                "Danh mục \"${catBudget.categoryName}\" (${catBudget.month})",
                                catBudget.categoryId,
                                catBudget.limitAmount
                            )
                        }
                    )
                }
            }
        }

        item {
            RemoteAddCategoryBudgetFooter(
                categoriesState = categoriesState,
                eligibleCount = eligibleCategories.size,
                isSubmitting = isSubmitting,
                onAddCategoryBudget = onAddCategoryBudget,
                onRetryCategories = onRetry
            )
        }
    }
}

@Composable
private fun RemoteSummaryUnavailableBanner(
    month: YearMonth,
    reason: MonthlyBudgetResult<Nothing>?,
    onRetry: () -> Unit
) {
    MoneyLensCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "Chưa tải được tổng hợp chi tiêu tháng ${month.monthValue}/${month.year}",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onRetry) {
                Text("Thử lại", fontSize = 12.sp)
            }
        }
        val reasonText = when (reason) {
            MonthlyBudgetResult.NetworkError -> "Lỗi kết nối mạng khi tải dữ liệu tổng hợp từ máy chủ."
            is MonthlyBudgetResult.ServerError -> "Máy chủ trả về lỗi (${reason.statusCode}) khi tính tổng hợp chi tiêu."
            MonthlyBudgetResult.InvalidResponse -> "Tổng hợp chi tiêu từ máy chủ không nhất quán với danh sách ngân sách."
            is MonthlyBudgetResult.RateLimited -> reason.message ?: "Vượt giới hạn tần suất yêu cầu."
            else -> "Tổng hợp chi tiêu từ máy chủ hiện chưa khả dụng."
        }
        Text(reasonText, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Ứng dụng không hiển thị 0đ thay thế và không tự cộng từ giao dịch cục bộ.",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

@Composable
private fun RemoteOverallBudgetCard(
    month: YearMonth,
    summary: RemoteMonthlyBudgetSummary,
    isSubmitting: Boolean,
    onSetupOverall: () -> Unit,
    onOpenDetail: () -> Unit,
    onEditOverall: () -> Unit,
    onDeleteOverall: (RemoteOverallBudgetSummary) -> Unit
) {
    val overall = summary.overallBudget
    MoneyLensCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Ngân sách tổng tháng ${month.monthValue}/${month.year}",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Kỳ: ${summary.periodStart} đến trước ${summary.periodEndExclusive} · ${summary.expenseTransactionCount} giao dịch chi",
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (overall != null) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = MoneyLensPurple.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "Phạm vi tổng",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MoneyLensPurple,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        if (summary.overallSpendingStatus == RemoteBudgetCalculationStatus.AVAILABLE &&
            summary.totalExpense != null
        ) {
            Text(
                text = money(summary.totalExpense),
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold
            )
            summary.uncategorizedExpense?.takeIf { it > 0L }?.let { uncat ->
                Text(
                    text = "Trong đó chi chưa phân loại: ${money(uncat)}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            Text(
                text = "Chi tiêu tháng: Không khả dụng",
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.error
            )
            Text(
                text = unavailableStatusDescription(
                    status = summary.overallSpendingStatus,
                    serverMessage = summary.overallSpendingMessage
                ),
                fontSize = 11.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.error
            )
        }

        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

        if (overall == null) {
            Text(
                text = "Chưa thiết lập ngân sách tổng cho tháng ${month.monthValue}/${month.year}",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onSetupOverall,
                enabled = !isSubmitting,
                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Thiết lập ngân sách tháng")
            }
        } else {
            Text(
                text = "Hạn mức tổng: ${money(overall.limitAmount)}",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )

            if (overall.calculationStatus == RemoteBudgetCalculationStatus.AVAILABLE &&
                overall.spentAmount != null
            ) {
                val progress = ((overall.usagePercent ?: 0L).coerceIn(0L, 100L) / 100f)
                val statusText = when {
                    overall.overspent && overall.overspentAmount != null ->
                        "Vượt hạn mức: ${money(overall.overspentAmount)}"
                    overall.remainingAmount != null ->
                        "Còn lại: ${money(overall.remainingAmount)}"
                    else -> "Hạn mức ${money(overall.limitAmount)}"
                }
                val percentLabel = buildUsagePercentText(overall.usagePercent, overall.exactUsagePercent)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = statusText,
                        fontSize = 12.sp,
                        fontWeight = if (overall.overspent) FontWeight.Bold else FontWeight.Normal,
                        color = if (overall.overspent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = percentLabel,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            overall.overspent -> MaterialTheme.colorScheme.error
                            overall.nearLimit -> Color(0xFFB45309)
                            else -> MoneyLensPurple
                        }
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .height(8.dp),
                    color = when {
                        overall.overspent -> MaterialTheme.colorScheme.error
                        overall.nearLimit -> Color(0xFFD97706)
                        else -> MoneyLensPurple
                    },
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    drawStopIndicator = {}
                )
                if (overall.overspent) {
                    BudgetWarningBadge(
                        text = "Cảnh báo: Đã vượt ngân sách tổng tháng này!",
                        isError = true
                    )
                } else if (overall.nearLimit) {
                    BudgetWarningBadge(
                        text = "Cảnh báo: Đã sử dụng ${overall.usagePercent}% ngân sách tổng (≥ 80%).",
                        isError = false
                    )
                }
            } else {
                Text(
                    text = "Số tiền còn lại & tỷ lệ: Không khả dụng",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = unavailableStatusDescription(
                        status = overall.calculationStatus,
                        serverMessage = overall.calculationMessage
                    ),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error
                )
                LinearProgressIndicator(
                    progress = { 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .height(8.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    drawStopIndicator = {}
                )
            }

            overall.note?.takeIf { it.isNotBlank() }?.let { note ->
                Text(
                    text = "Ghi chú: $note",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onOpenDetail,
                    enabled = !isSubmitting,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Info, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Chi tiết", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = onEditOverall,
                    enabled = !isSubmitting,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Sửa", fontSize = 11.sp)
                }
                OutlinedButton(
                    onClick = { onDeleteOverall(overall) },
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Xóa", fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun RemoteCategoryBudgetCard(
    item: RemoteCategoryBudgetSummary,
    visual: RemoteFinanceCategory?,
    isSubmitting: Boolean,
    onOpenDetail: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val backgroundColor = parseRemoteCategoryColor(visual?.colorHex, item.categoryId)
    val assetFile = remoteCategoryAssetName(visual?.iconKey)

    Surface(
        onClick = onOpenDetail,
        enabled = !isSubmitting,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier.size(44.dp),
                    shape = RoundedCornerShape(13.dp),
                    color = backgroundColor
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FigmaAsset(assetFile, Modifier.size(22.dp))
                    }
                }

                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = item.categoryName,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.calculationStatus == RemoteBudgetCalculationStatus.AVAILABLE &&
                            item.usagePercent != null
                        ) {
                            Text(
                                text = "${item.usagePercent}%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = when {
                                    item.overspent -> MaterialTheme.colorScheme.error
                                    item.nearLimit -> Color(0xFFB45309)
                                    else -> MaterialTheme.colorScheme.onSurface
                                }
                            )
                        } else {
                            Text(
                                text = "Không khả dụng",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SmallScopeChip(
                            label = if (item.categorySystem) "Hệ thống" else "Cá nhân",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        if (item.categoryArchived) {
                            SmallScopeChip(
                                label = "Đã lưu trữ",
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = "${item.expenseTransactionCount} giao dịch",
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (item.calculationStatus == RemoteBudgetCalculationStatus.AVAILABLE &&
                item.spentAmount != null
            ) {
                Text(
                    text = "Đã chi ${money(item.spentAmount)} / ${money(item.limitAmount)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val detailLine = when {
                    item.overspent && item.overspentAmount != null ->
                        "Vượt ${money(item.overspentAmount)} · Chính xác ${buildExactPercentOnly(item.exactUsagePercent)}"
                    item.remainingAmount != null ->
                        "Còn ${money(item.remainingAmount)} · Chính xác ${buildExactPercentOnly(item.exactUsagePercent)}"
                    else -> "Hạn mức ${money(item.limitAmount)}"
                }
                Text(
                    text = detailLine,
                    fontSize = 11.sp,
                    color = if (item.overspent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                )
                LinearProgressIndicator(
                    progress = { ((item.usagePercent ?: 0L).coerceIn(0L, 100L) / 100f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp),
                    color = when {
                        item.overspent -> MaterialTheme.colorScheme.error
                        item.nearLimit -> Color(0xFFD97706)
                        else -> MoneyLensPurple
                    },
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    drawStopIndicator = {}
                )
                if (item.overspent) {
                    BudgetWarningBadge("Vượt hạn mức danh mục!", isError = true)
                } else if (item.nearLimit) {
                    BudgetWarningBadge("Gần chạm hạn mức (${item.usagePercent}%).", isError = false)
                }
            } else {
                Text(
                    text = "Hạn mức: ${money(item.limitAmount)} · Chi tiêu: Không khả dụng",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error
                )
                Text(
                    text = unavailableStatusDescription(
                        status = item.calculationStatus,
                        serverMessage = item.calculationMessage
                    ),
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error
                )
                LinearProgressIndicator(
                    progress = { 0f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant,
                    drawStopIndicator = {}
                )
            }

            item.note?.takeIf { it.isNotBlank() }?.let { note ->
                Text(
                    text = "Ghi chú: $note",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onEdit, enabled = !isSubmitting) {
                    Text("Sửa", fontSize = 12.sp)
                }
                TextButton(
                    onClick = onDelete,
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Xóa", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun RemoteConfiguredBudgetFallbackCard(
    budget: RemoteMonthlyBudget,
    visual: RemoteFinanceCategory?,
    isSubmitting: Boolean,
    onDetail: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val backgroundColor = if (budget.categoryId != null) {
        parseRemoteCategoryColor(visual?.colorHex, budget.categoryId)
    } else {
        MoneyLensPurple.copy(alpha = 0.14f)
    }
    val assetFile = remoteCategoryAssetName(visual?.iconKey)

    Surface(
        onClick = onDetail,
        enabled = !isSubmitting,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier.size(42.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = backgroundColor
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        FigmaAsset(assetFile, Modifier.size(20.dp))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (budget.scope == RemoteBudgetScope.OVERALL) {
                            "Ngân sách tổng tháng ${budget.month}"
                        } else {
                            budget.categoryName ?: "Danh mục #${budget.categoryId}"
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Hạn mức: ${money(budget.limitAmount)} · Tổng hợp chi tiêu chưa khả dụng",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            budget.note?.takeIf { it.isNotBlank() }?.let { note ->
                Text("Ghi chú: $note", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onEdit, enabled = !isSubmitting) {
                    Text("Sửa", fontSize = 12.sp)
                }
                TextButton(
                    onClick = onDelete,
                    enabled = !isSubmitting,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Xóa", fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun RemoteAddCategoryBudgetFooter(
    categoriesState: RemoteBudgetCategoriesUiState,
    eligibleCount: Int,
    isSubmitting: Boolean,
    onAddCategoryBudget: () -> Unit,
    onRetryCategories: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        when (categoriesState) {
            RemoteBudgetCategoriesUiState.Idle,
            RemoteBudgetCategoriesUiState.Loading -> {
                Button(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Đang tải danh mục máy chủ...")
                }
            }
            is RemoteBudgetCategoriesUiState.Failed -> {
                MoneyLensCard(Modifier.fillMaxWidth()) {
                    Text(
                        categoriesState.message,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                    TextButton(onClick = onRetryCategories) {
                        Text("Tải lại danh mục máy chủ")
                    }
                }
            }
            is RemoteBudgetCategoriesUiState.Loaded -> {
                Button(
                    onClick = onAddCategoryBudget,
                    enabled = !isSubmitting && eligibleCount > 0,
                    colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("+ Thêm ngân sách danh mục")
                }
                if (eligibleCount == 0) {
                    Text(
                        text = "Không còn danh mục chi tiêu máy chủ đang hoạt động nào chưa có ngân sách trong tháng này. Danh mục thu nhập hoặc đã lưu trữ không hỗ trợ tạo ngân sách mới.",
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Text(
            text = "Dữ liệu ngân sách máy chủ được tính độc lập trên máy chủ MoneyLens theo đơn vị VND nguyên và không tự đồng bộ từ dữ liệu cục bộ trên thiết bị.",
            fontSize = 10.sp,
            lineHeight = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RemoteBudgetEditorSheet(
    draft: RemoteBudgetDraft,
    eligibleCategories: List<RemoteFinanceCategory>,
    categoriesState: RemoteBudgetCategoriesUiState,
    mutationPhase: RemoteBudgetMutationPhase,
    onSelectCategory: (Long) -> Unit,
    onLimitChange: (String) -> Unit,
    onNoteChange: (String) -> Unit,
    onRequestSave: () -> Unit,
    onDismiss: () -> Unit
) {
    val isSubmitting = mutationPhase is RemoteBudgetMutationPhase.Submitting
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isSubmitting || it != SheetValue.Hidden }
    )
    val parsedLimitPreview = remember(draft.limitInput) {
        val raw = draft.limitInput.trim()
        if (raw.isEmpty() || raw.any { !it.isDigit() }) {
            null
        } else {
            runCatching { BigDecimal(raw) }.getOrNull()
                ?.takeIf { it >= BigDecimal.ONE && it <= BigDecimal.valueOf(MAX_MONTHLY_BUDGET_VND) }
                ?.longValueExact()
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!isSubmitting) onDismiss() },
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = when (draft.mode) {
                            BudgetEditorMode.CREATE_OVERALL -> "Thiết lập ngân sách tổng"
                            BudgetEditorMode.CREATE_CATEGORY -> "Thêm ngân sách danh mục"
                            BudgetEditorMode.EDIT -> "Chỉnh sửa ngân sách"
                        },
                        fontSize = 21.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Tháng ${draft.month.monthValue}, ${draft.month.year} (${draft.month})",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FigmaAsset("moneylens_buddy_white.png", Modifier.size(56.dp))
            }

            when (draft.mode) {
                BudgetEditorMode.CREATE_OVERALL -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MoneyLensPurple.copy(alpha = 0.1f)
                    ) {
                        Text(
                            text = "Phạm vi: Ngân sách tổng toàn tháng (categoryId = null).",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MoneyLensPurple,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                BudgetEditorMode.CREATE_CATEGORY -> {
                    if (eligibleCategories.isNotEmpty()) {
                        val selectedCatId = draft.categoryId ?: eligibleCategories.first().categoryId
                        FinancePicker(
                            label = "Danh mục chi tiêu máy chủ",
                            value = selectedCatId,
                            options = eligibleCategories.map { it.categoryId },
                            text = { id ->
                                val found = eligibleCategories.firstOrNull { it.categoryId == id }
                                if (found == null) {
                                    "Chọn danh mục"
                                } else {
                                    "${found.name} (${if (found.systemCategory) "Hệ thống" else "Cá nhân"})"
                                }
                            },
                            onSelect = onSelectCategory
                        )
                    } else if (categoriesState is RemoteBudgetCategoriesUiState.Loading) {
                        Text("Đang tải danh mục chi tiêu máy chủ...", fontSize = 12.sp)
                    } else {
                        Text(
                            "Không có danh mục chi tiêu đang hoạt động khả dụng để tạo mới.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                BudgetEditorMode.EDIT -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Column(Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(
                                text = "Phạm vi: ${draft.categoryName ?: "Ngân sách tổng"} · Tháng ${draft.month}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = if (draft.categoryArchived) {
                                    "Danh mục này đã lưu trữ: bạn vẫn có thể chỉnh sửa hạn mức hoặc ghi chú, không thể đổi phạm vi hay tháng."
                                } else {
                                    "Khi chỉnh sửa chỉ cập nhật hạn mức và ghi chú, giữ nguyên tháng và phạm vi."
                                },
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = draft.limitInput,
                onValueChange = { raw ->
                    if (raw.length <= 15 && raw.all(Char::isDigit)) {
                        onLimitChange(raw)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isSubmitting,
                label = { Text("Hạn mức ngân sách (VND nguyên)") },
                supportingText = {
                    Text(
                        parsedLimitPreview?.let { "Xem trước: ${money(it)}" }
                            ?: "Nhập số nguyên từ 1 đến 999.999.999.999.999 VND",
                        fontSize = 11.sp
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(13.dp)
            )

            OutlinedTextField(
                value = draft.noteInput,
                onValueChange = { raw ->
                    if (raw.length <= MAX_MONTHLY_BUDGET_NOTE_LENGTH) {
                        onNoteChange(raw)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isSubmitting,
                label = { Text("Ghi chú (tùy chọn)") },
                supportingText = {
                    Text("${draft.noteInput.length}/$MAX_MONTHLY_BUDGET_NOTE_LENGTH ký tự", fontSize = 11.sp)
                },
                shape = RoundedCornerShape(13.dp)
            )

            when (mutationPhase) {
                is RemoteBudgetMutationPhase.ValidationError -> {
                    Text(mutationPhase.message, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
                is RemoteBudgetMutationPhase.Rejected -> {
                    Text(mutationPhase.message, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                }
                else -> Unit
            }

            Button(
                onClick = onRequestSave,
                enabled = !isSubmitting &&
                    (draft.mode != BudgetEditorMode.CREATE_CATEGORY || eligibleCategories.isNotEmpty()),
                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(
                    text = when {
                        isSubmitting -> "Đang gửi lên máy chủ..."
                        draft.mode == BudgetEditorMode.EDIT -> "Xem lại & cập nhật"
                        else -> "Xem lại & tạo ngân sách"
                    }
                )
            }

            MoneyLensTextButton(
                onClick = onDismiss,
                enabled = !isSubmitting,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Hủy")
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun RemoteBudgetConfirmationDialog(
    pending: RemoteBudgetMutationPhase.ConfirmationPending,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val title = when (pending.action) {
        BudgetMutationAction.CREATE -> "Xác nhận tạo ngân sách?"
        BudgetMutationAction.UPDATE -> "Xác nhận cập nhật ngân sách?"
        BudgetMutationAction.DELETE -> "Xác nhận xóa ngân sách?"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Tháng: ${pending.month}", fontSize = 13.sp)
                Text("Phạm vi: ${pending.scopeLabel}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                pending.limitAmount?.let {
                    Text("Hạn mức: ${money(it)}", fontSize = 13.sp)
                }
                pending.note?.let {
                    Text("Ghi chú: $it", fontSize = 13.sp)
                }
                if (pending.action == BudgetMutationAction.DELETE) {
                    Text(
                        "Ngân sách này sẽ bị xóa khỏi máy chủ. Các giao dịch chi tiêu của bạn vẫn được giữ nguyên.",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (pending.action == BudgetMutationAction.CREATE) {
                    Text(
                        "Máy chủ chỉ tạo mới nếu tháng và phạm vi này chưa tồn tại (không ghi đè ngân sách cũ).",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = if (pending.action == BudgetMutationAction.DELETE) {
                    ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                } else {
                    ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                }
            ) {
                Text(
                    when (pending.action) {
                        BudgetMutationAction.CREATE -> "Tạo ngân sách"
                        BudgetMutationAction.UPDATE -> "Lưu thay đổi"
                        BudgetMutationAction.DELETE -> "Xóa ngân sách"
                    }
                )
            }
        },
        dismissButton = {
            MoneyLensTextButton(onClick = onDismiss) {
                Text("Hủy")
            }
        }
    )
}

@Composable
private fun RemoteBudgetDetailDialog(
    detailState: RemoteBudgetDetailUiState,
    isSubmitting: Boolean,
    onLogin: () -> Unit,
    onEdit: (RemoteMonthlyBudget) -> Unit,
    onDelete: (RemoteMonthlyBudget) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chi tiết ngân sách máy chủ") },
        text = {
            when (detailState) {
                RemoteBudgetDetailUiState.Idle -> Unit
                is RemoteBudgetDetailUiState.Loading -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), color = MoneyLensPurple)
                        Text("Đang tải chi tiết #${detailState.budgetId}...", fontSize = 13.sp)
                    }
                }
                is RemoteBudgetDetailUiState.Loaded -> {
                    val b = detailState.budget
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("ID: #${b.budgetId}", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Tháng: ${b.month}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "Phạm vi: ${if (b.scope == RemoteBudgetScope.OVERALL) "Ngân sách tổng" else (b.categoryName ?: "Danh mục #${b.categoryId}")}",
                            fontSize = 13.sp
                        )
                        if (b.categoryArchived == true) {
                            Text(
                                "Trạng thái danh mục: Đã lưu trữ",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Text("Hạn mức: ${money(b.limitAmount)}", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Ghi chú: ${b.note ?: "Không có"}", fontSize = 12.sp)
                        b.createdAt?.let {
                            Text("Tạo lúc: ${formatBudgetTimestamp(it)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        b.updatedAt?.let {
                            Text("Cập nhật: ${formatBudgetTimestamp(it)}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                RemoteBudgetDetailUiState.AuthenticationRequired,
                RemoteBudgetDetailUiState.SessionChanged -> {
                    Text("Phiên đăng nhập không còn hợp lệ. Vui lòng đăng nhập lại.", fontSize = 13.sp)
                }
                RemoteBudgetDetailUiState.Forbidden -> {
                    Text("Bạn không có quyền xem ngân sách này.", fontSize = 13.sp)
                }
                RemoteBudgetDetailUiState.NotFound -> {
                    Text("Không tìm thấy ngân sách trên máy chủ.", fontSize = 13.sp)
                }
                RemoteBudgetDetailUiState.NetworkError -> {
                    Text("Lỗi mạng khi tải chi tiết ngân sách.", fontSize = 13.sp)
                }
                is RemoteBudgetDetailUiState.ServerError -> {
                    Text("Lỗi máy chủ (${detailState.statusCode}) khi tải chi tiết.", fontSize = 13.sp)
                }
                RemoteBudgetDetailUiState.InvalidResponse -> {
                    Text("Dữ liệu chi tiết ngân sách không hợp lệ.", fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            when (detailState) {
                is RemoteBudgetDetailUiState.Loaded -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = { onDelete(detailState.budget) },
                            enabled = !isSubmitting,
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Text("Xóa")
                        }
                        Button(
                            onClick = { onEdit(detailState.budget) },
                            enabled = !isSubmitting,
                            colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
                        ) {
                            Text("Sửa")
                        }
                    }
                }
                is RemoteBudgetDetailUiState.Loading -> Unit
                RemoteBudgetDetailUiState.AuthenticationRequired,
                RemoteBudgetDetailUiState.SessionChanged -> {
                    Button(onClick = {
                        onDismiss()
                        onLogin()
                    }) {
                        Text("Đăng nhập")
                    }
                }
                else -> {
                    MoneyLensTextButton(onClick = onDismiss) {
                        Text("Đóng")
                    }
                }
            }
        },
        dismissButton = {
            if (detailState is RemoteBudgetDetailUiState.Loaded || detailState is RemoteBudgetDetailUiState.Loading) {
                MoneyLensTextButton(onClick = onDismiss) {
                    Text("Đóng")
                }
            }
        }
    )
}

@Composable
private fun RemoteBudgetCenterCard(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    message: String,
    buttonLabel: String,
    onAction: () -> Unit
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        MoneyLensCard(Modifier.fillMaxWidth()) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(title, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text(message, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = MoneyLensPurple)
            ) {
                Text(buttonLabel)
            }
        }
    }
}

@Composable
private fun SmallScopeChip(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(shape = RoundedCornerShape(6.dp), color = containerColor) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun BudgetWarningBadge(text: String, isError: Boolean) {
    val container = if (isError) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        Color(0xFFFEF3C7)
    }
    val content = if (isError) {
        MaterialTheme.colorScheme.error
    } else {
        Color(0xFF92400E)
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = container,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(Icons.Default.Warning, contentDescription = null, tint = content, modifier = Modifier.size(15.dp))
            Text(text = text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = content)
        }
    }
}

internal fun unavailableStatusDescription(
    status: RemoteBudgetCalculationStatus,
    serverMessage: String?
): String {
    if (!serverMessage.isNullOrBlank()) return serverMessage
    return when (status) {
        RemoteBudgetCalculationStatus.UNAVAILABLE_FRACTIONAL_AMOUNT ->
            "Không thể tính chính xác vì có giao dịch chứa số tiền lẻ thập phân VND. Ứng dụng không tự làm tròn hay hiển thị 0đ."
        RemoteBudgetCalculationStatus.UNAVAILABLE_OVERFLOW ->
            "Tổng chi tiêu vượt giới hạn số nguyên VND an toàn. Không thể hiển thị số tiền hoặc phần trăm."
        RemoteBudgetCalculationStatus.AVAILABLE ->
            "Dữ liệu tính toán hiện chưa khả dụng."
    }
}

internal fun buildUsagePercentText(usagePercent: Long?, exactUsagePercent: BigDecimal?): String {
    val pct = usagePercent?.toString() ?: "—"
    val exact = exactUsagePercent?.stripTrailingZeros()?.toPlainString()
    return if (exact != null && exact != pct) "$pct% ($exact%)" else "$pct%"
}

internal fun buildExactPercentOnly(exactUsagePercent: BigDecimal?): String =
    exactUsagePercent?.stripTrailingZeros()?.toPlainString()?.let { "$it%" } ?: "—"

private val BUDGET_TIMESTAMP_FORMATTER =
    DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault())

private fun formatBudgetTimestamp(instant: Instant): String =
    BUDGET_TIMESTAMP_FORMATTER.format(instant)
