package com.moneylens.app.ui.screens.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.moneylens.app.BuildConfig
import com.moneylens.app.data.auth.AuthSessionStore
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.smartsnap.ConfirmScanTransactionRequestDto
import com.moneylens.app.ui.theme.MoneyLensDesign
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import java.util.Currency
import java.math.BigDecimal
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.GET
import retrofit2.http.POST

internal data class QaVisionRequest(val confirmedFixtureOnly: Boolean, val fixture: String)

internal data class QaVisionResult(
    val title: String?,
    val itemType: String?,
    val category: String?,
    val brand: String?,
    val modelObservation: String?,
    val source: String?,
    val needsUserReview: Boolean?,
    val amount: Long?,
    val purchaseDate: String?,
    val merchantName: String?,
    val currency: String?,
    val draftId: String? = null
) {
    fun usableQaResponse(): Boolean =
        needsUserReview == true && amount == null && purchaseDate == null && merchantName == null &&
            currency == null && source in setOf("HISTORICAL_RESPONSE_REPLAY", "SYNTHETIC_FAKE") &&
            (title == null || title.isNotBlank()) &&
            (category == null || category in qaVisionCategories ||
                category.toLongOrNull()?.takeIf { it > 0 }?.toString() == category) &&
            (title != null || (category == null && itemType == null && brand == null))
}

internal data class QaExpenseCategory(
    val categoryId: Long, val name: String, val type: String, val ownership: String, val active: Boolean, val archived: Boolean
) {
    val selectable: Boolean get() = categoryId > 0 && active && !archived && type == "EXPENSE" &&
        ownership in setOf("SYSTEM", "USER")
}

internal data class QaVisionAccount(
    val currency: String, val timeZone: String, val recordingDate: String, val categories: List<QaExpenseCategory>,
    val suggestedCategoryIds: Map<String, Long>
) {
    fun categoryFor(hint: String?): Long? = hint?.let { suggestedCategoryIds[it] }?.takeIf { id ->
        categories.any { it.categoryId == id && it.selectable }
    }
}

internal data class QaSavedExpense(val transactionId: Long, val clientUuid: String, val qaOnly: Boolean)

private interface QaVisionApi {
    @POST("api/v1/smart-snap/vision-product-qa/manual")
    suspend fun manual(@Header("Authorization") bearer: String, @Body request: Map<String, Boolean>): Response<Map<String, String>>

    @POST("api/v1/smart-snap/vision-product-qa/confirm")
    suspend fun confirm(
        @Header("Authorization") bearer: String,
        @Header("Idempotency-Key") key: String,
        @Header("Vision-QA-Confirmed") confirmed: String,
        @Header("Vision-QA-Currency") currency: String,
        @Body request: ConfirmScanTransactionRequestDto
    ): Response<QaSavedExpense>


    @GET("api/v1/smart-snap/vision-product-qa/account")
    suspend fun account(@Header("Authorization") bearer: String): Response<QaVisionAccount>


    @POST("api/v1/smart-snap/vision-product-qa")
    suspend fun recognize(@Header("Authorization") bearer: String, @Body request: QaVisionRequest): Response<QaVisionResult>
}

internal sealed interface QaVisionOutcome {
    data class Available(val result: QaVisionResult) : QaVisionOutcome
    data class Failed(val reason: QaVisionFailure) : QaVisionOutcome
    data object Offline : QaVisionOutcome
    data object ProviderError : QaVisionOutcome
    data object InvalidResponse : QaVisionOutcome
    data object SessionChanged : QaVisionOutcome
}

internal object QaVisionRepository {
    private val api by lazy {
        val client = ApiClient.buildHttpClient().newBuilder()
            .retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()
        Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(client)
            .addConverterFactory(GsonConverterFactory.create()).build().create(QaVisionApi::class.java)
    }

    suspend fun account(): QaVisionAccount? {
        val session = AuthSessionStore.snapshotOrNull()?.takeUnless { it.isAccessExpired() } ?: return null
        return try {
            val reply = api.account("Bearer " + session.accessToken)
            reply.body()?.takeIf {
                reply.isSuccessful && session.sameLogin(AuthSessionStore.snapshotOrNull()) &&
                    Currency.getInstance(it.currency).defaultFractionDigits in 0..2 &&
                    java.time.ZoneId.of(it.timeZone).id == it.timeZone &&
                    LocalDate.parse(it.recordingDate).toString() == it.recordingDate
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    suspend fun manual(): String? = authenticated { bearer ->
        api.manual(bearer, mapOf("manualReview" to true)).let { response ->
            response.body()?.get("draftId")?.takeIf { response.isSuccessful }
        }
    }

    suspend fun confirm(draftId: String, review: QaExpenseReview): QaSavedExpense? = authenticated { bearer ->
        val request = ConfirmScanTransactionRequestDto(
            clientUuid = draftId, sourceType = "PRODUCT_SCAN", title = review.title,
            amount = review.amount, transactionDate = review.recordingDate + "T00:00:00", categoryId = review.category
        )
        val reply = api.confirm(bearer, draftId, "true", review.currency, request)
        reply.body()?.takeIf { reply.isSuccessful && it.qaOnly && it.clientUuid == draftId && it.transactionId > 0 }
    }

    private suspend fun <T> authenticated(call: suspend (String) -> T?): T? {
        val session = AuthSessionStore.snapshotOrNull()?.takeUnless { it.isAccessExpired() } ?: return null
        return try {
            call("Bearer " + session.accessToken).takeIf { session.sameLogin(AuthSessionStore.snapshotOrNull()) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    suspend fun recognize(fixture: String): QaVisionOutcome {
        val session = AuthSessionStore.snapshotOrNull() ?: return QaVisionOutcome.SessionChanged
        if (session.isAccessExpired()) return QaVisionOutcome.SessionChanged
        return try {
            val reply = api.recognize("Bearer " + session.accessToken, QaVisionRequest(true, fixture))
            if (!session.sameLogin(AuthSessionStore.snapshotOrNull())) {
                QaVisionOutcome.SessionChanged
            } else if (!reply.isSuccessful) {
                QaVisionOutcome.Failed(qaVisionHttpFailure(reply.code()))
            } else {
                val result = reply.body()
                if (result != null && result.usableQaResponse()) QaVisionOutcome.Available(result)
                else QaVisionOutcome.InvalidResponse
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: com.google.gson.stream.MalformedJsonException) {
            QaVisionOutcome.InvalidResponse
        } catch (_: java.io.EOFException) {
            QaVisionOutcome.InvalidResponse
        } catch (_: java.net.SocketTimeoutException) {
            QaVisionOutcome.Failed(QaVisionFailure.TRANSPORT_TIMEOUT)
        } catch (_: IOException) {
            QaVisionOutcome.Offline
        } catch (_: RuntimeException) {
            QaVisionOutcome.InvalidResponse
        }
    }
}

internal val qaVisionCategories = linkedMapOf(
    "qa-drinks" to "Đồ uống",
    "qa-beverage" to "Đồ uống",
    "qa-food" to "Thực phẩm",
    "qa-personal" to "Chăm sóc cá nhân",
    "qa-household" to "Đồ dùng gia đình",
    "qa-electronics" to "Thiết bị điện tử",
    "drinks" to "Đồ uống",
    "food" to "Thực phẩm",
    "personal" to "Chăm sóc cá nhân",
    "household" to "Đồ dùng gia đình",
    "electronics" to "Thiết bị điện tử"
)

private val fakeScenarios = linkedMapOf(
    "beverage" to "Đồ uống",
    "food" to "Thực phẩm",
    "cosmetic" to "Mỹ phẩm",
    "household" to "Đồ dùng gia đình",
    "electronics" to "Thiết bị điện tử",
    "unknown" to "Không nhận diện được",
    "provider_failure" to "Lỗi nhà cung cấp",
    "synthetic_503" to "HTTP 503 giả lập",
    "fallback_503" to "P3 sau HTTP 503",
    "fallback_429" to "P3 sau HTTP 429",
    "fallback_timeout" to "P3 sau khi hết thời gian chờ",
    "fallback_disabled" to "Chỉ nhận diện trên thiết bị",
    "fallback_denied" to "Không cho phép AI"
)

internal data class QaExpenseReview(
    val title: String, val category: Long, val amount: BigDecimal,
    val recordingDate: String, val currency: String
)

internal fun qaExpenseReview(
    title: String, category: Long?, amount: String, account: QaVisionAccount?
): QaExpenseReview? {
    if (category == null || account == null || title.isBlank() ||
        account.categories.none { it.categoryId == category && it.selectable }) return null
    val value = account.amountRules().parse(amount) ?: return null
    return QaExpenseReview(title.trim(), category, value, account.recordingDate, account.currency)
}

@Composable
internal fun VisionProductQaEntry(photoPath: String, onBack: () -> Unit, onRetake: () -> Unit): Boolean {
    if (!BuildConfig.VISION_PRODUCT_QA) return false
    val login = AuthSessionStore.snapshotOrNull()?.loginId
    key(photoPath, login) {
        VisionProductQaScreen(photoPath, onBack, onRetake, QaVisionRepository::recognize)
    }
    return true
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VisionProductQaScreen(
    photoPath: String,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    recognize: suspend (String) -> QaVisionOutcome,
    confirmQa: suspend (String, QaExpenseReview) -> QaSavedExpense? = QaVisionRepository::confirm,
    loadAccount: suspend () -> QaVisionAccount? = QaVisionRepository::account,
    createManualDraft: suspend () -> String? = QaVisionRepository::manual,
    localEvidence: suspend (Bitmap?) -> com.moneylens.app.data.smartsnap.SemanticProductCandidate.SpatialInput? = ::qaVisionLocalEvidence,
    participationPolicy: QaRecognitionPolicy = QaRecognitionPolicy(true, true, true, true, true)
) = key(photoPath, AuthSessionStore.snapshotOrNull()?.loginId) {
    val login = AuthSessionStore.snapshotOrNull()?.loginId
    val scope = rememberCoroutineScope()
    var bitmap by remember(photoPath) { mutableStateOf<Bitmap?>(null) }
    var stage by rememberSaveable { mutableStateOf(QaReviewStage.ImageSelected) }
    var started by rememberSaveable { mutableStateOf(false) }
    var retainImage by rememberSaveable { mutableStateOf(participationPolicy.retainImage) }
    var title by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<Long?>(null) }
    var account by remember { mutableStateOf<QaVisionAccount?>(null) }
    var amount by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    var rawTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var submittedDate by rememberSaveable { mutableStateOf<String?>(null) }
    var submittedCurrency by rememberSaveable { mutableStateOf<String?>(null) }
    var submitted by rememberSaveable { mutableStateOf(false) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var details by rememberSaveable { mutableStateOf<String?>(null) }
    var expanded by remember { mutableStateOf(false) }
    var chooseCategory by remember { mutableStateOf(false) }
    var chooseScenario by remember { mutableStateOf(false) }
    var job by remember { mutableStateOf<Job?>(null) }
    var saved by rememberSaveable { mutableStateOf(false) }
    var draftId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var saveError by rememberSaveable { mutableStateOf(false) }
    var manualLoading by remember { mutableStateOf(false) }
    val currency = account?.currency
    val amountRules = remember(account) { account?.amountRules() }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val amountRequester = remember { BringIntoViewRequester() }
    var amountFocused by remember { mutableStateOf(false) }
    LaunchedEffect(amountFocused) { if (amountFocused) amountRequester.bringIntoView() }
    LaunchedEffect(Unit) { account = loadAccount() }
    var replayDigest by remember(photoPath) { mutableStateOf<String?>(null) }

    LaunchedEffect(photoPath) {
        if (stage == QaReviewStage.Loading) stage = QaReviewStage.Cancelled
        withContext(Dispatchers.IO) {
            val file = File(photoPath)
            val image = runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(photoPath, bounds)
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 960) sample *= 2
                BitmapFactory.decodeFile(photoPath, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
            val digest = runCatching {
                val digest = if (file.length() in 1L..250_000L) MessageDigest.getInstance("SHA-256")
                    .digest(file.inputStream().use { it.readNBytes(250_001) }).joinToString("") { "%02x".format(it) } else ""
                digest.takeIf { it in approvedQaReplays }
            }.getOrNull()
            image to digest
        }.let { (image, approved) ->
            bitmap = image
            replayDigest = approved
        }
    }

    fun runFixture(fixture: String) {
        if (started || job?.isActive == true || stage == QaReviewStage.Loading || saved) return
        started = true
        stage = QaReviewStage.Loading
        val selected = bitmap
        val policy = participationPolicy.copy(
            providerEnabled = participationPolicy.providerEnabled && fixture != "fallback_disabled",
            cloudConsentGranted = participationPolicy.cloudConsentGranted && fixture != "fallback_denied"
        )
        val coordinator = QaHybridVisionCoordinator(
            readFixture = { id ->
                when (id) {
                    "fallback_503" -> QaVisionOutcome.Failed(QaVisionFailure.PROVIDER_UNAVAILABLE)
                    "fallback_429" -> QaVisionOutcome.Failed(QaVisionFailure.RATE_LIMITED)
                    "fallback_timeout" -> QaVisionOutcome.Failed(QaVisionFailure.TRANSPORT_TIMEOUT)
                    else -> recognize(id)
                }
            },
            localEvidence = { localEvidence(selected) }
        )
        job = scope.launch {
            try {
                val decision = coordinator.recognize(fixture, policy)
                ensureActive()
                if (AuthSessionStore.snapshotOrNull()?.loginId != login) {
                    stage = QaReviewStage.Cancelled
                    return@launch
                }
                val result = decision.providerDraft
                if (decision.source == QaRecognitionSource.LOCAL_P3 && account != null) {
                    // Allocate in the existing QA review store. This does not save any expense.
                    draftId = createManualDraft()
                    ensureActive()
                    if (AuthSessionStore.snapshotOrNull()?.loginId != login) {
                        stage = QaReviewStage.Cancelled
                        return@launch
                    }
                } else {
                    draftId = result?.draftId
                }
                retainImage = decision.retainImage
                rawTitle = result?.title ?: decision.localTitle
                title = result?.let { qaReplayDisplayTitle(fixture, it) } ?: decision.localTitle.orEmpty()
                category = account?.categoryFor(result?.category)
                amount = TextFieldValue()
                source = decision.execution.name
                details = if (result != null) listOfNotNull(result.itemType, result.brand, result.modelObservation)
                    .joinToString(" · ").ifBlank { null } else decision.localBrand
                stage = when (decision.source) {
                    QaRecognitionSource.GEMINI -> QaReviewStage.Recognized
                    QaRecognitionSource.LOCAL_P3 -> QaReviewStage.LocalRecognized
                    QaRecognitionSource.MANUAL -> if (decision.providerFailure == QaVisionFailure.UNKNOWN_PRODUCT)
                        QaReviewStage.Unknown else QaReviewStage.Unavailable
                }
            } catch (cancelled: CancellationException) {
                if (stage == QaReviewStage.Loading) stage = QaReviewStage.Cancelled
                throw cancelled
            }
        }
    }

    val editing = stage in setOf(QaReviewStage.Recognized, QaReviewStage.LocalRecognized, QaReviewStage.Manual)
    val formattedDate = (submittedDate ?: account?.recordingDate)?.let {
        LocalDate.parse(it).format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
    }
    val choices = account?.categories.orEmpty().filter { it.selectable }
    val review = qaExpenseReview(title, category, amount.text, account)?.let {
        if (!submitted) it else if (it.currency == submittedCurrency) {
            submittedDate?.let { date -> it.copy(recordingDate = date) }
        } else null
    }
    val amountPreview = amountRules?.let { rules -> rules.parse(amount.text)?.let(rules::format) }
    val copy = qaBuddyCopy(stage, saved)
    val editable = !saved && !saving && !submitted
    val colors = MoneyLensDesign.colors
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.testTag("vision-qa-header")) {
            OutlinedButton(onClick = onBack, enabled = !saving) { Text("Quay lại") }
            OutlinedButton(onClick = onRetake, enabled = !saving) { Text("Chọn ảnh khác") }
        }
        Text("Ghi nhận chi tiêu QA", style = MaterialTheme.typography.headlineSmall)
        bitmap?.takeIf { retainImage }?.let { photo ->
            Surface(shape = RoundedCornerShape(20.dp), color = colors.cardSurface, modifier = Modifier.fillMaxWidth()) {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                    val ratio = photo.width.toFloat() / photo.height
                    val height = minOf(184.dp, maxWidth / ratio)
                    Image(photo.asImageBitmap(), "Ảnh vật phẩm", Modifier.size(height * ratio, height),
                        contentScale = ContentScale.Fit)
                }
            }
        }
        BuddyStatusCard(copy.tone, copy.message, titleOverride = copy.title)
        if (stage == QaReviewStage.Loading) {
            CircularProgressIndicator(Modifier.testTag("vision-qa-loading"))
            OutlinedButton(onClick = { job?.cancel(); stage = QaReviewStage.Cancelled }) { Text("Hủy") }
        } else if (editing) {
            when (source) {
                QaVisionExecution.HISTORICAL_REPLAY.name -> Text("Phản hồi AI đã lưu · Replay QA")
                QaVisionExecution.SYNTHETIC_FIXTURE.name -> Text("Dữ liệu giả lập QA")
                QaVisionExecution.ON_DEVICE.name -> Text("Nhận diện trên thiết bị")
            }
            OutlinedTextField(title, { title = it.take(120) }, label = { Text("Tên giao dịch") },
                enabled = editable, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("vision-qa-title"))
            Box {
                OutlinedButton(onClick = { chooseCategory = true }, enabled = editable && choices.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()) {
                    Text(choices.firstOrNull { it.categoryId == category }?.name ?: "Chọn danh mục")
                }
                DropdownMenu(chooseCategory, { chooseCategory = false }) {
                    choices.forEach { choice ->
                        DropdownMenuItem(text = { Text(choice.name) }, onClick = { category = choice.categoryId; chooseCategory = false })
                    }
                }
            }
            Surface(shape = RoundedCornerShape(24.dp), color = colors.cardSurface, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    OutlinedTextField(amount, { if (it.text.length <= 32) amount = it },
                        label = { Text(if (currency == null) "Số tiền" else "Số tiền ($currency)") },
                        enabled = editable && amountRules != null, singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if ((amountRules?.fractionDigits ?: 0) > 0) KeyboardType.Decimal else KeyboardType.Number,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = {
                            keyboard?.hide()
                            focusManager.clearFocus()
                        }),
                        isError = amount.text.isNotBlank() && amountPreview == null,
                        supportingText = if (amount.text.isBlank()) null else ({
                            Text(amountPreview ?: "Kiểm tra lại số tiền và phần thập phân.")
                        }),
                        modifier = Modifier.fillMaxWidth().bringIntoViewRequester(amountRequester)
                            .onFocusChanged { amountFocused = it.isFocused }.testTag("vision-qa-amount"))
                }
            }
            if (formattedDate != null) Text("Ngày ghi nhận: $formattedDate")
            if (account == null) Text("Chưa tải được danh mục và thiết lập tiền tệ của tài khoản QA.")
            val originalName = rawTitle?.takeIf { it != title }
            if (details != null || originalName != null) {
                OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (expanded) "Ẩn thông tin bổ sung" else "Thông tin bổ sung")
                }
                if (expanded) {
                    details?.let { Text("Quan sát chưa xác minh: $it") }
                    originalName?.let { Text("Tên nhận diện ban đầu: $it") }
                }
            }
            Button(
                onClick = {
                    val id = draftId
                    if (review != null && id != null && !saved && !saving) {
                        keyboard?.hide()
                        focusManager.clearFocus()
                        saving = true
                        submittedDate = review.recordingDate
                        submittedCurrency = review.currency
                        submitted = true
                        saveError = true
                        scope.launch {
                            try {
                                saved = confirmQa(id, review) != null
                                saveError = !saved
                            } finally {
                                saving = false
                            }
                        }
                    }
                },
                enabled = review != null && draftId != null && !saved && !saving,
                modifier = Modifier.fillMaxWidth().testTag("vision-qa-save")
            ) { Text(if (saving) "Đang lưu QA" else if (submitted && !saved) "Kiểm tra lại lần lưu QA" else "Xác nhận lưu QA") }
            if (saveError && !saving) {
                Text(if (submitted) "Chưa xác nhận được kết quả. Kiểm tra lại với cùng nội dung để tránh ghi trùng."
                    else "Chưa tạo được bản nháp QA. Thông tin bạn nhập vẫn ở đây.")
            }
            if (draftId == null && !manualLoading && !submitted && account != null) {
                OutlinedButton(onClick = {
                    if (!manualLoading) {
                        manualLoading = true
                        scope.launch {
                            try {
                                draftId = createManualDraft()
                                saveError = draftId == null
                            } finally { manualLoading = false }
                        }
                    }
                }) { Text("Chuẩn bị bản nháp QA") }
            }
        } else {
            Button(onClick = { replayDigest?.let { runFixture(it) } },
                enabled = !started && replayDigest != null && account != null,
                modifier = Modifier.testTag("vision-qa-replay")) { Text("Nhận diện ảnh " + (replayDigest?.let(approvedQaReplays::get) ?: "QA")) }
            Box {
                OutlinedButton(onClick = { chooseScenario = true }, enabled = !started && bitmap != null) { Text("Chọn dữ liệu giả lập QA") }
                DropdownMenu(chooseScenario, { chooseScenario = false }) {
                    fakeScenarios.forEach { (id, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = { chooseScenario = false; runFixture(id) })
                    }
                }
            }
            OutlinedButton(onClick = {
                stage = QaReviewStage.Manual
                if (!manualLoading) {
                    manualLoading = true
                    scope.launch {
                        try {
                            draftId = createManualDraft()
                            saveError = draftId == null
                        } finally {
                            manualLoading = false
                        }
                    }
                }
            }, modifier = Modifier.testTag("vision-qa-manual")) { Text("Nhập thủ công") }
        }
    }
}

internal val approvedQaReplays = mapOf(
    "412721c244ba49bf9a9046b30bcf2fe9c81c67e5de51516cab81227740870378" to "QA01",
    "8de5059977d638d9d24a2571cacab5064a748ef3e0ebabb2d335a92ef97184ae" to "RW-ELEC-01",
    "a0cf7f0cc5cc62fb82150e6163bff373aa933548c691b8eaec35d6fb9ee94d0b" to "RW-PER-03"
)
