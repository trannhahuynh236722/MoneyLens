/** Biểu mẫu thêm hoặc sửa giao dịch, kèm thông tin hóa đơn và tệp đính kèm. */
package com.moneylens.app.ui.screens.transaction.form

import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.rememberBuddyTask
import androidx.compose.runtime.SideEffect

import android.Manifest
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.defaultExpenseName
import com.moneylens.app.data.walletBalance
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.components.MoneyLensTextButton
import com.moneylens.app.ui.screens.finance.CategoryBadge
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import com.moneylens.app.ui.theme.MoneyLensTheme
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * Nhận mã giao dịch tùy chọn, danh mục ban đầu và callback điều hướng; nạp bản nháp, kiểm tra dữ liệu
 * rồi lưu giao dịch cùng thông tin mặt hàng và ảnh nếu có.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManHinhBieuMauGiaoDich(
    transactionId: Long? = null,
    initialCategory: String = "",
    onBack: () -> Unit,
    onSave: () -> Unit,
    onTransfer: (() -> Unit)? = null,
    onManageWallets: (() -> Unit)? = null,
    onOpenProductScan: (() -> Unit)? = null,
    onOpenReceiptScan: (() -> Unit)? = null
) {
    val store = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()
    val categories = financeState.allCategories(store.transactions)
    val draftId = rememberSaveable { transactionId ?: System.currentTimeMillis() }

    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val colors = MoneyLensDesign.colors
    val isEdit = transactionId != null

    val dateFormat = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    var selectedWalletId by rememberSaveable { mutableStateOf<String?>(null) }
    var chooseWallet by rememberSaveable { mutableStateOf(false) }
    var recordTime by rememberSaveable { mutableStateOf("00:00") }
    var recordIcon by rememberSaveable { mutableStateOf("food") }
    var originalHasImage by rememberSaveable { mutableStateOf(false) }
    var missingTransaction by rememberSaveable { mutableStateOf(false) }

    var title by rememberSaveable { mutableStateOf("") }
    // Raw numeric digits only (e.g. "10000"), never contains dot separators.
    var amount by rememberSaveable { mutableStateOf("") }
    var amountSelectionStart by rememberSaveable { mutableIntStateOf(0) }
    var amountSelectionEnd by rememberSaveable { mutableIntStateOf(0) }
    var category by rememberSaveable { mutableStateOf(initialCategory) }
    var userEditedCategory by rememberSaveable { mutableStateOf(false) }
    var type by rememberSaveable { mutableStateOf(TransactionTypeUi.EXPENSE) }
    var date by rememberSaveable { mutableStateOf(LocalDate.now().format(dateFormat)) }
    var note by rememberSaveable { mutableStateOf("") }
    var draftAttachmentPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCameraCapturePath by rememberSaveable { mutableStateOf<String?>(null) }
    var initialized by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveCompleted by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val buddyTask = rememberBuddyTask(BuddyTaskScreen.FORM)
    val buddyPhase = when {
        saving -> BuddyTaskPhase.PROCESSING
        error != null -> BuddyTaskPhase.ERROR
        else -> null
    }
    SideEffect { buddyTask?.show(buddyPhase) }
    var chooseCategory by rememberSaveable { mutableStateOf(false) }

    val amountFocusRequester = remember { FocusRequester() }
    var isAmountFocused by remember { mutableStateOf(false) }
    val isImeVisible = WindowInsets.isImeVisible

    fun dismissFocusAndKeyboard() {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    // System Back hides IME / clears amount focus first without discarding screen
    BackHandler(enabled = isImeVisible || isAmountFocused) {
        dismissFocusAndKeyboard()
    }

    val editTargetPresent = transactionId == null || store.transactions.any { it.id == transactionId }
    LaunchedEffect(store.loading, finance?.loading, transactionId, editTargetPresent) {
        if (!store.loading && finance?.loading != true) {
            if (!initialized) {
                val loaded = loadTransactionFormInitialState(
                    transactionId = transactionId,
                    initialCategory = initialCategory,
                    transactions = store.transactions,
                    financeState = financeState,
                    defaultDate = LocalDate.now().format(dateFormat)
                )
                title = loaded.title
                amount = loaded.amount
                amountSelectionStart = loaded.amount.length
                amountSelectionEnd = loaded.amount.length
                category = loaded.category
                type = loaded.type
                date = loaded.date
                note = loaded.note
                recordTime = loaded.recordTime
                recordIcon = loaded.recordIcon
                selectedWalletId = loaded.selectedWalletId
                originalHasImage = loaded.hasImage
                missingTransaction = loaded.missingTransaction
                initialized = true
            } else if (transactionId != null && !editTargetPresent && !saveCompleted) {
                missingTransaction = true
            }
        }
    }

    val hasActivityResultOwner = LocalActivityResultRegistryOwner.current != null

    val galleryLauncher = if (hasActivityResultOwner) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia()
        ) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val copied = copyUriToDraftAttachment(context, uri, draftId)
                if (copied != null) {
                    draftAttachmentPath?.takeIf { it != copied }?.let { old -> runCatching { File(old).delete() } }
                    draftAttachmentPath = copied
                } else {
                    error = "Không đọc được ảnh đã chọn từ thư viện."
                }
            }
        }
    } else null

    val takePictureLauncher = if (hasActivityResultOwner) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.TakePicture()
        ) { success ->
            val capturedPath = pendingCameraCapturePath
            pendingCameraCapturePath = null
            if (success && !capturedPath.isNullOrBlank() && File(capturedPath).let { it.isFile && it.length() > 0L }) {
                draftAttachmentPath?.takeIf { it != capturedPath }?.let { old -> runCatching { File(old).delete() } }
                draftAttachmentPath = capturedPath
            } else if (!capturedPath.isNullOrBlank()) {
                runCatching { File(capturedPath).delete() }
            }
        }
    } else null

    fun launchCameraCapture() {
        val launcher = takePictureLauncher
        if (launcher == null) {
            error = "Không thể mở Camera trong ngữ cảnh hiện tại."
            return
        }
        val hasHardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        if (!hasHardware) {
            error = "Thiết bị không hỗ trợ Camera."
            return
        }
        val started = runCatching {
            val dir = File(context.cacheDir, "draft_attachments").apply { if (!exists()) mkdirs() }
            val photoFile = File(dir, "cam_${draftId}_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", photoFile)
            pendingCameraCapturePath = photoFile.absolutePath
            launcher.launch(uri)
        }.isSuccess
        if (!started) {
            pendingCameraCapturePath?.let { path -> runCatching { File(path).delete() } }
            pendingCameraCapturePath = null
            error = "Không thể mở Camera trên thiết bị này."
        }
    }

    val cameraPermissionLauncher = if (hasActivityResultOwner) {
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                launchCameraCapture()
            } else {
                error = "Bạn cần cấp quyền Camera để chụp ảnh đính kèm."
            }
        }
    } else null

    val formReady = !store.loading && finance?.loading != true && store.error == null && !missingTransaction
    val amountFieldValue = TextFieldValue(
        text = amount,
        selection = TextRange(
            amountSelectionStart.coerceIn(0, amount.length),
            amountSelectionEnd.coerceIn(0, amount.length)
        )
    )

    val displayedAttachmentPath = remember(originalHasImage, transactionId, draftAttachmentPath, context) {
        if (originalHasImage && transactionId != null) {
            File(context.filesDir, "receipts/receipt_${transactionId}.jpg").absolutePath
        } else {
            draftAttachmentPath
        }
    }

    val activeCategoryObj = remember(categories, category, type) {
        categories.find { it.type == type && it.name == category }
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
                isRemoteMode = false,
                isOnline = false,
                onBack = {
                    dismissFocusAndKeyboard()
                    onBack()
                }
            )

            if (missingTransaction) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.expenseSurface,
                    border = BorderStroke(1.dp, colors.expenseText.copy(alpha = 0.35f))
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Không tìm thấy giao dịch cần chỉnh sửa.",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.expenseText
                        )
                        Text(
                            text = "Giao dịch này không còn tồn tại hoặc đã bị xóa. Không thể lưu thay đổi.",
                            fontSize = 12.sp,
                            color = colors.textPrimary
                        )
                        OutlinedButton(onClick = onBack) { Text("Quay lại") }
                    }
                }
            } else if (store.error != null) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.expenseSurface,
                    border = BorderStroke(1.dp, colors.expenseText.copy(alpha = 0.35f))
                ) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = store.error!!,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.expenseText
                        )
                        OutlinedButton(onClick = onBack) { Text("Quay lại") }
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
                            error = "Mở màn hình Camera để chụp sản phẩm."
                        }
                    },
                    onSelectReceiptScan = {
                        dismissFocusAndKeyboard()
                        if (onOpenReceiptScan != null) {
                            onOpenReceiptScan()
                        } else {
                            error = "Mở màn hình Camera để quét hóa đơn."
                        }
                    },
                    onSelectManual = {
                        dismissFocusAndKeyboard()
                    }
                )
            }

            AddTransactionTypeSegmentedControl(
                selectedType = type,
                enabled = !missingTransaction,
                onSelectType = { newType ->
                    dismissFocusAndKeyboard()
                    if (newType != type) {
                        type = newType
                        if (categories.none { it.type == newType && it.name == category && !it.archived }) {
                            category = if (newType == TransactionTypeUi.EXPENSE) {
                                financeState.defaultExpenseName(store.transactions)
                            } else {
                                categories.firstOrNull { it.type == TransactionTypeUi.INCOME && !it.archived }?.name
                                    ?: "Thu nhập"
                            }
                        }
                        if (!isEdit) {
                            recordIcon = categories.find { it.type == newType && it.name == category }?.icon
                                ?: if (newType == TransactionTypeUi.INCOME) "wallet" else "food"
                        }
                    }
                }
            )

            AddTransactionAmountCard(
                amountValue = amountFieldValue,
                onAmountValueChange = { newValue ->
                    val sanitized = sanitizeLocalAmountInput(newValue.text, amount)
                    val newSelection = if (sanitized == newValue.text) {
                        newValue.selection
                    } else {
                        val prefixRaw = newValue.text.take(newValue.selection.end.coerceIn(0, newValue.text.length))
                        val digitsRaw = prefixRaw.filter(Char::isDigit)
                        val cleanPrefix = digitsRaw.trimStart('0')
                        val target = cleanPrefix.length.coerceIn(0, sanitized.length)
                        TextRange(target)
                    }
                    amount = sanitized
                    amountSelectionStart = newSelection.start
                    amountSelectionEnd = newSelection.end
                },
                allowDecimal = false,
                enabled = !missingTransaction,
                isAmountFocused = isAmountFocused,
                onFocusChanged = { focused -> isAmountFocused = focused },
                focusRequester = amountFocusRequester,
                onRequestFocusAndKeyboard = {
                    if (!missingTransaction) {
                        amountFocusRequester.requestFocus()
                        keyboardController?.show()
                    }
                },
                onDoneIme = {
                    dismissFocusAndKeyboard()
                },
                suggestions = ADD_TRANSACTION_QUICK_AMOUNTS,
                onSelectSuggestion = { suggested ->
                    if (!missingTransaction) {
                        dismissFocusAndKeyboard()
                        val rawSuggested = suggested.toString()
                        amount = rawSuggested
                        amountSelectionStart = rawSuggested.length
                        amountSelectionEnd = rawSuggested.length
                    }
                }
            )

            AddTransactionInfoCard(
                title = title,
                onTitleChange = {
                    title = it
                    if (!userEditedCategory && type == TransactionTypeUi.EXPENSE && it.isNotBlank()) {
                        val matched = com.moneylens.app.data.CategoryAutoMatcher.matchToCategoryName(it)
                        if (matched != null) {
                            val activeCat = categories.find { cat -> cat.type == TransactionTypeUi.EXPENSE && !cat.archived && cat.name.equals(matched, ignoreCase = true) }
                            if (activeCat != null) {
                                category = activeCat.name
                                if (!isEdit) {
                                    recordIcon = activeCat.icon
                                }
                            }
                        }
                    }
                },
                titleLabel = "Tên giao dịch (tuỳ chọn)",
                titlePlaceholder = category.ifBlank { "Ví dụ: Ăn trưa, Cà phê..." },
                categoryText = category.ifBlank { "Chọn danh mục" },
                categoryLeading = activeCategoryObj?.let { cat ->
                    { CategoryBadge(cat, Modifier.size(34.dp)) }
                },
                onCategoryClick = {
                    if (!missingTransaction) {
                        dismissFocusAndKeyboard()
                        chooseCategory = true
                    }
                },
                walletText = financeState.wallets.find { it.id == selectedWalletId }?.name ?: "Chưa gắn ví",
                walletSubtext = null,
                onWalletClick = {
                    if (!missingTransaction) {
                        dismissFocusAndKeyboard()
                        chooseWallet = true
                    }
                },
                onTransferClick = if (!isEdit && onTransfer != null) {
                    {
                        dismissFocusAndKeyboard()
                        onTransfer()
                    }
                } else null,
                dateText = date,
                onDateClick = {
                    if (!missingTransaction) {
                        dismissFocusAndKeyboard()
                        val parsed = runCatching { LocalDate.parse(date, dateFormat) }.getOrDefault(LocalDate.now())
                        DatePickerDialog(
                            context,
                            { _, year, month, dayOfMonth ->
                                date = LocalDate.of(year, month + 1, dayOfMonth).format(dateFormat)
                            },
                            parsed.year,
                            parsed.monthValue - 1,
                            parsed.dayOfMonth
                        ).show()
                    }
                },
                timeText = null,
                onTimeClick = null,
                methodText = if (originalHasImage) "Hóa đơn đã chụp" else "Thủ công",
                note = note,
                onNoteChange = { note = it },
                enabled = !missingTransaction
            )

            AddTransactionAttachmentCard(
                isEdit = isEdit,
                originalHasImage = originalHasImage,
                isRemoteMode = false,
                attachmentPath = displayedAttachmentPath,
                enabled = !missingTransaction,
                onPickFromGallery = {
                    dismissFocusAndKeyboard()
                    val launcher = galleryLauncher
                    if (launcher == null) {
                        error = "Không mở được thư viện ảnh trên thiết bị."
                    } else {
                        runCatching {
                            launcher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        }.onFailure {
                            error = "Không mở được thư viện ảnh trên thiết bị."
                        }
                    }
                },
                onCaptureWithCamera = {
                    dismissFocusAndKeyboard()
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        launchCameraCapture()
                    } else {
                        cameraPermissionLauncher?.launch(Manifest.permission.CAMERA)
                            ?: run { error = "Không thể yêu cầu quyền Camera trong ngữ cảnh hiện tại." }
                    }
                },
                onRemoveAttachment = {
                    draftAttachmentPath?.let { path -> runCatching { File(path).delete() } }
                    draftAttachmentPath = null
                }
            )

            AddTransactionSaveButton(
                text = "Lưu giao dịch",
                isSaving = saving,
                enabled = !saving && !saveCompleted && formReady,
                onClick = {
                    if (saving || saveCompleted || !formReady) return@AddTransactionSaveButton
                    dismissFocusAndKeyboard()
                    saving = true
                    buddyTask?.show(BuddyTaskPhase.PROCESSING)
                    scope.launch {
                        when (val outcome = saveLocalTransactionForm(
                            store = store,
                            finance = finance,
                            transactionId = transactionId,
                            draftId = draftId,
                            title = title,
                            amountText = amount,
                            category = category,
                            type = type,
                            date = date,
                            note = note,
                            recordTime = recordTime,
                            recordIcon = recordIcon,
                            selectedWalletId = selectedWalletId,
                            pendingAttachmentPath = draftAttachmentPath,
                            receiptsRootDir = context.filesDir
                        )) {
                            is FormSaveOutcome.Saved -> {
                                saveCompleted = true
                                saving = false
                                buddyTask?.saved()
                                onSave()
                            }
                            is FormSaveOutcome.PartialSuccessWalletFailed -> {
                                saving = false
                                error = outcome.message
                            }
                            is FormSaveOutcome.ValidationError -> {
                                saving = false
                                error = outcome.message
                            }
                            is FormSaveOutcome.MissingTransaction -> {
                                saving = false
                                missingTransaction = true
                            }
                            is FormSaveOutcome.StorageError -> {
                                saving = false
                                error = outcome.message
                            }
                        }
                    }
                }
            )

            Spacer(Modifier.height(22.dp))
        }
    }

    error?.let { MoneyLensNotice(it) { error = null } }

    if (chooseCategory) {
        ModalBottomSheet(
            onDismissRequest = { chooseCategory = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.cardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Chọn danh mục",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                categories.filter { it.type == type && !it.archived }.forEach { item ->
                    val isSelected = item.name == category
                    Surface(
                        onClick = {
                            category = item.name
                            userEditedCategory = true
                            if (!isEdit) {
                                recordIcon = item.icon
                            }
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
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CategoryBadge(item, Modifier.size(36.dp))
                            Text(
                                text = item.name,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }

    if (chooseWallet) {
        ModalBottomSheet(
            onDismissRequest = { chooseWallet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.cardSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Chọn ví thanh toán",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary
                )
                Surface(
                    onClick = { selectedWalletId = null; chooseWallet = false },
                    shape = RoundedCornerShape(14.dp),
                    color = if (selectedWalletId == null) colors.lightBlueSurface else colors.inputSurface,
                    border = BorderStroke(
                        1.dp,
                        if (selectedWalletId == null) colors.interactiveBorder else colors.border
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Chưa gắn ví",
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
                financeState.wallets.filter { !it.archived }.forEach { wallet ->
                    val isSelected = selectedWalletId == wallet.id
                    Surface(
                        onClick = { selectedWalletId = wallet.id; chooseWallet = false },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSelected) colors.lightBlueSurface else colors.inputSurface,
                        border = BorderStroke(1.dp, if (isSelected) colors.interactiveBorder else colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = wallet.name,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            val bal = financeState.walletBalance(wallet.id, store.transactions)
                            val prefix = if (bal < 0L) "-" else ""
                            Text(
                                text = "$prefix${formatVnd(abs(bal).toString())}đ",
                                fontSize = 12.sp,
                                color = colors.textSecondary
                            )
                        }
                    }
                }
                if (financeState.wallets.none { !it.archived }) {
                    Text(
                        text = "Bạn chưa có ví đang sử dụng.",
                        fontSize = 12.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                MoneyLensTextButton(
                    onClick = { chooseWallet = false; onManageWallets?.invoke() },
                    modifier = Modifier.padding(top = 4.dp)
                ) {
                    Text("Quản lý ví", fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun AddTransactionV2ComponentsLightPreview() {
    MoneyLensTheme(darkTheme = false) {
        MoneyLensBackground {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AddTransactionV2Header(isEdit = false, isRemoteMode = false, isOnline = true, onBack = {})
                AddTransactionMethodSelector(AddTransactionMethod.MANUAL, {}, {}, {})
                AddTransactionTypeSegmentedControl(TransactionTypeUi.EXPENSE, true, {})
            }
        }
    }
}
