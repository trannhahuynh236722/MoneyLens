package com.moneylens.app.ui.screens.transaction.remote

import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.rememberBuddyTask
import androidx.compose.runtime.SideEffect

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.TransactionRequest
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.rememberIsOnline
import com.moneylens.app.data.sync.TransactionSyncCoordinator
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesViewModel
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.form.ADD_TRANSACTION_QUICK_AMOUNTS
import com.moneylens.app.ui.screens.transaction.form.AddTransactionAmountCard
import com.moneylens.app.ui.screens.transaction.form.AddTransactionAttachmentCard
import com.moneylens.app.ui.screens.transaction.form.AddTransactionInfoCard
import com.moneylens.app.ui.screens.transaction.form.AddTransactionMethod
import com.moneylens.app.ui.screens.transaction.form.AddTransactionMethodSelector
import com.moneylens.app.ui.screens.transaction.form.AddTransactionSaveButton
import com.moneylens.app.ui.screens.transaction.form.AddTransactionTypeSegmentedControl
import com.moneylens.app.ui.screens.transaction.form.AddTransactionV2Header
import com.moneylens.app.ui.screens.transaction.form.MAX_REMOTE_TRANSACTION_AMOUNT
import com.moneylens.app.ui.screens.transaction.form.sanitizeRemoteAmountInput
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RemoteTransactionFormScreen(
    transactionId: Long? = null,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onOpenProductScan: (() -> Unit)? = null,
    onOpenReceiptScan: (() -> Unit)? = null,
    viewModel: RemoteTransactionCrudViewModel = viewModel(),
    categoriesViewModel: RemoteFinanceCategoriesViewModel? =
        if (LocalViewModelStoreOwner.current != null) viewModel() else null,
    remoteCategoriesOverride: List<RemoteFinanceCategory>? = null,
    isOnlineOverride: Boolean? = null
) {
    val isEdit = transactionId != null
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val colors = MoneyLensDesign.colors

    var title by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var amountSelectionStart by rememberSaveable { mutableIntStateOf(0) }
    var amountSelectionEnd by rememberSaveable { mutableIntStateOf(0) }
    var transactionType by rememberSaveable { mutableStateOf("EXPENSE") }
    var categoryIdText by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var selectedDate by remember { mutableStateOf(LocalDate.now()) }
    var selectedTime by remember { mutableStateOf(LocalTime.now().withNano(0)) }

    var isLoadedFromRemote by rememberSaveable { mutableStateOf(false) }
    var originalSourceType by rememberSaveable { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val buddyTask = rememberBuddyTask(BuddyTaskScreen.FORM)
    var chooseCategory by rememberSaveable { mutableStateOf(false) }
    var manualCatInput by rememberSaveable { mutableStateOf("") }

    val amountFocusRequester = remember { FocusRequester() }
    var isAmountFocused by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.isImeVisible

    fun dismissFocusAndKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    BackHandler(enabled = isImeVisible || isAmountFocused) {
        dismissFocusAndKeyboard()
    }

    val detailState by viewModel.detailState.collectAsState()
    val mutationState by viewModel.mutationState.collectAsState()
    val liveOnline by rememberIsOnline()
    val isOnline = isOnlineOverride ?: liveOnline

    val categoriesUiState = categoriesViewModel?.uiState?.collectAsState()?.value
    val availableCategories = remember(remoteCategoriesOverride, categoriesUiState) {
        remoteCategoriesOverride
            ?: (categoriesUiState as? RemoteFinanceCategoriesUiState.Success)?.categories
            ?: emptyList()
    }

    LaunchedEffect(Unit) {
        viewModel.checkSession()
        if (remoteCategoriesOverride == null) {
            categoriesViewModel?.checkSessionAndLoad()
        }
    }

    LaunchedEffect(transactionId) {
        if (transactionId != null && !isLoadedFromRemote) {
            viewModel.loadDetail(transactionId)
        }
    }

    LaunchedEffect(detailState) {
        if (isEdit) {
            when (val state = detailState) {
                is RemoteDetailUiState.Success -> {
                    if (!isLoadedFromRemote) {
                        val tx = state.transaction
                        title = tx.title
                        val loadedAmount = tx.amount.toPlainString()
                        amountText = loadedAmount
                        amountSelectionStart = loadedAmount.length
                        amountSelectionEnd = loadedAmount.length
                        transactionType = tx.transactionType
                        categoryIdText = tx.categoryId?.toString() ?: ""
                        note = tx.note ?: ""
                        selectedDate = tx.transactionDate.toLocalDate()
                        selectedTime = tx.transactionDate.toLocalTime()
                        originalSourceType = tx.sourceType
                        isLoadedFromRemote = true
                    }
                }
                is RemoteDetailUiState.AuthenticationRequired -> {
                    title = ""
                    amountText = ""
                    amountSelectionStart = 0
                    amountSelectionEnd = 0
                    categoryIdText = ""
                    note = ""
                    originalSourceType = null
                    isLoadedFromRemote = false
                    errorMessage = "Phiên làm việc đã hết hạn. Vui lòng đăng nhập lại."
                }
                is RemoteDetailUiState.SessionChanged -> {
                    title = ""
                    amountText = ""
                    amountSelectionStart = 0
                    amountSelectionEnd = 0
                    categoryIdText = ""
                    note = ""
                    originalSourceType = null
                    isLoadedFromRemote = false
                    errorMessage = "Phiên làm việc đã thay đổi. Vui lòng đăng nhập lại."
                }
                is RemoteDetailUiState.NotFound -> {
                    errorMessage = "Không tìm thấy giao dịch trên máy chủ."
                }
                is RemoteDetailUiState.Forbidden -> {
                    errorMessage = "Bạn không có quyền truy cập giao dịch này."
                }
                is RemoteDetailUiState.NetworkError -> {
                    errorMessage = "Lỗi kết nối mạng khi tải chi tiết giao dịch."
                }
                is RemoteDetailUiState.ServerError -> {
                    errorMessage = "Lỗi máy chủ (${state.statusCode})."
                }
                else -> {}
            }
        }
    }

    LaunchedEffect(mutationState) {
        when (val state = mutationState) {
            is RemoteMutationUiState.Success -> {
                state.transaction?.let { buddyTask?.saved() }
                viewModel.resetMutationState()
                onSave()
            }
            is RemoteMutationUiState.ValidationError -> errorMessage = state.message
            is RemoteMutationUiState.NetworkError -> {
                errorMessage = if (state.isCreate) {
                    "Lỗi kết nối mạng khi tạo giao dịch. Giao dịch có thể đã được tạo trên máy chủ. Vui lòng kiểm tra lại danh sách máy chủ trước khi thử lại."
                } else {
                    "Lỗi kết nối mạng khi cập nhật giao dịch. Vui lòng kiểm tra lại kết nối."
                }
            }
            is RemoteMutationUiState.ServerError -> errorMessage = "Lỗi máy chủ (${state.statusCode})."
            is RemoteMutationUiState.AuthenticationRequired -> errorMessage = "Phiên làm việc đã hết hạn. Vui lòng đăng nhập lại."
            is RemoteMutationUiState.NonManualEditRejected -> errorMessage = "Chỉ giao dịch NHẬP TAY (MANUAL) mới có thể chỉnh sửa."
            is RemoteMutationUiState.NotFound -> errorMessage = "Không tìm thấy giao dịch trên máy chủ."
            else -> {}
        }
    }

    val isSaving = mutationState is RemoteMutationUiState.InProgress
    val buddyPhase = when {
        isSaving -> BuddyTaskPhase.PROCESSING
        errorMessage != null -> BuddyTaskPhase.ERROR
        else -> null
    }
    // The mutation effect delivers the commit before releasing the processing task.
    if (mutationState !is RemoteMutationUiState.Success) {
        SideEffect { buddyTask?.show(buddyPhase) }
    }
    val canInteract = !isEdit || (isLoadedFromRemote && originalSourceType == "MANUAL")
    val selectedTypeUi = if (transactionType == "INCOME") TransactionTypeUi.INCOME else TransactionTypeUi.EXPENSE
    val targetRemoteCatType = if (transactionType == "INCOME") RemoteCategoryType.INCOME else RemoteCategoryType.EXPENSE
    val parsedCategoryId = categoryIdText.toLongOrNull()?.takeIf { it > 0L }
    val matchedCategory = remember(availableCategories, parsedCategoryId) {
        parsedCategoryId?.let { id -> availableCategories.find { it.categoryId == id } }
    }

    val amountFieldValue = TextFieldValue(
        text = amountText,
        selection = TextRange(
            amountSelectionStart.coerceIn(0, amountText.length),
            amountSelectionEnd.coerceIn(0, amountText.length)
        )
    )

    val dateLabel = remember(selectedDate) {
        selectedDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
    }
    val timeLabel = remember(selectedTime) {
        selectedTime.format(DateTimeFormatter.ofPattern("HH:mm"))
    }
    val methodLabel = when (originalSourceType) {
        "RECEIPT_OCR" -> "Quét hóa đơn (OCR)"
        "PRODUCT_SCAN" -> "Chụp sản phẩm"
        "MANUAL", null -> "Thủ công (Máy chủ)"
        else -> originalSourceType.orEmpty()
    }

    MoneyLensBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AddTransactionV2Header(
                isEdit = isEdit,
                isRemoteMode = true,
                isOnline = isOnline,
                onBack = {
                    dismissFocusAndKeyboard()
                    onBack()
                }
            )

            if (isEdit && detailState is RemoteDetailUiState.Loading) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.cardSurface,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.primaryAccessible
                        )
                        Text(
                            text = "Đang tải chi tiết giao dịch từ máy chủ…",
                            fontSize = 12.5.sp,
                            color = colors.textSecondary
                        )
                    }
                }
            } else if (isEdit && isLoadedFromRemote && originalSourceType != "MANUAL") {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.expenseSurface,
                    border = BorderStroke(1.dp, colors.expenseText.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Giao dịch nguồn $methodLabel chỉ xem",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.expenseText
                        )
                        Text(
                            text = "Chỉ giao dịch NHẬP TAY (MANUAL) mới có thể chỉnh sửa trên máy chủ.",
                            fontSize = 12.sp,
                            color = colors.textPrimary
                        )
                    }
                }
            }

            if (!isEdit) {
                AddTransactionMethodSelector(
                    activeMethod = AddTransactionMethod.MANUAL,
                    onSelectProductScan = {
                        dismissFocusAndKeyboard()
                        if (onOpenProductScan != null) {
                            onOpenProductScan()
                        } else {
                            errorMessage = "Mở màn hình Camera để chụp sản phẩm."
                        }
                    },
                    onSelectReceiptScan = {
                        dismissFocusAndKeyboard()
                        if (onOpenReceiptScan != null) {
                            onOpenReceiptScan()
                        } else {
                            errorMessage = "Mở màn hình Camera để quét hóa đơn."
                        }
                    },
                    onSelectManual = {
                        dismissFocusAndKeyboard()
                    }
                )
            }

            AddTransactionTypeSegmentedControl(
                selectedType = selectedTypeUi,
                enabled = canInteract,
                onSelectType = { newTypeUi ->
                    dismissFocusAndKeyboard()
                    val newTypeStr = if (newTypeUi == TransactionTypeUi.INCOME) "INCOME" else "EXPENSE"
                    if (newTypeStr != transactionType) {
                        transactionType = newTypeStr
                        val expectedCatType =
                            if (newTypeStr == "INCOME") RemoteCategoryType.INCOME else RemoteCategoryType.EXPENSE
                        if (matchedCategory != null && matchedCategory.type != expectedCatType) {
                            categoryIdText = ""
                        }
                    }
                }
            )

            AddTransactionAmountCard(
                amountValue = amountFieldValue,
                onAmountValueChange = { newValue ->
                    val sanitized = sanitizeRemoteAmountInput(newValue.text, amountText)
                    val newSelection = if (sanitized == newValue.text) {
                        newValue.selection
                    } else {
                        val cursor = sanitized.length
                        TextRange(cursor)
                    }
                    amountText = sanitized
                    amountSelectionStart = newSelection.start
                    amountSelectionEnd = newSelection.end
                },
                allowDecimal = true,
                enabled = canInteract,
                isAmountFocused = isAmountFocused,
                onFocusChanged = { focused -> isAmountFocused = focused },
                focusRequester = amountFocusRequester,
                onRequestFocusAndKeyboard = {
                    if (canInteract) {
                        amountFocusRequester.requestFocus()
                        keyboardController?.show()
                    }
                },
                onDoneIme = {
                    dismissFocusAndKeyboard()
                },
                suggestions = ADD_TRANSACTION_QUICK_AMOUNTS,
                onSelectSuggestion = { suggested ->
                    if (canInteract) {
                        dismissFocusAndKeyboard()
                        val rawSuggested = suggested.toString()
                        amountText = rawSuggested
                        amountSelectionStart = rawSuggested.length
                        amountSelectionEnd = rawSuggested.length
                    }
                }
            )

            AddTransactionInfoCard(
                title = title,
                onTitleChange = { if (it.length <= 180) title = it },
                titleLabel = "Tiêu đề giao dịch *",
                titlePlaceholder = "Ví dụ: Ăn trưa, Tiền lương...",
                categoryText = when {
                    matchedCategory != null -> matchedCategory.name
                    parsedCategoryId != null -> "Danh mục #$parsedCategoryId"
                    else -> "Không chọn danh mục"
                },
                categoryLeading = null,
                onCategoryClick = {
                    if (canInteract) {
                        dismissFocusAndKeyboard()
                        manualCatInput = categoryIdText
                        chooseCategory = true
                    }
                },
                walletText = if (isEdit) "Chỉnh sửa ví ở màn Chi tiết" else "Chưa gắn ví khi tạo mới",
                walletSubtext = "Chế độ máy chủ hỗ trợ gắn ví sau khi tạo tại chi tiết giao dịch.",
                onWalletClick = {
                    dismissFocusAndKeyboard()
                    errorMessage = "Chế độ máy chủ chưa hỗ trợ chọn ví trực tiếp trên biểu mẫu. Bạn có thể gắn ví tại màn Chi tiết giao dịch sau khi lưu."
                },
                onTransferClick = null,
                dateText = dateLabel,
                onDateClick = {
                    if (canInteract) {
                        dismissFocusAndKeyboard()
                        DatePickerDialog(
                            context,
                            { _, year, month, dayOfMonth ->
                                selectedDate = LocalDate.of(year, month + 1, dayOfMonth)
                            },
                            selectedDate.year,
                            selectedDate.monthValue - 1,
                            selectedDate.dayOfMonth
                        ).show()
                    }
                },
                timeText = timeLabel,
                onTimeClick = {
                    if (canInteract) {
                        dismissFocusAndKeyboard()
                        TimePickerDialog(
                            context,
                            { _, hourOfDay, minute ->
                                selectedTime = LocalTime.of(hourOfDay, minute, 0)
                            },
                            selectedTime.hour,
                            selectedTime.minute,
                            true
                        ).show()
                    }
                },
                methodText = methodLabel,
                note = note,
                onNoteChange = { if (it.length <= 255) note = it },
                enabled = canInteract
            )

            AddTransactionAttachmentCard(
                isEdit = isEdit,
                originalHasImage = false,
                isRemoteMode = true,
                attachmentPath = null,
                enabled = false,
                onPickFromGallery = {},
                onCaptureWithCamera = {},
                onRemoveAttachment = {}
            )

            AddTransactionSaveButton(
                text = when {
                    isEdit -> "Lưu thay đổi máy chủ"
                    isOnline -> "Tạo giao dịch máy chủ"
                    else -> "Lưu tạm (chờ đồng bộ)"
                },
                isSaving = isSaving,
                enabled = !isSaving && canInteract,
                onClick = {
                    if (isSaving || !canInteract) return@AddTransactionSaveButton
                    dismissFocusAndKeyboard()

                    val trimmedTitle = title.trim()
                    if (trimmedTitle.isBlank()) {
                        errorMessage = "Tiêu đề không được để trống."
                        return@AddTransactionSaveButton
                    }
                    val parsedAmount = try {
                        val dec = BigDecimal(amountText.trim())
                        if (dec.signum() <= 0) {
                            errorMessage = "Số tiền phải lớn hơn 0."
                            return@AddTransactionSaveButton
                        }
                        if (dec > MAX_REMOTE_TRANSACTION_AMOUNT) {
                            errorMessage = "Số tiền vượt quá giới hạn cho phép."
                            return@AddTransactionSaveButton
                        }
                        dec.setScale(2, RoundingMode.UNNECESSARY)
                    } catch (_: Exception) {
                        errorMessage = "Số tiền không hợp lệ. Vui lòng nhập số dương với tối đa 2 chữ số thập phân."
                        return@AddTransactionSaveButton
                    }

                    val parsedCatId = categoryIdText.toLongOrNull()?.takeIf { it > 0L }
                    val fullDateTime = LocalDateTime.of(selectedDate, selectedTime)

                    val request = TransactionRequest(
                        transactionType = transactionType,
                        title = trimmedTitle,
                        amount = parsedAmount,
                        transactionDate = fullDateTime,
                        categoryId = parsedCatId,
                        note = note.trim().ifBlank { null }
                    )

                    if (isEdit) {
                        if (transactionId == null || !isLoadedFromRemote || originalSourceType != "MANUAL") {
                            errorMessage = "Chỉ giao dịch NHẬP TAY (MANUAL) đã tải thành công mới có thể chỉnh sửa."
                            return@AddTransactionSaveButton
                        }
                        buddyTask?.show(BuddyTaskPhase.PROCESSING)
                        viewModel.updateTransaction(transactionId, originalSourceType, request)
                    } else if (isOnline) {
                        buddyTask?.show(BuddyTaskPhase.PROCESSING)
                        viewModel.createTransaction(request)
                    } else {
                        val session = AuthSessionStore.snapshotOrNull()
                        if (session == null) {
                            errorMessage = "Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại."
                            return@AddTransactionSaveButton
                        }
                        TransactionSyncCoordinator.enqueueOfflineTransaction(
                            context = context,
                            userId = session.userId,
                            request = request
                        )
                        onSave()
                    }
                }
            )

            Spacer(Modifier.height(22.dp))
        }
    }

    errorMessage?.let { msg ->
        MoneyLensNotice(msg) {
            errorMessage = null
            viewModel.resetMutationState()
        }
    }

    if (chooseCategory) {
        val filteredCategories = remember(availableCategories, targetRemoteCatType) {
            availableCategories.filter { it.type == targetRemoteCatType && !it.archived }
        }
        ModalBottomSheet(
            onDismissRequest = { chooseCategory = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.cardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Chọn danh mục máy chủ",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )

                Surface(
                    onClick = {
                        categoryIdText = ""
                        chooseCategory = false
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = if (parsedCategoryId == null) colors.lightBlueSurface else colors.inputSurface,
                    border = BorderStroke(
                        1.dp,
                        if (parsedCategoryId == null) colors.interactiveBorder else colors.border
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Không chọn danh mục",
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }

                filteredCategories.forEach { cat ->
                    val isSelected = parsedCategoryId == cat.categoryId
                    Surface(
                        onClick = {
                            categoryIdText = cat.categoryId.toString()
                            chooseCategory = false
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) colors.lightBlueSurface else colors.inputSurface,
                        border = BorderStroke(1.dp, if (isSelected) colors.interactiveBorder else colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = cat.name,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary
                            )
                            Text(
                                text = "#${cat.categoryId}",
                                fontSize = 12.sp,
                                color = colors.textSecondary
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = manualCatInput,
                        onValueChange = { input ->
                            if (input.all { it.isDigit() }) manualCatInput = input
                        },
                        label = { Text("Hoặc nhập mã danh mục") },
                        placeholder = { Text("VD: 12") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val clean = manualCatInput.toLongOrNull()?.takeIf { it > 0L }?.toString().orEmpty()
                            categoryIdText = clean
                            chooseCategory = false
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.primaryDustyBlue,
                            contentColor = colors.onPrimary
                        )
                    ) {
                        Text("Chọn", fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
