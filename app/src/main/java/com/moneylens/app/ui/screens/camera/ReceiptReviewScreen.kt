package com.moneylens.app.ui.screens.camera

import com.moneylens.app.buddy.BuddyTaskPhase
import com.moneylens.app.buddy.ui.BuddyTaskScreen
import com.moneylens.app.buddy.ui.BuddyTaskEffect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import com.moneylens.app.BuildConfig
import kotlinx.coroutines.ensureActive
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.outlined.CloudQueue
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategoryRepository
import com.moneylens.app.data.RemoteFinanceCategoryState
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.TransactionOperationResult
import com.moneylens.app.data.allCategories
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.money
import com.moneylens.app.data.ocr.ReceiptOcrResult
import com.moneylens.app.data.remote.NetworkMonitor
import com.moneylens.app.data.smartsnap.*
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensNotice
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.theme.MoneyLensDesign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ReceiptReviewScreen(
    photoPath: String,
    scanType: SmartSnapScanType = SmartSnapScanType.RECEIPT,
    draftUuid: String? = null,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    onCaptureProduct: (() -> Unit)? = null,
    onConfirmDraft: ((ReceiptOcrResult) -> Unit)? = null,
    onConfirmSmartSnap: ((SnapDraftResult) -> Unit)? = null,
    onSavedToInbox: (() -> Unit)? = null,
    diagnosticQa: Boolean = false
) {
    if (diagnosticQa && scanType == SmartSnapScanType.PRODUCT && VisionProductQaEntry(photoPath, onBack, onRetake)) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val colors = MoneyLensDesign.colors

    val txStore = LocalTransactionStore.current
    val finance = LocalFinanceStore.current
    val financeState = finance?.state ?: FinanceState()

    val currentSession = AuthSessionStore.snapshotOrNull()
    val accountKey = remember(currentSession?.userId) {
        SnapDraftResult.resolveAccountKey(currentSession)
    }
    val resolvedDraftUuid = rememberSaveable(draftUuid) {
        draftUuid?.takeIf { it.isNotBlank() } ?: SnapDraftResult.newUuid()
    }
    val inboxStore = remember(context) { SnapInboxStore(context) }
    val productMemoryRepo = remember(context) { ProductMemoryRepository(context) }
    val hybridEngine = remember(productMemoryRepo) { HybridRecognitionEngine(productMemoryRepo) }
    val hybridCloudRepo = remember { HybridCloudAnalysisRepository() }

    var rotationDegrees by rememberSaveable { mutableFloatStateOf(0f) }
    var isProcessing by remember { mutableStateOf(true) }
    var activeDraft by remember { mutableStateOf<SnapDraftResult?>(null) }
    var hybridAssessment by remember { mutableStateOf<HybridAssessment?>(null) }
    var showRawText by remember { mutableStateOf(false) }
    var optionalExpanded by rememberSaveable { mutableStateOf(false) }
    var noticeMessage by remember { mutableStateOf<String?>(null) }
    var draftLoaded by remember(resolvedDraftUuid, accountKey) { mutableStateOf(false) }
    var requestedProductRoi by remember(resolvedDraftUuid) { mutableStateOf<NormalizedProductRoi?>(null) }
    var productScanRevision by remember { mutableIntStateOf(0) }
    var currentRecognitionAttempt by remember(resolvedDraftUuid, accountKey) { mutableStateOf<String?>(null) }
    var requestedQaAttempt by remember(resolvedDraftUuid, accountKey, photoPath) {
        mutableStateOf<RecognitionQaRequest?>(null)
    }
    var shadowOptIn by remember(resolvedDraftUuid, photoPath, scanType) { mutableStateOf(false) }
    var shadowComparison by remember(resolvedDraftUuid, photoPath) { mutableStateOf<ShadowParserComparison?>(null) }
    var showComparisonEvidence by remember(resolvedDraftUuid, photoPath) { mutableStateOf(false) }
    var recordingQaAttempt by remember(resolvedDraftUuid, accountKey) { mutableStateOf<String?>(null) }
    var qaStatus by remember(resolvedDraftUuid, accountKey) { mutableStateOf<String?>(null) }
    var savedQaTrace by remember(resolvedDraftUuid, accountKey) { mutableStateOf<TraceSaveResult.Saved?>(null) }
    var exportingQaTrace by remember(resolvedDraftUuid, accountKey) { mutableStateOf(false) }
    LaunchedEffect(context) {
        if (BuildConfig.DEBUG) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { ProductRecognitionTrace.prune(context.noBackupFilesDir) }
        }
    }
    var selectingProductRoi by remember { mutableStateOf(false) }
    var restoreSavedAnalysis by remember(resolvedDraftUuid, accountKey) { mutableStateOf(false) }

    // Editable draft fields (plain digits for amount to preserve test compatibility & clean editing)
    var editedTitle by rememberSaveable { mutableStateOf("") }
    var editedAmount by rememberSaveable { mutableStateOf("") }
    var editedMerchant by rememberSaveable { mutableStateOf("") }
    var editedDate by rememberSaveable { mutableStateOf("") }
    var editedNote by rememberSaveable { mutableStateOf("") }

    // Strict User Override protection flags (never overwritten by late Quick Scan or Gemini Fusion!)
    var userEditedTitle by rememberSaveable { mutableStateOf(false) }
    var userEditedAmount by rememberSaveable { mutableStateOf(false) }
    var userEditedMerchant by rememberSaveable { mutableStateOf(false) }
    var userEditedDate by rememberSaveable { mutableStateOf(false) }
    var userEditedNote by rememberSaveable { mutableStateOf(false) }

    // Cloud Consent + Crop Preview Modal state
    var showCloudConsentSheet by remember { mutableStateOf(false) }
    var isPreparingCloudCrop by remember { mutableStateOf(false) }
    val cloudJobState by SmartSnapCloudAnalysisCoordinator.observe(accountKey, resolvedDraftUuid).collectAsState(initial = null)
    val isRunningCloudAnalysis = cloudJobState?.phase == CloudAnalysisPhase.ANALYZING
    var preparedUpload by remember { mutableStateOf<PreparedCroppedUpload?>(null) }
    var croppedPrivacyInspection by remember { mutableStateOf<CroppedPrivacyInspection?>(null) }
    var hybridProviderType by remember { mutableStateOf<String?>(null) }
    var cloudStatusNotice by remember { mutableStateOf<String?>(null) }
    var consentOptIn by remember { mutableStateOf(false) }
    var consentAge18 by remember { mutableStateOf(false) }
    var consentCropSafe by remember { mutableStateOf(false) }
    var consentRegion by remember { mutableStateOf(false) }
    var cloudReady by remember { mutableStateOf(false) }
    var backendCloudAuthorized by remember { mutableStateOf(false) }
    var preparedFocus by remember { mutableStateOf<ProductRoiEvidence?>(null) }
    var preparedLoginId by remember { mutableStateOf<Long?>(null) }
    val cropPrivacyInspector = remember { QuickScanEngine() }
    val immutableCropCache = remember { ImmutableCropCache() }
    var persistedConsent by remember(accountKey) {
        mutableStateOf(SmartSnapCloudConsentStore.load(context, accountKey))
    }
    var autoAnalyzedPayloads by remember { mutableStateOf(emptySet<String>()) }
    var consentSheetDismissedForDraft by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { immutableCropCache.clear() }
    }

    LaunchedEffect(currentSession?.loginId, scanType) {
        if (currentSession == null || scanType != SmartSnapScanType.PRODUCT) {
            backendCloudAuthorized = false
            cloudReady = false
            return@LaunchedEffect
        }
        when (val st = hybridCloudRepo.fetchStatus()) {
            is HybridStatusOutcome.Available -> {
                hybridProviderType = st.status.providerType
                cloudReady = st.status.isCloudProviderReady()
                backendCloudAuthorized = cloudReady
            }
            is HybridStatusOutcome.Unavailable -> {
                cloudReady = false
                backendCloudAuthorized = false
            }
        }
    }

    // SS-05A Smart Basket & Smart Receipt state
    var basketDraft by remember { mutableStateOf<BasketDraft?>(null) }
    var appliedBasket by remember(resolvedDraftUuid) { mutableStateOf<BasketDraft?>(null) }
    var basketPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var selectedBasketObjectId by remember { mutableStateOf<String?>(null) }
    var isScanningBasket by remember { mutableStateOf(false) }
    var smartReceiptResult by remember { mutableStateOf<SmartReceiptResult?>(null) }
    val smartBasketEngine = remember { SmartBasketEngine() }

    // Optional remote category + account-scoped purchase history preload for authenticated users
    var remoteExpenseCategories by remember { mutableStateOf<List<CategoryCandidate>>(emptyList()) }
    var remoteHistoryRecords by remember { mutableStateOf<List<HistoricalPurchaseRecord>>(emptyList()) }
    var remoteMemoryVerified by remember(currentSession?.loginId) { mutableStateOf(false) }
    LaunchedEffect(currentSession?.loginId) {
        remoteMemoryVerified = false
        if (currentSession != null) {
            val activeAccountKey = SnapDraftResult.resolveAccountKey(currentSession)
            val repo = RemoteFinanceCategoryRepository()
            when (val res = repo.load(type = RemoteCategoryType.EXPENSE, includeArchived = false)) {
                is RemoteFinanceCategoryState.Success -> {
                    remoteExpenseCategories = res.categories
                        .filter { it.type == RemoteCategoryType.EXPENSE && !it.archived && it.active }
                        .map { CategoryCandidate(it.categoryId, it.name, it.iconKey) }
                }
                else -> {}
            }
            val txRepo = RemoteTransactionRepository()
            when (val txRes = txRepo.getTransactions()) {
                is TransactionOperationResult.Success -> {
                    val categoryNames = remoteExpenseCategories.associate { it.categoryId to it.name }
                    productMemoryRepo.reconcileProducts(activeAccountKey, txRes.data
                        .filter { it.transactionType == "EXPENSE" && it.sourceType in setOf("PRODUCT_SCAN", "BARCODE_SCAN") }
                        .map { ConfirmedProductTransaction(it.transactionId, it.title, it.amount,
                            it.transactionDate.toString(), it.categoryId, categoryNames[it.categoryId]) })
                    remoteMemoryVerified = true
                    val dateFmt = DateTimeFormatter.ofPattern("dd/MM/yyyy")
                    remoteHistoryRecords = txRes.data
                        .filter { it.transactionType.equals("EXPENSE", ignoreCase = true) }
                        .mapNotNull { tx ->
                            val amt = runCatching {
                                tx.amount.setScale(0, java.math.RoundingMode.HALF_UP).longValueExact()
                            }.getOrNull()?.takeIf { it > 0L } ?: return@mapNotNull null
                            HistoricalPurchaseRecord(
                                title = tx.title,
                                merchant = tx.merchantName,
                                amount = amt,
                                dateLabel = tx.transactionDate.format(dateFmt),
                                accountKey = activeAccountKey
                            )
                        }
                }
                else -> {
                    remoteHistoryRecords = emptyList()
                }
            }
        } else {
            remoteExpenseCategories = emptyList()
            remoteHistoryRecords = emptyList()
        }
    }

    LaunchedEffect(resolvedDraftUuid, accountKey) {
        val existing = SmartSnapSessionDraftCache.get(accountKey, resolvedDraftUuid)
            ?: inboxStore.getDraft(accountKey, resolvedDraftUuid)
        if (existing != null) {
            activeDraft = existing
            restoreSavedAnalysis = existing.confirmationState == DraftConfirmationState.SAVED_IN_INBOX ||
                existing.confirmationState.isLockedForPayloadEdits || existing.receiptAnalysis != null
            smartReceiptResult = existing.receiptAnalysis ?: existing.rawOcrPreview
                .takeIf { scanType == SmartSnapScanType.RECEIPT && it.isNotBlank() }
                ?.let(SmartReceiptEngine::parse)
            val savedEdits = existing.userEditedFields
            if (!userEditedTitle && (restoreSavedAnalysis || SmartSnapEditableField.TITLE in savedEdits)) {
                editedTitle = existing.extractedTitle.orEmpty()
                userEditedTitle = SmartSnapEditableField.TITLE in savedEdits
            }
            if (!userEditedAmount && (restoreSavedAnalysis || SmartSnapEditableField.AMOUNT in savedEdits)) {
                editedAmount = existing.suggestedAmount?.takeIf { it > 0L }?.toString().orEmpty()
                userEditedAmount = SmartSnapEditableField.AMOUNT in savedEdits
            }
            if (!userEditedMerchant && (restoreSavedAnalysis || SmartSnapEditableField.MERCHANT in savedEdits)) {
                editedMerchant = existing.merchantName.orEmpty()
                userEditedMerchant = SmartSnapEditableField.MERCHANT in savedEdits
            }
            if (!userEditedDate && (restoreSavedAnalysis || SmartSnapEditableField.DATE in savedEdits)) {
                editedDate = formatIsoToDdMmYyyy(existing.transactionDateIso)
                userEditedDate = SmartSnapEditableField.DATE in savedEdits
            }
            if (!userEditedNote && (restoreSavedAnalysis || SmartSnapEditableField.NOTE in savedEdits)) {
                editedNote = existing.note.orEmpty()
                userEditedNote = SmartSnapEditableField.NOTE in savedEdits
            }
            if (restoreSavedAnalysis) isProcessing = false
        }
        draftLoaded = true
    }

    // Load and decode image preview off main thread
    val bitmapState = remember(photoPath, rotationDegrees) {
        mutableStateOf<ImageBitmap?>(null)
    }

    LaunchedEffect(photoPath, rotationDegrees) {
        bitmapState.value = withContext(Dispatchers.IO) {
            runCatching {
                val file = File(photoPath)
                if (!file.exists()) return@runCatching null
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                val src = BitmapFactory.decodeFile(photoPath, opts) ?: return@runCatching null
                val exifRot = ImagePreprocessor.readExifRotationDegrees(file)
                val totalRot = (exifRot + rotationDegrees) % 360f
                if (totalRot != 0f) {
                    val matrix = Matrix().apply { postRotate(totalRot) }
                    Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true).asImageBitmap()
                } else {
                    src.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    val activeCategories = remember(currentSession?.loginId, remoteExpenseCategories, financeState, txStore.transactions.size) {
        if (currentSession != null && remoteExpenseCategories.isNotEmpty()) {
            remoteExpenseCategories
        } else {
            financeState.allCategories(txStore.transactions)
                .filter { it.type == TransactionTypeUi.EXPENSE && !it.archived }
                .map { CategoryCandidate(categoryId = null, name = it.name, iconKey = it.icon) }
        }
    }

    // Run on-device Quick Scan + Product Memory + Hybrid Assessment
    LaunchedEffect(draftLoaded, accountKey, photoPath, rotationDegrees, requestedProductRoi, productScanRevision, scanType, activeCategories, remoteHistoryRecords, remoteMemoryVerified, txStore.loading, txStore.transactions) {
        if (!draftLoaded || restoreSavedAnalysis) {
            if (requestedQaAttempt != null) {
                requestedQaAttempt = null
                qaStatus = "Không thể bắt đầu trace QA (ANALYSIS_UNAVAILABLE)."
            }
            return@LaunchedEffect
        }
        val request = requestedQaAttempt?.takeIf {
            BuildConfig.DEBUG && scanType == SmartSnapScanType.PRODUCT &&
                it.rotation == rotationDegrees && it.roi == requestedProductRoi
        }
        if (requestedQaAttempt != null && request == null) qaStatus = "Yêu cầu QA đã bị hủy do ảnh thay đổi."
        requestedQaAttempt = null
        val shadowRequested = request?.compare == true
        val attempt = if (scanType == SmartSnapScanType.PRODUCT) {
            request?.attemptId ?: ProductRecognitionTrace.newAttemptId()
        } else null
        if (!shadowRequested) currentRecognitionAttempt = attempt
        if (shadowRequested) shadowOptIn = false
        val traceRequested = request != null
        val qaTrace = attempt?.let { ProductRecognitionTrace.create(it, traceRequested) }
        if (qaTrace != null) recordingQaAttempt = qaTrace.attemptId
        if (traceRequested) {
            qaStatus = if (qaTrace == null) "Không thể bắt đầu trace QA (TRACE_DISABLED)."
                else "Đang ghi bằng chứng nhận diện…"
        }
        var traceFinished = false
        try {
            if (!shadowRequested) isProcessing = true
            if (shadowRequested && qaTrace == null) return@LaunchedEffect

            if (currentSession == null && !txStore.loading && txStore.error == null) {
                val dateFormat = DateTimeFormatter.ofPattern("dd/MM/uuuu")
                productMemoryRepo.reconcileProducts("local", txStore.transactions
                    .filter { it.type == TransactionTypeUi.EXPENSE && it.idempotencyKey?.startsWith("product_") == true && it.items.isEmpty() }
                    .map { ConfirmedProductTransaction(it.id, it.title, it.amount.toBigDecimal(),
                        runCatching { java.time.LocalDate.parse(it.dateLabel, dateFormat).toString() }.getOrDefault(it.dateLabel),
                        categoryName = it.category) })
            }
            val historyLookup = if (currentSession == null) {
                val localRecords = txStore.transactions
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
                ScopedPurchaseHistoryLookup("local", localRecords)
            } else {
                ScopedPurchaseHistoryLookup(accountKey, remoteHistoryRecords)
            }

            val promotedPath = if (!SmartSnapPrivacyStorage.isPathInsideSmartSnapDraftRoot(context.filesDir, photoPath)) {
                when (val res = SmartSnapPrivacyStorage.promotePrivatePhotoToDraft(context, photoPath, accountKey, resolvedDraftUuid)) {
                    is PrivateImageImportResult.Success -> res.privateFile.absolutePath
                    is PrivateImageImportResult.Failure -> photoPath
                }
            } else {
                photoPath
            }

            val integratedProduct = scanType == SmartSnapScanType.PRODUCT && !shadowRequested
            val rawFresh = if (integratedProduct) recognizeProductOnDevice(
                context, resolvedDraftUuid, accountKey, promotedPath, rotationDegrees, attempt
            ) else QuickScanEngine().runQuickScan(
                context = context,
                draftUuid = resolvedDraftUuid,
                accountKey = accountKey,
                scanType = scanType,
                originalImagePath = promotedPath,
                extraRotationDegrees = rotationDegrees,
                availableCategories = activeCategories,
                historyLookup = historyLookup,
                productRoi = requestedProductRoi,
                attemptId = attempt,
                trace = qaTrace,
                semanticShadowRequested = shadowRequested
            )
            val quickFresh = if (integratedProduct) {
                rawFresh.copy(
                    productFocus = SmartSnapAutoCrop.buildProductFocus(
                        requestedRoi = requestedProductRoi,
                        existingFocus = rawFresh.productFocus,
                        rotationDegrees = rotationDegrees
                    )
                )
            } else {
                rawFresh
            }

            if (shadowRequested && qaTrace != null) {
                coroutineContext.ensureActive()
                if (recordingQaAttempt != attempt || quickFresh.recognitionAttemptId != attempt) {
                    return@LaunchedEffect
                }
                val comparison = qaTrace.shadowComparison?.takeIf { it.attemptId == attempt }
                shadowComparison = comparison
                qaStatus = "Đang xác minh tệp trace QA…"
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    qaTrace.saveVerified(context.noBackupFilesDir)
                }
                coroutineContext.ensureActive()
                if (recordingQaAttempt == attempt) {
                    val comparisonLabel = when (comparison?.status) {
                        "COMPLETE" -> "Đã đối chứng 3 parser"
                        "PARTIAL" -> "Đối chứng một phần"
                        else -> "Đối chứng thất bại"
                    }
                    qaStatus = when (result) {
                        is TraceSaveResult.Saved -> {
                            savedQaTrace = result
                            "$comparisonLabel · Đã lưu và xác minh trace QA."
                        }
                        is TraceSaveResult.Failed -> "$comparisonLabel · Lưu trace thất bại (${result.code})."
                    }
                    traceFinished = true
                }
                return@LaunchedEffect
            }

            val qualityForRouting = quickFresh.diagnostics?.let {
                ImageQualityAssessment(
                    isAcceptable = quickFresh.analysisStatus != AnalysisStatus.UNCLEAR_IMAGE,
                    isBlurry = quickFresh.analysisStatus == AnalysisStatus.UNCLEAR_IMAGE,
                    isTooDark = false,
                    isTooBright = false,
                    sharpnessScore = if (quickFresh.analysisStatus == AnalysisStatus.UNCLEAR_IMAGE) 8.0 else 100.0,
                    averageLuma = 128.0,
                    width = it.targetWidth,
                    height = it.targetHeight,
                    reasonVi = quickFresh.evidenceNotes.firstOrNull()
                )
            } ?: ImageQualityAssessment(
                isAcceptable = quickFresh.analysisStatus != AnalysisStatus.UNCLEAR_IMAGE,
                isBlurry = false,
                isTooDark = false,
                isTooBright = false,
                sharpnessScore = 100.0,
                averageLuma = 128.0,
                width = 800,
                height = 800,
                reasonVi = null
            )

            fun editedFields() = buildSet {
                if (userEditedTitle) add(SmartSnapEditableField.TITLE)
                if (userEditedMerchant) add(SmartSnapEditableField.MERCHANT)
                if (userEditedAmount) add(SmartSnapEditableField.AMOUNT)
                if (userEditedDate) add(SmartSnapEditableField.DATE)
                if (userEditedNote) add(SmartSnapEditableField.NOTE)
            }

            val assessment = if (integratedProduct) HybridAssessment(
                draft = quickFresh.copy(userEditedFields = editedFields()),
                hybridState = quickFresh.hybridState ?: HybridRecognitionState.UNKNOWN,
                memoryOutcome = ProductMemoryMatchOutcome.NoMatch,
                matchedMemory = null, candidateMemories = emptyList(),
                unitComparison = UnitComparisonResult.UNKNOWN,
                fieldProvenance = quickFresh.fieldProvenance,
                cloudEligibility = CloudEligibilityDecision.SKIP_LOCAL_SUFFICIENT,
                buddyMessageVi = quickFresh.amountEvidenceNote.orEmpty(),
                priceComparisonSummaryVi = null
            ) else hybridEngine.assessLocal(
                quickDraft = quickFresh.copy(userEditedFields = editedFields()),
                quality = qualityForRouting,
                availableCategories = activeCategories,
                historyLookup = historyLookup,
                allowProductMemory = if (currentSession == null) !txStore.loading && txStore.error == null else remoteMemoryVerified
            )
            coroutineContext.ensureActive()
            if (!isCurrentRecognitionAttempt(attempt, currentRecognitionAttempt, assessment.draft.recognitionAttemptId)) return@LaunchedEffect
            hybridAssessment = assessment
            val currentEdits = editedFields()
            qaTrace?.record("HYBRID", qaTrace.outputHash("PARSER"), mapOf(
                "state" to assessment.hybridState.name, "cloudEligibility" to assessment.cloudEligibility.name,
                "memoryMatched" to (assessment.matchedMemory != null),
                "name" to assessment.draft.productName, "brand" to assessment.draft.productBrand,
                "variant" to assessment.draft.productVariant
            ))

            val baseline = (activeDraft ?: assessment.draft).copy(
                extractedTitle = if (userEditedTitle) editedTitle.ifBlank { null } else activeDraft?.extractedTitle,
                merchantName = if (userEditedMerchant) editedMerchant.ifBlank { null } else activeDraft?.merchantName,
                suggestedAmount = if (userEditedAmount) editedAmount.toLongOrNull()?.takeIf { it > 0L }
                    else activeDraft?.suggestedAmount,
                note = if (userEditedNote) editedNote.ifBlank { null } else activeDraft?.note,
                userEditedFields = currentEdits
            )
            val merged = PriceIntelligenceEngine.mergePreservingUserEdits(baseline, assessment.draft)
            activeDraft = merged
            SmartSnapSessionDraftCache.put(merged)
            smartReceiptResult = merged.receiptAnalysis

            // Populate ONLY fields not modified by the user
            if (!userEditedAmount) editedAmount = merged.suggestedAmount?.toString() ?: ""
            if (!userEditedMerchant) editedMerchant = merged.merchantName.orEmpty()
            if (!userEditedTitle) {
                editedTitle = merged.extractedTitle?.takeIf { it.isNotBlank() }
                    ?: merged.productName.orEmpty()
            }
            if (!userEditedDate) {
                editedDate = if (scanType == SmartSnapScanType.RECEIPT) {
                    merged.receiptAnalysis?.date.orEmpty()
                } else {
                    formatIsoToDdMmYyyy(merged.transactionDateIso)
                }
            }
            if (!userEditedNote) editedNote = merged.note.orEmpty()

            isProcessing = false
            qaTrace?.let { trace ->
                trace.record("UI_MAPPING", trace.outputHash("HYBRID"), mapOf(
                    "draftAttemptMatches" to (merged.recognitionAttemptId == attempt),
                    "name" to merged.productName, "brand" to merged.productBrand, "variant" to merged.productVariant,
                    "visibleTitle" to editedTitle.takeUnless { userEditedTitle },
                    "visibleMerchant" to editedMerchant.takeUnless { userEditedMerchant },
                    "titleUserEdited" to userEditedTitle, "merchantUserEdited" to userEditedMerchant,
                    "nameSource" to if (assessment.matchedMemory == null) "PARSER" else "PRODUCT_MEMORY",
                    "brandSource" to if (assessment.matchedMemory?.brand != null) "PRODUCT_MEMORY" else "PARSER",
                    "variantSource" to if (assessment.matchedMemory?.variant != null) "PRODUCT_MEMORY" else "PARSER"
                ))
                val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    trace.saveVerified(context.noBackupFilesDir)
                }
                if (currentRecognitionAttempt == attempt) {
                    when (result) {
                        is TraceSaveResult.Saved -> {
                            savedQaTrace = result
                            qaStatus = "Đã lưu trace QA."
                        }
                        is TraceSaveResult.Failed -> qaStatus =
                            "Không thể lưu trace QA (${result.code}). Kiểm tra bộ nhớ trước khi thử lại."
                    }
                    traceFinished = true
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            if (!shadowRequested) {
                isProcessing = false
                noticeMessage = "Không phân tích được ảnh. Bạn có thể nhập thông tin thủ công."
                return@LaunchedEffect
            }
            if (recordingQaAttempt == attempt) {
                qaStatus = "Không thể hoàn tất lượt đối chứng QA."
                traceFinished = true
            }
        } finally {
            if (qaTrace != null && recordingQaAttempt == attempt) {
                recordingQaAttempt = null
                if (!traceFinished) qaStatus = "Lượt ghi trace đã bị hủy hoặc dừng trước khi xác nhận lưu."
            }
        }
    }

    fun syncVisibleFieldsFromDraft(draft: SnapDraftResult) {
        if (!userEditedAmount) editedAmount = draft.suggestedAmount?.toString() ?: ""
        if (!userEditedMerchant) editedMerchant = draft.merchantName.orEmpty()
        if (!userEditedTitle) editedTitle = draft.extractedTitle.orEmpty()
        if (!userEditedNote) editedNote = draft.note.orEmpty()
    }

    fun buildCurrentDraftSnapshot(): SnapDraftResult {
        val parsedAmount = editedAmount.toLongOrNull()?.takeIf { it > 0L }
        val currentEdits = buildSet {
            if (userEditedTitle) add(SmartSnapEditableField.TITLE)
            if (userEditedMerchant) add(SmartSnapEditableField.MERCHANT)
            if (userEditedAmount) add(SmartSnapEditableField.AMOUNT)
            if (userEditedDate) add(SmartSnapEditableField.DATE)
            if (userEditedNote) add(SmartSnapEditableField.NOTE)
        }
        val base = activeDraft ?: SnapDraftResult(
            draftUuid = resolvedDraftUuid,
            accountKey = accountKey,
            scanType = scanType,
            resolvedSourceType = if (scanType == SmartSnapScanType.RECEIPT) SmartSnapSourceType.RECEIPT_SCAN else SmartSnapSourceType.PRODUCT_SCAN,
            analysisSource = AnalysisSource.QUICK_SCAN,
            analysisStatus = AnalysisStatus.PARTIAL,
            buddyState = BuddyState.NEEDS_USER_REVIEW,
            originalImagePath = photoPath,
            transactionDateIso = LocalDateTime.now().withNano(0).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
        )
        val finalAmountSource = when {
            parsedAmount == null -> AmountSource.UNKNOWN
            userEditedAmount -> AmountSource.USER_ENTERED
            else -> base.amountSource
        }
        val isoDate = resolveDdMmYyyyToIso(editedDate, base.transactionDateIso)
        val receipt = smartReceiptResult?.let { analysis ->
            if (userEditedAmount) analysis.copy(confirmedAmountVnd = parsedAmount) else analysis
        }
        return base.copy(
            resolvedSourceType = if (appliedBasket != null) SmartSnapSourceType.BASKET_SCAN else base.resolvedSourceType,
            transactionItems = appliedBasket?.transactionItems() ?: receipt?.lineItems?.map { it.toTransactionItem() }
                ?: base.transactionItems,
            receiptAnalysis = receipt,
            buddyState = when {
                receipt?.recognition == ReceiptRecognition.MATCHED -> base.buddyState
                receipt != null && base.buddyState == BuddyState.RECOGNIZED_SUCCESS -> BuddyState.NEEDS_USER_REVIEW
                else -> base.buddyState
            },
            analysisStatus = if (receipt != null && receipt.recognition != ReceiptRecognition.MATCHED &&
                base.analysisStatus == AnalysisStatus.SUCCESS
            ) AnalysisStatus.PARTIAL else base.analysisStatus,
            receiptBreakdown = receipt?.takeIf { it.isReceipt }?.transactionBreakdown() ?: base.receiptBreakdown,
            purchasePriceEvidence = appliedBasket?.purchasePriceEvidence() ?: receipt?.purchaseEvidence() ?: base.purchasePriceEvidence,
            extractedTitle = editedTitle.trim().ifBlank { null },
            merchantName = editedMerchant.trim().ifBlank { null },
            productName = if (scanType == SmartSnapScanType.PRODUCT) editedTitle.trim().ifBlank { base.productName } else base.productName,
            suggestedAmount = parsedAmount,
            amountSource = finalAmountSource,
            transactionDateIso = isoDate,
            note = editedNote.trim().ifBlank { null },
            userEditedFields = base.userEditedFields + currentEdits,
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    suspend fun prepareCropPreview(): CachedImmutableCrop? {
        val draft = activeDraft?.takeIf { it.hasSelectedCloudProduct() } ?: return null
        val focus = draft.productFocus ?: return null
        val roi = focus.roi ?: return null
        val openedSession = AuthSessionStore.snapshotOrNull() ?: return null
        val cacheKey = ImmutableCropCacheKey.from(draft, focus) ?: return null
        val loginKey = openedSession.loginId.toString()

        immutableCropCache.getOrNull(cacheKey, loginKey)?.let { cached ->
            preparedUpload = cached.upload
            preparedFocus = cached.focus
            preparedLoginId = openedSession.loginId
            croppedPrivacyInspection = cached.privacyInspection
            return cached
        }

        preparedUpload = null
        preparedFocus = null
        preparedLoginId = null
        croppedPrivacyInspection = null
        isPreparingCloudCrop = true
        var preparedCached: CachedImmutableCrop? = null
        val result = CloudImageCropPreparer.prepareCroppedProductJpeg(
            sourceImagePath = draft.originalImagePath,
            cropRegion = CropRegionNormalized(roi.left, roi.top, roi.right, roi.bottom),
            extraRotationDegrees = focus.rotationDegrees
        )
        result.onSuccess { upload ->
            val inspection = cropPrivacyInspector.inspectCroppedBitmapForPrivacy(upload.previewBitmap)
            if (!isProcessing && activeDraft?.recognitionAttemptId == draft.recognitionAttemptId &&
                activeDraft?.productFocus == focus && openedSession.sameLogin(AuthSessionStore.snapshotOrNull())) {
                preparedCached = immutableCropCache.put(cacheKey, loginKey, focus, upload, inspection)
                preparedUpload = upload
                preparedFocus = focus
                preparedLoginId = openedSession.loginId
                croppedPrivacyInspection = inspection
            } else upload.previewBitmap.recycle()
        }.onFailure {
            noticeMessage = "Không thể chuẩn bị vùng ảnh sản phẩm."
        }
        isPreparingCloudCrop = false
        return preparedCached
    }

    LaunchedEffect(cloudJobState?.phase, cloudJobState?.updatedAtMillis) {
        val job = cloudJobState ?: return@LaunchedEffect
        when (job.phase) {
            CloudAnalysisPhase.SUCCEEDED -> {
                val fused = SmartSnapSessionDraftCache.get(accountKey, resolvedDraftUuid) ?: return@LaunchedEffect
                if (activeDraft?.recognitionAttemptId != fused.recognitionAttemptId) return@LaunchedEffect
                hybridProviderType = job.providerType
                activeDraft = fused
                syncVisibleFieldsFromDraft(fused)
                hybridAssessment = hybridAssessment?.copy(
                    draft = fused,
                    hybridState = fused.hybridState ?: HybridRecognitionState.IDENTIFIED,
                    buddyMessageVi = job.buddyMessageVi ?: hybridAssessment?.buddyMessageVi.orEmpty()
                )
                noticeMessage = job.statusMessageVi
                showCloudConsentSheet = false
            }
            CloudAnalysisPhase.FAILED_FALLBACK -> {
                showCloudConsentSheet = false
                noticeMessage = job.statusMessageVi
            }
            else -> Unit
        }
    }

    fun executeCloudProductAnalysis(consentState: SmartSnapCloudConsentState) {
        if (!com.moneylens.app.BuildConfig.SMARTSNAP_LIVE_APPROVED) return
        if (isRunningCloudAnalysis) return
        val upload = preparedUpload ?: return
        val owner = AuthSessionStore.snapshotOrNull() ?: return
        val currentSnap = buildCurrentDraftSnapshot()
        if (currentSnap.accountKey != SnapDraftResult.resolveAccountKey(owner)) {
            showCloudConsentSheet = false
            noticeMessage = "Phiên đăng nhập đã thay đổi; giữ nguyên kết quả trên thiết bị."
            return
        }
        val inspection = croppedPrivacyInspection ?: return
        if (!inspection.sanitization.isAllowed) {
            noticeMessage = inspection.sanitization.blockReasonVi
                ?: "Vùng ảnh cắt có nội dung nhạy cảm; không thể gửi AI Online."
            return
        }
        if (!consentState.isComplete()) return

        showCloudConsentSheet = false
        SmartSnapCloudAnalysisCoordinator.startAnalysis(
            draftSnapshot = currentSnap,
            upload = upload,
            consentState = consentState,
            availableCategories = activeCategories,
            matchedMemory = hybridAssessment?.matchedMemory,
            owner = owner,
            hybridCloudRepo = hybridCloudRepo,
            inboxStore = inboxStore,
            productMemory = productMemoryRepo.takeIf { currentSession == null || remoteMemoryVerified }
        )
    }

    LaunchedEffect(
        scanType,
        backendCloudAuthorized,
        isProcessing,
        activeDraft?.recognitionAttemptId,
        activeDraft?.productFocus,
        activeDraft?.cloudProviderType,
        currentSession?.loginId,
        persistedConsent
    ) {
        if (!com.moneylens.app.BuildConfig.SMARTSNAP_LIVE_APPROVED) return@LaunchedEffect
        val draft = activeDraft ?: return@LaunchedEffect
        if (scanType != SmartSnapScanType.PRODUCT || !backendCloudAuthorized || isProcessing) return@LaunchedEffect
        if (!draft.hasSelectedCloudProduct() || draft.confirmationState.isLockedForPayloadEdits) return@LaunchedEffect
        if (draft.cloudProviderType != null) return@LaunchedEffect

        val locallyComplete = draft.hybridState == HybridRecognitionState.IDENTIFIED &&
            !draft.productBrand.isNullOrBlank() &&
            !draft.categoryName.isNullOrBlank()
        val eligibility = when {
            locallyComplete -> CloudEligibilityDecision.SKIP_LOCAL_SUFFICIENT
            draft.analysisStatus == AnalysisStatus.UNCLEAR_IMAGE -> CloudEligibilityDecision.BLOCKED_QUALITY_INSUFFICIENT
            else -> CloudEligibilityDecision.RECOMMENDED_INCOMPLETE
        }
        val privacyTextCheck = CloudPrivacyTextSanitizer.evaluateForCloud(draft.rawOcrPreview, draft.barcodeValue)
        if (!eligibility.shouldOfferCloud || !privacyTextCheck.isAllowed) return@LaunchedEffect
        if (!NetworkMonitor.isOnline(context)) return@LaunchedEffect

        val cachedCrop = prepareCropPreview() ?: return@LaunchedEffect
        val payloadKey = "${draft.recognitionAttemptId}:${cachedCrop.upload.cropSha256}"
        val loginKey = currentSession?.loginId?.toString()
        if (shouldAutoAnalyzeProduct(
                scanType = scanType,
                backendCloudAuthorized = backendCloudAuthorized,
                isOnline = true,
                isProcessing = isProcessing,
                isPreparingCloudCrop = isPreparingCloudCrop,
                isRunningCloudAnalysis = isRunningCloudAnalysis,
                draft = draft,
                locallyComplete = locallyComplete,
                eligibility = eligibility,
                privacyTextAllowed = privacyTextCheck.isAllowed,
                cachedCrop = cachedCrop,
                currentLoginId = loginKey,
                consentState = persistedConsent,
                alreadyAttemptedForPayload = payloadKey in autoAnalyzedPayloads
            )
        ) {
            autoAnalyzedPayloads = autoAnalyzedPayloads + payloadKey
            executeCloudProductAnalysis(persistedConsent)
        } else if (!persistedConsent.isComplete() && !consentSheetDismissedForDraft && !showCloudConsentSheet) {
            consentOptIn = persistedConsent.consentOptIn
            consentAge18 = persistedConsent.consentAge18
            consentCropSafe = persistedConsent.consentCropSafe
            consentRegion = persistedConsent.consentRegion
            showCloudConsentSheet = true
        }
    }

    val isReceiptMode = scanType == SmartSnapScanType.RECEIPT
    val currentCloudPhase = cloudJobState?.takeIf {
        it.recognitionAttemptId == activeDraft?.recognitionAttemptId
    }?.phase
    BuddyTaskEffect(BuddyTaskScreen.REVIEW, when {
        isProcessing && isReceiptMode -> BuddyTaskPhase.RECEIPT_SCAN
        isProcessing -> BuddyTaskPhase.PRODUCT_SCAN
        isPreparingCloudCrop -> BuddyTaskPhase.PROCESSING
        currentCloudPhase == CloudAnalysisPhase.ANALYZING -> BuddyTaskPhase.THINKING
        currentCloudPhase == CloudAnalysisPhase.FAILED_FALLBACK -> BuddyTaskPhase.ERROR
        else -> null
    })
    val displayedBuddyState = if (isProcessing) BuddyState.ANALYZING else
        com.moneylens.app.data.smartsnap.buddyStateForCloud(
            currentCloudPhase,
            cloudJobState?.hasRecognizedProduct == true,
            activeDraft?.buddyState ?: BuddyState.NEEDS_USER_REVIEW
        )

    // Normal capture flows proceed directly to the single editable confirmation.
    LaunchedEffect(draftLoaded, isProcessing, diagnosticQa) {
        if (!diagnosticQa && draftLoaded && !isProcessing && onConfirmSmartSnap != null) {
            val snapshot = buildCurrentDraftSnapshot()
            SmartSnapSessionDraftCache.put(snapshot)
            onConfirmSmartSnap(snapshot)
        }
    }
    if (!diagnosticQa && onConfirmSmartSnap != null) {
        MoneyLensBackground {
            Column(
                Modifier.fillMaxSize().statusBarsPadding().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Xác nhận giao dịch AI", style = MaterialTheme.typography.titleLarge)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text("Đang phân tích ảnh…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = onRetake) { Text("Chụp lại") }
            }
        }
        return
    }

    MoneyLensBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onBack()
                }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Quay lại"
                    )
                }
                Text(
                    text = if (isReceiptMode) "Xem lại hóa đơn" else "Xem lại sản phẩm",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onRetake()
                }) {
                    Text("Chụp lại", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (isReceiptMode && !isProcessing && smartReceiptResult?.isReceipt != true) {
                Text(
                    if (smartReceiptResult?.documentClass == ReceiptDocument.POSSIBLE) {
                        "Có dấu hiệu hóa đơn. Hãy chụp gần hơn để hóa đơn chiếm phần lớn khung hình, hoặc nhập thủ công."
                    } else "Chưa nhận diện được hóa đơn. Bạn có thể chụp lại hoặc nhập thông tin thủ công bên dưới.",
                    modifier = Modifier.testTag("review-receipt-unrecognized")
                )
                if (onCaptureProduct != null) {
                    OutlinedButton(onClick = onCaptureProduct) { Text("Chụp sản phẩm") }
                }
            }

            // Image Preview Box
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant
            ) {
                Box(contentAlignment = Alignment.Center) {
                    val bitmap = bitmapState.value
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = if (isReceiptMode) "Ảnh hóa đơn" else "Ảnh sản phẩm",
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(20.dp))
                        )
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                modifier = Modifier.size(48.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Đang tải ảnh…",
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            if (scanType == SmartSnapScanType.PRODUCT) {
                                showCloudConsentSheet = false
                                requestedProductRoi = null
                                restoreSavedAnalysis = false
                                isProcessing = true
                            }
                            rotationDegrees = (rotationDegrees + 90f) % 360f
                        },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.5f))
                    ) {
                        Icon(
                            imageVector = Icons.Default.RotateRight,
                            contentDescription = "Xoay ảnh",
                            tint = Color.White
                        )
                    }
                }
            }

            if ((diagnosticQa || backendCloudAuthorized) && scanType == SmartSnapScanType.PRODUCT &&
                bitmapState.value != null &&
                activeDraft?.confirmationState?.isLockedForPayloadEdits != true
            ) {
                OutlinedButton(onClick = { selectingProductRoi = true }, enabled = !isProcessing) {
                    Text("Chọn vùng sản phẩm")
                }
            }
            if (diagnosticQa && scanType == SmartSnapScanType.PRODUCT && bitmapState.value != null &&
                activeDraft?.confirmationState?.isLockedForPayloadEdits != true
            ) {
                if (diagnosticQa && BuildConfig.DEBUG && scanType == SmartSnapScanType.PRODUCT) {
                    val qaAvailable = !isProcessing && requestedQaAttempt == null &&
                        recordingQaAttempt == null && !exportingQaTrace
                    fun requestQa(compare: Boolean) {
                        if (requestedQaAttempt != null || recordingQaAttempt != null) return
                        savedQaTrace = null
                        shadowComparison = null
                        showComparisonEvidence = false
                        qaStatus = "Đã yêu cầu ghi trace QA."
                        requestedQaAttempt = RecognitionQaRequest(ProductRecognitionTrace.newAttemptId(),
                            compare, rotationDegrees, requestedProductRoi)
                        productScanRevision++
                    }
                    TextButton(enabled = qaAvailable, onClick = { requestQa(compare = false) }) {
                        Text("Quét lại và lưu trace QA cục bộ")
                    }
                    Text("Semantic Shadow QA")
                    androidx.compose.foundation.layout.Row {
                        androidx.compose.material3.Switch(
                            checked = shadowOptIn, onCheckedChange = { shadowOptIn = it }, enabled = qaAvailable
                        )
                        Text("So sánh V1 / V2 / P3")
                    }
                    Text("Dùng ảnh hiện tại và một lượt OCR cục bộ. Kết quả đối chứng chỉ dùng cho QA.")
                    TextButton(enabled = qaAvailable && shadowOptIn, onClick = { requestQa(compare = true) }) {
                        Text("Quét và so sánh 3 Parser")
                    }
                    qaStatus?.let { Text(it) }
                    shadowComparison?.let { result ->
                        Text("Kết quả đối chứng Parser · ${result.status}")
                        for (parser in result.results) {
                            val label = when (parser.parser) {
                                "V1" -> "V1 — Production baseline"
                                "V2" -> "V2 — Layout baseline"
                                else -> "P3 — Semantic candidate"
                            }
                            Text("$label · ${parser.status}")
                            for ((field, value) in parser.fields) Text("$field · $value")
                        }
                        TextButton(onClick = { showComparisonEvidence = !showComparisonEvidence }) {
                            Text(if (showComparisonEvidence) "Ẩn bằng chứng đối chứng" else "Xem bằng chứng đối chứng")
                        }
                        if (showComparisonEvidence) {
                            Text(result.attemptId)
                            Text("OCR · ${result.evidenceHash}")
                            for (parser in result.results) {
                                Text("${parser.parser} · ${parser.inputHash ?: parser.status}")
                                parser.evidence?.let { Text(it.toString()) }
                            }
                            for (line in result.source.spatial?.lines.orEmpty()) {
                                Text("${line.id} · ${line.box.text}")
                            }
                        }
                    }
                    savedQaTrace?.let { saved ->
                        Text("${saved.attemptId} · ${saved.stageCount} stage · ${saved.size} byte")
                        Text("${java.util.Date(saved.savedAt)} · ${if (saved.partial) "Partial" else "Complete"}")
                        Text("SHA-256: ${saved.sha256}")
                        if (RecognitionTraceExport.supported()) {
                            Text("JSON có thể chứa chữ đọc từ ảnh. Tệp xuất nằm trong Downloads.")
                            TextButton(enabled = !exportingQaTrace, onClick = {
                                exportingQaTrace = true
                                scope.launch {
                                    try {
                                        val exported = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            RecognitionTraceExport.export(context, saved)
                                        }
                                        if (savedQaTrace == saved) qaStatus = if (exported)
                                            "Đã xuất JSON vào Downloads/MoneyLens QA."
                                        else "Không thể xuất JSON. Kiểm tra bộ nhớ và tệp trace."
                                    } finally {
                                        exportingQaTrace = false
                                    }
                                }
                            }) { Text("Xuất Recognition Trace JSON") }
                        }
                    }
                }
            }

            // Buddy Assistant Status Card (Hybrid V2 state + Price Memory insight)
            BuddyStatusCard(
                buddyState = displayedBuddyState,
                cloudPhase = currentCloudPhase,
                receiptRecognition = if (isProcessing || currentCloudPhase != null) null else smartReceiptResult?.recognition,
                receiptDocument = if (isProcessing || currentCloudPhase != null) null else smartReceiptResult?.documentClass,
                detailMessage = if (isProcessing || currentCloudPhase != null) null
                else activeDraft?.evidenceNotes?.firstOrNull { it.startsWith("Có nhiều ứng viên") ||
                    it.startsWith("Vùng chọn chứa") || it.startsWith("Chưa xác định được vùng") }
                    ?: smartReceiptResult?.let { receipt ->
                    if (receipt.documentClass == ReceiptDocument.POSSIBLE) receipt.evidenceNotes.firstOrNull()
                    else receipt.reconciliation.statusMessageVi.takeIf { receipt.isReceipt }
                } ?: hybridAssessment?.buddyMessageVi ?: activeDraft?.amountEvidenceNote ?: activeDraft?.evidenceNotes?.firstOrNull(),
                amountSource = if (isProcessing) null else activeDraft?.amountSource,
                hybridState = if (isProcessing) null else activeDraft?.hybridState,
                priceComparisonSummary = if (isProcessing) null else hybridAssessment?.priceComparisonSummaryVi
            )

            // Quick Scan & Hybrid Results Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = "Kết quả AI bóc tách",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        val statusText = when {
                            isProcessing -> "Đang đọc…"
                            activeDraft?.analysisSource == AnalysisSource.HYBRID_GEMINI_ASSIST -> "Hybrid AI"
                            activeDraft?.analysisSource == AnalysisSource.HYBRID_LOCAL_MEMORY -> "Bộ nhớ SP"
                            smartReceiptResult != null -> smartReceiptResult?.recognition?.labelVi.orEmpty()
                            activeDraft?.analysisStatus == AnalysisStatus.SUCCESS -> "Quick Scan"
                            else -> "Cần kiểm tra"
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isProcessing) MaterialTheme.colorScheme.secondaryContainer
                            else if (activeDraft?.analysisStatus == AnalysisStatus.SUCCESS &&
                                (smartReceiptResult == null || smartReceiptResult?.recognition == ReceiptRecognition.MATCHED)) Color(0xFFE5F5ED)
                            else Color(0xFFFCEDCD)
                        ) {
                            Text(
                                text = statusText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isProcessing) MaterialTheme.colorScheme.onSecondaryContainer
                                else if (activeDraft?.analysisStatus == AnalysisStatus.SUCCESS &&
                                (smartReceiptResult == null || smartReceiptResult?.recognition == ReceiptRecognition.MATCHED)) Color(0xFF1B6B40)
                                else Color(0xFF8A5400),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    if (isProcessing) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(12.dp))
                            Text("Đang phân tích nhanh & kiểm tra Bộ nhớ sản phẩm…", fontSize = 12.sp)
                        }
                    } else {
                        val draft = activeDraft

                        // Barcode, Structured Variant/Size, & Generic Image Labels chips (Product mode)
                        if (draft != null && (
                                !draft.barcodeValue.isNullOrBlank() ||
                                    !draft.productBrand.isNullOrBlank() ||
                                    !draft.productVariant.isNullOrBlank() ||
                                    !draft.packageSize.isNullOrBlank() ||
                                    draft.genericLabels.isNotEmpty()
                                )
                        ) {
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                draft.barcodeValue?.let { code ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = colors.lightBlueSurface) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            Icon(Icons.Outlined.QrCodeScanner, contentDescription = null, modifier = Modifier.size(14.dp))
                                            Text("${draft.barcodeFormat ?: "Barcode"}: $code", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                                draft.productBrand?.let { brand ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFE5F5ED)) {
                                        Text("Hãng: $brand", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1B6B40), modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                    }
                                }
                                draft.productVariant?.let { variant ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFE7F1F8)) {
                                        Text("Loại: $variant", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF1F4E79), modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                    }
                                }
                                draft.packageSize?.let { size ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = Color(0xFFF3EDF9)) {
                                        Text("Quy cách: $size", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                    }
                                }
                                draft.genericLabels.forEach { lbl ->
                                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
                                        Text("Nhãn ảnh: $lbl", fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                                    }
                                }
                            }
                        }

                        val unresolved = draft?.unresolvedProductCandidates.orEmpty()
                        if (draft?.productBrand == null && unresolved.isNotEmpty()) {
                            Text("Ứng viên cần xác nhận: " + unresolved.take(3).joinToString(" · "),
                                fontSize = 11.sp)
                        }

                        // Ambiguous Product Memory Candidate Selector (e.g. 180ml vs 1L, Ít đường vs Không đường)
                        val candidates = hybridAssessment?.candidateMemories.orEmpty()
                        if (!isReceiptMode && candidates.isNotEmpty() && draft != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color(0xFFFCEDCD).copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "Chọn đúng sản phẩm từ Bộ nhớ của bạn:",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFF8A5400)
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        candidates.forEach { entry ->
                                            val label = buildString {
                                                append(entry.productName)
                                                entry.packageSize?.let { append(" ($it)") }
                                                append(" · ${money(entry.lastConfirmedPrice)}")
                                            }
                                            FilterChip(
                                                selected = draft.matchedMemoryId == entry.memoryId,
                                                onClick = {
                                                    val currentSnap = buildCurrentDraftSnapshot()
                                                    val updated = SmartResultFusion.applyMemoryCandidateSelection(currentSnap, entry)
                                                    activeDraft = updated
                                                    SmartSnapSessionDraftCache.put(updated)
                                                    syncVisibleFieldsFromDraft(updated)
                                                    hybridAssessment = hybridAssessment?.copy(
                                                        draft = updated,
                                                        hybridState = HybridRecognitionState.IDENTIFIED,
                                                        matchedMemory = entry,
                                                        buddyMessageVi = updated.amountEvidenceNote ?: "Đã chọn ${entry.productName}."
                                                    )
                                                },
                                                label = { Text(label, fontSize = 11.5.sp) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Conflicting Total Candidates Picker (if receipt/tag shows multiple amounts)
                        if (draft != null && draft.conflictingAmounts.isNotEmpty()) {
                            Text(
                                text = "Phát hiện nhiều mức giá, chọn mức đúng:",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF8A5400)
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                draft.conflictingAmounts.forEach { candidate ->
                                    FilterChip(
                                        selected = editedAmount == candidate.toString(),
                                        onClick = {
                                            editedAmount = candidate.toString()
                                            userEditedAmount = true
                                        },
                                        label = { Text(money(candidate), fontWeight = FontWeight.Bold) }
                                    )
                                }
                            }
                        }

                        // SS-05A Smart Receipt Breakdown & Reconciliation (Receipt Mode)
                        if (isReceiptMode && smartReceiptResult?.isReceipt == true) {
                            SmartReceiptBreakdownCard(
                                result = smartReceiptResult!!,
                                onReview = { result: SmartReceiptResult ->
                                    smartReceiptResult = result
                                    if (!userEditedNote) editedNote = result.lineItems.joinToString(", ") { it.name }
                                    val snapshot = buildCurrentDraftSnapshot()
                                    activeDraft = snapshot
                                    SmartSnapSessionDraftCache.put(snapshot)
                                }.takeUnless { activeDraft?.confirmationState?.isLockedForPayloadEdits == true }
                            )
                        }

                        // SS-05A Smart Basket Mode (Product Mode)
                        if (diagnosticQa && !isReceiptMode && !isProcessing) {
                            SmartBasketReviewCard(
                                basketDraft = basketDraft,
                                previewBitmap = basketPreviewBitmap,
                                selectedObjectId = selectedBasketObjectId,
                                isScanningBasket = isScanningBasket,
                                onRunBasketScan = {
                                    scope.launch {
                                        isScanningBasket = true
                                        val path = activeDraft?.originalImagePath ?: photoPath
                                        val bmp = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            BitmapFactory.decodeFile(path)
                                        }
                                        if (bmp != null) {
                                            basketPreviewBitmap = bmp
                                            val detector = LiteRtProductObjectDetector(context)
                                            val embedder = LiteRtProductImageEmbedder(context)
                                            try {
                                                val draft = smartBasketEngine.analyzeBitmap(
                                                    context = context,
                                                    bitmap = bmp,
                                                    draftUuid = resolvedDraftUuid,
                                                    accountKey = accountKey,
                                                    detector = detector,
                                                    embedder = embedder,
                                                    productMemoryRepo = productMemoryRepo
                                                )
                                                basketDraft = draft
                                                selectedBasketObjectId = draft.detections.firstOrNull()?.objectId
                                            } finally {
                                                detector.close()
                                                embedder.close()
                                            }
                                        }
                                        isScanningBasket = false
                                    }
                                },
                                onSelectDetection = { objId -> selectedBasketObjectId = objId },
                                onUpdateBasket = { updated -> basketDraft = updated },
                                onApplyBasketToTransaction = { applied ->
                                    appliedBasket = applied
                                    editedTitle = if (applied.items.size == 1) {
                                        applied.items.first().displayName
                                    } else {
                                        "Giỏ hàng (${applied.totalQuantity} món)"
                                    }
                                    userEditedTitle = true
                                    if (applied.hasCompletePrices && applied.knownTotalVnd > 0L) {
                                        editedAmount = applied.knownTotalVnd.toString()
                                        userEditedAmount = true
                                    }
                                    editedNote = applied.formatSummaryNote()
                                    userEditedNote = true
                                    noticeMessage = if (applied.hasCompletePrices) {
                                        "Đã áp dụng giỏ hàng (${applied.totalQuantity} món) vào giao dịch."
                                    } else {
                                        "Đã chép danh sách giỏ hàng. Vui lòng nhập giá cho món 'Chưa xác định'."
                                    }
                                }
                            )
                        }

                        // Amount Field (blank if Unknown; never forced to 0)
                        OutlinedTextField(
                            value = editedAmount,
                            onValueChange = {
                                editedAmount = it.filter(Char::isDigit)
                                userEditedAmount = true
                            },
                            label = { Text("Số tiền thanh toán") },
                            placeholder = { Text("Nhập số tiền thực trả") },
                            suffix = { Text("đ", fontWeight = FontWeight.Bold) },
                            visualTransformation = com.moneylens.app.ui.screens.transaction.form.VndAmountVisualTransformation(false),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                            }),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("review-amount-input"),
                            shape = RoundedCornerShape(14.dp),
                            textStyle = LocalTextStyle.current.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        )

                        // Product Name / Transaction Title
                        if (!isReceiptMode) {
                            OutlinedTextField(
                                value = editedTitle,
                                onValueChange = {
                                    editedTitle = it
                                    userEditedTitle = true
                                },
                                label = { Text("Tên sản phẩm / Giao dịch") },
                                placeholder = { Text("Nhập tên sản phẩm nếu chưa nhận ra") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("review-product-title-input"),
                                shape = RoundedCornerShape(14.dp)
                            )
                        }

                        TextButton(onClick = { optionalExpanded = !optionalExpanded }) {
                            Text(if (optionalExpanded) "Thu gọn thông tin bổ sung" else "Thông tin bổ sung")
                        }
                        // Merchant / Brand Field
                        if (isReceiptMode || optionalExpanded) {
                        OutlinedTextField(
                            value = editedMerchant,
                            onValueChange = {
                                editedMerchant = it
                                userEditedMerchant = true
                            },
                            label = { Text(if (isReceiptMode) "Cửa hàng / Người bán" else "Thương hiệu / Cửa hàng (tuỳ chọn)") },
                            placeholder = { Text("vd: Co.opmart, WinMart, Vinamilk...") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("review-merchant-input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        }
                        // Date Field
                        OutlinedTextField(
                            value = editedDate,
                            onValueChange = {
                                editedDate = it
                                userEditedDate = true
                            },
                            label = { Text("Ngày giao dịch") },
                            placeholder = { Text("dd/MM/yyyy") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("review-date-input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        // Note / Items Field
                        if (isReceiptMode || optionalExpanded) {
                        OutlinedTextField(
                            value = editedNote,
                            onValueChange = {
                                editedNote = it
                                userEditedNote = true
                            },
                            label = { Text("Ghi chú / Sản phẩm") },
                            placeholder = { Text("Ghi chú hóa đơn hoặc mô tả") },
                            maxLines = 3,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("review-note-input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        }
                        // Field Provenance Summary & Suggested Category
                        if (draft != null) {
                            draft.categoryName?.let { catName ->
                                Text(
                                    text = "Danh mục gợi ý: $catName",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.primaryAccessible
                                )
                            }
                            if (draft.fieldProvenance.isNotEmpty()) {
                                val provText = draft.fieldProvenance.entries.joinToString(" · ") { (k, v) ->
                                    val label = when (k) {
                                        SmartSnapEditableField.TITLE -> "Tên"
                                        SmartSnapEditableField.AMOUNT -> "Giá"
                                        SmartSnapEditableField.MERCHANT -> "Hãng/Nơi bán"
                                        SmartSnapEditableField.CATEGORY -> "Danh mục"
                                        else -> k.name
                                    }
                                    "$label: ${v.labelVi}"
                                }
                                Text(
                                    text = "Nguồn dữ liệu: $provText",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (draft.evidenceNotes.isNotEmpty()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        draft.evidenceNotes.take(4).forEach { noteLine ->
                                            Text("• $noteLine", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        // Hybrid AI Cloud Deep Analysis Card (explicit user opt-in, crop preview, zero financial/PII upload)
                        if (isReceiptMode) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        text = "Chế độ hóa đơn xử lý hoàn toàn trên thiết bị để bảo vệ dữ liệu tài chính.",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            val locallyComplete = draft?.hybridState == HybridRecognitionState.IDENTIFIED &&
                                !draft.productBrand.isNullOrBlank() &&
                                !draft.categoryName.isNullOrBlank()
                            val eligibility = when {
                                locallyComplete -> CloudEligibilityDecision.SKIP_LOCAL_SUFFICIENT
                                draft?.analysisStatus == AnalysisStatus.UNCLEAR_IMAGE -> CloudEligibilityDecision.BLOCKED_QUALITY_INSUFFICIENT
                                draft?.hasSelectedCloudProduct() == true -> CloudEligibilityDecision.RECOMMENDED_INCOMPLETE
                                else -> hybridAssessment?.cloudEligibility ?: CloudEligibilityDecision.BLOCKED_UNSELECTED_PRODUCT
                            }
                            val privacyTextCheck = remember(draft?.rawOcrPreview, draft?.barcodeValue) {
                                CloudPrivacyTextSanitizer.evaluateForCloud(draft?.rawOcrPreview, draft?.barcodeValue)
                            }
                            val canOfferCloudButton = backendCloudAuthorized
                                && eligibility.shouldOfferCloud && !isProcessing &&
                                draft?.hasSelectedCloudProduct() == true && !draft.confirmationState.isLockedForPayloadEdits &&
                                draft.cloudProviderType == null &&
                                !locallyComplete && privacyTextCheck.isAllowed

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.lightBlueSurface.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, colors.border),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Outlined.CloudQueue, contentDescription = null, modifier = Modifier.size(18.dp), tint = colors.primaryAccessible)
                                        Text(
                                            text = if (backendCloudAuthorized) "Phân tích sâu với AI Online" else "AI Online chưa được bật",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.textPrimary
                                        )
                                    }
                                    Text(
                                        text = if (!privacyTextCheck.isAllowed) {
                                            privacyTextCheck.blockReasonVi ?: eligibility.labelVi
                                        } else {
                                            eligibility.labelVi
                                        },
                                        fontSize = 11.sp,
                                        color = colors.textSecondary
                                    )
                                    OutlinedButton(
                                        onClick = {
                                            if (!canOfferCloudButton) return@OutlinedButton
                                            val draftOwner = activeDraft?.accountKey ?: accountKey
                                            if (draftOwner != accountKey) {
                                                noticeMessage = "Bản nháp thuộc tài khoản khác; không thể gửi phân tích AI Online."
                                                return@OutlinedButton
                                            }
                                            if (currentSession == null) {
                                                noticeMessage = "Tính năng AI Online cần đăng nhập tài khoản; bạn vẫn có thể nhập hoặc dùng Quick Scan cục bộ."
                                                return@OutlinedButton
                                            }
                                            if (!NetworkMonitor.isOnline(context)) {
                                                noticeMessage = "Thiết bị đang ngoại tuyến; tiếp tục dùng kết quả Quick Scan & Bộ nhớ sản phẩm."
                                                return@OutlinedButton
                                            }
                                            cloudStatusNotice = null
                                            scope.launch {
                                                val cachedCrop = prepareCropPreview()
                                                when (val st = hybridCloudRepo.fetchStatus()) {
                                                    is HybridStatusOutcome.Available -> {
                                                        hybridProviderType = st.status.providerType
                                                        cloudReady = st.status.isCloudProviderReady()
                                                        backendCloudAuthorized = cloudReady
                                                        cloudStatusNotice = listOfNotNull(
                                                            st.status.noticeVi,
                                                            st.status.creditsRemaining?.let { "Lượt còn lại: $it" },
                                                            if (!cloudReady) "Phân tích sâu chưa khả dụng cho ảnh này." else null
                                                        ).joinToString("\n")
                                                    }
                                                    is HybridStatusOutcome.Unavailable -> {
                                                        cloudStatusNotice = st.reasonVi
                                                    }
                                                }
                                                if (cloudReady && persistedConsent.isComplete() &&
                                                    cachedCrop?.privacyInspection?.sanitization?.isAllowed == true
                                                ) {
                                                    executeCloudProductAnalysis(persistedConsent)
                                                } else {
                                                    consentOptIn = persistedConsent.consentOptIn
                                                    consentAge18 = persistedConsent.consentAge18
                                                    consentCropSafe = persistedConsent.consentCropSafe
                                                    consentRegion = persistedConsent.consentRegion
                                                    showCloudConsentSheet = true
                                                }
                                            }
                                        },
                                        enabled = canOfferCloudButton && !isPreparingCloudCrop && !isRunningCloudAnalysis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("review-ask-buddy-online"),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = "Phân tích sâu",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        val (rawText, parserText) = recognitionOcrText(draft)
                        if (rawText.isNotBlank() || parserText.isNotBlank()) {
                            TextButton(
                                onClick = { showRawText = !showRawText },
                                modifier = Modifier.align(Alignment.Start)
                            ) {
                                Text(
                                    text = if (showRawText) "Ẩn bằng chứng OCR ▲" else "Xem bằng chứng OCR ▼",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            AnimatedVisibility(visible = showRawText) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        if (rawText.isNotBlank()) Text("OCR gốc (ML Kit)\n$rawText", fontSize = 11.sp)
                                        if (parserText.isNotBlank()) Text("Văn bản sau xử lý (đầu vào parser)\n$parserText", fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Primary Action: Proceed to Confirmation
            Button(
                onClick = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    val snapshot = buildCurrentDraftSnapshot()
                    SmartSnapSessionDraftCache.put(snapshot)

                    if (onConfirmSmartSnap != null) {
                        onConfirmSmartSnap(snapshot)
                    } else if (onConfirmDraft != null) {
                        val parsedAmount = editedAmount.toLongOrNull()
                        val updatedResult = ReceiptOcrResult(
                            merchant = editedMerchant.ifBlank { editedTitle }.ifBlank { null },
                            date = editedDate.ifBlank { null },
                            amount = parsedAmount,
                            note = editedNote.ifBlank { null },
                            rawText = activeDraft?.rawOcrPreview.orEmpty(),
                            confidenceLabel = snapshot.buddyState.titleVi,
                            isSuccess = parsedAmount != null && parsedAmount > 0L
                        )
                        onConfirmDraft(updatedResult)
                    } else {
                        noticeMessage = "Đã xác nhận kết quả nháp OCR (Chưa tạo giao dịch tự động)."
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                shape = RoundedCornerShape(16.dp),
                enabled = !isProcessing
            ) {
                Text(
                    text = "Xác nhận kết quả nháp",
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }

            // Save to Snap Inbox (never creates a transaction and NEVER saves to Product Memory)
            OutlinedButton(
                onClick = {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    scope.launch {
                        val draftToSave = buildCurrentDraftSnapshot().copy(
                            confirmationState = DraftConfirmationState.SAVED_IN_INBOX
                        )
                        inboxStore.saveOrUpdateDraft(draftToSave)
                        SmartSnapSessionDraftCache.put(draftToSave)
                        if (onSavedToInbox != null) {
                            onSavedToInbox()
                        } else {
                            noticeMessage = "Đã lưu bản nháp vào Snap Inbox (chưa tạo giao dịch)."
                        }
                    }
                },
                enabled = !isProcessing,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("review-save-to-inbox"),
                shape = RoundedCornerShape(16.dp)
            ) {
                Icon(Icons.Outlined.Inbox, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Lưu vào Snap Inbox")
            }

            OutlinedButton(
                onClick = onRetake,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
                shape = RoundedCornerShape(16.dp)
            ) {
                Text(if (isReceiptMode) "Chụp lại hóa đơn khác" else "Chụp lại ảnh khác")
            }

            Spacer(modifier = Modifier.height(18.dp))
        }
    }

    if (selectingProductRoi) {
        bitmapState.value?.let { bitmap ->
            ProductRoiDialog(
                bitmap = bitmap,
                onDismiss = { selectingProductRoi = false },
                onSelect = { roi ->
                    selectingProductRoi = false
                    restoreSavedAnalysis = false
                    isProcessing = true
                    appliedBasket = null
                    hybridAssessment = null
                    showCloudConsentSheet = false
                    requestedProductRoi = roi
                    productScanRevision++
                }
            )
        }
    }

    // Explicit Crop Preview & Gemini Free Tier Consent ModalBottomSheet
    if (showCloudConsentSheet && (diagnosticQa || backendCloudAuthorized)) {
        ModalBottomSheet(
            onDismissRequest = {
                if (!isRunningCloudAnalysis) {
                    consentSheetDismissedForDraft = true
                    showCloudConsentSheet = false
                }
            }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Xem trước vùng ảnh gửi AI Online",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Bản QA chỉ gửi ảnh cắt đã bỏ EXIF/GPS tới máy chủ thử nghiệm. Hãy xem kỹ ảnh cắt và loại bỏ dữ liệu cá nhân trước khi đồng ý.",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (hybridProviderType == "FAKE_QA") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFFFFF4E5),
                        border = BorderStroke(1.dp, Color(0xFFE6A23C)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "CẢNH BÁO QA: Máy chủ đang bật chế độ mô phỏng FAKE_QA (không phải Google Gemini thật). Kết quả chỉ dùng kiểm tra luồng tích hợp.",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF7A4B00),
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                cloudStatusNotice?.let { statusMsg ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.lightBlueSurface.copy(alpha = 0.65f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(statusMsg, fontSize = 11.5.sp, modifier = Modifier.padding(10.dp))
                    }
                }

                // Exact Cropped Image Preview
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(170.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center
                ) {
                    val upload = preparedUpload
                    if (isPreparingCloudCrop) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp))
                    } else if (upload != null) {
                        Image(
                            bitmap = upload.previewBitmap.asImageBitmap(),
                            contentDescription = "Vùng ảnh cắt gửi AI",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                preparedUpload?.let { upload ->
                    Text(
                        text = "Kích thước gửi: ${upload.width}x${upload.height}px · ${(upload.jpegBytes.size / 1024).coerceAtLeast(1)} KB · Không EXIF/GPS",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                val cropSanitization = croppedPrivacyInspection?.sanitization
                if (cropSanitization != null && !cropSanitization.isAllowed) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = cropSanitization.blockReasonVi
                                ?: "Phát hiện nội dung nhạy cảm trong vùng ảnh đã cắt; chặn gửi AI Cloud.",
                            fontSize = 11.5.sp,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Mandatory explicit consent checkboxes (separate from SS-04)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentOptIn, onCheckedChange = { consentOptIn = it }, modifier = Modifier.testTag("cloud-consent"))
                    Text(
                        text = "Tôi đồng ý gửi đúng vùng ảnh xem trước để nhận diện sản phẩm.",
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentAge18, onCheckedChange = { consentAge18 = it }, modifier = Modifier.testTag("cloud-age"))
                    Text(
                        text = "Tôi xác nhận từ 18 tuổi trở lên và đồng ý điều khoản xử lý ảnh của Google Gemini.",
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentCropSafe, onCheckedChange = { consentCropSafe = it }, modifier = Modifier.testTag("cloud-crop"))
                    Text(
                        text = "Tôi đã xem ảnh cắt phía trên và tự xác nhận không chứa CCCD, thẻ ngân hàng, mã VietQR hay dữ liệu nhạy cảm.",
                        fontSize = 11.5.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = consentRegion, onCheckedChange = { consentRegion = it }, modifier = Modifier.testTag("cloud-region"))
                    Text("Tôi xác nhận đang ở ngoài EEA, Vương quốc Anh và Thụy Sĩ.", fontSize = 11.5.sp)
                }

                val canSubmitCloud = cloudReady && consentRegion && consentOptIn && consentAge18 && consentCropSafe &&
                    preparedFocus != null && activeDraft?.productFocus == preparedFocus &&
                    preparedLoginId != null && currentSession?.loginId == preparedLoginId &&
                    preparedUpload != null &&
                    !isPreparingCloudCrop &&
                    !isRunningCloudAnalysis &&
                    (croppedPrivacyInspection?.sanitization?.isAllowed == true)

                Button(
                    onClick = {
                        if (!canSubmitCloud || isRunningCloudAnalysis) return@Button
                        val newConsent = SmartSnapCloudConsentState(
                            consentOptIn = consentOptIn,
                            consentAge18 = consentAge18,
                            consentCropSafe = consentCropSafe,
                            consentRegion = consentRegion,
                            privacyNoticeVersion = CloudPrivacyTextSanitizer.PRIVACY_NOTICE_VERSION
                        )
                        SmartSnapCloudConsentStore.save(context, accountKey, newConsent)
                        persistedConsent = newConsent
                        scope.launch {
                            executeCloudProductAnalysis(newConsent)
                        }
                    },
                    enabled = canSubmitCloud,
                    modifier = Modifier.fillMaxWidth().height(48.dp).testTag("cloud-submit"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = if (isRunningCloudAnalysis) "Đang hỏi Buddy AI Online…" else "Gửi vùng ảnh cắt để nhận diện",
                        fontWeight = FontWeight.Bold
                    )
                }

                OutlinedButton(
                    onClick = {
                        consentSheetDismissedForDraft = true
                        showCloudConsentSheet = false
                    },
                    enabled = !isRunningCloudAnalysis,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text("Hủy, giữ kết quả trên thiết bị")
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    noticeMessage?.let { msg ->
        MoneyLensNotice(msg) { noticeMessage = null }
    }
}

private fun formatIsoToDdMmYyyy(iso: String): String {
    return runCatching {
        LocalDateTime.parse(iso).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
    }.getOrDefault("")
}

private fun resolveDdMmYyyyToIso(ddMmYyyy: String, fallbackIso: String): String {
    val clean = ddMmYyyy.trim()
    if (clean.isBlank()) return fallbackIso
    return runCatching {
        val date = java.time.LocalDate.parse(clean, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        val time = runCatching { LocalDateTime.parse(fallbackIso).toLocalTime() }
            .getOrDefault(java.time.LocalTime.now().withNano(0))
        LocalDateTime.of(date, time).withNano(0).format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
    }.getOrDefault(fallbackIso)
}


@Composable
private fun ProductRoiDialog(bitmap: ImageBitmap, onDismiss: () -> Unit, onSelect: (NormalizedProductRoi) -> Unit) {
    var start by remember { mutableStateOf(Offset.Zero) }
    var end by remember { mutableStateOf(Offset.Zero) }
    var selection by remember { mutableStateOf<NormalizedProductRoi?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Chọn vùng sản phẩm") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Kéo khung sát một sản phẩm. Chụp gần hơn nếu không thấy rõ nhãn.")
                Box(Modifier.fillMaxWidth().aspectRatio(bitmap.width.toFloat() / bitmap.height)) {
                    Image(bitmap, "Ảnh để chọn vùng sản phẩm", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    Canvas(Modifier.fillMaxSize().pointerInput(bitmap) {
                        detectDragGestures(
                            onDragStart = { start = it; end = it; selection = null },
                            onDrag = { change, delta -> change.consume(); end += delta },
                            onDragEnd = {
                                val left = (minOf(start.x, end.x) / size.width).coerceIn(0f, 1f)
                                val top = (minOf(start.y, end.y) / size.height).coerceIn(0f, 1f)
                                val right = (maxOf(start.x, end.x) / size.width).coerceIn(0f, 1f)
                                val bottom = (maxOf(start.y, end.y) / size.height).coerceIn(0f, 1f)
                                if (right - left > 0.04f && bottom - top > 0.04f) {
                                    selection = NormalizedProductRoi(left, top, right, bottom)
                                }
                            }
                        )
                    }) {
                        drawRect(Color.Cyan, Offset(minOf(start.x, end.x), minOf(start.y, end.y)),
                            Size(kotlin.math.abs(start.x - end.x), kotlin.math.abs(start.y - end.y)), style = Stroke(3f))
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = selection != null, onClick = { selection?.let(onSelect) }) { Text("Quét vùng này") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Hủy") } }
    )
}

private data class RecognitionQaRequest(
    val attemptId: String,
    val compare: Boolean,
    val rotation: Float,
    val roi: NormalizedProductRoi?
)
