/** Trang tổng quan tài chính cá nhân và các lối tắt thao tác. */
package com.moneylens.app.ui.screens.home

import com.moneylens.app.buddy.ui.BuddyTourStep
import com.moneylens.app.buddy.ui.LocalBuddyTourStep

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.FinanceCategory
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.MonthlyBudget
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.money
import com.moneylens.app.data.remote.DataMode
import com.moneylens.app.data.remote.NetworkMonitor
import com.moneylens.app.data.remote.rememberIsOnline
import com.moneylens.app.data.smartsnap.SnapDraftResult
import com.moneylens.app.data.smartsnap.TransactionMediaEvents
import com.moneylens.app.data.smartsnap.TransactionMediaRecord
import com.moneylens.app.data.smartsnap.TransactionMediaRepository
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.rememberTabProjection
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesViewModel
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsViewModel
import com.moneylens.app.ui.screens.home.components.HomeThumbnailImage
import com.moneylens.app.ui.screens.home.components.HomeV2Header
import com.moneylens.app.ui.screens.home.components.HomeV2MonthlyOverviewCard
import com.moneylens.app.ui.screens.home.components.HomeV2QuickActionsSection
import com.moneylens.app.ui.screens.home.components.HomeV2RecentTransactionRow
import com.moneylens.app.ui.screens.home.components.HomeV2RecentTransactionsSection
import com.moneylens.app.ui.screens.home.components.HomeV2WeeklyOverviewCard
import com.moneylens.app.ui.screens.home.components.rememberAreAnimatorsEnabled
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionListViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionUiState
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Nhận kho giao dịch, tài chính, khoảng ngày và callback điều hướng; tổng hợp số liệu theo nguồn cục bộ
 * hoặc máy chủ rồi hiển thị xu hướng, ngân sách và giao dịch gần đây.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ManHinhTrangChu(
    homeScrollToTopSignal: Int = 0,
    onOpenCamera: () -> Unit = {},
    onAddTransaction: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenGoals: () -> Unit = {},
    onOpenTransactions: () -> Unit = {},
    onQuickCategory: (String) -> Unit = { onAddTransaction() },
    onOpenCalendar: () -> Unit = {},
    onTransactionClick: (Long) -> Unit = { onOpenTransactions() },
    onRemoteTransactionClick: (Long) -> Unit = { onOpenTransactions() },
    onOpenBudget: () -> Unit = {},
    onOpenNotifications: () -> Unit = {},
    notificationCount: Int = 0,
    referenceDate: LocalDate = LocalDate.now(),
    useRemoteOverride: Boolean? = null,
    remoteTransactionsOverride: RemoteTransactionUiState? = null,
    remoteBudgetOverride: RemoteMonthlyBudgetsUiState? = null,
    remoteCategoriesOverride: RemoteFinanceCategoriesUiState? = null
) {
    val context = LocalContext.current
    val store = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()

    val currentSession = AuthSessionStore.snapshotOrNull()
    val currentUser = AuthSessionStore.currentUser
    val isLoggedIn = currentSession != null
    val isOnline by rememberIsOnline()
    val resolvedUseRemote = useRemoteOverride
        ?: (NetworkMonitor.resolveDataMode(isLoggedIn, isOnline) == DataMode.REMOTE)

    val hasViewModelOwner = LocalViewModelStoreOwner.current != null
    val remoteTxVm: RemoteTransactionListViewModel? =
        if (hasViewModelOwner && remoteTransactionsOverride == null) viewModel() else null
    val remoteBudgetVm: RemoteMonthlyBudgetsViewModel? =
        if (hasViewModelOwner && remoteBudgetOverride == null) viewModel() else null
    val remoteCategoriesVm: RemoteFinanceCategoriesViewModel? =
        if (hasViewModelOwner && remoteCategoriesOverride == null) viewModel() else null

    val defaultRange = remember(referenceDate) {
        HomeOverviewRange.forPeriod(HomePeriodOption.THIS_MONTH, referenceDate)
    }
    var selectedRangeStartIso by rememberSaveable(referenceDate) { mutableStateOf(defaultRange.start.toString()) }
    var selectedRangeEndIso by rememberSaveable(referenceDate) { mutableStateOf(defaultRange.endInclusive.toString()) }
    val selectedRange = remember(selectedRangeStartIso, selectedRangeEndIso, defaultRange) {
        val parsedStart = runCatching { LocalDate.parse(selectedRangeStartIso) }.getOrNull()
        val parsedEnd = runCatching { LocalDate.parse(selectedRangeEndIso) }.getOrNull()
        if (parsedStart != null && parsedEnd != null) {
            if (parsedStart <= parsedEnd) HomeOverviewRange(parsedStart, parsedEnd)
            else HomeOverviewRange(parsedEnd, parsedStart)
        } else {
            defaultRange
        }
    }
    val selectedMonth = remember(selectedRange) {
        selectedRange.fullMonthOrNull ?: YearMonth.from(selectedRange.endInclusive)
    }

    LaunchedEffect(resolvedUseRemote, currentSession?.loginId, selectedMonth) {
        if (resolvedUseRemote) {
            remoteTxVm?.checkSessionAndLoad()
            remoteCategoriesVm?.checkSessionAndLoad()
            if (remoteBudgetVm?.selectedMonth?.value == selectedMonth) {
                remoteBudgetVm.checkSessionAndLoad()
            } else {
                remoteBudgetVm?.selectMonth(selectedMonth)
            }
        } else if (!isLoggedIn && useRemoteOverride == null) {
            remoteTxVm?.checkSessionAndLoad()
            remoteBudgetVm?.clearForLogout()
            remoteCategoriesVm?.clearForLogout()
        }
    }

    val remoteTxState = remoteTransactionsOverride
        ?: remoteTxVm?.uiState?.collectAsState()?.value
        ?: RemoteTransactionUiState.Idle
    val remoteBudgetState = remoteBudgetOverride
        ?: remoteBudgetVm?.uiState?.collectAsState()?.value
        ?: RemoteMonthlyBudgetsUiState.Idle
    val remoteCategoriesState = remoteCategoriesOverride
        ?: remoteCategoriesVm?.uiState?.collectAsState()?.value
        ?: RemoteFinanceCategoriesUiState.Idle

    val mediaRepository = remember(context) { TransactionMediaRepository(context) }
    val mediaRevision by TransactionMediaEvents.revision.collectAsState()
    var remoteMediaByTxId by remember { mutableStateOf<Map<Long, TransactionMediaRecord>>(emptyMap()) }
    LaunchedEffect(resolvedUseRemote, currentSession?.userId, mediaRevision) {
        remoteMediaByTxId = if (resolvedUseRemote && currentSession != null) {
            mediaRepository.getMediaMapForAccount(SnapDraftResult.resolveAccountKey(currentSession))
        } else {
            emptyMap()
        }
    }

    val displayName = currentUser?.fullName
        ?.trim()
        ?.substringAfterLast(' ')
        ?.takeIf { it.isNotBlank() }
        ?: "Bạn của MoneyLens"

    val localExpenseCategories = remember(financeState, store.transactions) {
        financeState.allCategories(store.transactions)
            .filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }
    }

    val remoteCategoryList = remember(remoteCategoriesState) {
        (remoteCategoriesState as? RemoteFinanceCategoriesUiState.Success)?.categories.orEmpty()
    }

    val pickerExpenseCategories = remember(resolvedUseRemote, localExpenseCategories, remoteCategoryList) {
        if (resolvedUseRemote && remoteCategoryList.isNotEmpty()) {
            remoteCategoryList
                .filter { it.type == RemoteCategoryType.EXPENSE && !it.archived }
                .mapIndexed { idx, cat ->
                    FinanceCategory(
                        id = cat.categoryId.toString(),
                        name = cat.name,
                        type = TransactionTypeUi.EXPENSE,
                        icon = cat.iconKey ?: "other",
                        color = idx % 7,
                        archived = cat.archived
                    )
                }
        } else {
            localExpenseCategories
        }
    }

    val overview = remember(
        resolvedUseRemote,
        store.transactions, store.loading, store.error,
        financeState, finance?.loading, finance?.error,
        remoteTxState, remoteBudgetState, selectedRange
    ) {
        if (!resolvedUseRemote) {
            buildLocalHomeOverview(
                transactions = store.transactions,
                transactionsLoading = store.loading,
                transactionsError = store.error,
                financeState = financeState,
                financeLoading = finance?.loading == true,
                financeError = finance?.error,
                selectedRange = selectedRange
            )
        } else {
            val remoteTxs = (remoteTxState as? RemoteTransactionUiState.Success)?.transactions.orEmpty()
            val txLoading = remoteTxState is RemoteTransactionUiState.Loading ||
                remoteTxState is RemoteTransactionUiState.Idle
            val txError = remoteTransactionErrorText(remoteTxState)

            val budgetLoaded = remoteBudgetState as? RemoteMonthlyBudgetsUiState.Loaded
            val budgetLoading = remoteBudgetState is RemoteMonthlyBudgetsUiState.Loading ||
                remoteBudgetState is RemoteMonthlyBudgetsUiState.Idle
            val budgetError = remoteBudgetErrorText(remoteBudgetState)

            buildRemoteHomeOverview(
                transactions = remoteTxs,
                transactionsLoading = txLoading,
                transactionsError = txError,
                budgetSummary = budgetLoaded?.summary,
                budgetLoading = budgetLoading,
                budgetError = budgetError,
                selectedRange = selectedRange
            )
        }
    }

    val localTransactions = store.transactions
    val localLoading = store.loading
    val localError = store.error
    val weeklyProjection = rememberTabProjection(listOf(
        "home-week", currentSession?.loginId, resolvedUseRemote,
        localTransactions, localLoading, localError,
        financeState, context.filesDir, referenceDate,
        remoteTxState, remoteCategoryList, remoteMediaByTxId, mediaRevision
    )) {
        if (!resolvedUseRemote) {
            buildLocalHomeWeeklySnapshot(
                transactions = localTransactions,
                transactionsLoading = localLoading,
                transactionsError = localError,
                financeState = financeState,
                filesDir = context.filesDir,
                referenceDate = referenceDate
            )
        } else {
            val remoteTxs = (remoteTxState as? RemoteTransactionUiState.Success)?.transactions.orEmpty()
            val txLoading = remoteTxState is RemoteTransactionUiState.Loading ||
                remoteTxState is RemoteTransactionUiState.Idle
            val txError = remoteTransactionErrorText(remoteTxState)

            buildRemoteHomeWeeklySnapshot(
                transactions = remoteTxs,
                transactionsLoading = txLoading,
                transactionsError = txError,
                categories = remoteCategoryList,
                referenceDate = referenceDate,
                remoteMediaByTxId = remoteMediaByTxId
            )
        }
    }

    val weeklySnapshot = weeklyProjection ?: remember(referenceDate, financeState) {
        buildLocalHomeWeeklySnapshot(emptyList(), true, null, financeState, null, referenceDate)
    }
    val recentProjection = rememberTabProjection(listOf(
        "home-recent", currentSession?.loginId, resolvedUseRemote,
        localTransactions, localLoading, localError,
        financeState, context.filesDir, referenceDate,
        remoteTxState, remoteCategoryList, remoteMediaByTxId, mediaRevision
    )) {
        if (!resolvedUseRemote) {
            if (!localLoading && localError == null) {
                buildLocalRecentTransactions(
                    transactions = localTransactions,
                    financeState = financeState,
                    filesDir = context.filesDir,
                    referenceDate = referenceDate,
                    limit = 5
                )
            } else {
                emptyList()
            }
        } else {
            val remoteTxs = (remoteTxState as? RemoteTransactionUiState.Success)?.transactions.orEmpty()
            buildRemoteRecentTransactions(
                transactions = remoteTxs,
                categories = remoteCategoryList,
                referenceDate = referenceDate,
                limit = 5,
                remoteMediaByTxId = remoteMediaByTxId
            )
        }
    }

    val recentTransactions = recentProjection.orEmpty()
    val recentLoading = if (!resolvedUseRemote) {
        store.loading || recentProjection == null
    } else {
        remoteTxState is RemoteTransactionUiState.Loading || remoteTxState is RemoteTransactionUiState.Idle
    }
    val recentError = if (!resolvedUseRemote) {
        store.error
    } else {
        remoteTransactionErrorText(remoteTxState)
    }

    var selectedDateIso by rememberSaveable(referenceDate) { mutableStateOf(referenceDate.toString()) }
    val selectedDate = remember(selectedDateIso, weeklySnapshot.weekStart, weeklySnapshot.weekEndInclusive) {
        val parsed = runCatching { LocalDate.parse(selectedDateIso) }.getOrNull() ?: referenceDate
        if (parsed < weeklySnapshot.weekStart || parsed > weeklySnapshot.weekEndInclusive) {
            referenceDate
        } else {
            parsed
        }
    }

    val listState = rememberLazyListState()
    val buddyTourStep = LocalBuddyTourStep.current
    val showOfflineNotice = isLoggedIn && !isOnline && useRemoteOverride == null
    LaunchedEffect(buddyTourStep, showOfflineNotice) {
        if (buddyTourStep == BuddyTourStep.CAMERA || buddyTourStep == BuddyTourStep.ADD) {
            listState.scrollToItem(if (showOfflineNotice) 3 else 2)
        }
    }
    var lastSignal by rememberSaveable { mutableIntStateOf(homeScrollToTopSignal) }
    LaunchedEffect(homeScrollToTopSignal) {
        if (homeScrollToTopSignal > lastSignal) {
            listState.animateScrollToItem(0)
        }
        lastSignal = homeScrollToTopSignal
    }

    var customize by rememberSaveable { mutableStateOf(false) }
    val preferences = remember(context) {
        context.getSharedPreferences("moneylens_home", Context.MODE_PRIVATE)
    }
    val scope = rememberCoroutineScope()
    var categories by rememberSaveable {
        mutableStateOf(listOf("Ăn uống", "Di chuyển", "Mua sắm", "Giải trí"))
    }
    val quickCategories = remember(categories, pickerExpenseCategories) {
        categories.filter { name -> pickerExpenseCategories.any { it.name == name } }.take(5)
    }
    LaunchedEffect(preferences) {
        val saved = withContext(Dispatchers.IO) { preferences.getString("quick_categories", null) }
        saved?.let {
            val parsed = it.split("|").filter(String::isNotBlank).distinct().take(5)
            if (parsed.isNotEmpty()) categories = parsed
        }
    }

    var notice by remember { mutableStateOf<String?>(null) }
    var showCaptureGallery by remember { mutableStateOf(false) }
    var inspectedDay by remember { mutableStateOf<HomeDaySummary?>(null) }

    val animatorsEnabled = rememberAreAnimatorsEnabled()
    val isInspection = LocalInspectionMode.current
    val largeText = LocalDensity.current.fontScale > 1.2f
    var entered by rememberSaveable { mutableStateOf(isInspection) }
    LaunchedEffect(Unit) { entered = true }
    val headerProgress by animateFloatAsState(
        targetValue = if (entered || !animatorsEnabled || isInspection) 1f else 0f,
        animationSpec = tween(durationMillis = if (animatorsEnabled && !isInspection) 240 else 0),
        label = "homeHeaderEnter"
    )
    val cardProgress by animateFloatAsState(
        targetValue = if (entered || !animatorsEnabled || isInspection) 1f else 0f,
        animationSpec = tween(durationMillis = if (animatorsEnabled && !isInspection) 250 else 0),
        label = "homeCardEnter"
    )

    val handleTransactionRowClick: (HomeRecentTransactionUi) -> Unit = { item ->
        if (item.isRemote) {
            onRemoteTransactionClick(item.id)
        } else {
            onTransactionClick(item.id)
        }
    }

    MoneyLensBackground {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val compact = maxWidth < 380.dp
            val colors = MoneyLensDesign.colors

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "header") {
                    HomeV2Header(
                        displayName = displayName,
                        notificationCount = notificationCount,
                        animatorsEnabled = animatorsEnabled && !isInspection,
                        onOpenNotifications = onOpenNotifications,
                        modifier = Modifier.graphicsLayer {
                            alpha = headerProgress
                            translationY = -(1f - headerProgress) * 14f
                        }
                    )
                }

                if (showOfflineNotice) {
                    item(key = "offline_notice") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.secondarySurface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.WifiOff,
                                    contentDescription = null,
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Mất kết nối mạng · Đang hiển thị dữ liệu trên thiết bị",
                                    fontSize = 11.5.sp,
                                    color = colors.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                item(key = "monthly_overview") {
                    HomeV2MonthlyOverviewCard(
                        overview = overview,
                        selectedRange = selectedRange,
                        referenceDate = referenceDate,
                        compact = compact,
                        largeText = largeText,
                        animatorsEnabled = animatorsEnabled && !isInspection,
                        onSelectRange = { newRange ->
                            selectedRangeStartIso = newRange.start.toString()
                            selectedRangeEndIso = newRange.endInclusive.toString()
                        },
                        onOpenBudget = onOpenBudget,
                        modifier = Modifier.graphicsLayer {
                            alpha = cardProgress
                            translationY = (1f - cardProgress) * 18f
                        }
                    )
                }

                item(key = "quick_actions") {
                    HomeV2QuickActionsSection(
                        quickCategories = quickCategories,
                        expenseCategories = pickerExpenseCategories,
                        compact = compact,
                        largeText = largeText,
                        animatorsEnabled = animatorsEnabled,
                        onCustomize = {
                            categories = quickCategories
                            customize = true
                        },
                        onQuickCategory = onQuickCategory,
                        onOpenCamera = onOpenCamera,
                        onAddTransaction = onAddTransaction
                    )
                }

                item(key = "weekly_overview") {
                    HomeV2WeeklyOverviewCard(
                        snapshot = weeklySnapshot,
                        selectedDate = selectedDate,
                        compact = compact,
                        animatorsEnabled = animatorsEnabled,
                        onSelectDate = { date -> selectedDateIso = date.toString() },
                        onOpenCalendar = onOpenCalendar,
                        onOpenCaptureGallery = { showCaptureGallery = true },
                        onOpenDayDetail = { daySummary -> inspectedDay = daySummary }
                    )
                }

                item(key = "recent_transactions") {
                    HomeV2RecentTransactionsSection(
                        transactions = recentTransactions,
                        isLoading = recentLoading,
                        errorMessage = recentError,
                        onOpenTransactions = onOpenTransactions,
                        onAddTransaction = onAddTransaction,
                        onTransactionClick = handleTransactionRowClick,
                        onRetry = if (resolvedUseRemote) {
                            {
                                remoteTxVm?.refresh()
                                remoteBudgetVm?.refresh()
                            }
                        } else null
                    )
                }
            }
        }
    }

    notice?.let { MoneyLensNotice(it) { notice = null } }

    if (customize) {
        AlertDialog(
            onDismissRequest = { customize = false },
            title = { Text("Danh mục thêm nhanh") },
            text = {
                Column(Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) {
                    Text("Chọn tối đa 5 danh mục", fontSize = 13.sp)
                    pickerExpenseCategories.map { it.name }.forEach { name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = name in categories,
                                enabled = name in categories || categories.size < 5,
                                onCheckedChange = { checked ->
                                    categories = if (checked) categories + name else categories - name
                                }
                            )
                            Text(name)
                        }
                    }
                }
            },
            confirmButton = {
                MoneyLensTextButton(onClick = {
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            preferences.edit().putString("quick_categories", categories.joinToString("|")).commit()
                        }
                        if (saved) customize = false else notice = "Không lưu được tùy chỉnh. Vui lòng thử lại."
                    }
                }) { Text("Xong") }
            }
        )
    }

    if (showCaptureGallery) {
        HomeCaptureGallerySheet(
            captures = weeklySnapshot.captures,
            weekStart = weeklySnapshot.weekStart,
            weekEnd = weeklySnapshot.weekEndInclusive,
            onDismiss = { showCaptureGallery = false },
            onOpenCamera = {
                showCaptureGallery = false
                onOpenCamera()
            },
            onSelectCapture = { capture ->
                showCaptureGallery = false
                if (resolvedUseRemote) {
                    onRemoteTransactionClick(capture.transactionId)
                } else {
                    onTransactionClick(capture.transactionId)
                }
            }
        )
    }

    inspectedDay?.let { day ->
        HomeDayDetailSheet(
            day = day,
            onDismiss = { inspectedDay = null },
            onAddTransaction = {
                inspectedDay = null
                onAddTransaction()
            },
            onSelectTransaction = { item ->
                inspectedDay = null
                handleTransactionRowClick(item)
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeCaptureGallerySheet(
    captures: List<HomeCaptureItem>,
    weekStart: LocalDate,
    weekEnd: LocalDate,
    onDismiss: () -> Unit,
    onOpenCamera: () -> Unit,
    onSelectCapture: (HomeCaptureItem) -> Unit
) {
    val colors = MoneyLensDesign.colors
    val formatter = remember { DateTimeFormatter.ofPattern("dd/MM") }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.cardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Ảnh đã chụp trong tuần (${weekStart.format(formatter)} – ${weekEnd.format(formatter)})",
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary
            )

            if (captures.isEmpty()) {
                Text(
                    text = "Chưa có ảnh hóa đơn hoặc sản phẩm nào trong tuần này.",
                    fontSize = 13.sp,
                    color = colors.textSecondary
                )
                Button(
                    onClick = onOpenCamera,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryDustyBlue,
                        contentColor = colors.onPrimary
                    )
                ) {
                    Icon(Icons.Outlined.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Quét hóa đơn ngay", fontWeight = FontWeight.SemiBold)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(captures, key = { it.captureKey }) { capture ->
                        Surface(
                            onClick = { onSelectCapture(capture) },
                            shape = RoundedCornerShape(16.dp),
                            color = colors.secondarySurface,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.cardSurface,
                                    border = BorderStroke(1.dp, colors.border),
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    HomeThumbnailImage(
                                        path = capture.filePath,
                                        isBroken = capture.isFileMissingOrInvalid,
                                        contentDescription = capture.title,
                                        modifier = Modifier.fillMaxSize(),
                                        targetSizeDp = 64.dp
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = capture.title,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${capture.sourceKind.label}  •  ${capture.date.format(formatter)} ${capture.timeLabel}",
                                        fontSize = 12.sp,
                                        color = colors.textSecondary
                                    )
                                }
                                Text(
                                    text = money(capture.amount),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeDayDetailSheet(
    day: HomeDaySummary,
    onDismiss: () -> Unit,
    onAddTransaction: () -> Unit,
    onSelectTransaction: (HomeRecentTransactionUi) -> Unit
) {
    val colors = MoneyLensDesign.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.cardSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Chi tiết ngày ${day.dayDateLabel}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Text(
                    text = money(day.expenseTotal),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = colors.activeAccent
                )
            }

            if (day.transactions.isEmpty()) {
                Text(
                    text = "Chưa có giao dịch nào trong ngày ${day.dayDateLabel}.",
                    fontSize = 13.sp,
                    color = colors.textSecondary
                )
                Button(
                    onClick = onAddTransaction,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primaryDustyBlue,
                        contentColor = colors.onPrimary
                    )
                ) {
                    Text("Thêm giao dịch", fontWeight = FontWeight.SemiBold)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 400.dp)
                ) {
                    items(day.transactions, key = { "${it.isRemote}_${it.id}" }) { item ->
                        HomeV2RecentTransactionRow(
                            item = item,
                            onClick = { onSelectTransaction(item) }
                        )
                        HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                    }
                }
            }
        }
    }
}

private fun remoteTransactionErrorText(state: RemoteTransactionUiState): String? = when (state) {
    is RemoteTransactionUiState.AuthenticationRequired -> "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."
    is RemoteTransactionUiState.Forbidden -> "Không có quyền truy cập dữ liệu giao dịch."
    is RemoteTransactionUiState.ServerError -> "Máy chủ đang gặp sự cố (${state.statusCode})."
    is RemoteTransactionUiState.NetworkError -> "Không thể kết nối máy chủ giao dịch."
    is RemoteTransactionUiState.InvalidResponse -> "Dữ liệu giao dịch từ máy chủ không hợp lệ."
    else -> null
}

private fun remoteBudgetErrorText(state: RemoteMonthlyBudgetsUiState): String? = when (state) {
    is RemoteMonthlyBudgetsUiState.AuthenticationRequired -> "Phiên đăng nhập đã hết hạn."
    is RemoteMonthlyBudgetsUiState.Forbidden -> "Không có quyền xem ngân sách máy chủ."
    is RemoteMonthlyBudgetsUiState.NotFound -> "Không tìm thấy ngân sách."
    is RemoteMonthlyBudgetsUiState.ValidationError -> state.message
    is RemoteMonthlyBudgetsUiState.RateLimited -> state.message
    is RemoteMonthlyBudgetsUiState.NetworkError -> "Không kết nối được dịch vụ ngân sách."
    is RemoteMonthlyBudgetsUiState.ServerError -> "Lỗi máy chủ ngân sách (${state.statusCode})."
    is RemoteMonthlyBudgetsUiState.InvalidResponse -> "Phản hồi ngân sách không hợp lệ."
    else -> null
}

@Composable
private fun HomeScreenPreviewContent(darkTheme: Boolean) {
    val context = LocalContext.current
    val fakeStore = remember {
        object : com.moneylens.app.data.TransactionStore(context) {
            init {
                loading = false
                error = null
                transactions = listOf(
                    TransactionUi(1L, "Bánh sừng bò", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "08:30", iconKey = "food", hasImage = false),
                    TransactionUi(2L, "Co.opmart", "Mua sắm", 267_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "18:45", iconKey = "bag", hasImage = false),
                    TransactionUi(3L, "Lương tháng 12", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, "01/12/2026", "09:00", iconKey = "wallet", hasImage = false)
                )
            }
        }
    }
    val fakeFinance = remember {
        object : com.moneylens.app.data.FinanceStore(context) {
            init {
                loading = false
                error = null
                state = FinanceState(
                    budgets = listOf(MonthlyBudget(YearMonth.of(2026, 12).toString(), null, 10_000_000L))
                )
            }
        }
    }
    MoneyLensTheme(darkTheme = darkTheme) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalTransactionStore provides fakeStore,
            LocalFinanceStore provides fakeFinance
        ) {
            ManHinhTrangChu(
                referenceDate = LocalDate.of(2026, 12, 4),
                useRemoteOverride = false
            )
        }
    }
}

@Preview(showBackground = true, name = "Home V2 Light")
@Composable
private fun HomeV2LightPreview() {
    HomeScreenPreviewContent(darkTheme = false)
}

@Preview(showBackground = true, name = "Home V2 Dark")
@Composable
private fun HomeV2DarkPreview() {
    HomeScreenPreviewContent(darkTheme = true)
}
