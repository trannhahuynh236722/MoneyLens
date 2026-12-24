package com.moneylens.app.ui.screens.camera

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.money
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.components.Group3Asset
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensCard
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SnapInboxItem(
    val id: String,
    val title: String,
    val date: String,
    val processed: Boolean = false,
    val artwork: String = "receipt"
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnapInboxScreen(
    onBack: () -> Unit,
    onCapture: () -> Unit,
    items: List<SnapInboxItem> = emptyList(),
    onOpenDraftReview: ((SnapDraftResult) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val txStore = LocalTransactionStore.current
    val financeStore = LocalFinanceStore.current
    val financeState = financeStore?.state ?: FinanceState()

    val currentUser = AuthSessionStore.currentUser
    val accountKey = remember(currentUser?.userId) {
        SnapDraftResult.resolveAccountKey(AuthSessionStore.snapshotOrNull())
    }
    val inboxStore = remember(context) { SnapInboxStore(context) }
    val pendingStore = remember(context) { PendingConfirmationStore(context) }
    val productMemoryRepo = remember(context) { ProductMemoryRepository(context) }
    val inboxRevision by SnapInboxEvents.revision.collectAsState()

    var drafts by remember { mutableStateOf<List<SnapDraftResult>>(emptyList()) }
    var memoryEntries by remember(accountKey) { mutableStateOf<List<ProductMemoryEntry>>(emptyList()) }
    var memoryLoading by remember(accountKey) { mutableStateOf(true) }
    var memoryError by remember(accountKey) { mutableStateOf(false) }
    var showMemorySheet by remember(accountKey) { mutableStateOf(false) }
    var editingMemoryEntry by remember(accountKey) { mutableStateOf<ProductMemoryEntry?>(null) }
    var historyId by remember(accountKey) { mutableStateOf<String?>(null) }
    var editingObservation by remember(accountKey) { mutableStateOf<PriceObservation?>(null) }
    var deletingObservation by remember(accountKey) { mutableStateOf<PriceObservation?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var isRerunningScan by remember { mutableStateOf(false) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(accountKey, inboxRevision, items) {
        memoryLoading = true
        memoryError = false
        try {
            memoryEntries = productMemoryRepo.listEntries(accountKey)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            memoryError = true
        } finally {
            memoryLoading = false
        }
        if (items.isNotEmpty()) {
            drafts = emptyList()
            isLoading = false
        } else {
            isLoading = true
            val reconciled = pendingStore.reconcileStuckConfirming()
                .filter { it.accountKey == accountKey }
                .associateBy { it.draftUuid }
            drafts = inboxStore.getDraftsForAccount(accountKey).map { d ->
                val rec = reconciled[d.draftUuid]
                when (rec?.state) {
                    ConfirmationLifecycleState.OUTCOME_UNKNOWN -> d.copy(
                        confirmationState = DraftConfirmationState.OUTCOME_UNKNOWN,
                        pendingIdempotencyKey = rec.idempotencyKey
                    )
                    ConfirmationLifecycleState.MEDIA_FINALIZATION_PENDING -> d.copy(
                        confirmationState = DraftConfirmationState.MEDIA_FINALIZATION_PENDING,
                        pendingIdempotencyKey = rec.idempotencyKey,
                        confirmedTransactionId = rec.confirmedTransactionId ?: d.confirmedTransactionId,
                        confirmedSnapId = rec.confirmedSnapId ?: d.confirmedSnapId
                    )
                    ConfirmationLifecycleState.DEFINITELY_REJECTED -> d.copy(
                        confirmationState = DraftConfirmationState.DEFINITELY_REJECTED
                    )
                    else -> d
                }
            }
            isLoading = false
        }
    }

    var filter by rememberSaveable { mutableIntStateOf(0) }
    var newestFirst by rememberSaveable { mutableStateOf(true) }
    var sortSheet by rememberSaveable { mutableStateOf(false) }
    var selectedLegacy by remember { mutableStateOf<SnapInboxItem?>(null) }
    var selectedDraft by remember { mutableStateOf<SnapDraftResult?>(null) }

    val visibleDrafts = remember(drafts, filter, newestFirst) {
        drafts
            .filter { filter == 0 || it.isProcessedForInbox == (filter == 2) }
            .let { if (newestFirst) it else it.reversed() }
    }
    val visibleLegacy = remember(items, filter, newestFirst) {
        items
            .filter { filter == 0 || it.processed == (filter == 2) }
            .let { if (newestFirst) it else it.reversed() }
    }

    val pendingCount = if (items.isNotEmpty()) {
        items.count { !it.processed }
    } else {
        drafts.count { !it.isProcessedForInbox }
    }

    MoneyLensBackground {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(23.dp, 12.dp, 23.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .width(36.dp)
                            .semantics { contentDescription = "Quay lại" }
                    ) {
                        Group3Asset("e254c.svg", Modifier.size(12.dp, 22.dp), MaterialTheme.colorScheme.onSurface)
                    }
                    Text("Snap Inbox", fontSize = 23.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = if (currentUser != null) {
                        "Chụp trước, xử lý khi bạn sẵn sàng · Tài khoản ${currentUser.email}"
                    } else {
                        "Chụp trước, xử lý khi bạn sẵn sàng · Chế độ cục bộ"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            item {
                Surface(
                    shape = RoundedCornerShape(23.dp),
                    color = if (MoneyLensDesign.colors.isDark) MaterialTheme.colorScheme.secondaryContainer else Color(0xFFE7F1F8)
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 148.dp)
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Ảnh đang chờ xử lý", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${pendingCount.toString().padStart(2, '0')} ảnh", fontSize = 31.sp, fontWeight = FontWeight.Bold)
                            Text("Chưa tạo giao dịch từ các ảnh này", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    text = if (drafts.isEmpty() && items.isEmpty()) "Kho lưu bản nháp • Sẵn sàng"
                                    else "${drafts.size + items.size} bản nháp riêng tư",
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Box(Modifier.size(128.dp, 128.dp)) {
                            Group3Asset("e0bff.svg", Modifier.fillMaxSize())
                            Group3Asset("09b6d.svg", Modifier.align(Alignment.TopEnd).size(24.dp))
                            Group3Asset("moneylens_buddy_white.png", Modifier.align(Alignment.Center).size(108.dp, 110.dp))
                        }
                    }
                }
            }

            item {
                Surface(
                    shape = RoundedCornerShape(15.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = .35f)
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("Tất cả", "Chưa xử lý", "Đã xử lý").forEachIndexed { index, title ->
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (filter == index) MaterialTheme.colorScheme.surface else Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .selectable(selected = filter == index, role = Role.Tab, onClick = { filter = index })
                            ) {
                                Box(
                                    Modifier
                                        .heightIn(min = 40.dp)
                                        .padding(horizontal = 2.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        title,
                                        fontSize = 11.sp,
                                        textAlign = TextAlign.Center,
                                        color = if (filter == index) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    onClick = { showMemorySheet = true },
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().testTag("snap-inbox-product-memory-button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BookmarkAdded,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Bộ nhớ sản phẩm (${memoryEntries.size})", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                            Text(
                                text = "Xem, sửa hoặc xóa sản phẩm đã xác nhận để nhận diện & nhớ giá lần sau",
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Group3Asset("0317e.svg", Modifier.size(6.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ảnh gần đây", Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    MoneyLensTextButton(onClick = { sortSheet = true }) { Text("Sắp xếp", fontSize = 11.sp) }
                }
            }

            if (isLoading) {
                item {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }
                }
            } else if (visibleDrafts.isEmpty() && visibleLegacy.isEmpty()) {
                item {
                    MoneyLensCard {
                        Text("Chưa có ảnh", fontWeight = FontWeight.Bold)
                        Text(
                            text = "Bạn có thể chụp sản phẩm, quét hóa đơn hoặc chọn ảnh từ thư viện rồi lưu tạm vào Snap Inbox.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Real Persistent Account-Scoped Drafts
            visibleDrafts.forEach { draft ->
                item(key = draft.draftUuid) {
                    SnapInboxDraftRow(
                        draft = draft,
                        onClick = { selectedDraft = draft }
                    )
                }
            }

            // Backward-compatible presentation-only items when passed explicitly in tests
            visibleLegacy.forEach { item ->
                item(key = item.id) {
                    Surface(
                        onClick = { selectedLegacy = item },
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surface
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 91.dp)
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Surface(shape = RoundedCornerShape(14.dp), color = Color.Transparent) {
                                Box(Modifier.size(62.dp, 68.dp), contentAlignment = Alignment.Center) {
                                    Group3Asset(
                                        if (item.artwork == "cart") "5991d.svg" else if (item.artwork == "bag") "4173e.svg" else "7c81c.svg",
                                        Modifier.fillMaxSize()
                                    )
                                }
                            }
                            Column(Modifier.weight(1f)) {
                                Text(item.title, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                Text(item.date, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (MoneyLensDesign.colors.isDark) MaterialTheme.colorScheme.primaryContainer else Color(0xFFF8E5EF)
                                ) {
                                    Text(
                                        if (item.processed) "Đã xử lý" else "Chưa xử lý",
                                        Modifier
                                            .widthIn(min = 92.dp)
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        textAlign = TextAlign.Center,
                                        fontSize = 9.5.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Group3Asset("0317e.svg", Modifier.size(6.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Group3Asset("5d539.svg", Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Ảnh chưa xử lý không tính vào chi tiêu.", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            item {
                Button(
                    onClick = onCapture,
                    colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .drawWithCache {
                            val gradient = Brush.linearGradient(
                                listOf(Color(0xFFE9ACBB), Color(0xFFD88EB0)),
                                end = Offset(size.width * 229.111f / 342f, size.height * 163.241f / 48f)
                            )
                            onDrawBehind {
                                drawRoundRect(gradient, cornerRadius = androidx.compose.ui.geometry.CornerRadius(15.dp.toPx()))
                            }
                        },
                    shape = RoundedCornerShape(15.dp)
                ) {
                    Group3Asset("76ad9.svg", Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text("Chụp ảnh mới", fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (sortSheet) {
        ModalBottomSheet(onDismissRequest = { sortSheet = false }) {
            Column(Modifier.padding(24.dp)) {
                Text("Sắp xếp", style = MaterialTheme.typography.titleLarge)
                MoneyLensTextButton(onClick = { newestFirst = true; sortSheet = false }) { Text("Mới nhất trước") }
                MoneyLensTextButton(onClick = { newestFirst = false; sortSheet = false }) { Text("Cũ nhất trước") }
            }
        }
    }

    selectedLegacy?.let { item ->
        ModalBottomSheet(onDismissRequest = { selectedLegacy = null }) {
            Column(Modifier.padding(24.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleLarge)
                Text("Bản xem trước mẫu. Bạn có thể chụp ảnh mới để lưu bản nháp thật.")
                MoneyLensTextButton(onClick = { selectedLegacy = null }) { Text("Đóng") }
            }
        }
    }

    selectedDraft?.let { draft ->
        ModalBottomSheet(onDismissRequest = { selectedDraft = null }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = draft.extractedTitle?.ifBlank { null }
                        ?: draft.productName
                        ?: draft.merchantName
                        ?: draft.scanType.labelVi,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Trạng thái: ${draft.buddyState.titleVi} · ${draft.amountSource.labelVi}",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                draft.suggestedAmount?.takeIf { it > 0L }?.let { amt ->
                    Text(
                        text = "Số tiền gợi ý: ${money(amt)}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                }

                val isLockedDraft = draft.confirmationState.isLockedForPayloadEdits
                if (draft.confirmationState == DraftConfirmationState.MEDIA_FINALIZATION_PENDING ||
                    draft.confirmationState.isOutcomeUnknown
                ) {
                    Text(
                        text = if (draft.confirmationState == DraftConfirmationState.MEDIA_FINALIZATION_PENDING) {
                            "Giao dịch đã tạo trên máy chủ; mở xem lại để hoàn tất lưu ảnh trước khi dọn bản nháp."
                        } else {
                            "Bản nháp đang chờ đối soát kết quả gửi trước; nội dung đã được khóa để tránh trùng giao dịch."
                        },
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Button(
                    onClick = {
                        val target = draft
                        selectedDraft = null
                        onOpenDraftReview?.invoke(target)
                    },
                    enabled = onOpenDraftReview != null && !isRerunningScan,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = when {
                            draft.confirmationState == DraftConfirmationState.MEDIA_FINALIZATION_PENDING -> "Hoàn tất lưu ảnh giao dịch"
                            draft.confirmationState.isOutcomeUnknown -> "Mở để đối soát kết quả"
                            else -> "Mở xem lại & xác nhận"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = {
                        if (isRerunningScan || isLockedDraft) return@OutlinedButton
                        isRerunningScan = true
                        scope.launch {
                            val categories = financeState.allCategories(txStore.transactions)
                                .filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }
                                .map { CategoryCandidate(categoryId = null, name = it.name, iconKey = it.icon) }
                            val historyRecords = if (accountKey == "local") {
                                txStore.transactions
                                    .filter { it.type == TransactionTypeUi.EXPENSE }
                                    .map {
                                        HistoricalPurchaseRecord(
                                            title = it.title,
                                            merchant = it.merchant,
                                            amount = it.amount,
                                            dateLabel = it.dateLabel,
                                            accountKey = "local"
                                        )
                                    }
                            } else emptyList()
                            val fresh = QuickScanEngine().runQuickScan(
                                context = context,
                                draftUuid = draft.draftUuid,
                                accountKey = draft.accountKey,
                                scanType = draft.scanType,
                                originalImagePath = draft.originalImagePath,
                                availableCategories = categories,
                                historyLookup = ScopedPurchaseHistoryLookup(accountKey, historyRecords),
                                extraRotationDegrees = draft.productFocus?.rotationDegrees ?: 0f,
                                productRoi = draft.productFocus?.takeIf { it.userSelected }?.roi
                            )
                            val merged = PriceIntelligenceEngine.mergePreservingUserEdits(draft, fresh)
                                .copy(confirmationState = DraftConfirmationState.SAVED_IN_INBOX)
                            inboxStore.saveOrUpdateDraft(merged)
                            selectedDraft = merged
                            isRerunningScan = false
                            noticeMessage = "Đã chạy lại Quick Scan cho bản nháp (giữ nguyên các trường bạn đã sửa)."
                        }
                    },
                    enabled = !isRerunningScan && !isLockedDraft,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(if (isRerunningScan) "Đang quét lại…" else "Chạy lại Quick Scan")
                }

                OutlinedButton(
                    onClick = {
                        scope.launch {
                            inboxStore.deleteDraft(draft.accountKey, draft.draftUuid)
                            selectedDraft = null
                            noticeMessage = "Đã xóa bản nháp và ảnh tạm khỏi Snap Inbox."
                        }
                    },
                    enabled = !isRerunningScan &&
                        draft.confirmationState != DraftConfirmationState.MEDIA_FINALIZATION_PENDING &&
                        !draft.confirmationState.isOutcomeUnknown,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Xóa bản nháp")
                }
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (showMemorySheet) {
        ModalBottomSheet(onDismissRequest = { showMemorySheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Bộ nhớ sản phẩm cá nhân", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    text = "Chỉ lưu các sản phẩm đã được bạn xác nhận giao dịch. Bạn có thể sửa hoặc xóa bất kỳ lúc nào.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (memoryLoading) {
                    CircularProgressIndicator()
                } else if (memoryError) {
                    Text("Không thể tải Bộ nhớ sản phẩm.")
                } else if (memoryEntries.isEmpty()) {
                    Text(
                        text = "Chưa có sản phẩm nào được ghi nhớ cho tài khoản này.",
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        memoryEntries.forEach { entry ->
                            item(key = entry.memoryId) {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = listOfNotNull(entry.productName, entry.packageSize).joinToString(" · "),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp
                                            )
                                            val meta = listOfNotNull(
                                                entry.brand,
                                                entry.variant,
                                                entry.barcodeValue?.let { "Mã $it" }
                                            ).joinToString(" · ")
                                            if (meta.isNotBlank()) {
                                                Text(meta, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            Text(
                                                text = if (entry.priceObservationCount > 0)
                                                    "Gần nhất: ${money(entry.lastConfirmedPrice)} · TB: ${money(entry.averageConfirmedPrice)} (${entry.priceObservationCount} lần)"
                                                    else "Chưa có lịch sử giá",
                                                fontSize = 11.5.sp,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            TextButton(onClick = { historyId = entry.memoryId }) { Text("Lịch sử giá") }
                                        }
                                        IconButton(onClick = { editingMemoryEntry = entry }) {
                                            Icon(Icons.Outlined.Edit, contentDescription = "Sửa sản phẩm")
                                        }
                                        IconButton(onClick = {
                                            scope.launch {
                                                productMemoryRepo.deleteEntry(accountKey, entry.memoryId)
                                                memoryEntries = productMemoryRepo.listEntries(accountKey)
                                                noticeMessage = "Đã xóa ${entry.productName} khỏi Bộ nhớ sản phẩm."
                                            }
                                        }) {
                                            Icon(Icons.Outlined.DeleteOutline, contentDescription = "Xóa sản phẩm", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }

    memoryEntries.firstOrNull { it.memoryId == historyId }?.let { entry ->
        if (editingObservation == null && deletingObservation == null) {
            ProductPriceHistory(entry, memoryEntries, { editingObservation = it },
                { deletingObservation = it }, { historyId = null })
        }
    }

    editingObservation?.let { observation ->
        var price by remember(observation.observationId) { mutableStateOf(observation.unitPrice.toPlainString()) }
        AlertDialog(
            onDismissRequest = { editingObservation = null },
            title = { Text("Sửa đơn giá trong lịch sử") },
            text = { OutlinedTextField(price, { price = it }, label = { Text("Đơn giá (VND)") }, singleLine = true) },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    val parsed = price.replace(',', '.').toBigDecimalOrNull()
                    try {
                        if (parsed != null && productMemoryRepo.updateObservation(accountKey, observation.memoryId,
                                observation.observationId, parsed)) {
                            memoryEntries = productMemoryRepo.listEntries(accountKey)
                            editingObservation = null
                        } else noticeMessage = "Đơn giá không hợp lệ."
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        noticeMessage = "Không thể lưu sửa đổi."
                    }
                }
            }) { Text("Lưu") } },
            dismissButton = { TextButton(onClick = { editingObservation = null }) { Text("Hủy") } }
        )
    }

    deletingObservation?.let { observation ->
        AlertDialog(
            onDismissRequest = { deletingObservation = null },
            title = { Text("Xóa lần ghi giá?") },
            text = { Text("Thao tác này chỉ áp dụng cho Bộ nhớ sản phẩm.") },
            confirmButton = { TextButton(onClick = {
                scope.launch {
                    try {
                        productMemoryRepo.deleteObservation(accountKey, observation.memoryId, observation.observationId)
                        memoryEntries = productMemoryRepo.listEntries(accountKey)
                        deletingObservation = null
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        noticeMessage = "Không thể xóa lần ghi giá."
                    }
                }
            }) { Text("Xóa") } },
            dismissButton = { TextButton(onClick = { deletingObservation = null }) { Text("Hủy") } }
        )
    }

    editingMemoryEntry?.let { target ->
        var editName by remember(target.memoryId) { mutableStateOf(target.productName) }
        var editBrand by remember(target.memoryId) { mutableStateOf(target.brand.orEmpty()) }
        var editVariant by remember(target.memoryId) { mutableStateOf(target.variant.orEmpty()) }
        var editSize by remember(target.memoryId) { mutableStateOf(target.packageSize.orEmpty()) }
        var editPrice by remember(target.memoryId) { mutableStateOf(target.lastConfirmedPrice.toString()) }

        AlertDialog(
            onDismissRequest = { editingMemoryEntry = null },
            title = { Text("Sửa Bộ nhớ sản phẩm", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editName, onValueChange = { editName = it }, label = { Text("Tên sản phẩm") }, singleLine = true)
                    OutlinedTextField(value = editBrand, onValueChange = { editBrand = it }, label = { Text("Thương hiệu") }, singleLine = true)
                    OutlinedTextField(value = editVariant, onValueChange = { editVariant = it }, label = { Text("Biến thể") }, singleLine = true)
                    OutlinedTextField(value = editSize, onValueChange = { editSize = it }, label = { Text("Quy cách / dung tích (vd: 180ml)") }, singleLine = true)
                    OutlinedTextField(value = editPrice, onValueChange = { editPrice = it.filter(Char::isDigit) }, label = { Text("Giá gần nhất (VND)") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val priceVal = editPrice.toLongOrNull() ?: 0L
                    if (editName.trim().isNotEmpty() && priceVal > 0L) {
                        scope.launch {
                            productMemoryRepo.updateEntry(
                                accountKey = accountKey,
                                memoryId = target.memoryId,
                                productName = editName,
                                brand = editBrand.ifBlank { null },
                                variant = editVariant.ifBlank { null },
                                packageSize = editSize.ifBlank { null },
                                lastConfirmedPrice = priceVal
                            )
                            memoryEntries = productMemoryRepo.listEntries(accountKey)
                            editingMemoryEntry = null
                            noticeMessage = "Đã cập nhật Bộ nhớ sản phẩm."
                        }
                    }
                }) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { editingMemoryEntry = null }) { Text("Hủy") }
            }
        )
    }

    noticeMessage?.let { msg ->
        MoneyLensNotice(msg) { noticeMessage = null }
    }
}

@Composable
private fun SnapInboxDraftRow(
    draft: SnapDraftResult,
    onClick: () -> Unit
) {
    val thumbPath = draft.thumbnailPath ?: draft.originalImagePath
    val thumbBitmap by produceState<ImageBitmap?>(initialValue = null, thumbPath) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val f = File(thumbPath)
                if (!f.isFile || f.length() == 0L) return@runCatching null
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(f.absolutePath, opts)?.asImageBitmap()
            }.getOrNull()
        }
    }

    val titleText = draft.extractedTitle?.ifBlank { null }
        ?: draft.productName
        ?: draft.merchantName
        ?: draft.scanType.labelVi
    val dateStr = remember(draft.updatedAtMillis) {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(draft.updatedAtMillis))
    }
    val amountText = draft.suggestedAmount?.takeIf { it > 0L }?.let { money(it) } ?: "Chưa rõ giá"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("snap-inbox-draft-${draft.draftUuid}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 92.dp)
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp, 68.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbBitmap
                if (bmp != null) {
                    Image(
                        bitmap = bmp,
                        contentDescription = titleText,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (draft.scanType == SmartSnapScanType.RECEIPT) Icons.Outlined.DocumentScanner else Icons.Outlined.ShoppingBag,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = titleText,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${draft.scanType.labelVi} · $dateStr",
                    fontSize = 10.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (badgeText, badgeBg, badgeFg) = when {
                        draft.confirmationState == DraftConfirmationState.MEDIA_FINALIZATION_PENDING -> Triple(
                            "Chờ hoàn tất ảnh",
                            Color(0xFFE7F1F8),
                            Color(0xFF1F4E79)
                        )
                        draft.confirmationState.isOutcomeUnknown -> Triple(
                            "Chờ đối soát",
                            Color(0xFFFCE8E6),
                            Color(0xFFA5281B)
                        )
                        draft.confirmationState == DraftConfirmationState.DEFINITELY_REJECTED -> Triple(
                            "Bị từ chối · Sửa để gửi lại",
                            Color(0xFFFCE8E6),
                            Color(0xFFA5281B)
                        )
                        draft.confirmationState == DraftConfirmationState.FEATURE_DISABLED -> Triple(
                            "Máy chủ tạm tắt xác nhận",
                            Color(0xFFFCEDCD),
                            Color(0xFF8A5400)
                        )
                        draft.confirmationState == DraftConfirmationState.REQUIRES_ONLINE_AUTH -> Triple(
                            "Cần mạng / đăng nhập",
                            Color(0xFFFCEDCD),
                            Color(0xFF8A5400)
                        )
                        draft.isProcessedForInbox -> Triple(
                            "Đã đọc · $amountText",
                            Color(0xFFE5F5ED),
                            Color(0xFF1B6B40)
                        )
                        else -> Triple(
                            draft.buddyState.titleVi,
                            Color(0xFFFCEDCD),
                            Color(0xFF8A5400)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = badgeBg
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Group3Asset("0317e.svg", Modifier.size(6.dp, 12.dp), MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
