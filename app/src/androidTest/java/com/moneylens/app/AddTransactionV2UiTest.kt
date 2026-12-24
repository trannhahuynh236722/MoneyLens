package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.WalletKind
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.ManHinhGiaoDich
import com.moneylens.app.ui.screens.transaction.form.ManHinhBieuMauGiaoDich
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionCrudViewModel
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionFormScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@RunWith(AndroidJUnit4::class)
class AddTransactionV2UiTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "addtxv2_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

    private val dark = mutableStateOf(false)
    private val fontScale = mutableFloatStateOf(1f)
    private val widthDp = mutableFloatStateOf(390f)
    private val screenMode = mutableStateOf("local_add")
    private val editTransactionId = mutableStateOf<Long?>(null)
    private val remoteOnlineOverride = mutableStateOf(true)
    private val imeVisibleState = mutableStateOf(false)

    private val backCount = mutableIntStateOf(0)
    private val saveCount = mutableIntStateOf(0)
    private val productScanCount = mutableIntStateOf(0)
    private val receiptScanCount = mutableIntStateOf(0)

    private lateinit var txStore: TransactionStore
    private lateinit var financeStore: FinanceStore

    private val dummySession = AuthSessionSnapshot("qa-token-only", "77", Long.MAX_VALUE)
    private val noOpApi = object : TransactionApi {
        override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> =
            Response.success(emptyList())

        override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> =
            Response.success(TransactionDto())

        override suspend fun createTransaction(
            authorization: String,
            request: CreateTransactionDto
        ): Response<TransactionDto> = Response.success(TransactionDto())

        override suspend fun updateTransaction(
            authorization: String,
            id: Long,
            request: UpdateTransactionDto
        ): Response<TransactionDto> = Response.success(TransactionDto())

        override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> =
            Response.success(Unit)
    }

    private val sampleRemoteCategories = listOf(
        RemoteFinanceCategory(
            categoryId = 10L,
            ownership = RemoteCategoryOwnership.SYSTEM,
            systemCategory = true,
            name = "Ăn uống",
            type = RemoteCategoryType.EXPENSE,
            iconKey = "restaurant",
            colorHex = "#FFE9CF",
            defaultCategory = true,
            active = true,
            archived = false
        ),
        RemoteFinanceCategory(
            categoryId = 11L,
            ownership = RemoteCategoryOwnership.SYSTEM,
            systemCategory = true,
            name = "Di chuyển",
            type = RemoteCategoryType.EXPENSE,
            iconKey = "car",
            colorHex = "#E3F1FF",
            defaultCategory = false,
            active = true,
            archived = false
        ),
        RemoteFinanceCategory(
            categoryId = 20L,
            ownership = RemoteCategoryOwnership.USER,
            systemCategory = false,
            name = "Lương",
            type = RemoteCategoryType.INCOME,
            iconKey = "wallet",
            colorHex = "#E3F3ED",
            defaultCategory = false,
            active = true,
            archived = false
        )
    )

    @Before
    fun setup() {
        originals = listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance", "moneylens_home")
            .associateWith { base.getSharedPreferences(it, 0).all.toMap() }
        root = File(base.cacheDir, prefix).apply { mkdirs() }
        fixture = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
            override fun getFilesDir() = File(root, "files").apply { mkdirs() }
            override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        }
        runBlocking {
            txStore = TransactionStore(fixture).apply { load() }
            financeStore = FinanceStore(fixture).apply { load() }
            assertNull(financeStore.saveWallet(FinanceWallet("w1", "Ví Tiền mặt QA", WalletKind.CASH, 2_000_000L), true))
        }
    }

    @After
    fun teardown() {
        compose.runOnUiThread { compose.activity.setContent {} }
        compose.waitForIdle()
        for (name in listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance", "moneylens_home")) {
            assertEquals("Original $name must remain untouched", originals[name], base.getSharedPreferences(name, 0).all.toMap())
            base.deleteSharedPreferences("$prefix-$name")
        }
        root.deleteRecursively()
    }

    private fun launchHost(
        mode: String = "local_add",
        txId: Long? = null,
        night: Boolean = false,
        font: Float = 1f,
        width: Float = 390f
    ) {
        screenMode.value = mode
        editTransactionId.value = txId
        dark.value = night
        fontScale.floatValue = font
        widthDp.floatValue = width
        backCount.intValue = 0
        saveCount.intValue = 0
        productScanCount.intValue = 0
        receiptScanCount.intValue = 0

        val remoteVm = RemoteTransactionCrudViewModel(
            repository = RemoteTransactionRepository(api = noOpApi, sessionProvider = { dummySession }),
            sessionProvider = { dummySession }
        )

        compose.runOnUiThread {
            compose.activity.setContent {
                val imeNow = WindowInsets.isImeVisible
                SideEffect {
                    imeVisibleState.value = imeNow
                    WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                        isAppearanceLightStatusBars = !dark.value
                        isAppearanceLightNavigationBars = !dark.value
                    }
                }
                CompositionLocalProvider(
                    LocalContext provides fixture,
                    LocalActivityResultRegistryOwner provides compose.activity,
                    LocalOnBackPressedDispatcherOwner provides compose.activity,
                    LocalTransactionStore provides txStore,
                    LocalFinanceStore provides financeStore,
                    LocalDensity provides Density(
                        compose.activity.resources.displayMetrics.widthPixels / widthDp.floatValue,
                        fontScale.floatValue
                    )
                ) {
                    MoneyLensTheme(dark.value) {
                        Box(Modifier.fillMaxSize()) {
                            when (screenMode.value) {
                                "local_add" -> ManHinhBieuMauGiaoDich(
                                    transactionId = editTransactionId.value,
                                    onBack = { backCount.intValue += 1 },
                                    onSave = { saveCount.intValue += 1 },
                                    onOpenProductScan = { productScanCount.intValue += 1 },
                                    onOpenReceiptScan = { receiptScanCount.intValue += 1 }
                                )
                                "remote_add" -> RemoteTransactionFormScreen(
                                    transactionId = null,
                                    onBack = { backCount.intValue += 1 },
                                    onSave = { saveCount.intValue += 1 },
                                    onOpenProductScan = { productScanCount.intValue += 1 },
                                    onOpenReceiptScan = { receiptScanCount.intValue += 1 },
                                    viewModel = remoteVm,
                                    categoriesViewModel = null,
                                    remoteCategoriesOverride = sampleRemoteCategories,
                                    isOnlineOverride = remoteOnlineOverride.value
                                )
                                "home" -> ManHinhTrangChu(
                                    referenceDate = LocalDate.now(),
                                    useRemoteOverride = false
                                )
                                "transactions" -> ManHinhGiaoDich(
                                    referenceDate = LocalDate.now(),
                                    useRemoteOverride = false
                                )
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun captureQaScreenshot(filename: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(600)
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(base.getExternalFilesDir(null), "qa/add-transaction-v2").apply { mkdirs() }
        File(dir, filename).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }

    private fun writeSampleReceiptJpeg(id: Long) {
        val dir = File(fixture.filesDir, "receipts").apply { mkdirs() }
        val file = File(dir, "receipt_${id}.jpg")
        val bmp = Bitmap.createBitmap(320, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFF3F5F7.toInt())
        val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        canvas.drawRoundRect(RectF(24f, 16f, 296f, 184f), 16f, 16f, paper)
        val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF37343D.toInt()
            textSize = 24f
            isFakeBoldText = true
        }
        canvas.drawText("WINMART RECEIPT", 48f, 68f, txt)
        txt.textSize = 18f
        txt.isFakeBoldText = false
        canvas.drawText("Tong cong: 150.000d", 48f, 120f, txt)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
    }

    @Test
    fun addScreenImeLifecycleSuggestionsLightAndDarkCaptures() {
        launchHost(mode = "local_add", night = false)

        // 1. Initial open: keyboard hidden and amount not autofocused
        assertFalse("Keyboard must remain hidden on initial open", imeVisibleState.value)
        compose.onNodeWithTag("amount-input").assertIsNotFocused()
        compose.onNodeWithTag("add-method-product").assertIsDisplayed()
        compose.onNodeWithTag("add-method-receipt").assertIsDisplayed()
        compose.onNodeWithTag("add-method-manual").assertIsSelected().assertIsDisplayed()
        compose.onNodeWithTag("type-segment-expense").assertIsSelected()
        compose.onNodeWithTag("amount-chip-25000").assertIsDisplayed()
        compose.onNodeWithTag("amount-chip-50000").assertIsDisplayed()
        compose.onNodeWithTag("amount-chip-100000").assertIsDisplayed()
        compose.onNodeWithTag("amount-chip-200000").assertIsDisplayed()
        captureQaScreenshot("01_add_tx_v2_light_initial.png")

        // 2. Tap Amount -> focuses & opens numeric IME; typing formats with VND dots
        compose.onNodeWithTag("amount-display").performClick()
        compose.waitUntil(4_000) { imeVisibleState.value }
        compose.onNodeWithTag("amount-input").assertIsFocused()
        compose.onNodeWithTag("amount-input").performTextReplacement("350000")
        compose.onNodeWithTag("amount-input").assertTextContains("350.000")
        captureQaScreenshot("02_add_tx_v2_amount_ime_open.png")

        // 3. Done action closes IME cleanly
        compose.onNodeWithTag("amount-input").performImeAction()
        compose.waitUntil(4_000) { !imeVisibleState.value }
        compose.onNodeWithTag("amount-input").assertIsNotFocused()

        // 4. Tap Amount again -> reopens IME cleanly while preserving "350.000"
        compose.onNodeWithTag("amount-display").performClick()
        compose.waitUntil(4_000) { imeVisibleState.value }
        compose.onNodeWithTag("amount-input").assertTextContains("350.000")

        // 5. System Back while amount focused / IME open hides IME without closing screen
        InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        compose.waitUntil(4_000) { !imeVisibleState.value }
        assertEquals(0, backCount.intValue)
        // Pressing Back via dispatcher while amount still focused clears focus without exiting screen
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithTag("amount-input").assertIsNotFocused()
        assertEquals(0, backCount.intValue)

        // 6. Reopen IME then tap suggestion chip -> replaces amount (no accumulation), closes IME, no auto-save
        compose.onNodeWithTag("amount-display").performClick()
        compose.waitUntil(4_000) { imeVisibleState.value }
        compose.onNodeWithTag("amount-chip-50000").performClick()
        compose.waitUntil(4_000) { !imeVisibleState.value }
        compose.onNodeWithTag("amount-input").assertTextContains("50.000")
        compose.onNodeWithTag("amount-chip-200000").performClick()
        assertFalse(imeVisibleState.value)
        compose.onNodeWithTag("amount-input").assertTextContains("200.000")
        assertEquals(0, saveCount.intValue)
        captureQaScreenshot("03_add_tx_v2_suggestion_selected.png")

        // 7. Dark Mode initial open
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        captureQaScreenshot("06_add_tx_v2_dark_initial.png")
    }

    @Test
    fun typeToggleCategorySheetSaveRefreshesHomeAndTransactionsAndMethodCallbacks() {
        launchHost(mode = "local_add", night = false)

        // Verify product scan & receipt scan route callbacks work cleanly
        compose.onNodeWithTag("add-method-product").performClick()
        compose.onNodeWithTag("add-method-receipt").performClick()
        assertEquals(1, productScanCount.intValue)
        assertEquals(1, receiptScanCount.intValue)
        assertEquals(0, txStore.transactions.size)

        // Fill form and toggle Chi tiêu -> Thu nhập -> Chi tiêu without losing values
        compose.onNodeWithTag("amount-chip-100000").performClick()
        compose.onNodeWithTag("tx-title-input").performScrollTo().performTextReplacement("Cà phê Dusty Blue")
        compose.onNodeWithTag("tx-note-input").performScrollTo().performTextReplacement("Ghi chú V2")
        androidx.test.espresso.Espresso.closeSoftKeyboard()

        compose.onNodeWithTag("type-segment-income").performScrollTo().performClick()
        compose.onNodeWithTag("type-segment-income").assertIsSelected()
        compose.onNodeWithTag("amount-input").assertTextContains("100.000")
        compose.onNodeWithText("Cà phê Dusty Blue").assertExists()

        compose.onNodeWithTag("type-segment-expense").performScrollTo().performClick()
        compose.onNodeWithTag("type-segment-expense").assertIsSelected()

        // Open Category Sheet and capture screenshot
        compose.onNodeWithTag("tx-category-row").performScrollTo().performClick()
        compose.onNodeWithText("Chọn danh mục").assertIsDisplayed()
        captureQaScreenshot("04_add_tx_v2_category_sheet.png")
        compose.onNodeWithText("Di chuyển").performClick()

        // Scroll to Attachment + Save CTA and capture
        compose.onNodeWithTag("tx-attachment-card").performScrollTo().assertIsDisplayed()
        captureQaScreenshot("05_add_tx_v2_info_and_attachment.png")

        // Save transaction and confirm isolated store + Home + Transactions reflect it
        compose.onNodeWithTag("tx-save-button").performScrollTo().performClick()
        compose.waitUntil(5_000) { saveCount.intValue == 1 && txStore.transactions.size == 1 }
        val saved = txStore.transactions.single()
        assertEquals("Cà phê Dusty Blue", saved.title)
        assertEquals("Di chuyển", saved.category)
        assertEquals(100_000L, saved.amount)
        assertEquals(TransactionTypeUi.EXPENSE, saved.type)

        compose.runOnIdle { screenMode.value = "home" }
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Cà phê Dusty Blue"))
        compose.onAllNodesWithText("Cà phê Dusty Blue").onFirst().assertIsDisplayed()

        compose.runOnIdle { screenMode.value = "transactions" }
        compose.waitForIdle()
        compose.onNodeWithTag("transaction-list").performScrollToNode(hasText("Cà phê Dusty Blue"))
        compose.onAllNodesWithText("Cà phê Dusty Blue").onFirst().assertIsDisplayed()
    }

    @Test
    fun editReceiptAndRemoteModesCaptureAndVerifyTruthfulStates() {
        writeSampleReceiptJpeg(601L)
        val today = LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        runBlocking {
            assertTrue(
                txStore.save(
                    TransactionUi(
                        id = 601L,
                        title = "Hóa đơn WinMart",
                        category = "Ăn uống",
                        amount = 150_000L,
                        type = TransactionTypeUi.EXPENSE,
                        dateLabel = today,
                        time = "18:20",
                        merchant = "WinMart",
                        iconKey = "receipt",
                        hasImage = true,
                        note = "Mua đồ ăn tối"
                    )
                ) is TransactionSaveResult.Inserted
            )
        }

        launchHost(mode = "local_add", txId = 601L, night = false)
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText("Hóa đơn WinMart").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Sửa giao dịch").assertIsDisplayed()
        compose.onNodeWithTag("add-method-product").assertDoesNotExist()
        compose.onNodeWithText("Hóa đơn đã chụp").performScrollTo().assertExists()
        compose.onNodeWithText("Ảnh hóa đơn đã đính kèm").performScrollTo().assertExists()
        captureQaScreenshot("07_add_tx_v2_edit_receipt_light.png")

        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        captureQaScreenshot("08_add_tx_v2_edit_receipt_dark.png")

        // Remote mode Online + Decimal formatting + Category picker
        remoteOnlineOverride.value = true
        launchHost(mode = "remote_add", night = false)
        compose.onNodeWithText("Đồng bộ máy chủ").assertIsDisplayed()
        compose.onNodeWithTag("amount-display").performClick()
        compose.onNodeWithTag("amount-input").performTextReplacement("45000.50")
        androidx.test.espresso.Espresso.closeSoftKeyboard()
        compose.onNodeWithTag("amount-input").assertTextContains("45.000,50")
        compose.onNodeWithText("Chế độ máy chủ hỗ trợ gắn ví sau khi tạo tại chi tiết giao dịch.").performScrollTo().assertExists()
        compose.onNodeWithText("Chế độ máy chủ hiện chưa hỗ trợ tải ảnh trực tiếp khi nhập thủ công. Bạn vẫn có thể dùng Quét hóa đơn để lưu ảnh hóa đơn cục bộ.")
            .performScrollTo().assertExists()
        compose.onNodeWithTag("tx-save-button").performScrollTo()
        captureQaScreenshot("09_add_tx_v2_remote_online.png")

        // Remote mode Offline banner + queued CTA
        compose.runOnIdle { remoteOnlineOverride.value = false }
        compose.waitForIdle()
        compose.onNodeWithText("Ngoại tuyến · Hàng đợi đồng bộ").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Lưu tạm (chờ đồng bộ)").performScrollTo().assertIsDisplayed()
        captureQaScreenshot("10_add_tx_v2_remote_offline.png")
    }

    @Test
    fun compact360dpLargeFontAndValidationErrorStateRemainUnclipped() {
        launchHost(mode = "local_add", night = false, font = 1.5f, width = 360f)

        listOf(
            "add-tx-back",
            "add-method-product",
            "add-method-receipt",
            "add-method-manual",
            "type-segment-expense",
            "type-segment-income",
            "amount-display",
            "amount-chip-25000",
            "amount-chip-200000",
            "tx-save-button"
        ).forEach { tag ->
            val node = compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Width must be positive for $tag", bounds.right > bounds.left)
            assertTrue("Height must be positive for $tag", bounds.bottom > bounds.top)
        }
        captureQaScreenshot("11_add_tx_v2_360dp_large_font.png")

        // Validation error on empty/zero amount
        compose.onNodeWithTag("tx-save-button").performScrollTo().performClick()
        compose.onNodeWithText("Nhập số tiền lớn hơn 0.").assertIsDisplayed()
        captureQaScreenshot("12_add_tx_v2_validation_error.png")
        compose.onNodeWithText("Đã hiểu").performClick()
        assertEquals(0, saveCount.intValue)
    }
}
