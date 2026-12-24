/** Danh sách giao dịch, bộ lọc và luồng thao tác lịch sử. */
package com.moneylens.app.ui.screens.transaction

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.DataMode
import com.moneylens.app.data.remote.NetworkMonitor
import com.moneylens.app.data.remote.rememberIsOnline
import com.moneylens.app.data.smartsnap.SnapDraftResult
import com.moneylens.app.data.smartsnap.TransactionMediaEvents
import com.moneylens.app.data.smartsnap.TransactionMediaRecord
import com.moneylens.app.data.smartsnap.TransactionMediaRepository
import com.moneylens.app.data.sync.TransactionSyncCoordinator
import com.moneylens.app.ui.components.DataModeStatusBanner
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.rememberTabProjection
import com.moneylens.app.ui.components.traceTabWork
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesViewModel
import com.moneylens.app.ui.screens.home.components.rememberAreAnimatorsEnabled
import com.moneylens.app.ui.screens.transaction.components.TransactionPhotoGridCard
import com.moneylens.app.ui.screens.transaction.components.TransactionV2DayHeader
import com.moneylens.app.ui.screens.transaction.components.TransactionV2ListCard
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2AdvancedFilterSheetContent
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2ClassificationChips
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2EmptyOrErrorCard
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2Header
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2MonthlySummaryCard
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2SearchBar
import com.moneylens.app.ui.screens.transaction.components.TransactionsV2ViewToggle
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionListViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionUiState
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

enum class TransactionSourceTab {
    LOCAL,
    REMOTE
}

/**
 * Hiển thị giao dịch theo kỳ và nguồn dữ liệu. Nhận trạng thái giao dịch, danh mục và callback điều hướng;
 * xử lý lọc, nhóm ngày và mở chi tiết hoặc biểu mẫu.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManHinhGiaoDich(
    onTransactionClick: (Long) -> Unit = {},
    onAddTransaction: () -> Unit = {},
    onOpenCamera: () -> Unit = {},
    onLogin: () -> Unit = {},
    onRemoteTransactionClick: (Long) -> Unit = {},
    onAddRemoteTransaction: () -> Unit = {},
    referenceDate: LocalDate = LocalDate.now(),
    useRemoteOverride: Boolean? = null,
    remoteTransactionsOverride: RemoteTransactionUiState? = null,
    remoteCategoriesOverride: RemoteFinanceCategoriesUiState? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val colors = MoneyLensDesign.colors
    val isInspection = LocalInspectionMode.current
    val animatorsEnabled = rememberAreAnimatorsEnabled() && !isInspection

    val hasViewModelOwner = LocalViewModelStoreOwner.current != null
    val remoteViewModel: RemoteTransactionListViewModel? =
        if (hasViewModelOwner && remoteTransactionsOverride == null) viewModel() else null
    val remoteCategoriesVm: RemoteFinanceCategoriesViewModel? =
        if (hasViewModelOwner && remoteCategoriesOverride == null) viewModel() else null

    val currentRemoteSession = AuthSessionStore.snapshotOrNull()
    val isLoggedIn = currentRemoteSession != null
    val isOnline by rememberIsOnline()
    val useRemote = useRemoteOverride
        ?: (NetworkMonitor.resolveDataMode(isLoggedIn, isOnline) == DataMode.REMOTE)
    val syncState by TransactionSyncCoordinator.state.collectAsState()

    LaunchedEffect(isLoggedIn, isOnline, currentRemoteSession?.loginId) {
        if (useRemoteOverride == null) {
            withContext(Dispatchers.IO) {
                TransactionSyncCoordinator.refreshPendingCount(context)
                if (isLoggedIn && isOnline) {
                    TransactionSyncCoordinator.syncPendingIfReady(context)
                }
            }
        }
    }

    LaunchedEffect(useRemote, currentRemoteSession?.loginId) {
        if (useRemote) {
            remoteViewModel?.checkSessionAndLoad()
            remoteCategoriesVm?.checkSessionAndLoad()
        } else if (!isLoggedIn && useRemoteOverride == null) {
            remoteViewModel?.checkSessionAndLoad()
            remoteCategoriesVm?.clearForLogout()
        }
    }

    val remoteUiState = remoteTransactionsOverride
        ?: remoteViewModel?.uiState?.collectAsState()?.value
        ?: RemoteTransactionUiState.Idle
    val remoteCategoriesState = remoteCategoriesOverride
        ?: remoteCategoriesVm?.uiState?.collectAsState()?.value
        ?: RemoteFinanceCategoriesUiState.Idle

    val store = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()

    // UI filter & display state (preserved across mode switches and recompositions)
    var displayMode by rememberSaveable { mutableStateOf(TransactionDisplayMode.GALLERY) }
    var selectedMonthStr by rememberSaveable(referenceDate) {
        mutableStateOf<String?>(YearMonth.from(referenceDate).toString())
    }
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("Tất cả") }
    var sourceFilter by rememberSaveable { mutableStateOf(TransactionSourceFilter.ALL) }
    var typeFilter by rememberSaveable { mutableStateOf(TransactionTypeFilter.ALL) }
    var periodFilter by rememberSaveable { mutableStateOf(TransactionPeriodFilter.MONTH) }
    var sortOption by rememberSaveable { mutableStateOf(TransactionSortOption.NEWEST) }
    var showFilterSheet by rememberSaveable { mutableStateOf(false) }

    val selectedMonth = remember(selectedMonthStr) {
        selectedMonthStr?.let { runCatching { YearMonth.parse(it) }.getOrNull() }
    }

    val remoteCategories = remember(remoteCategoriesState) {
        (remoteCategoriesState as? RemoteFinanceCategoriesUiState.Success)?.categories.orEmpty()
    }

    val extraCategoryNames = remember(useRemote, financeState, store.transactions, remoteCategories) {
        if (useRemote) {
            remoteCategories.filterNot { it.archived }.map { it.name }
        } else {
            (financeState.allCategories(store.transactions)
                .filterNot { it.archived }
                .map { it.name } + listOf("Ăn uống", "Di chuyển", "Mua sắm")).distinct()
        }
    }

    val mediaRepository = remember(context) { TransactionMediaRepository(context) }
    val mediaRevision by TransactionMediaEvents.revision.collectAsState()
    var remoteMediaByTxId by remember { mutableStateOf<Map<Long, TransactionMediaRecord>>(emptyMap()) }
    LaunchedEffect(useRemote, currentRemoteSession?.userId, mediaRevision) {
        remoteMediaByTxId = if (useRemote && currentRemoteSession != null) {
            mediaRepository.getMediaMapForAccount(SnapDraftResult.resolveAccountKey(currentRemoteSession))
        } else {
            emptyMap()
        }
    }

    val localTransactions = store.transactions
    val projectedCards = rememberTabProjection(listOf(
        "transactions", currentRemoteSession?.loginId, useRemote, localTransactions,
        financeState, context.filesDir, remoteUiState, remoteCategories, remoteMediaByTxId, mediaRevision
    )) {
        if (useRemote) {
            val remoteList = (remoteUiState as? RemoteTransactionUiState.Success)?.transactions.orEmpty()
            mapRemoteTransactionsToCards(remoteList, remoteCategories, remoteMediaByTxId)
        } else {
            mapLocalTransactionsToCards(localTransactions, financeState, context.filesDir)
        }
    }
    val sourceCards = projectedCards.orEmpty()

    val uiResult = remember(
        sourceCards,
        selectedMonth,
        periodFilter,
        query,
        category,
        sourceFilter,
        typeFilter,
        sortOption,
        referenceDate,
        extraCategoryNames
    ) {
        traceTabWork("Transactions.filterAndSort") { buildTransactionsV2State(
            allCards = sourceCards,
            selectedMonth = selectedMonth,
            periodFilter = periodFilter,
            query = query,
            category = category,
            sourceFilter = sourceFilter,
            typeFilter = typeFilter,
            sortOption = sortOption,
            referenceDate = referenceDate,
            extraCategoryOptions = extraCategoryNames
        ) }
    }

    val isLoading = if (useRemote) {
        remoteUiState is RemoteTransactionUiState.Loading || remoteUiState is RemoteTransactionUiState.Idle
    } else {
        store.loading || projectedCards == null
    }

    val hasActiveQueryFilters = query.isNotBlank() ||
        category != "Tất cả" ||
        sourceFilter != TransactionSourceFilter.ALL ||
        typeFilter != TransactionTypeFilter.ALL

    val hasActiveAdvancedFilters = category != "Tất cả" ||
        sortOption != TransactionSortOption.NEWEST ||
        (selectedMonth == null && periodFilter != TransactionPeriodFilter.ALL)

    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    val filterSortKey = listOf(selectedMonthStr, query, category, sourceFilter, typeFilter, periodFilter, sortOption)
    var previousFilterSortKey by remember { mutableStateOf<List<Any?>?>(null) }
    LaunchedEffect(useRemote, displayMode, filterSortKey, uiResult.filteredCards.isEmpty()) {
        val prev = previousFilterSortKey
        previousFilterSortKey = filterSortKey
        if (prev != null && prev != filterSortKey && uiResult.filteredCards.isNotEmpty()) {
            if (displayMode == TransactionDisplayMode.GALLERY) {
                gridState.scrollToItem(0)
            } else {
                listState.scrollToItem(0)
            }
        }
    }

    val resetAllFilters: () -> Unit = {
        query = ""
        category = "Tất cả"
        sourceFilter = TransactionSourceFilter.ALL
        typeFilter = TransactionTypeFilter.ALL
        sortOption = TransactionSortOption.NEWEST
        focus.clearFocus()
    }

    val handleCardClick: (TransactionCardUi) -> Unit = { card ->
        focus.clearFocus()
        if (card.isRemote) {
            onRemoteTransactionClick(card.id)
        } else {
            onTransactionClick(card.id)
        }
    }

    val handleAddClick: () -> Unit = {
        focus.clearFocus()
        if (isLoggedIn) onAddRemoteTransaction() else onAddTransaction()
    }

    MoneyLensBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .imePadding()
                .padding(horizontal = 18.dp)
        ) {
            TransactionsV2Header(
                selectedMonth = selectedMonth,
                availableMonths = uiResult.availableMonths,
                summary = uiResult.summary,
                isLoggedIn = isLoggedIn,
                useRemote = useRemote,
                hasActiveAdvancedFilters = hasActiveAdvancedFilters,
                onSelectMonth = { month ->
                    selectedMonthStr = month?.toString()
                    periodFilter = if (month != null) TransactionPeriodFilter.MONTH else TransactionPeriodFilter.ALL
                },
                onOpenFilters = {
                    focus.clearFocus()
                    showFilterSheet = true
                },
                onAddClick = handleAddClick,
                onOpenCamera = {
                    focus.clearFocus()
                    onOpenCamera()
                }
            )

            if (useRemoteOverride == null) {
                DataModeStatusBanner(
                    isLoggedIn = isLoggedIn,
                    isOnline = isOnline,
                    onLogin = onLogin
                )
            }

            if (isLoggedIn && (syncState.pendingCount > 0 || syncState.isSyncing || syncState.lastError != null)) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.secondarySurface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val syncMessage = when {
                            syncState.isSyncing -> "Đang đồng bộ ${syncState.pendingCount} giao dịch lên máy chủ..."
                            syncState.lastError != null -> "${syncState.lastError} (${syncState.pendingCount} chờ)"
                            else -> "Có ${syncState.pendingCount} giao dịch đang chờ đồng bộ lên máy chủ."
                        }
                        Text(
                            text = syncMessage,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f)
                        )
                        if (isOnline && !syncState.isSyncing && syncState.pendingCount > 0) {
                            TextButton(onClick = {
                                scope.launch { TransactionSyncCoordinator.syncPendingIfReady(context) }
                            }) {
                                Text("Đồng bộ ngay", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            val isImeVisible = !isInspection && WindowInsets.isImeVisible
            AnimatedVisibility(
                visible = !isImeVisible,
                enter = if (animatorsEnabled) fadeIn(tween(180)) + expandVertically(tween(180)) else fadeIn(tween(0)),
                exit = if (animatorsEnabled) fadeOut(tween(140)) + shrinkVertically(tween(140)) else fadeOut(tween(0))
            ) {
                TransactionsV2MonthlySummaryCard(
                    summary = uiResult.summary,
                    hasActiveFilters = hasActiveQueryFilters,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            TransactionsV2SearchBar(
                query = query,
                animatorsEnabled = animatorsEnabled,
                onQueryChange = { query = it },
                onSearchAction = { focus.clearFocus() }
            )

            Spacer(Modifier.height(6.dp))

            TransactionsV2ClassificationChips(
                sourceFilter = sourceFilter,
                typeFilter = typeFilter,
                onResetAll = {
                    sourceFilter = TransactionSourceFilter.ALL
                    typeFilter = TransactionTypeFilter.ALL
                    focus.clearFocus()
                },
                onSelectSource = {
                    sourceFilter = it
                    focus.clearFocus()
                },
                onSelectType = {
                    typeFilter = it
                    focus.clearFocus()
                }
            )

            if (hasActiveAdvancedFilters) {
                LazyRow(
                    modifier = Modifier.padding(top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (category != "Tất cả") {
                        item(key = "active_cat") {
                            ActiveFilterBadgeChip(label = "Danh mục: $category") {
                                category = "Tất cả"
                            }
                        }
                    }
                    if (selectedMonth == null && periodFilter != TransactionPeriodFilter.ALL) {
                        item(key = "active_period") {
                            ActiveFilterBadgeChip(label = periodFilter.label) {
                                periodFilter = TransactionPeriodFilter.ALL
                            }
                        }
                    }
                    if (sortOption != TransactionSortOption.NEWEST) {
                        item(key = "active_sort") {
                            ActiveFilterBadgeChip(label = sortOption.label) {
                                sortOption = TransactionSortOption.NEWEST
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(6.dp))

            TransactionsV2ViewToggle(
                mode = displayMode,
                animatorsEnabled = animatorsEnabled,
                onModeChange = {
                    focus.clearFocus()
                    displayMode = it
                }
            )

            Spacer(Modifier.height(8.dp))

            // Main content area: handles Loading, Auth, Network/Server Errors, Empty states, Gallery & List
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when {
                    isLoading -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(color = colors.primaryDustyBlue)
                                Text(
                                    text = if (useRemote) "Đang tải giao dịch từ máy chủ..." else "Đang tải giao dịch...",
                                    fontSize = 13.sp,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }

                    useRemote && remoteUiState is RemoteTransactionUiState.AuthenticationRequired -> {
                        TransactionsV2EmptyOrErrorCard(
                            title = "Yêu cầu đăng nhập",
                            subtitle = "Phiên đăng nhập đã hết hạn hoặc chưa đăng nhập. Vui lòng đăng nhập để xem giao dịch máy chủ.",
                            primaryActionLabel = "Đăng nhập ngay",
                            onPrimaryAction = onLogin,
                            iconType = "auth"
                        )
                    }

                    useRemote && remoteUiState is RemoteTransactionUiState.Forbidden -> {
                        TransactionsV2EmptyOrErrorCard(
                            title = "Truy cập bị từ chối",
                            subtitle = "Bạn không có quyền xem danh sách giao dịch này.",
                            primaryActionLabel = "Thử lại",
                            onPrimaryAction = { remoteViewModel?.refresh() },
                            iconType = "error"
                        )
                    }

                    useRemote && remoteUiState is RemoteTransactionUiState.NetworkError -> {
                        TransactionsV2EmptyOrErrorCard(
                            title = "Lỗi kết nối mạng",
                            subtitle = "Không thể kết nối đến máy chủ. Vui lòng kiểm tra kết nối mạng và thử lại.",
                            primaryActionLabel = "Thử lại",
                            onPrimaryAction = { remoteViewModel?.refresh() },
                            iconType = "offline"
                        )
                    }

                    useRemote && remoteUiState is RemoteTransactionUiState.ServerError -> {
                        TransactionsV2EmptyOrErrorCard(
                            title = "Lỗi máy chủ (${remoteUiState.statusCode})",
                            subtitle = "Máy chủ MoneyLens tạm thời không phản hồi. Vui lòng thử lại sau.",
                            primaryActionLabel = "Tải lại",
                            onPrimaryAction = { remoteViewModel?.refresh() },
                            iconType = "error"
                        )
                    }

                    useRemote && remoteUiState is RemoteTransactionUiState.InvalidResponse -> {
                        TransactionsV2EmptyOrErrorCard(
                            title = "Dữ liệu không hợp lệ",
                            subtitle = "Dữ liệu nhận từ máy chủ không đúng định dạng.",
                            primaryActionLabel = "Tải lại",
                            onPrimaryAction = { remoteViewModel?.refresh() },
                            iconType = "error"
                        )
                    }

                    !useRemote && store.error != null -> {
                        TransactionsV2EmptyOrErrorCard(
                            title = "Không đọc được giao dịch",
                            subtitle = store.error.orEmpty(),
                            primaryActionLabel = null,
                            onPrimaryAction = null,
                            iconType = "error"
                        )
                    }

                    uiResult.filteredCards.isEmpty() -> {
                        when {
                            hasActiveQueryFilters && uiResult.summary.monthlyTransactionCount > 0 -> {
                                val emptyPhotoMessage = when (sourceFilter) {
                                    TransactionSourceFilter.PRODUCT -> "Chưa có giao dịch ảnh sản phẩm phù hợp."
                                    TransactionSourceFilter.RECEIPT -> "Chưa có giao dịch hóa đơn phù hợp."
                                    else -> "Thử đổi từ khóa tìm kiếm hoặc đặt lại bộ lọc hiện tại."
                                }
                                TransactionsV2EmptyOrErrorCard(
                                    title = "Không tìm thấy giao dịch",
                                    subtitle = emptyPhotoMessage,
                                    primaryActionLabel = "Xóa bộ lọc",
                                    onPrimaryAction = resetAllFilters,
                                    secondaryActionLabel = if (!isLoggedIn && sourceFilter != TransactionSourceFilter.ALL) "Quét ngay" else null,
                                    onSecondaryAction = if (!isLoggedIn && sourceFilter != TransactionSourceFilter.ALL) onOpenCamera else null
                                )
                            }

                            sourceCards.isNotEmpty() && selectedMonth != null -> {
                                TransactionsV2EmptyOrErrorCard(
                                    title = "Chưa có giao dịch trong tháng ${selectedMonth.monthValue}/${selectedMonth.year}",
                                    subtitle = "Bạn có ${sourceCards.size} giao dịch ở các khoảng thời gian khác.",
                                    primaryActionLabel = "Xem tất cả thời gian",
                                    onPrimaryAction = {
                                        selectedMonthStr = null
                                        periodFilter = TransactionPeriodFilter.ALL
                                    },
                                    secondaryActionLabel = "Thêm giao dịch",
                                    onSecondaryAction = handleAddClick
                                )
                            }

                            else -> {
                                TransactionsV2EmptyOrErrorCard(
                                    title = if (hasActiveQueryFilters) "Không tìm thấy giao dịch" else "Chưa có giao dịch",
                                    subtitle = "Chụp ảnh sản phẩm, quét hóa đơn hoặc thêm giao dịch đầu tiên của bạn.",
                                    primaryActionLabel = if (isLoggedIn) "Thêm giao dịch máy chủ" else "Thêm giao dịch thủ công",
                                    onPrimaryAction = handleAddClick,
                                    secondaryActionLabel = if (!isLoggedIn) "Chụp hóa đơn" else null,
                                    onSecondaryAction = if (!isLoggedIn) onOpenCamera else null
                                )
                            }
                        }
                    }

                    else -> {
                        AnimatedContent(
                            targetState = displayMode,
                            transitionSpec = {
                                if (animatorsEnabled) {
                                    fadeIn(tween(220)) togetherWith fadeOut(tween(160))
                                } else {
                                    fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                }
                            },
                            label = "transactionsViewMode"
                        ) { activeMode ->
                            if (activeMode == TransactionDisplayMode.GALLERY) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(2),
                                    state = gridState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("transaction-list"),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    contentPadding = PaddingValues(bottom = 24.dp)
                                ) {
                                    uiResult.dayGroups.forEach { group ->
                                        item(
                                            key = "hdr_${group.groupKey}",
                                            span = { GridItemSpan(2) }
                                        ) {
                                            TransactionV2DayHeader(group = group)
                                        }
                                        gridItems(
                                            items = group.items,
                                            key = { card -> "g_${card.isRemote}_${card.id}" }
                                        ) { card ->
                                            TransactionPhotoGridCard(
                                                card = card,
                                                animatorsEnabled = animatorsEnabled,
                                                onClick = { handleCardClick(card) }
                                            )
                                        }
                                    }
                                }
                            } else {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("transaction-list"),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    contentPadding = PaddingValues(bottom = 24.dp)
                                ) {
                                    uiResult.dayGroups.forEach { group ->
                                        item(key = "lhdr_${group.groupKey}") {
                                            TransactionV2DayHeader(group = group)
                                        }
                                        items(
                                            items = group.items,
                                            key = { card -> "l_${card.isRemote}_${card.id}" }
                                        ) { card ->
                                            TransactionV2ListCard(
                                                card = card,
                                                onClick = { handleCardClick(card) }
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
    }

    if (showFilterSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showFilterSheet = false },
            sheetState = sheetState,
            containerColor = colors.cardSurface
        ) {
            TransactionsV2AdvancedFilterSheetContent(
                categoryOptions = uiResult.categoryOptions,
                selectedCategory = category,
                selectedPeriod = if (selectedMonth != null) TransactionPeriodFilter.MONTH else periodFilter,
                selectedSort = sortOption,
                onSelectCategory = { category = it },
                onSelectPeriod = { option ->
                    periodFilter = option
                    selectedMonthStr = if (option == TransactionPeriodFilter.MONTH) {
                        YearMonth.from(referenceDate).toString()
                    } else {
                        null
                    }
                },
                onSelectSort = { sortOption = it },
                onResetFilters = {
                    category = "Tất cả"
                    sortOption = TransactionSortOption.NEWEST
                    periodFilter = TransactionPeriodFilter.MONTH
                    selectedMonthStr = YearMonth.from(referenceDate).toString()
                    sourceFilter = TransactionSourceFilter.ALL
                    typeFilter = TransactionTypeFilter.ALL
                    query = ""
                },
                onDismiss = { showFilterSheet = false }
            )
        }
    }
}

@Composable
private fun ActiveFilterBadgeChip(
    label: String,
    onRemove: () -> Unit
) {
    val colors = MoneyLensDesign.colors
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.lightBlueSurface,
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier.clickable(onClick = onRemove)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.primaryAccessible
            )
            Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Gỡ lọc",
                tint = colors.primaryAccessible,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun TransactionsPreviewContent(darkTheme: Boolean) {
    val context = LocalContext.current
    val fakeStore = remember {
        object : com.moneylens.app.data.TransactionStore(context) {
            init {
                loading = false
                error = null
                transactions = listOf(
                    TransactionUi(1L, "Bánh sừng bò", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "08:30", merchant = "Tous les Jours", iconKey = "food", hasImage = true, idempotencyKey = "product_1"),
                    TransactionUi(2L, "Co.opmart", "Mua sắm", 267_000L, TransactionTypeUi.EXPENSE, "05/12/2026", "18:45", merchant = "Co.opmart", iconKey = "bag", hasImage = true, idempotencyKey = "draft_2"),
                    TransactionUi(3L, "Đổ xăng", "Di chuyển", 70_000L, TransactionTypeUi.EXPENSE, "04/12/2026", "17:20", iconKey = "car", hasImage = false),
                    TransactionUi(4L, "Lương tháng 12", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, "01/12/2026", "09:00", iconKey = "wallet", hasImage = false)
                )
            }
        }
    }
    val fakeFinance = remember {
        object : com.moneylens.app.data.FinanceStore(context) {
            init {
                loading = false
                error = null
            }
        }
    }
    MoneyLensTheme(darkTheme = darkTheme) {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalTransactionStore provides fakeStore,
            LocalFinanceStore provides fakeFinance
        ) {
            ManHinhGiaoDich(
                referenceDate = LocalDate.of(2026, 12, 5),
                useRemoteOverride = false
            )
        }
    }
}

@Preview(showBackground = true, name = "Transactions V2 Light")
@Composable
private fun TransactionsV2LightPreview() {
    TransactionsPreviewContent(darkTheme = false)
}

@Preview(showBackground = true, name = "Transactions V2 Dark")
@Composable
private fun TransactionsV2DarkPreview() {
    TransactionsPreviewContent(darkTheme = true)
}
