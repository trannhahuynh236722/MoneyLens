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
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import com.moneylens.app.data.RemoteCategoryOwnership
import com.moneylens.app.data.RemoteCategoryType
import com.moneylens.app.data.RemoteFinanceCategory
import com.moneylens.app.data.RemoteMonthlyBudgetSummary
import com.moneylens.app.data.RemoteOverallBudgetSummary
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.WalletKind
import com.moneylens.app.navigation.MoneyLensDestination
import com.moneylens.app.ui.components.MoneyLensBackground
import com.moneylens.app.ui.components.MoneyLensBottomBar
import com.moneylens.app.ui.screens.finance.remote.RemoteFinanceCategoriesUiState
import com.moneylens.app.ui.screens.finance.remote.RemoteMonthlyBudgetsUiState
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.screens.transaction.remote.RemoteTransactionUiState
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class HomeV2UiTest {

    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "homev2_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

    private val refDate = LocalDate.of(2026, 12, 4) // Friday in week 30/11..06/12
    private val refFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    private val dark = mutableStateOf(false)
    private val fontScale = mutableFloatStateOf(1f)
    private val widthDp = mutableFloatStateOf(390f)
    private val notifCount = mutableStateOf(1)
    private val remoteOverride = mutableStateOf<Boolean?>(false)
    private val remoteTxOverride = mutableStateOf<RemoteTransactionUiState?>(null)
    private val remoteBudgetOverride = mutableStateOf<RemoteMonthlyBudgetsUiState?>(null)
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
            assertNullOrError(financeStore.saveWallet(FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 2_000_000L), true))
        }
    }

    private fun assertNullOrError(err: String?) = org.junit.Assert.assertNull(err)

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
        canvas.drawRoundRect(RectF(56f, 44f, 184f, 196f), 28f, 28f, paint)
        paint.color = android.graphics.Color.WHITE
        canvas.drawCircle(120f, 115f, 30f, paint)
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
        canvas.drawText("Mat hang 1   55K", 44f, 124f, textPaint)
        canvas.drawText("Mat hang 2   90K", 44f, 152f, textPaint)
        canvas.drawText("----------------", 44f, 180f, textPaint)
        textPaint.isFakeBoldText = true
        canvas.drawText(totalText, 44f, 214f, textPaint)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
    }

    private fun seedPopulatedFixtures() = runBlocking {
        val monthStr = YearMonth.from(refDate).toString()
        org.junit.Assert.assertNull(financeStore.saveBudget(monthStr, null, 10_000_000L, ""))

        writeSampleProductJpeg(101L, 0xFFF2DEC6.toInt(), 0xFFD9AD91.toInt())
        writeSampleReceiptJpeg(102L, "CO.OPMART", "267.000d")
        writeSampleProductJpeg(103L, 0xFFDCE6EF.toInt(), 0xFF829BB5.toInt())
        writeSampleReceiptJpeg(104L, "WINMART", "145.000d")

        val items = listOf(
            TransactionUi(101L, "Bánh sừng bò", "Ăn uống", 35_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "08:30", iconKey = "food", hasImage = true, idempotencyKey = "product_101"),
            TransactionUi(102L, "Co.opmart", "Mua sắm", 267_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "18:45", merchant = "Co.opmart", iconKey = "bag", hasImage = true, idempotencyKey = "draft_102"),
            TransactionUi(103L, "Đổ xăng", "Di chuyển", 70_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(1).format(refFormatter), "17:20", iconKey = "car", hasImage = true, idempotencyKey = "product_103"),
            TransactionUi(104L, "WinMart", "Mua sắm", 145_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(2).format(refFormatter), "14:10", merchant = "WinMart", iconKey = "bag", hasImage = true, idempotencyKey = "draft_104"),
            TransactionUi(105L, "Cà phê sáng", "Ăn uống", 120_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(4).format(refFormatter), "09:15", iconKey = "food", hasImage = false),
            TransactionUi(106L, "Mua sách", "Học tập", 180_000L, TransactionTypeUi.EXPENSE, refDate.minusDays(3).format(refFormatter), "11:00", iconKey = "study", hasImage = false),
            TransactionUi(107L, "Lương tháng 12", "Thu nhập", 12_000_000L, TransactionTypeUi.INCOME, refDate.withDayOfMonth(1).format(refFormatter), "09:00", iconKey = "wallet", hasImage = false),
            TransactionUi(108L, "Chi tiêu tháng trước", "Ăn uống", 550_000L, TransactionTypeUi.EXPENSE, refDate.minusMonths(1).withDayOfMonth(15).format(refFormatter), "12:00", iconKey = "food", hasImage = false)
        )
        items.forEach {
            assertTrue(txStore.insertNewTransaction(it) is TransactionSaveResult.Inserted)
        }
    }

    private fun launchHomeHost(
        night: Boolean = false,
        font: Float = 1f,
        width: Float = 390f,
        notifications: Int = 1,
        onActionLog: ((String) -> Unit)? = null
    ) {
        dark.value = night
        fontScale.floatValue = font
        widthDp.floatValue = width
        notifCount.value = notifications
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
                                        currentRoute = MoneyLensDestination.Home.route,
                                        onNavigate = { dest -> onActionLog?.invoke("tab:${dest.route}") }
                                    )
                                }
                            ) { inner ->
                                Box(Modifier.fillMaxSize().padding(inner)) {
                                    ManHinhTrangChu(
                                        onOpenCamera = { onActionLog?.invoke("camera") },
                                        onAddTransaction = { onActionLog?.invoke("add") },
                                        onOpenTransactions = { onActionLog?.invoke("transactions") },
                                        onQuickCategory = { cat -> onActionLog?.invoke("quick:$cat") },
                                        onOpenCalendar = { onActionLog?.invoke("calendar") },
                                        onTransactionClick = { id -> onActionLog?.invoke("tx:$id") },
                                        onRemoteTransactionClick = { id -> onActionLog?.invoke("remote:$id") },
                                        onOpenBudget = { onActionLog?.invoke("budget") },
                                        onOpenNotifications = { onActionLog?.invoke("notifications") },
                                        notificationCount = notifCount.value,
                                        referenceDate = refDate,
                                        useRemoteOverride = remoteOverride.value,
                                        remoteTransactionsOverride = remoteTxOverride.value,
                                        remoteBudgetOverride = remoteBudgetOverride.value,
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
        val dir = File(base.getExternalFilesDir(null), "qa/home-v2").apply { mkdirs() }
        File(dir, filename).outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }

    @Test
    fun qaAndPopulatedLightDarkStates() {
        seedPopulatedFixtures()
        val events = mutableListOf<String>()
        launchHomeHost(night = false, font = 1f, width = 390f, notifications = 1) { events.add(it) }

        compose.onNodeWithText("Chi tiêu tháng 12, 2026").assertIsDisplayed()
        compose.onNodeWithText("12.000.000đ").assertIsDisplayed()
        compose.onNodeWithText("Còn 9.303.000đ trong ngân sách").assertIsDisplayed()
        compose.onNodeWithText("Quét hóa đơn").assertIsDisplayed()
        compose.onNodeWithText("Chi tiêu trong tuần").assertIsDisplayed()
        compose.onNodeWithText("+3", substring = false).assertIsDisplayed()
        captureQaScreenshot("01_home_v2_light_populated.png")

        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        captureQaScreenshot("02_home_v2_dark_populated.png")

        // Verify interactions: period switch, day selection, gallery, quick actions, nav tabs
        compose.runOnIdle { dark.value = false }
        compose.onNodeWithText("Tháng này").performClick()
        compose.onNodeWithText("Tháng trước").performClick()
        compose.onNodeWithText("Chi tiêu tháng 11, 2026").assertIsDisplayed()
        compose.onAllNodesWithText("670.000đ").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Tháng trước").performClick()
        compose.onNodeWithText("Tháng này").performClick()

        // Day 03/12 has 1 product photo
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Ngày 04/12"))
        compose.onNodeWithContentDescription("T5 03/12: 70.000đ").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Ngày 03/12"))
        compose.onNodeWithText("1 sản phẩm").assertIsDisplayed()
        captureQaScreenshot("07_home_v2_day_product_photo.png")

        // Day 02/12 has 1 receipt photo
        compose.onNodeWithContentDescription("T4 02/12: 145.000đ").performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Ngày 02/12"))
        compose.onNodeWithText("1 hóa đơn").assertIsDisplayed()
        captureQaScreenshot("08_home_v2_day_receipt_photo.png")

        // Font scale 1.5x at 360dp width
        compose.runOnIdle {
            fontScale.floatValue = 1.5f
            widthDp.floatValue = 360f
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()
        compose.onNodeWithText("Chi tiêu tháng 12, 2026").assertIsDisplayed()
        captureQaScreenshot("10_home_v2_large_font_360dp.png")

        // Restore normal font and verify navigation callbacks
        compose.runOnIdle {
            fontScale.floatValue = 1f
            widthDp.floatValue = 390f
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()
        compose.onNodeWithText("Quét hóa đơn").performClick()
        compose.onNodeWithText("Thêm").performClick()
        compose.onNodeWithText("Xem ngân sách ›").performClick()
        compose.onNodeWithText("Xem tháng ›").performClick()
        compose.onNodeWithContentDescription("Thông báo, có 1 thông báo mới").performClick()
        compose.onNodeWithContentDescription("Camera").performClick()
        assertTrue(events.contains("camera"))
        assertTrue(events.contains("add"))
        assertTrue(events.contains("budget"))
        assertTrue(events.contains("calendar"))
        assertTrue(events.contains("notifications"))
        assertTrue(events.contains("tab:camera"))
    }

    @Test
    fun qaEmptyAndBudgetEdgeStates() {
        launchHomeHost(night = false, notifications = 0)
        compose.onNodeWithText("Chưa thiết lập ngân sách").assertIsDisplayed()
        captureQaScreenshot("03_home_v2_light_empty.png")

        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Thêm khoản thu chi đầu tiên của bạn."))
        compose.onNodeWithText("Chưa có giao dịch").assertIsDisplayed()
        compose.onNodeWithText("Thêm khoản thu chi đầu tiên của bạn.").assertIsDisplayed()
        captureQaScreenshot("04_home_v2_dark_empty.png")

        // Seed transactions without setting a budget -> 05 No Budget
        compose.runOnIdle { dark.value = false }
        runBlocking {
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(201L, "Ăn trưa", "Ăn uống", 65_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "12:15", iconKey = "food", hasImage = false)
                ) is TransactionSaveResult.Inserted
            )
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()
        compose.onNodeWithText("Chưa thiết lập ngân sách").assertIsDisplayed()
        captureQaScreenshot("05_home_v2_no_budget.png")

        // Set low budget so spending is overspent -> 06 Overspent
        runBlocking {
            org.junit.Assert.assertNull(financeStore.saveBudget(YearMonth.from(refDate).toString(), null, 50_000L, ""))
        }
        compose.waitForIdle()
        compose.onNodeWithText("Vượt 15.000đ so với ngân sách").assertIsDisplayed()
        captureQaScreenshot("06_home_v2_overspent_budget.png")
    }

    @Test
    fun qaBrokenImageFallbackAndGallerySheet() {
        runBlocking {
            // Transaction with hasImage = true but NO file on disk -> triggers broken-image fallback safely
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(301L, "Hóa đơn lỗi tệp", "Mua sắm", 190_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "10:15", iconKey = "bag", hasImage = true, idempotencyKey = "draft_301")
                ) is TransactionSaveResult.Inserted
            )
        }
        launchHomeHost(night = false, notifications = 0)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Hóa đơn lỗi tệp"))
        compose.onNodeWithText("Hóa đơn lỗi tệp").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithContentDescription("Không tải được ảnh").fetchSemanticsNodes().isNotEmpty())
        captureQaScreenshot("09_home_v2_broken_image_fallback.png")

        // Opening capture gallery with broken image file remains stable and read-only
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithContentDescription("Xem 1 ảnh đã chụp trong tuần").performClick()
        compose.onNodeWithText("Ảnh đã chụp trong tuần", substring = true).assertIsDisplayed()
    }

    @Test
    fun remoteFixtureNeverMixesWithLocalAndClearsOnLogout() {
        runBlocking {
            assertTrue(
                txStore.insertNewTransaction(
                    TransactionUi(401L, "Local Only Item", "Ăn uống", 25_000L, TransactionTypeUi.EXPENSE, refDate.format(refFormatter), "07:30", iconKey = "food", hasImage = false)
                ) is TransactionSaveResult.Inserted
            )
        }
        val remoteCats = listOf(
            RemoteFinanceCategory(1L, RemoteCategoryOwnership.SYSTEM, true, "Ăn uống", RemoteCategoryType.EXPENSE, "food", "#D9AD91", true, true, false)
        )
        val remoteTxs = listOf(
            RemoteTransaction(901L, 1L, "EXPENSE", "Remote Product Scan", BigDecimal("99000.00"), null, LocalDateTime.of(2026, 12, 4, 10, 0), null, "PRODUCT_SCAN")
        )
        val remoteSummary = RemoteMonthlyBudgetSummary(
            month = "2026-12",
            periodStart = LocalDate.of(2026, 12, 1),
            periodEndExclusive = LocalDate.of(2027, 1, 1),
            overallSpendingStatus = RemoteBudgetCalculationStatus.AVAILABLE,
            overallSpendingMessage = null,
            totalExpense = 99_000L,
            uncategorizedExpense = 0L,
            expenseTransactionCount = 1L,
            overallBudget = RemoteOverallBudgetSummary(
                budgetId = 1L,
                month = "2026-12",
                limitAmount = 500_000L,
                note = null,
                spentAmount = 99_000L,
                remainingAmount = 401_000L,
                overspentAmount = 0L,
                usagePercent = 19L,
                exactUsagePercent = BigDecimal("19.80"),
                nearLimit = false,
                overspent = false,
                calculationStatus = RemoteBudgetCalculationStatus.AVAILABLE,
                calculationMessage = null
            ),
            categoryBudgets = emptyList()
        )

        remoteOverride.value = true
        remoteCatOverride.value = RemoteFinanceCategoriesUiState.Success(remoteCats)
        remoteTxOverride.value = RemoteTransactionUiState.Success(remoteTxs)
        remoteBudgetOverride.value = RemoteMonthlyBudgetsUiState.Loaded(YearMonth.of(2026, 12), emptyList(), remoteSummary)

        launchHomeHost()
        compose.onAllNodesWithText("99.000đ").onFirst().assertIsDisplayed()
        compose.onNodeWithText("Còn 401.000đ trong ngân sách").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Remote Product Scan"))
        compose.onNodeWithText("Remote Product Scan").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Local Only Item").fetchSemanticsNodes().isEmpty())

        // Simulate logout / return to local mode -> remote data vanishes immediately
        compose.runOnIdle {
            remoteOverride.value = false
            remoteTxOverride.value = RemoteTransactionUiState.AuthenticationRequired
            remoteBudgetOverride.value = RemoteMonthlyBudgetsUiState.AuthenticationRequired
        }
        compose.waitForIdle()
        compose.onNodeWithText("Local Only Item").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("Remote Product Scan").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun qaShowcaseDemoVideo() {
        seedPopulatedFixtures()
        val events = mutableListOf<String>()
        launchHomeHost(night = false, font = 1f, width = 390f, notifications = 1) { events.add(it) }
        Thread.sleep(800)

        // 1. Scroll down slightly and switch days to show bar chart + selected day card AnimatedContent
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Ngày 04/12"))
        Thread.sleep(600)
        compose.onNodeWithContentDescription("T5 03/12: 70.000đ").performClick()
        Thread.sleep(650)
        compose.onNodeWithContentDescription("T4 02/12: 145.000đ").performClick()
        Thread.sleep(650)
        compose.onNodeWithContentDescription("T6 04/12: 302.000đ").performClick()
        Thread.sleep(550)

        // 2. Scroll down to Recent Transactions list
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("WinMart"))
        compose.onNodeWithText("WinMart").assertIsDisplayed()
        Thread.sleep(750)

        // 3. Scroll back up and toggle Dark Mode
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        Thread.sleep(550)
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        Thread.sleep(850)

        // 4. Tap Quick Action & Camera button in Dark Mode, then return to Light Mode
        compose.onNodeWithText("Ăn uống").performClick()
        Thread.sleep(450)
        compose.onNodeWithContentDescription("Camera").performClick()
        Thread.sleep(450)
        compose.runOnIdle { dark.value = false }
        compose.waitForIdle()
        Thread.sleep(650)

        assertTrue(events.contains("quick:Ăn uống"))
        assertTrue(events.contains("tab:camera"))
    }

    @Test
    fun qaDateRangePickerLightAndDark() {
        seedPopulatedFixtures()
        launchHomeHost(night = false, font = 1f, width = 390f, notifications = 1)

        // Open the two-card Date Range Picker dialog
        compose.onNodeWithText("Tháng này").performClick()
        compose.onNodeWithText("Khoảng ngày đã chọn").assertIsDisplayed()
        compose.onNodeWithText("01/12/2026 ~ 31/12/2026").assertIsDisplayed()
        compose.onNodeWithText("Tháng 12, 2026").assertIsDisplayed()

        // Step months back and forth using < | >
        compose.onNodeWithContentDescription("Lùi 1 tháng").performClick()
        compose.onNodeWithText("Tháng 11, 2026").assertIsDisplayed()
        compose.onNodeWithContentDescription("Tiến 1 tháng").performClick()
        compose.onNodeWithText("Tháng 12, 2026").assertIsDisplayed()

        // Pick custom date range 03/12/2026 ~ 08/12/2026 to match reference aesthetic & capture QA
        compose.onNodeWithContentDescription("Ngày 3 tháng 12").performClick()
        compose.onNodeWithContentDescription("Ngày 8 tháng 12").performClick()
        compose.onNodeWithText("03/12/2026 ~ 08/12/2026").assertIsDisplayed()
        captureQaScreenshot("11_home_v2_date_range_picker_light.png")

        // Switch to Dark Mode while dialog is open and capture QA screenshot
        compose.runOnIdle { dark.value = true }
        compose.waitForIdle()
        compose.onNodeWithText("03/12/2026 ~ 08/12/2026").assertIsDisplayed()
        captureQaScreenshot("12_home_v2_date_range_picker_dark.png")

        // Switch back to Light Mode, pick 03/12 ~ 04/12, and apply
        compose.runOnIdle { dark.value = false }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Ngày 3 tháng 12").performClick()
        compose.onNodeWithContentDescription("Ngày 4 tháng 12").performClick()
        compose.onNodeWithText("03/12/2026 ~ 04/12/2026").assertIsDisplayed()
        compose.onNodeWithText("Áp dụng").performClick()

        // Verify Home overview card updated to custom range totals
        compose.onNodeWithText("Chi tiêu 03/12 – 04/12/2026").assertIsDisplayed()
        compose.onNodeWithText("03/12 ~ 04/12").assertIsDisplayed()
        compose.onAllNodesWithText("372.000đ").onFirst().assertIsDisplayed()
        captureQaScreenshot("13_home_v2_custom_range_applied.png")

        // Verify 1.5x font scale at 360dp width remains usable & unclipped when opening the picker
        compose.runOnIdle {
            fontScale.floatValue = 1.5f
            widthDp.floatValue = 360f
        }
        compose.waitForIdle()
        compose.onNodeWithText("03/12 ~ 04/12").performClick()
        compose.onNodeWithText("Khoảng ngày đã chọn").assertIsDisplayed()
        compose.onNodeWithText("03/12/2026 ~ 04/12/2026").assertIsDisplayed()
        compose.onNodeWithText("Áp dụng").performScrollTo().assertIsDisplayed()
        captureQaScreenshot("14_home_v2_date_range_picker_large_font_360dp.png")
        compose.onNodeWithText("Hủy").performScrollTo().performClick()
    }
}
