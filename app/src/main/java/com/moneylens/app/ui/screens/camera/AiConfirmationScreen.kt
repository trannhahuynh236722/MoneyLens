package com.moneylens.app.ui.screens.camera

import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.rememberBuddyTask
import androidx.compose.runtime.SideEffect

import android.app.DatePickerDialog
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.ReceiptSaveRepository
import com.moneylens.app.data.ReceiptSaveResult
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.RemoteFinanceCategoryState
import com.moneylens.app.data.RemoteFinanceWallet
import com.moneylens.app.data.RemoteFinanceWalletRepository
import com.moneylens.app.data.RemoteFinanceWalletState
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.TransactionOperationResult
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.defaultExpenseName
import com.moneylens.app.data.money
import com.moneylens.app.data.ocr.ReceiptOcrResult
import com.moneylens.app.data.remote.NetworkMonitor
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.screens.finance.CategoryBadge
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiConfirmationScreen(
    photoPath: String,
    initialDraft: ReceiptOcrResult,
    onBack: () -> Unit,
    onSaveSuccess: () -> Unit,
    onViewTransaction: (Long) -> Unit = {},
    scanType: SmartSnapScanType = SmartSnapScanType.RECEIPT,
    draftUuid: String? = null,
    initialTitle: String? = null,
    onSavedToInbox: (() -> Unit)? = null,
    onViewRemoteTransaction: ((Long) -> Unit)? = null,
    onRetake: () -> Unit = onBack
) {
    val context = LocalContext.current
    val store = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val currentSession = AuthSessionStore.snapshotOrNull()
    val isRemoteSession = currentSession != null
    val accountKey = remember(currentSession?.userId) {
        SnapDraftResult.resolveAccountKey(currentSession)
    }
    val resolvedDraftUuid = rememberSaveable(draftUuid) {
        draftUuid?.takeIf { it.isNotBlank() } ?: SnapDraftResult.newUuid()
    }
    val inboxStore = remember(context) { SnapInboxStore(context) }
    val remoteConfirmRepo = remember(context) { SmartSnapConfirmRepository(context) }
    val mediaRepo = remember(context) { TransactionMediaRepository(context) }
    val productMemoryRepo = remember(context) { ProductMemoryRepository(context) }
    val visualMemoryRepo = remember(context) { ProductVisualMemoryRepository(context) }
    val imageEmbedder = remember(context) { LiteRtProductImageEmbedder(context) }
    DisposableEffect(imageEmbedder) {
        onDispose { imageEmbedder.close() }
    }

    // Prevent auto-opening the soft keyboard on screen launch.
    LaunchedEffect(Unit) {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    val cloudJobState by SmartSnapCloudAnalysisCoordinator
        .observe(accountKey, resolvedDraftUuid)
        .collectAsState(initial = null)
    var cachedDraft by remember {
        mutableStateOf(
            SmartSnapSessionDraftCache.get(accountKey, resolvedDraftUuid)
        )
    }
    var durableRecord by remember { mutableStateOf<PendingConfirmationRecord?>(null) }

    LaunchedEffect(
        accountKey,
        resolvedDraftUuid,
        isRemoteSession,
        cloudJobState?.phase,
        cloudJobState?.updatedAtMillis
    ) {
        val latestFromSession = SmartSnapSessionDraftCache.get(accountKey, resolvedDraftUuid)
        if (latestFromSession != null) {
            cachedDraft = latestFromSession
        } else if (cachedDraft == null && !draftUuid.isNullOrBlank()) {
            cachedDraft = inboxStore.getDraft(accountKey, resolvedDraftUuid)
        }
        durableRecord = if (isRemoteSession) {
            remoteConfirmRepo.getDurableRecord(accountKey, resolvedDraftUuid)
        } else {
            null
        }
    }

    val effectiveScanType = cachedDraft?.scanType ?: scanType
    val isReceiptMode = effectiveScanType == SmartSnapScanType.RECEIPT

    val draftId = rememberSaveable { System.currentTimeMillis() }
    val dateFormat = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    val timeFormat = remember { DateTimeFormatter.ofPattern("HH:mm") }

    val defaultLocalCategory = remember(financeState, store.transactions) {
        financeState.defaultExpenseName(store.transactions)
    }

    val initialAmountStr = remember(cachedDraft, initialDraft) {
        val raw = if (cachedDraft != null) cachedDraft?.suggestedAmount else initialDraft.amount
        if (raw != null && raw > 0L) raw.toString() else ""
    }
    val initialTitleStr = remember(cachedDraft, initialDraft, initialTitle, isReceiptMode) {
        cachedDraft?.extractedTitle
            ?.takeIf { it.isNotBlank() }
            ?: cachedDraft?.productName?.takeIf { it.isNotBlank() }
            ?: initialTitle?.takeIf { it.isNotBlank() }
            ?: cachedDraft?.merchantName?.takeIf { it.isNotBlank() }
            ?: initialDraft.merchant.orEmpty().ifBlank {
                if (isReceiptMode) "Hóa đơn AI" else "Sản phẩm quét nhanh"
            }
    }
    val initialDateStr = remember(cachedDraft, initialDraft) {
        cachedDraft?.transactionDateIso?.let { iso ->
            runCatching { LocalDateTime.parse(iso).format(dateFormat) }.getOrNull()
        } ?: initialDraft.date ?: LocalDate.now().format(dateFormat)
    }

    // Editable form state initialized from draft
    var amount by rememberSaveable { mutableStateOf(initialAmountStr) }
    var title by rememberSaveable { mutableStateOf(initialTitleStr) }
    var merchant by rememberSaveable {
        mutableStateOf(cachedDraft?.merchantName ?: initialDraft.merchant.orEmpty())
    }
    var dateLabel by rememberSaveable { mutableStateOf(initialDateStr) }
    var categoryName by rememberSaveable {
        mutableStateOf(cachedDraft?.categoryName ?: if (isReceiptMode) defaultLocalCategory else "")
    }
    var selectedLocalWalletId by rememberSaveable { mutableStateOf<String?>(financeState.defaultWalletId) }
    var selectedRemoteCategoryId by rememberSaveable { mutableStateOf<Long?>(cachedDraft?.categoryId) }
    var selectedRemoteWalletId by rememberSaveable { mutableStateOf<Long?>(cachedDraft?.remoteWalletId) }
    var note by rememberSaveable { mutableStateOf(cachedDraft?.note ?: initialDraft.note.orEmpty()) }

    // Track user edits cleanly
    var userEditedAmount by rememberSaveable { mutableStateOf(false) }
    var userEditedTitle by rememberSaveable { mutableStateOf(false) }
    var userEditedNote by rememberSaveable { mutableStateOf(false) }
    var userEditedDate by rememberSaveable { mutableStateOf(false) }
    var userEditedCategory by rememberSaveable { mutableStateOf(false) }
    var userEditedWallet by rememberSaveable { mutableStateOf(false) }

    var isAnalyzingWithGemini by remember { mutableStateOf(false) }
    var geminiNoticeMessage by remember { mutableStateOf<String?>(null) }
    var autoDispatchedForDraft by rememberSaveable { mutableStateOf<Set<String>>(emptySet()) }
    val hybridCloudRepo = remember { HybridCloudAnalysisRepository() }

    // Category auto-suggestion (keyword rules + personal category memory)
    remember(context) { CategoryMemoryStore.attach(context); true }
    var remoteCategories by remember { mutableStateOf<List<RemoteFinanceCategory>>(emptyList()) }
    var autoSuggestedCategory by rememberSaveable { mutableStateOf(false) }
    val categoryCandidates = remember(isRemoteSession, remoteCategories, financeState, store.transactions) {
        if (isRemoteSession) {
            remoteCategories.map { CategoryCandidate(it.categoryId, it.name, it.iconKey) }
        } else {
            financeState.allCategories(store.transactions)
                .filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }
                .map { CategoryCandidate(null, it.name, it.icon) }
        }
    }

    fun triggerGeminiAnalysis() {
        if (isAnalyzingWithGemini || cloudJobState?.phase == CloudAnalysisPhase.ANALYZING) return
        val owner = AuthSessionStore.snapshotOrNull()
        if (owner == null) {
            geminiNoticeMessage = "Vui lòng đăng nhập để sử dụng AI Cloud nhận diện sản phẩm."
            return
        }
        scope.launch {
            isAnalyzingWithGemini = true
            geminiNoticeMessage = null
            android.util.Log.d("SmartSnapLive", "--> AiConfirmationScreen triggerGeminiAnalysis photoPath=$photoPath draftUuid=$resolvedDraftUuid")

            val consent = SmartSnapCloudConsentState(
                consentOptIn = true,
                consentAge18 = true,
                consentCropSafe = true,
                consentRegion = true,
                privacyNoticeVersion = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION
            )
            SmartSnapCloudConsentStore.save(context, accountKey, consent)

            val cropResult = CloudImageCropPreparer.prepareCroppedProductJpeg(sourceImagePath = photoPath)
            if (cropResult.isFailure) {
                val err = cropResult.exceptionOrNull()?.message ?: "Không thể chuẩn bị ảnh để gửi AI"
                android.util.Log.d("SmartSnapLive", "Crop preparation failed: $err")
                geminiNoticeMessage = err
                isAnalyzingWithGemini = false
                return@launch
            }
            val upload = cropResult.getOrThrow()

            val currentSnap = cachedDraft ?: SnapDraftResult(
                draftUuid = resolvedDraftUuid,
                accountKey = accountKey,
                scanType = effectiveScanType,
                resolvedSourceType = if (effectiveScanType == SmartSnapScanType.RECEIPT) SmartSnapSourceType.RECEIPT_SCAN else SmartSnapSourceType.PRODUCT_SCAN,
                analysisSource = AnalysisSource.HYBRID_GEMINI_ASSIST,
                analysisStatus = AnalysisStatus.SUCCESS,
                buddyState = BuddyState.ANALYZING,
                originalImagePath = photoPath,
                transactionDateIso = java.time.LocalDateTime.now().toString()
            )

            android.util.Log.d("SmartSnapLive", "Starting Cloud Analysis Coordinator with cropSha=${upload.cropSha256}")
            SmartSnapCloudAnalysisCoordinator.startAnalysis(
                draftSnapshot = currentSnap,
                upload = upload,
                consentState = consent,
                availableCategories = categoryCandidates,
                matchedMemory = null,
                owner = owner,
                hybridCloudRepo = hybridCloudRepo,
                inboxStore = inboxStore,
                productMemory = productMemoryRepo
            )
            isAnalyzingWithGemini = false
        }
    }

    LaunchedEffect(resolvedDraftUuid, isRemoteSession) {
        if (!isReceiptMode && isRemoteSession && !autoDispatchedForDraft.contains(resolvedDraftUuid)) {
            val titleBlank = title.isBlank() || title == "Sản phẩm quét nhanh" || title == "Chưa nhận diện được sản phẩm"
            if (titleBlank) {
                autoDispatchedForDraft = autoDispatchedForDraft + resolvedDraftUuid
                android.util.Log.d("SmartSnapLive", "Auto-triggering Gemini analysis once on AiConfirmationScreen launch for $resolvedDraftUuid")
                triggerGeminiAnalysis()
            }
        }
    }

    // Sync cachedDraft fields if loaded asynchronously from SnapInboxStore or completed background Gemini
    LaunchedEffect(cachedDraft) {
        val d = cachedDraft ?: return@LaunchedEffect
        if (!userEditedAmount && amount.isBlank() && d.suggestedAmount != null && d.suggestedAmount > 0L) {
            amount = d.suggestedAmount.toString()
        }
        val draftTitle = d.extractedTitle?.takeIf { it.isNotBlank() }
            ?: d.productName?.takeIf { it.isNotBlank() }
            ?: d.merchantName?.takeIf { it.isNotBlank() }
        if (!userEditedTitle && draftTitle != null) {
            title = draftTitle
        }
        if (!userEditedCategory && d.categoryId != null) {
            selectedRemoteCategoryId = d.categoryId
        }
        if (!userEditedCategory && d.categoryName != null) {
            categoryName = d.categoryName
            if (!d.categoryLowConfidence) autoSuggestedCategory = true
        }
        if (!userEditedWallet && selectedRemoteWalletId == null && d.remoteWalletId != null) {
            selectedRemoteWalletId = d.remoteWalletId
        }
    }

    // Auto-update default wallet in Local Mode once finance store finishes loading
    LaunchedEffect(financeState.defaultWalletId, isRemoteSession) {
        if (!isRemoteSession && selectedLocalWalletId == null && financeState.defaultWalletId != null) {
            selectedLocalWalletId = financeState.defaultWalletId
        }
    }

    // Remote categories & wallets (only when authenticated)
    var remoteWallets by remember { mutableStateOf<List<RemoteFinanceWallet>>(emptyList()) }
    var remoteMetadataLoading by remember { mutableStateOf(false) }
    var remoteMetadataError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(currentSession?.loginId) {
        if (currentSession == null) {
            remoteCategories = emptyList()
            remoteWallets = emptyList()
            remoteMetadataError = null
            return@LaunchedEffect
        }
        remoteMetadataLoading = true
        remoteMetadataError = null
        val catRepo = RemoteFinanceCategoryRepository()
        val walletRepo = RemoteFinanceWalletRepository()

        when (val catState = catRepo.load(type = RemoteCategoryType.EXPENSE, includeArchived = false)) {
            is RemoteFinanceCategoryState.Success -> {
                val activeCats = catState.categories.filter { it.active && !it.archived && it.type == RemoteCategoryType.EXPENSE }
                remoteCategories = activeCats
                val chosen = selectedRemoteCategoryId?.let { id -> activeCats.firstOrNull { it.categoryId == id } }
                    ?: activeCats.firstOrNull { it.name.equals(categoryName, ignoreCase = true) }
                    ?: cachedDraft?.categoryId?.let { id -> activeCats.firstOrNull { it.categoryId == id } }
                if (chosen != null) {
                    selectedRemoteCategoryId = chosen.categoryId
                    categoryName = chosen.name
                } else if (cachedDraft?.categoryLowConfidence == false && activeCats.isNotEmpty()) {
                    // Leave null if unsure so user confirms explicitly
                }
            }
            RemoteFinanceCategoryState.NetworkError -> {
                remoteMetadataError = "Không tải được danh mục từ máy chủ (mất kết nối)."
            }
            else -> {
                remoteMetadataError = "Không tải được danh mục chi tiêu máy chủ."
            }
        }

        when (val walletState = walletRepo.load(includeArchived = false)) {
            is RemoteFinanceWalletState.Success -> {
                remoteWallets = walletState.items.map { it.metadata }.filter { it.active && !it.archived }
            }
            is RemoteFinanceWalletState.BalancesUnavailable -> {
                remoteWallets = walletState.wallets.filter { it.active && !it.archived }
            }
            else -> Unit
        }
        remoteMetadataLoading = false
    }

    var optionalExpanded by rememberSaveable { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var savedTransactionId by rememberSaveable { mutableStateOf<Long?>(null) }
    var savedWasRemote by rememberSaveable { mutableStateOf(false) }
    var showSuccess by rememberSaveable { mutableStateOf(false) }
    var confirmedTotalDiffers by rememberSaveable { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val buddyTask = rememberBuddyTask(BuddyTaskScreen.CONFIRM)
    val buddyPhase = when {
        isSaving -> BuddyTaskPhase.PROCESSING
        errorMessage != null -> BuddyTaskPhase.ERROR
        else -> null
    }
    SideEffect { buddyTask?.show(buddyPhase) }
    var chooseCategorySheet by rememberSaveable { mutableStateOf(false) }
    var chooseWalletSheet by rememberSaveable { mutableStateOf(false) }
    var checkingRemoteHistory by remember { mutableStateOf(false) }
    var remoteHistoryMatches by remember { mutableStateOf<List<RemoteTransaction>?>(null) }

    val isOutcomeUnknown = isRemoteSession && (
        durableRecord?.state == ConfirmationLifecycleState.OUTCOME_UNKNOWN ||
            (durableRecord == null && cachedDraft?.confirmationState?.isOutcomeUnknown == true)
        )
    val isMediaFinalizationPending = isRemoteSession && (
        durableRecord?.state == ConfirmationLifecycleState.MEDIA_FINALIZATION_PENDING ||
            (durableRecord == null && cachedDraft?.confirmationState == DraftConfirmationState.MEDIA_FINALIZATION_PENDING)
        )
    val isConfirmingState = isRemoteSession && (
        durableRecord?.state == ConfirmationLifecycleState.CONFIRMING ||
            cachedDraft?.confirmationState == DraftConfirmationState.CONFIRMING
        )
    val isFormLocked = isSaving || savedTransactionId != null || isOutcomeUnknown || isMediaFinalizationPending || isConfirmingState

    // Auto-pick a category from the scanned product name (personal memory first, then keyword rules).
    // Never overrides a user's manual choice; re-evaluates when AI refines the title.
    LaunchedEffect(title, merchant, categoryCandidates, cachedDraft?.updatedAtMillis, isFormLocked) {
        if (isReceiptMode || userEditedCategory || isFormLocked || categoryCandidates.isEmpty()) return@LaunchedEffect
        val currentTitle = title.trim()
        if (currentTitle.isBlank() || currentTitle == "Sản phẩm quét nhanh" ||
            currentTitle == "Chưa nhận diện được sản phẩm"
        ) return@LaunchedEffect
        val hasSelection = if (isRemoteSession) {
            selectedRemoteCategoryId?.let { id -> categoryCandidates.any { it.categoryId == id } } == true
        } else categoryName.isNotBlank()
        if (hasSelection && !autoSuggestedCategory) return@LaunchedEffect

        val suggestion = com.moneylens.app.data.CategoryAutoMatcher.suggest(
            availableCategories = categoryCandidates,
            productName = currentTitle,
            accountKey = accountKey,
            categoryHint = cachedDraft?.categoryName // If AI mapped it during hybrid
        )
        val suggestedName = suggestion.categoryName ?: return@LaunchedEffect
        if (isRemoteSession) {
            val id = suggestion.categoryId ?: return@LaunchedEffect
            selectedRemoteCategoryId = id
        }
        categoryName = suggestedName
        autoSuggestedCategory = true
    }

    // When a durable record is locked (OUTCOME_UNKNOWN / MEDIA_FINALIZATION_PENDING / CONFIRMING),
    // restore exact canonical payload values so the UI reflects the locked request cleanly.
    LaunchedEffect(durableRecord) {
        val rec = durableRecord ?: return@LaunchedEffect
        if (rec.state == ConfirmationLifecycleState.OUTCOME_UNKNOWN ||
            rec.state == ConfirmationLifecycleState.MEDIA_FINALIZATION_PENDING ||
            rec.state == ConfirmationLifecycleState.CONFIRMING
        ) {
            val p = rec.canonicalPayload
            amount = p.amount.toBigInteger().toString()
            title = p.title
            merchant = p.merchantName.orEmpty()
            note = p.note.orEmpty()
            selectedRemoteCategoryId = p.categoryId
            selectedRemoteWalletId = p.walletId
            runCatching { LocalDateTime.parse(p.transactionDate).format(dateFormat) }.getOrNull()?.let {
                dateLabel = it
            }
        }
    }

    fun buildCurrentSnapDraft(confirmationState: DraftConfirmationState): SnapDraftResult {
        val base = cachedDraft
        val parsedAmount = amount.toLongOrNull()?.takeIf { it > 0L }
        val resolvedDateIso = runCatching {
            val d = LocalDate.parse(dateLabel.trim(), dateFormat)
            val t = base?.transactionDateIso?.let {
                runCatching { LocalDateTime.parse(it).toLocalTime() }.getOrNull()
            } ?: LocalTime.now().withNano(0)
            LocalDateTime.of(d, t).withNano(0).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }.getOrElse {
            base?.transactionDateIso ?: LocalDateTime.now().withNano(0).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        }

        val draft = base ?: SnapDraftResult(
            draftUuid = resolvedDraftUuid,
            accountKey = accountKey,
            scanType = effectiveScanType,
            resolvedSourceType = when (effectiveScanType) {
                SmartSnapScanType.PRODUCT -> SmartSnapSourceType.PRODUCT_SCAN
                SmartSnapScanType.RECEIPT -> SmartSnapSourceType.RECEIPT_SCAN
            },
            analysisSource = AnalysisSource.QUICK_SCAN,
            analysisStatus = if (parsedAmount != null) AnalysisStatus.SUCCESS else AnalysisStatus.PARTIAL,
            buddyState = if (parsedAmount != null) BuddyState.RECOGNIZED_SUCCESS else BuddyState.PRICE_NOT_IDENTIFIED,
            originalImagePath = photoPath,
            transactionDateIso = resolvedDateIso
        )
        val edits = buildSet {
            addAll(draft.userEditedFields)
            if (userEditedAmount) add(SmartSnapEditableField.AMOUNT)
            if (userEditedTitle) add(SmartSnapEditableField.TITLE)
            if (userEditedNote) add(SmartSnapEditableField.NOTE)
            if (userEditedDate) add(SmartSnapEditableField.DATE)
            if (userEditedCategory) add(SmartSnapEditableField.CATEGORY)
            if (userEditedWallet) add(SmartSnapEditableField.WALLET)
        }
        return draft.copy(
            merchantName = merchant.trim().ifBlank { null },
            extractedTitle = title.trim().ifBlank { null },
            suggestedAmount = parsedAmount,
            receiptAnalysis = draft.receiptAnalysis?.let {
                if (userEditedAmount || confirmationState == DraftConfirmationState.CONFIRMING) {
                    it.copy(confirmedAmountVnd = parsedAmount)
                } else it
            },
            amountSource = when {
                parsedAmount == null -> AmountSource.UNKNOWN
                userEditedAmount -> AmountSource.USER_ENTERED
                else -> draft.amountSource
            },
            transactionDateIso = resolvedDateIso,
            categoryId = if (isRemoteSession) selectedRemoteCategoryId else draft.categoryId,
            categoryName = categoryName.ifBlank { null },
            remoteWalletId = if (isRemoteSession) selectedRemoteWalletId else null,
            localWalletId = if (!isRemoteSession) selectedLocalWalletId else null,
            note = note.trim().ifBlank { null },
            userEditedFields = edits,
            fieldProvenance = draft.fieldProvenance + edits.associateWith { FieldProvenance.USER_ENTERED },
            confirmationState = confirmationState,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    if (showSuccess && savedTransactionId != null) {
        val displayAmount = if (!savedWasRemote) {
            store.transactions.find { it.id == savedTransactionId }?.amount ?: amount.toLongOrNull() ?: 0L
        } else {
            amount.toLongOrNull() ?: 0L
        }
        val displayTitle = if (!savedWasRemote) {
            store.transactions.find { it.id == savedTransactionId }?.title ?: title
        } else {
            title
        }
        ReceiptSaveSuccessDialog(
            amount = displayAmount,
            title = displayTitle,
            confirmedTotalDiffers = confirmedTotalDiffers,
            onViewTransaction = {
                val txId = requireNotNull(savedTransactionId)
                if (savedWasRemote && onViewRemoteTransaction != null) {
                    onViewRemoteTransaction(txId)
                } else {
                    onViewTransaction(txId)
                }
            },
            onHome = onSaveSuccess,
            onDismiss = { showSuccess = false }
        )
    }

    // Load thumbnail bitmap
    val thumbnailBitmap = remember(photoPath, cachedDraft?.thumbnailPath) {
        runCatching<ImageBitmap?> {
            val preferred = cachedDraft?.thumbnailPath?.let { File(it) }?.takeIf { it.exists() }
                ?: File(photoPath).takeIf { it.exists() }
                ?: return@runCatching null
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            BitmapFactory.decodeFile(preferred.absolutePath, opts)?.asImageBitmap()
        }.getOrNull()
    }

    MoneyLensBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Quay lại"
                    )
                }
                Text(
                    text = "Xác nhận giao dịch AI",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }

            val localBuddyState = cachedDraft?.buddyState
                ?: if (amount.toLongOrNull()?.let { it > 0 } == true) BuddyState.RECOGNIZED_SUCCESS else BuddyState.PRICE_NOT_IDENTIFIED
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                thumbnailBitmap?.let { bitmap ->
                    Image(
                        bitmap, if (isReceiptMode) "Ảnh hóa đơn" else "Ảnh sản phẩm",
                        Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                    )
                }
                Text(
                    localBuddyState.titleVi, Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isReceiptMode) {
                    FilledTonalButton(
                        onClick = { triggerGeminiAnalysis() },
                        enabled = !isFormLocked && !isAnalyzingWithGemini && cloudJobState?.phase != CloudAnalysisPhase.ANALYZING,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (isAnalyzingWithGemini || cloudJobState?.phase == CloudAnalysisPhase.ANALYZING) "Đang hỏi AI..." else "AI Gemini",
                            fontSize = 11.sp
                        )
                    }
                }
                TextButton(onClick = onRetake, enabled = !isFormLocked) { Text("Chụp lại") }
            }

            geminiNoticeMessage?.let { msg ->
                Text(
                    text = msg,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            }

            if (cloudJobState?.phase == CloudAnalysisPhase.ANALYZING) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text(
                            text = "Buddy AI Online đang phân tích sản phẩm… Bạn vẫn có thể nhập số tiền ngay.",
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                SmartSnapCloudAnalysisCoordinator.skipAnalysis(accountKey, resolvedDraftUuid)
                            }
                        ) {
                            Text("Bỏ qua", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else if (cloudJobState?.phase == CloudAnalysisPhase.FAILED_FALLBACK && !cloudJobState?.statusMessageVi.isNullOrBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Lỗi Gemini AI",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = cloudJobState?.statusMessageVi.orEmpty(),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { triggerGeminiAnalysis() }
                        ) {
                            Text("Thử lại", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer)
                        }
                    }
                }
            } else if (cloudJobState?.phase == CloudAnalysisPhase.SUCCEEDED && cloudJobState?.hasRecognizedProduct == true) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Thành công",
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = cloudJobState?.buddyMessageVi ?: "Buddy AI Online đã nhận diện xong sản phẩm!",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Form Fields
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "SỐ TIỀN THANH TOÁN",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = amount,
                        onValueChange = {
                            if (!isFormLocked) {
                                amount = it.filter { c -> c.isDigit() }
                                userEditedAmount = true
                            }
                        },
                        enabled = !isFormLocked,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                            }
                        ),
                        visualTransformation = com.moneylens.app.ui.screens.transaction.form.VndAmountVisualTransformation(false),
                        textStyle = LocalTextStyle.current.copy(fontSize = 26.sp, fontWeight = FontWeight.Bold),
                        placeholder = { Text("Chưa xác định", fontSize = 18.sp) },
                        suffix = { Text("đ", fontSize = 20.sp, fontWeight = FontWeight.Bold) }
                    )

                    OutlinedTextField(
                        value = title,
                        onValueChange = {
                            if (!isFormLocked) {
                                title = it
                                userEditedTitle = true
                            }
                        },
                        enabled = !isFormLocked,
                        label = { Text("Tên giao dịch") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                            }
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val categoryDisplay = if (isRemoteSession) {
                            remoteCategories.firstOrNull { it.categoryId == selectedRemoteCategoryId }?.name
                                ?: "Chọn danh mục"
                        } else {
                            categoryName.ifBlank { "Chọn danh mục" }
                        }

                        Surface(
                            onClick = { if (!isFormLocked) chooseCategorySheet = true },
                            enabled = !isFormLocked,
                            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Danh mục", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = categoryDisplay,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                                if (autoSuggestedCategory && !userEditedCategory && categoryDisplay != "Chọn danh mục") {
                                    Text(
                                        text = "✨ AI gợi ý",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }

                        val walletDisplay = if (isRemoteSession) {
                            remoteWallets.firstOrNull { it.walletId == selectedRemoteWalletId }?.name ?: "Chưa gắn ví"
                        } else {
                            financeState.wallets.find { it.id == selectedLocalWalletId }?.name ?: "Chưa gắn ví"
                        }

                        Surface(
                            onClick = { if (!isFormLocked) chooseWalletSheet = true },
                            enabled = !isFormLocked,
                            modifier = Modifier.weight(1f).semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Ví thanh toán", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = walletDisplay,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Surface(
                            onClick = {
                                if (!isFormLocked) {
                                    val parsed = runCatching { LocalDate.parse(dateLabel, dateFormat) }.getOrDefault(LocalDate.now())
                                    DatePickerDialog(context, { _, year, month, dayOfMonth ->
                                        dateLabel = LocalDate.of(year, month + 1, dayOfMonth).format(dateFormat)
                                        userEditedDate = true
                                    }, parsed.year, parsed.monthValue - 1, parsed.dayOfMonth).show()
                                }
                            },
                            enabled = !isFormLocked,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Ngày", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(dateLabel, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 2.dp))
                            }
                        }

                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text("Nguồn", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    text = (cachedDraft?.resolvedSourceType?.labelVi ?: "Camera AI"),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }

                    TextButton(onClick = { optionalExpanded = !optionalExpanded }) {
                        Text(if (optionalExpanded) "Thu gọn thông tin bổ sung" else "Thông tin bổ sung")
                    }
                    if (optionalExpanded) {
                    OutlinedTextField(
                        value = merchant,
                        onValueChange = { if (!isFormLocked) merchant = it },
                        enabled = !isFormLocked,
                        label = { Text("Cửa hàng / Người bán (tuỳ chọn)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = note,
                        onValueChange = {
                            if (!isFormLocked) {
                                note = it
                                userEditedNote = true
                            }
                        },
                        enabled = !isFormLocked,
                        label = { Text("Ghi chú (tuỳ chọn)") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        maxLines = 2
                    )
                    }
                }
            }

            val localSaveRepo = remember(store, finance, context) {
                ReceiptSaveRepository(store, finance, context)
            }

            suspend fun handleRemoteOutcome(outcome: ConfirmScanOutcome, draftSnapshot: SnapDraftResult) {
                // Signal the durable outcome before draft refresh or visual learning can suspend.
                if (outcome is ConfirmScanOutcome.Confirmed) {
                    buddyTask?.saved("remote:${outcome.transactionId}")
                }
                cachedDraft = inboxStore.getDraft(accountKey, resolvedDraftUuid) ?: draftSnapshot
                durableRecord = remoteConfirmRepo.getDurableRecord(accountKey, resolvedDraftUuid)
                when (outcome) {
                    is ConfirmScanOutcome.Confirmed -> {
                        if (!isReceiptMode) {
                            CategoryMemoryStore.remember(
                                accountKey = accountKey,
                                productName = draftSnapshot.extractedTitle ?: title,
                                categoryId = draftSnapshot.categoryId,
                                categoryName = remoteCategories.firstOrNull { it.categoryId == draftSnapshot.categoryId }?.name
                                    ?: draftSnapshot.categoryName
                            )
                        }
                        if (draftSnapshot.resolvedSourceType == SmartSnapSourceType.PRODUCT_SCAN) {
                            val learnedEntry = productMemoryRepo.findPurchaseEntry(accountKey, outcome.transactionId)
                            if (learnedEntry != null) {
                                ProductVisualMemoryBridge.learnConfirmedVisualEmbedding(
                                    entry = learnedEntry,
                                    imagePath = draftSnapshot.preprocessedImagePath ?: draftSnapshot.originalImagePath,
                                    embedder = imageEmbedder,
                                    visualRepo = visualMemoryRepo,
                                    roi = draftSnapshot.productFocus?.roi
                                )
                            }
                        }
                        SmartSnapSessionDraftCache.remove(accountKey, resolvedDraftUuid)
                        savedTransactionId = outcome.transactionId
                        savedWasRemote = true
                        confirmedTotalDiffers = outcome.response.itemTotalWarning == "CONFIRMED_TOTAL_DIFFERS"
                        showSuccess = true
                    }
                    is ConfirmScanOutcome.MediaFinalizationPending -> {
                        errorMessage = outcome.message
                    }
                    is ConfirmScanOutcome.FeatureDisabled -> errorMessage = outcome.message
                    is ConfirmScanOutcome.NetworkUncertain -> {
                        cachedDraft = inboxStore.getDraft(accountKey, resolvedDraftUuid)
                            ?: draftSnapshot.copy(
                                pendingIdempotencyKey = outcome.idempotencyKey,
                                confirmationState = DraftConfirmationState.OUTCOME_UNKNOWN
                            )
                        errorMessage = outcome.message
                    }
                    is ConfirmScanOutcome.Conflict -> errorMessage = outcome.message
                    is ConfirmScanOutcome.ValidationError -> errorMessage = outcome.message
                    is ConfirmScanOutcome.NotFound -> errorMessage = outcome.message
                    is ConfirmScanOutcome.Forbidden -> errorMessage = outcome.message
                    is ConfirmScanOutcome.ServerError -> errorMessage = outcome.message
                    ConfirmScanOutcome.AuthenticationRequired,
                    ConfirmScanOutcome.SessionChanged -> {
                        errorMessage = "Phiên đăng nhập đã thay đổi hoặc hết hạn. Bản nháp vẫn được giữ trong Snap Inbox."
                    }
                }
            }

            if (isMediaFinalizationPending) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val pendingTxId = durableRecord?.confirmedTransactionId ?: cachedDraft?.confirmedTransactionId
                        Text(
                            text = "Giao dịch máy chủ đã tạo${if (pendingTxId != null) " (#$pendingTxId)" else ""}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Máy chủ đã ghi nhận giao dịch, chỉ còn bước hoàn tất lưu ảnh chứng từ trên thiết bị. Thao tác này sẽ không gửi lại yêu cầu tạo giao dịch.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                if (isSaving) return@Button
                                isSaving = true
                                buddyTask?.show(BuddyTaskPhase.PROCESSING)
                                scope.launch {
                                    val draftSnapshot = buildCurrentSnapDraft(DraftConfirmationState.MEDIA_FINALIZATION_PENDING)
                                    val outcome = remoteConfirmRepo.retryPendingAction(draftSnapshot, inboxStore)
                                    withContext(Dispatchers.Main) {
                                        isSaving = false
                                        handleRemoteOutcome(outcome, draftSnapshot)
                                    }
                                }
                            },
                            enabled = !isSaving,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(if (isSaving) "Đang hoàn tất lưu ảnh…" else "Hoàn tất lưu ảnh giao dịch", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else if (isOutcomeUnknown) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Đang chờ đối soát kết quả gửi trước",
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Nội dung giao dịch đã được khóa để giữ nguyên mã đối soát và tránh tạo trùng trên máy chủ. Bạn có thể gửi lại đúng yêu cầu cũ để đối soát hoặc kiểm tra danh sách giao dịch.",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = {
                                if (isSaving) return@Button
                                if (!NetworkMonitor.isOnline(context)) {
                                    errorMessage = "Thiết bị đang ngoại tuyến. Hãy thử lại khi có mạng."
                                    return@Button
                                }
                                isSaving = true
                                buddyTask?.show(BuddyTaskPhase.PROCESSING)
                                scope.launch {
                                    val draftSnapshot = buildCurrentSnapDraft(DraftConfirmationState.OUTCOME_UNKNOWN)
                                    val outcome = remoteConfirmRepo.retryPendingAction(draftSnapshot, inboxStore)
                                    withContext(Dispatchers.Main) {
                                        isSaving = false
                                        handleRemoteOutcome(outcome, draftSnapshot)
                                    }
                                }
                            },
                            enabled = !isSaving,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(if (isSaving) "Đang đối soát…" else "Gửi lại đúng yêu cầu cũ để đối soát", fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = {
                                if (checkingRemoteHistory) return@OutlinedButton
                                checkingRemoteHistory = true
                                scope.launch {
                                    val res = RemoteTransactionRepository().getTransactions()
                                    withContext(Dispatchers.Main) {
                                        checkingRemoteHistory = false
                                        when (res) {
                                            is TransactionOperationResult.Success -> {
                                                val targetAmt = amount.toLongOrNull()
                                                remoteHistoryMatches = res.data
                                                    .filter { it.transactionType.equals("EXPENSE", ignoreCase = true) }
                                                    .sortedByDescending { it.transactionDate }
                                                    .filter { tx ->
                                                        targetAmt == null ||
                                                            tx.amount.toBigInteger().toLong() == targetAmt ||
                                                            tx.title.contains(title.trim(), ignoreCase = true)
                                                    }
                                                    .take(3)
                                            }
                                            else -> errorMessage = "Không tải được danh sách giao dịch máy chủ để đối chiếu."
                                        }
                                    }
                                }
                            },
                            enabled = !checkingRemoteHistory && !isSaving,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(if (checkingRemoteHistory) "Đang kiểm tra máy chủ…" else "Kiểm tra danh sách giao dịch")
                        }
                        remoteHistoryMatches?.let { matches ->
                            if (matches.isEmpty()) {
                                Text(
                                    text = "Chưa thấy giao dịch trùng khớp trong danh sách máy chủ gần đây.",
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text("Giao dịch gần đây khớp thông tin:", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                matches.forEach { tx ->
                                    TextButton(
                                        onClick = { onViewRemoteTransaction?.invoke(tx.transactionId) },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            "#${tx.transactionId} · ${tx.title} · ${money(tx.amount.toBigInteger().toLong())}",
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Primary Save Action with Multi-click Protection (hidden while locked in recovery/pending state)
            if (!isOutcomeUnknown && !isMediaFinalizationPending) {
                Button(
                    onClick = {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        SmartSnapCloudAnalysisCoordinator.skipAnalysis(accountKey, resolvedDraftUuid)

                        if (isRemoteSession) {
                            val parsedAmount = amount.toLongOrNull() ?: 0L
                            if (parsedAmount <= 0L) {
                                errorMessage = "Vui lòng nhập số tiền thanh toán hợp lệ lớn hơn 0."
                                return@Button
                            }
                            val chosenCategoryId = selectedRemoteCategoryId
                            if (chosenCategoryId == null || chosenCategoryId <= 0L) {
                                errorMessage = "Vui lòng chọn danh mục chi tiêu trước khi xác nhận."
                                return@Button
                            }
                            if (!NetworkMonitor.isOnline(context)) {
                                scope.launch {
                                    val offlineDraft = buildCurrentSnapDraft(DraftConfirmationState.REQUIRES_ONLINE_AUTH)
                                    inboxStore.saveOrUpdateDraft(offlineDraft)
                                    SmartSnapSessionDraftCache.put(offlineDraft)
                                    cachedDraft = offlineDraft
                                    errorMessage = "Bạn đang ngoại tuyến. Bản nháp đã được lưu trong Snap Inbox để xác nhận khi có mạng."
                                }
                                return@Button
                            }

                            isSaving = true
                            buddyTask?.show(BuddyTaskPhase.PROCESSING)
                            scope.launch {
                                val draftSnapshot = buildCurrentSnapDraft(DraftConfirmationState.CONFIRMING)
                                val txDateTime = runCatching {
                                    LocalDateTime.parse(draftSnapshot.transactionDateIso)
                                }.getOrElse { LocalDateTime.now().withNano(0) }

                                val outcome = remoteConfirmRepo.confirmScanTransaction(
                                    draft = draftSnapshot,
                                    title = title,
                                    amount = BigDecimal.valueOf(parsedAmount).setScale(2),
                                    transactionDate = txDateTime,
                                    categoryId = chosenCategoryId,
                                    walletId = selectedRemoteWalletId,
                                    merchantName = merchant,
                                    note = note,
                                    inboxStore = inboxStore
                                )

                                withContext(Dispatchers.Main) {
                                    isSaving = false
                                    handleRemoteOutcome(outcome, draftSnapshot)
                                }
                            }
                        } else {
                            // Local Mode: keep ReceiptSaveRepository flow + finalize durable TransactionMediaRepository before deleting draft
                            val parsedAmount = amount.toLongOrNull() ?: 0L
                            val currentTimeStr = LocalTime.now().format(timeFormat)

                            isSaving = true
                            buddyTask?.show(BuddyTaskPhase.PROCESSING)
                            scope.launch {
                                val draftSnapshot = buildCurrentSnapDraft(DraftConfirmationState.DRAFT)
                                val result = localSaveRepo.saveReceiptTransaction(
                                    draftId = draftId,
                                    amount = parsedAmount,
                                    title = title,
                                    categoryName = categoryName,
                                    dateLabel = dateLabel,
                                    timeLabel = currentTimeStr,
                                    merchantName = merchant,
                                    noteText = note,
                                    selectedWalletId = selectedLocalWalletId,
                                    photoPath = photoPath,
                                    isProductScan = !isReceiptMode,
                                    items = draftSnapshot.transactionItems.orEmpty(),
                                    receiptBreakdown = draftSnapshot.receiptBreakdown,
                                    priceDraft = draftSnapshot
                                )

                                if (result is ReceiptSaveResult.Success) {
                                    if (!isReceiptMode) {
                                        CategoryMemoryStore.remember(accountKey, title, null, categoryName)
                                    }
                                    if (draftSnapshot.resolvedSourceType == SmartSnapSourceType.PRODUCT_SCAN) {
                                        val learnedEntry = productMemoryRepo.findPurchaseEntry(accountKey, result.transactionId)
                                        if (learnedEntry != null) {
                                            ProductVisualMemoryBridge.learnConfirmedVisualEmbedding(
                                                entry = learnedEntry,
                                                imagePath = draftSnapshot.preprocessedImagePath ?: draftSnapshot.originalImagePath,
                                                embedder = imageEmbedder,
                                                visualRepo = visualMemoryRepo,
                                                roi = draftSnapshot.productFocus?.roi
                                            )
                                        }
                                    }

                                    val sourceOrig = draftSnapshot.originalImagePath.takeIf { it.isNotBlank() } ?: photoPath
                                    val mediaFinalized = if (sourceOrig.isNotBlank()) {
                                        mediaRepo.finalizeConfirmedMedia(
                                            accountKey = "local",
                                            transactionId = result.transactionId,
                                            snapId = null,
                                            clientUuid = resolvedDraftUuid,
                                            scanType = effectiveScanType,
                                            sourceType = draftSnapshot.resolvedSourceType,
                                            isLocalOnly = true,
                                            sourceOriginalPath = sourceOrig,
                                            sourceThumbnailPath = draftSnapshot.thumbnailPath
                                        ) is TransactionMediaFinalizeResult.Success
                                    } else true

                                    if (mediaFinalized && !draftUuid.isNullOrBlank()) {
                                        inboxStore.deleteDraft(accountKey, resolvedDraftUuid)
                                        SmartSnapSessionDraftCache.remove(accountKey, resolvedDraftUuid)
                                    }
                                }

                                withContext(Dispatchers.Main) {
                                    when (result) {
                                        is ReceiptSaveResult.Success -> {
                                            isSaving = false
                                            buddyTask?.saved("local:${result.transactionId}")
                                            savedTransactionId = result.transactionId
                                            savedWasRemote = false
                                            showSuccess = true
                                        }
                                        is ReceiptSaveResult.Error -> {
                                            isSaving = false
                                            errorMessage = result.message
                                        }
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp),
                    shape = RoundedCornerShape(16.dp),
                    enabled = !isFormLocked &&
                        (isRemoteSession || (!store.loading && finance?.loading != true))
                ) {
                    Text(
                        text = if (isSaving) "Đang lưu giao dịch…" else "Lưu giao dịch",
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp
                    )
                }
            }

            // Save to Snap Inbox without creating transaction
            if (savedTransactionId != null && !showSuccess) {
                TextButton(onClick = { showSuccess = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Xem kết quả đã lưu")
                }
            }
            Spacer(modifier = Modifier.height(18.dp))
        }
    }

    errorMessage?.let { msg ->
        MoneyLensNotice(msg) { errorMessage = null }
    }

    // Category Selection Sheet
    if (chooseCategorySheet) {
        ModalBottomSheet(onDismissRequest = { chooseCategorySheet = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp)
            ) {
                Text("Chọn danh mục chi tiêu", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(10.dp))
                if (isRemoteSession) {
                    if (remoteMetadataLoading) {
                        CircularProgressIndicator(modifier = Modifier.padding(16.dp))
                    } else if (remoteCategories.isEmpty()) {
                        Text(
                            text = "Không có danh mục chi tiêu hoạt động trên máy chủ.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        )
                    } else {
                        remoteCategories.forEach { cat ->
                            Surface(
                                onClick = {
                                    selectedRemoteCategoryId = cat.categoryId
                                    categoryName = cat.name
                                    userEditedCategory = true
                                    chooseCategorySheet = false
                                },
                                modifier = Modifier.semantics(mergeDescendants = true) {},
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(cat.name, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                } else {
                    val expenseCategories = remember(financeState, store.transactions) {
                        financeState.allCategories(store.transactions).filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }
                    }
                    expenseCategories.forEach { item ->
                        Surface(
                            onClick = {
                                categoryName = item.name
                                userEditedCategory = true
                                chooseCategorySheet = false
                            },
                            modifier = Modifier.semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                CategoryBadge(item, Modifier.size(36.dp))
                                Text(item.name, Modifier.padding(start = 12.dp), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }

    // Wallet Selection Sheet
    if (chooseWalletSheet) {
        ModalBottomSheet(onDismissRequest = { chooseWalletSheet = false }) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(22.dp)
            ) {
                Text("Chọn ví thanh toán", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    onClick = {
                        if (isRemoteSession) selectedRemoteWalletId = null else selectedLocalWalletId = null
                        userEditedWallet = true
                        chooseWalletSheet = false
                    },
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Chưa gắn ví", Modifier.padding(vertical = 12.dp), fontWeight = FontWeight.SemiBold)
                }
                if (isRemoteSession) {
                    remoteWallets.forEach { wallet ->
                        Surface(
                            onClick = {
                                selectedRemoteWalletId = wallet.walletId
                                userEditedWallet = true
                                chooseWalletSheet = false
                            },
                            modifier = Modifier.semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(wallet.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else {
                    financeState.wallets.filter { !it.archived }.forEach { wallet ->
                        Surface(
                            onClick = {
                                selectedLocalWalletId = wallet.id
                                userEditedWallet = true
                                chooseWalletSheet = false
                            },
                            modifier = Modifier.semantics(mergeDescendants = true) {},
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(wallet.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}
