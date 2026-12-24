package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.WindowCompat
import com.moneylens.app.data.*
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.UUID

/** Production screens + production NavHost in MainActivity, with isolated real preferences/files. */
class Group5UiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "group5_" + UUID.randomUUID()
    private lateinit var fixture: Context
    private lateinit var root: File
    private var originals = emptyMap<String, Map<String, *>>()

    @Before fun prepare() {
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
            val finance = FinanceStore(fixture).apply { load() }
            assertNull(finance.saveWallet(FinanceWallet("qa", "Tiền mặt", WalletKind.CASH, 500000), true))
        }
    }
    @After fun cleanup() {
        compose.runOnUiThread { compose.activity.setContent {} }
        compose.waitForIdle()
        for (name in listOf("transactions", "moneylens_finance", "moneylens_onboarding", "moneylens_appearance", "moneylens_home")) {
            assertEquals("Original $name must not change", originals[name], base.getSharedPreferences(name, 0).all.toMap())
            base.deleteSharedPreferences("$prefix-$name")
        }
        root.deleteRecursively()
    }

    private val dark = mutableStateOf(false)
    private val scale = mutableFloatStateOf(1f)
    private fun launch(route: String, night: Boolean = false, font: Float = 1f) {
        dark.value = night
        scale.floatValue = font
        compose.runOnUiThread {
            compose.activity.setContent {
                val density = LocalDensity.current
                SideEffect {
                    WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                        isAppearanceLightStatusBars = !dark.value
                        isAppearanceLightNavigationBars = !dark.value
                    }
                }
                CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
                    LocalContext provides fixture,
                    LocalDensity provides Density(compose.activity.resources.displayMetrics.widthPixels / 390f, scale.floatValue)) {
                    MoneyLensTheme(dark.value) { MoneyLensNavHost(startDestination = route) }
                }
            }
        }
        compose.waitForIdle()
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        // Wait for asynchronous bundled SVG/PNG decoding, beyond first composition.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(700)
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val run = InstrumentationRegistry.getArguments().getString("captureRun") ?: prefix
        val dir = File(base.getExternalFilesDir(null), "ui-final/group5/$run").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }
    private fun tab(label: String) = compose.onNode(hasContentDescription(label) and
        SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.Role, androidx.compose.ui.semantics.Role.Tab))

    private fun seed() = runBlocking {
        val tx = TransactionStore(fixture).apply { load() }
        val today = java.time.LocalDate.now()
        fun item(id: Long, title: String, category: String, amount: Long, type: com.moneylens.app.ui.screens.transaction.TransactionTypeUi, day: java.time.LocalDate, icon: String) =
            com.moneylens.app.ui.screens.transaction.TransactionUi(id, title, category, amount, type,
                day.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")), "12:00", iconKey = icon)
        val expense = com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE
        val income = com.moneylens.app.ui.screens.transaction.TransactionTypeUi.INCOME
        listOf(
            item(106, "Highlands Coffee", "Ăn uống", 85000, expense, today, "food"),
            item(105, "Grab", "Di chuyển", 70000, expense, today.minusDays(1), "car"),
            item(104, "Dove Shampoo", "Mua sắm", 120000, expense, today.minusDays(1), "bag"),
            item(103, "Siêu thị", "Mua sắm", 310000, expense, today.withDayOfMonth(1), "bag"),
            item(102, "Tiền nhà", "Nhà ở", 5075000, expense, today.withDayOfMonth(1), "home"),
            item(101, "Lương tháng", "Thu nhập", 12500000, income, today.withDayOfMonth(1), "income")
        ).forEach { assertTrue(tx.insertNewTransaction(it) is TransactionSaveResult.Inserted) }
    }
    @Test fun realtimeSearchCategoryTypeSortAndDetail() {
        seed()
        launch("transactions")
        val search = compose.onNodeWithTag("transaction-search")
        search.performTextInput("highlands")
        compose.onNodeWithText("Highlands Coffee").assertIsDisplayed()
        compose.onNodeWithText("Grab").assertDoesNotExist()
        screenshot("search-realtime-with-keyboard")
        search.performTextReplacement("not-present")
        compose.onNodeWithText("Không tìm thấy giao dịch").assertIsDisplayed()
        screenshot("search-empty")
        search.performTextClearance()
        search.performImeAction()
        compose.onNodeWithTag("transaction-filter-button").performClick()
        compose.onNodeWithTag("filter-category-Ăn uống").performScrollTo().performClick()
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
        compose.onNodeWithText("Highlands Coffee").assertIsDisplayed()
        compose.onNodeWithText("Grab").assertDoesNotExist()
        screenshot("category-filter")
        compose.onNodeWithText("Danh mục: Ăn uống").performClick()
        compose.onNodeWithTag("transaction-options").performScrollToNode(hasTestTag("type-Thu nhập"))
        compose.onNodeWithTag("type-Thu nhập").performClick()
        compose.onNodeWithText("Lương tháng").assertIsDisplayed()
        compose.onNodeWithText("Highlands Coffee").assertDoesNotExist()
        screenshot("income-filter")
        compose.onNodeWithTag("transaction-options").performScrollToNode(hasTestTag("type-Chi tiêu"))
        compose.onNodeWithTag("type-Chi tiêu").performClick()
        compose.onNodeWithText("Highlands Coffee").assertIsDisplayed()
        compose.onNodeWithText("Lương tháng").assertDoesNotExist()
        compose.onNodeWithTag("transaction-options").performScrollToNode(hasTestTag("type-Mọi loại"))
        compose.onNodeWithTag("type-Mọi loại").performClick()
        compose.onNodeWithTag("transaction-filter-button").performClick()
        compose.onNodeWithText("Số tiền tăng").performScrollTo().performClick()
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
        compose.onNodeWithTag("view-mode-list").performClick()
        compose.onNodeWithText("Grab").assertIsDisplayed()
        compose.onNodeWithText("Highlands Coffee").assertIsDisplayed()
        assertTrue(compose.onNodeWithText("Grab").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithText("Highlands Coffee").fetchSemanticsNode().boundsInRoot.top)
        for ((order, first) in listOf("Số tiền giảm" to "Lương tháng", "Cũ nhất" to "Lương tháng", "Mới nhất" to "Highlands Coffee")) {
            compose.onNodeWithTag("transaction-filter-button").performClick()
            compose.onNodeWithText(order).performScrollTo().performClick()
            compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
            compose.onNodeWithTag("transaction-list").performScrollToIndex(0)
            compose.onNodeWithText(first).assertIsDisplayed()
            assertTrue("Expected first row for $order",
                compose.onNodeWithText(first).fetchSemanticsNode().boundsInRoot.top >=
                    compose.onNodeWithTag("transaction-list").fetchSemanticsNode().boundsInRoot.top)
        }
        compose.onNodeWithText("Highlands Coffee").performClick()
        compose.onNodeWithText("Highlands Coffee").assertIsDisplayed()
        compose.onNodeWithText("-" + com.moneylens.app.ui.screens.transaction.components.formatVnd(85000)).assertExists()
        compose.onNodeWithTag("transaction-search").assertDoesNotExist()
    }

    @Test fun scrolledTransactionListResetsToTopWhenSortOrFilterChanges() {
        seed()
        runBlocking {
            val tx = TransactionStore(fixture).apply { load() }
            val today = java.time.LocalDate.now()
            val expense = com.moneylens.app.ui.screens.transaction.TransactionTypeUi.EXPENSE
            for (i in 1..8) {
                val item = com.moneylens.app.ui.screens.transaction.TransactionUi(
                    id = 200L + i,
                    title = "Chi tiêu phụ $i",
                    category = "Ăn uống",
                    amount = 200_000L + i * 10_000L,
                    type = expense,
                    dateLabel = today.minusDays(2).format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")),
                    time = "11:00",
                    iconKey = "food"
                )
                assertTrue(tx.insertNewTransaction(item) is TransactionSaveResult.Inserted)
            }
        }
        launch("transactions")

        // Scroll far down the list so the top items leave the viewport
        compose.onNodeWithTag("transaction-list").performScrollToNode(hasText("Lương tháng"))
        compose.onNodeWithText("Lương tháng").assertIsDisplayed()

        // Switching sort must automatically bring the new index-0 item ("Grab", 70k) into view
        compose.onNodeWithTag("transaction-filter-button").performClick()
        compose.onNodeWithText("Số tiền tăng").performScrollTo().performClick()
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
        compose.onNodeWithText("Grab").assertIsDisplayed()
        assertTrue(
            compose.onNodeWithText("Grab").fetchSemanticsNode().boundsInRoot.top >=
                compose.onNodeWithTag("transaction-list").fetchSemanticsNode().boundsInRoot.top
        )

        // Scroll down again, then change category filter -> must also reset to top
        compose.onNodeWithTag("transaction-list").performScrollToIndex(7)
        compose.onNodeWithTag("transaction-filter-button").performClick()
        compose.onNodeWithTag("filter-category-Ăn uống").performScrollTo().performClick()
        compose.onNodeWithTag("filter-apply-button").performScrollTo().performClick()
        compose.onNodeWithText("Highlands Coffee").assertIsDisplayed()
    }

    @Test fun quickCategoryEnforcesFiveAndPersistsSelection() {
        seed()
        launch("home")
        compose.onNodeWithText("Tùy chỉnh").performClick()
        val boxes = isToggleable()
        val checked = SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.ToggleableState,
            androidx.compose.ui.state.ToggleableState.On)
        val unchecked = SemanticsMatcher.expectValue(
            androidx.compose.ui.semantics.SemanticsProperties.ToggleableState,
            androidx.compose.ui.state.ToggleableState.Off)
        assertTrue("Fixture must offer more than five categories",
            compose.onAllNodes(boxes).fetchSemanticsNodes().size > 5)
        while (compose.onAllNodes(boxes and checked).fetchSemanticsNodes().size < 5) {
            compose.onAllNodes(boxes and unchecked and isEnabled())[0].performScrollTo().performClick()
        }
        compose.onAllNodes(boxes and checked).assertCountEquals(5)
        compose.onAllNodes(boxes and unchecked).fetchSemanticsNodes().indices.forEach { index ->
            compose.onAllNodes(boxes and unchecked)[index].assertIsNotEnabled()
        }
        compose.onNodeWithText("Xong").performClick()
        compose.waitUntil(5000) {
            fixture.getSharedPreferences("moneylens_home", 0).getString("quick_categories", null)
                ?.split("|")?.size == 5
        }
        assertEquals(5, fixture.getSharedPreferences("moneylens_home", 0)
            .getString("quick_categories", "")!!.split("|").distinct().size)
        compose.onNodeWithText("Tùy chỉnh").performClick()
        compose.onAllNodes(boxes and checked).assertCountEquals(5)
        compose.onAllNodes(boxes and checked)[0].performScrollTo().performClick()
        compose.onAllNodes(boxes and checked).assertCountEquals(4)
        compose.onAllNodes(boxes and unchecked).fetchSemanticsNodes().indices.forEach { index ->
            compose.onAllNodes(boxes and unchecked)[index].assertIsEnabled()
        }
        compose.onNodeWithText("Xong").performClick()
    }

    @Test fun quickCategoryOpensPrefilledForm() {
        launch("home")
        compose.onNodeWithText("Ăn uống", substring = false).performClick()
        compose.onNodeWithText("Ăn uống", substring = false).assertExists()
        tab("Home").assertDoesNotExist()
    }

    @Test fun emptyScreensAndAnalyticsPeriodsAcrossModes() {
        launch("home")
        for ((night, font) in listOf(false to 1f, true to 1f, false to 1.5f)) {
            compose.runOnIdle { dark.value = night; scale.floatValue = font }
            tab("Home").performClick()
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Chưa có giao dịch"))
            compose.onNodeWithText("Chưa có giao dịch").assertIsDisplayed()
            screenshot("empty-home-${night}-${font}")
            tab("Giao dịch").performClick()
            compose.onNodeWithText("Chưa có giao dịch").performScrollTo().assertIsDisplayed()
            screenshot("empty-transactions-${night}-${font}")
            tab("Thống kê").performClick()
            for (label in listOf("Tháng", "Quý", "Năm")) {
                compose.onNodeWithText(label, substring = false).performClick()
                compose.onNodeWithText(label, substring = false).assertIsDisplayed()
            }
            screenshot("empty-analytics-${night}-${font}")
        }
    }

    /** SCREENSHOT SMOKE only; functional assertions are separate tests above. */
    @Test fun captureProductionBeforeAndAfter() {
        seed()
        val phase = InstrumentationRegistry.getArguments().getString("phase") ?: "after"
        launch("home")
        for ((night, font, suffix) in listOf(Triple(false, 1f, "light"), Triple(true, 1f, "dark"), Triple(false, 1.5f, "large"))) {
            compose.runOnIdle { dark.value = night; scale.floatValue = font }
            for ((label, file) in listOf("Home" to "home", "Giao dịch" to "transactions", "Thống kê" to "analytics")) {
                tab(label).performClick().assertIsSelected()
                screenshot("$phase-$file-$suffix")
            }
        }
    }
}
