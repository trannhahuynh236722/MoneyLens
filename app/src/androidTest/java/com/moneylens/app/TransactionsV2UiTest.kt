package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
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
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.WalletKind
import com.moneylens.app.navigation.MoneyLensDestination
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.ManHinhGiaoDich
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionUiState
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TransactionsV2UiTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "txv2_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

    private val refDate = LocalDate.of(2026, 12, 5)
    private val refFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    private val dark = mutableStateOf(false)
    private val fontScale = mutableFloatStateOf(1f)
    private val widthDp = mutableFloatStateOf(390f)
    private val remoteOverride = mutableStateOf<Boolean?>(false)
    private val remoteTxOverride = mutableStateOf<RemoteTransactionUiState?>(null)
    private val remoteCatOverride = mutableStateOf<RemoteFinanceCategoriesUiState?>(null)

    private lateinit var txStore: TransactionStore
    private lateinit var financeStore: FinanceStore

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
            assertNull(financeStore.saveWallet(FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 2_000_000L), true))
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

    private fun writeSampleProductJpeg(id: Long, bgColor: Int, accentColor: Int) {
        val dir = File(fixture.filesDir, "receipts").apply { mkdirs() }
        val file = File(dir, "receipt_${id}.jpg")
        val bmp = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(bgColor)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accentColor }
        canvas.drawRoundRect(RectF(52f, 44f, 188f, 196f), 30f, 30f, paint)
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(120f, 118f, 28f, paint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
    }

    private fun writeSampleReceiptJpeg(id: Long, storeName: String, totalText: String) {
        val dir = File(fixture.filesDir, "receipts").apply { mkdirs() }
        val file = File(dir, "receipt_${id}.jpg")
        val bmp = Bitmap.createBitmap(240, 300, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(0xFFF3F5F7.toInt())
        val paperPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE }
        canvas.drawRoundRect(RectF(26f, 20f, 214f, 280f), 12f, 12f, paperPaint)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF37343D.toInt()
            textSize = 22f
            isFakeBoldText = true
        }
        canvas.drawText(storeName, 44f, 64f, textPaint)
        textPaint.textSize = 16f
        textPaint.isFakeBoldText = false
        canvas.drawText("----------------", 44f, 92f, textPaint)
        canvas.drawText("Mon 1        120K", 44f, 124f, textPaint)
        canvas.drawText("Mon 2        147K", 44f, 152f, textPaint)
        canvas.drawText("----------------", 44f, 180f, textPaint)
        textPaint.isFakeBoldText = true
        canvas.drawText(totalText, 44f, 214f, textPaint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
    }

    private fun seedPopulatedTransactions() = runBlocking {
        writeSampleProductJpeg(101L, 0xFFF2DEC6.toInt(), 0xFFD9AD91.toInt())
        writeSampleReceiptJpeg(102L, "CO.OPMART", "267.000d")
        writeSampleProductJpeg(103L, 0xFFDCE6EF.toInt(), 0xFF829BB5.toInt())
        writeSampleReceiptJpeg(104L, "WINMART", "145.000d")

        val items = listOf(
            TransactionUi(101L, "Bánh sừng bò", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "08:30", merchant = "Tous les Jours", note = "Bữa sáng văn phòng", iconKey = "food", hasImage = true, idempotencyKey = "product_101"),
            TransactionUi(102L, "Co.opmart", "Mua sắm", 267_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "18:45", merchant = "Co.opmart", note = "Đồ dùng tuần", iconKey = "bag", hasImage = true, idempotencyKey = "draft_102"),
            TransactionUi(103L, "Đổ xăng", "Di chuyển", 70_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(1).format(refFormatter), "17:20", iconKey = "car", hasImage = true, idempotencyKey = "product_103"),
            TransactionUi(104L, "WinMart", "Mua sắm", 145_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(2).format(refFormatter), "14:10", merchant = "WinMart", iconKey = "bag", hasImage = true, idempotencyKey = "draft_104"),
            TransactionUi(105L, "Cà phê sáng", "Ăn uống", 55_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(2).format(refFormatter), "09:15", iconKey = "food", hasImage = false),
            TransactionUi(106L, "Lương tháng 12", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, refDate.withDayOfMonth(1).format(refFormatter), "09:00", iconKey = "wallet", hasImage = false),
            TransactionUi(107L, "Chi tiêu tháng 11", "Ăn uống", 420_000L, TransactionTypeUi.EXPENSE, refDate.minusMonths(1).withDayOfMonth(18).format(refFormatter), "19:30", iconKey = "food", hasImage = false)
        )
        items.forEach {
            assertTrue(txStore.insertNewTransaction(it) is TransactionSaveResult.Inserted)
        }
    }

    private fun launchTransactionsHost(
        night: Boolean = false,
        font: Float = 1f,
        width: Float = 390f,
        onActionLog: ((String) -> Unit)? = null
    ) {
        dark.value = night
        fontScale.floatValue = font
        widthDp.floatValue = width
        compose.runOnUiThread {
            compose.activity.setContent {
                SideEffect {
                    WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                        isAppearanceLightStatusBars = !dark.value
                        isAppearanceLightNavigationBars = !dark.value
                    }
                }
                CompositionLocalProvider(
                    LocalContext provides fixture,
                    LocalTransactionStore provides txStore,
                    LocalFinanceStore provides financeStore,
                    LocalDensity provides Density(
                        compose.activity.resources.displayMetrics.widthPixels / widthDp.floatValue,
                        fontScale.floatValue
                    )
                ) {
                    MoneyLensTheme(dark.value) {
                        MoneyLensBackground {
                            Scaffold(
                                containerColor = Color.Transparent,
                                bottomBar = {
                                    MoneyLensBottomBar(
                                        currentRoute = MoneyLensDestination.Transactions.route,
                                        onNavigate = { dest -> onActionLog?.invoke("tab:${dest.route}") }
                                    )
                                }
                            ) { inner ->
                                Box(Modifier.fillMaxSize().padding(inner)) {
                                    ManHinhGiaoDich(
                                        onTransactionClick = { id -> onActionLog?.invoke("tx:$id") },
                                        onAddTransaction = { onActionLog?.invoke("addLocal") },
                                        onOpenCamera = { onActionLog?.invoke("camera") },
                                        onLogin = { onActionLog?.invoke("login") },
                                        onRemoteTransactionClick = { id -> onActionLog?.invoke("remote:$id") },
                                        onAddRemoteTransaction = { onActionLog?.invoke("addRemote") },
                                        referenceDate = refDate,
                                        useRemoteOverride = remoteOverride.value,
                                        remoteTransactionsOverride = remoteTxOverride.value,
                                        remoteCategoriesOverride = remoteCatOverride.value
                                    )
                                }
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
        Thread.sleep(650)
        val shot = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val dir = File(base.getExternalFilesDir(null), "qa/transactions-v2").apply { mkdirs() }
        File(dir, filename).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }

    @Test
    fun galleryListModesLightDarkSearchFilterMonthAndLargeFont() {
        seedPopulatedTransactions()
        val events = mutableListOf<String>()
        launchTransactionsHost(night = false) { events.add(it) }

        // Default Gallery mode + monthly summary totals
        compose.onNodeWithTag("view-mode-gallery").assertIsSelected()
        compose.onAllNodesWithText("Giao dịch").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Tổng quan Tháng 12, 2026").assertIsDisplayed()
        compose.onNodeWithText("572.000đ").assertIsDisplayed()
        compose.onNodeWithText("12.000.000đ").assertIsDisplayed()
        compose.onNodeWithText("Hôm nay").assertIsDisplayed()
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        compose.onNodeWithText("Co.opmart").assertIsDisplayed()
        captureQaScreenshot("01_tx_v2_gallery_light.png")

        // Dark mode gallery screenshot
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        captureQaScreenshot("02_tx_v2_gallery_dark.png")

        // Switch to List mode and verify Light/Dark screenshots
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithTag("view-mode-list").performClick()
        compose.onNodeWithTag("view-mode-list").assertIsSelected()
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        captureQaScreenshot("03_tx_v2_list_light.png")

        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        captureQaScreenshot("04_tx_v2_list_dark.png")

        // Return to Light mode Gallery and verify Search + Chips preserve Monthly Summary totals
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithTag("view-mode-gallery").performClick()

        val search = compose.onNodeWithTag("transaction-search")
        // Accent-insensitive Vietnamese search matching note/title (visible even while IME is open)
        search.performTextInput("banh sung")
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        compose.onNodeWithText("Co.opmart").assertDoesNotExist()
        // Dismiss IME and verify Monthly Summary card still shows full December totals while filtered
        search.performImeAction()
        compose.onNodeWithText("572.000đ").assertIsDisplayed()
        compose.onNodeWithText("12.000.000đ").assertIsDisplayed()

        // Numeric amount search
        search.performTextReplacement("267000")
        compose.onNodeWithText("Co.opmart").assertIsDisplayed()
        compose.onNodeWithText("Bánh sừng bò").assertDoesNotExist()

        search.performTextClearance()
        search.performImeAction()

        // Source & Type classification chips + mode switch preservation
        compose.onNodeWithTag("source-PRODUCT").performScrollTo().performClick()
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        compose.onNodeWithText("Co.opmart").assertDoesNotExist()
        captureQaScreenshot("05_tx_v2_search_and_chips.png")

        // Switching to List mode preserves source-PRODUCT filter and store count remains unchanged
        compose.onNodeWithTag("view-mode-list").performClick()
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        compose.onNodeWithText("Co.opmart").assertDoesNotExist()
        assertEquals(7, txStore.transactions.size)

        compose.onNodeWithTag("type-Mọi loại").performScrollTo().performClick()
        compose.onNodeWithTag("view-mode-gallery").performClick()

        // Advanced Filter Bottom Sheet
        compose.onNodeWithTag("transaction-filter-button").performClick()
        compose.onNodeWithText("Bộ lọc nâng cao").assertIsDisplayed()
        compose.onNodeWithTag("filter-category-Ăn uống").performScrollTo().performClick()
        compose.onNodeWithText("Số tiền tăng").performScrollTo().performClick()
        captureQaScreenshot("06_tx_v2_filter_sheet.png")
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()

        // Both category & sort applied, monthly summary unaffected
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        compose.onNodeWithText("Co.opmart").assertDoesNotExist()
        compose.onNodeWithText("572.000đ").assertIsDisplayed()

        // Reset via filter sheet
        compose.onNodeWithTag("transaction-filter-button").performClick()
        compose.onNodeWithTag("filter-reset-button").performClick()
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
        compose.onNodeWithText("Co.opmart").assertIsDisplayed()

        // Month selector switch: Tháng 11, 2026 -> 420.000đ expense
        compose.onNodeWithTag("transaction-month-selector").performClick()
        compose.onNodeWithText("Tháng 11, 2026").performClick()
        compose.onNodeWithText("Tổng quan Tháng 11, 2026").assertIsDisplayed()
        compose.onAllNodesWithText("420.000đ").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Chi tiêu tháng 11").assertIsDisplayed()

        // Month with 0 transactions -> "Xem tất cả thời gian" restores all
        compose.onNodeWithTag("transaction-month-selector").performClick()
        compose.onNodeWithText("Tháng 10, 2026").performClick()
        compose.onNodeWithText("Chưa có giao dịch trong tháng 10/2026").assertIsDisplayed()
        compose.onNodeWithText("Xem tất cả thời gian").performClick()
        compose.onNodeWithText("Tổng quan Tất cả thời gian").assertIsDisplayed()
        compose.onNodeWithText("992.000đ").assertIsDisplayed()

        // Switch back to December & verify 360dp / 1.5x font scale layout
        compose.onNodeWithTag("transaction-month-selector").performClick()
        compose.onNodeWithText("Tháng 12, 2026").performClick()
        compose.runOnIdle {
            widthDp.floatValue = 360f
            fontScale.floatValue = 1.5f
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("Giao dịch").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Bánh sừng bò").assertIsDisplayed()
        captureQaScreenshot("12_tx_v2_large_font_360dp.png")

        // Verify card tap & header actions
        compose.runOnIdle {
            widthDp.floatValue = 390f
            fontScale.floatValue = 1f
        }
        compose.waitForIdle()
        compose.onNodeWithText("Bánh sừng bò").performClick()
        compose.onNodeWithContentDescription("Thêm giao dịch").performClick()
        compose.onAllNodesWithContentDescription("Camera").onFirst().performClick()
        assertTrue(events.contains("tx:101"))
        assertTrue(events.contains("addLocal"))
        assertTrue(events.contains("camera"))
    }

    @Test
    fun emptyStatesBrokenFileAndSharedCaptureDeduplication() {
        // 1. Empty state Light & Dark
        launchTransactionsHost(night = false)
        compose.onNodeWithText("Chưa có giao dịch").assertIsDisplayed()
        captureQaScreenshot("07_tx_v2_empty_light.png")

        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        captureQaScreenshot("08_tx_v2_empty_dark.png")

        // 2. Broken image file + shared capture deduplication (2 items sharing 1 photo -> 1 ảnh • 2 giao dịch)
        compose.runOnIdle { dark.value = false }
        runBlocking {
            writeSampleReceiptJpeg(501L, "SHARED", "195.000d")
            writeSampleReceiptJpeg(502L, "SHARED", "195.000d")
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(501L, "Mì Ý", "Ăn uống", 150_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "12:15", iconKey = "food", hasImage = true, idempotencyKey = "capture:shared_501:item:0")
                ) is TransactionSaveResult.Inserted
            )
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(502L, "Trà đào", "Ăn uống", 45_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "12:15", iconKey = "food", hasImage = true, idempotencyKey = "capture:shared_501:item:1")
                ) is TransactionSaveResult.Inserted
            )
        }
        compose.waitForIdle()
        compose.onNodeWithText("1 ảnh  •  2 giao dịch").assertIsDisplayed()

        // Missing file on disk -> broken image fallback
        runBlocking {
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(503L, "Hóa đơn lỗi tệp", "Mua sắm", 190_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "10:10", iconKey = "bag", hasImage = true, idempotencyKey = "draft_503")
                ) is TransactionSaveResult.Inserted
            )
        }
        compose.waitForIdle()
        compose.onNodeWithTag("transaction-list").performScrollToNode(hasText("Hóa đơn lỗi tệp"))
        compose.onNodeWithText("Hóa đơn lỗi tệp").assertIsDisplayed()
        compose.onAllNodesWithText("Ảnh không sẵn có").onFirst().assertIsDisplayed()
        captureQaScreenshot("09_tx_v2_broken_image_fallback.png")
    }

    @Test
    fun remoteFixtureStatesAndLogoutClearing() {
        // Seed local transaction to prove remote mode never mixes local items
        runBlocking {
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(401L, "Local Secret Item", "Ăn uống", 25_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "07:30", iconKey = "food", hasImage = false)
                ) is TransactionSaveResult.Inserted
            )
        }
        val remoteCats = listOf(
            RemoteFinanceCategory(1L, RemoteCategoryOwnership.SYSTEM, true, "Ăn uống", RemoteCategoryType.EXPENSE, "food", "#D9AD91", true, true, false),
            RemoteFinanceCategory(2L, RemoteCategoryOwnership.SYSTEM, true, "Lương", RemoteCategoryType.INCOME, "wallet", "#B5C2AE", true, true, false)
        )
        val remoteTxs = listOf(
            RemoteTransaction(901L, 1L, "EXPENSE", "Matcha Latte", BigDecimal("65000.00"), "Katinat", LocalDateTime.of(2026, 12, 5, 10, 0), null, "PRODUCT_SCAN"),
            RemoteTransaction(902L, 1L, "EXPENSE", "Hóa đơn tạp hóa", BigDecimal("185000.00"), "WinMart+", LocalDateTime.of(2026, 12, 4, 18, 30), null, "RECEIPT_SCAN"),
            RemoteTransaction(903L, 2L, "INCOME", "Thưởng dự án", BigDecimal("3500000.00"), null, LocalDateTime.of(2026, 12, 1, 9, 0), null, "MANUAL")
        )

        remoteOverride.value = true
        remoteCatOverride.value = RemoteFinanceCategoriesUiState.Success(remoteCats)
        remoteTxOverride.value = RemoteTransactionUiState.Success(remoteTxs)

        val events = mutableListOf<String>()
        launchTransactionsHost { events.add(it) }

        compose.onNodeWithText("Đồng bộ máy chủ").assertIsDisplayed()
        compose.onNodeWithText("Matcha Latte").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Local Secret Item").fetchSemanticsNodes().isEmpty())
        captureQaScreenshot("10_tx_v2_remote_state.png")

        compose.onNodeWithTag("transaction-list").performScrollToNode(hasText("Hóa đơn tạp hóa"))
        compose.onNodeWithText("Hóa đơn tạp hóa").assertIsDisplayed()
        compose.onNodeWithTag("transaction-list").performScrollToIndex(0)

        compose.onNodeWithText("Matcha Latte").performClick()
        assertTrue(events.contains("remote:901"))

        // ServerError, NetworkError & AuthenticationRequired states
        compose.runOnIdle { remoteTxOverride.value = RemoteTransactionUiState.ServerError(500) }
        compose.waitForIdle()
        compose.onNodeWithText("Lỗi máy chủ (500)").assertIsDisplayed()

        compose.runOnIdle { remoteTxOverride.value = RemoteTransactionUiState.NetworkError }
        compose.waitForIdle()
        compose.onNodeWithText("Lỗi kết nối mạng").assertIsDisplayed()

        compose.runOnIdle { remoteTxOverride.value = RemoteTransactionUiState.AuthenticationRequired }
        compose.waitForIdle()
        compose.onNodeWithText("Yêu cầu đăng nhập").assertIsDisplayed()
        captureQaScreenshot("11_tx_v2_remote_error_and_auth.png")

        // Simulate logout -> switch back to local mode, remote data disappears immediately
        compose.runOnIdle { remoteOverride.value = false }
        compose.waitForIdle()
        compose.onNodeWithText("Local Secret Item").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Matcha Latte").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun qaTxShowcaseDemoVideo() {
        seedPopulatedTransactions()
        val events = mutableListOf<String>()
        launchTransactionsHost(night = false) { events.add(it) }
        Thread.sleep(700)

        // 1. Scroll gallery
        compose.onNodeWithTag("transaction-list").performScrollToNode(hasText("Lương tháng 12"))
        Thread.sleep(550)
        compose.onNodeWithTag("transaction-list").performScrollToIndex(0)
        Thread.sleep(450)

        // 2. Toggle List Mode & back to Gallery
        compose.onNodeWithTag("view-mode-list").performClick()
        Thread.sleep(700)
        compose.onNodeWithTag("view-mode-gallery").performClick()
        Thread.sleep(650)

        // 3. Search & filter chips
        compose.onNodeWithTag("transaction-search").performTextInput("Banh")
        Thread.sleep(650)
        compose.onNodeWithTag("transaction-search").performTextClearance()
        compose.onNodeWithTag("transaction-search").performImeAction()
        Thread.sleep(450)
        compose.onNodeWithTag("source-RECEIPT").performScrollTo().performClick()
        Thread.sleep(650)
        compose.onNodeWithTag("type-Mọi loại").performScrollTo().performClick()
        Thread.sleep(450)

        // 4. Open Filter Sheet
        compose.onNodeWithTag("transaction-filter-button").performClick()
        Thread.sleep(650)
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
        Thread.sleep(500)

        // 5. Switch Dark Mode
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        Thread.sleep(850)
        compose.runOnIdle { dark.value = false }
        compose.waitForIdle()
        Thread.sleep(500)
    }
}
