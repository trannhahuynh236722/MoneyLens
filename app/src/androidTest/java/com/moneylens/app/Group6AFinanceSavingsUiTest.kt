package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.navigation.MoneyLensNavHost
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Group 6A — Finance & Savings UI & Functional E2E Integration Tests.
 * Isolates SharedPreferences/Files with a private prefix to preserve user data.
 */
@RunWith(AndroidJUnit4::class)
class Group6AFinanceSavingsUiTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "group6a_" + UUID.randomUUID()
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
                SideEffect {
                    WindowCompat.getInsetsController(compose.activity.window, compose.activity.window.decorView).apply {
                        isAppearanceLightStatusBars = !dark.value
                        isAppearanceLightNavigationBars = !dark.value
                    }
                }
                CompositionLocalProvider(
                    androidx.activity.compose.LocalActivityResultRegistryOwner provides compose.activity,
                    LocalContext provides fixture,
                    LocalDensity provides Density(compose.activity.resources.displayMetrics.widthPixels / 390f, scale.floatValue)
                ) {
                    MoneyLensTheme(dark.value) { MoneyLensNavHost(startDestination = route) }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun screenshot(name: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(600)
        val image = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val run = InstrumentationRegistry.getArguments().getString("captureRun") ?: prefix
        val dir = File(base.getExternalFilesDir(null), "ui-final/group6a/$run").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        image.recycle()
    }

    @Test fun test01_financialOptionsNavigationAndDefaults() {
        launch("finance_options")
        compose.onNodeWithText("Tùy chọn tài chính").assertIsDisplayed()
        compose.onNodeWithText("Đơn vị & thời gian").assertIsDisplayed()
        compose.onNodeWithText("Mặc định giao dịch").assertIsDisplayed()
        compose.onNodeWithText("Quản lý tài chính").assertIsDisplayed()
        screenshot("financial-options-light")

        // Test Default Category Modal
        compose.onNodeWithTag("option-default-category").performClick()
        compose.onAllNodesWithText("Danh mục mặc định")[0].assertIsDisplayed()
        compose.onNodeWithText("Đóng").performClick()
        compose.onAllNodesWithText("Danh mục mặc định")[0].assertExists()

        // Capture Dark & Large Text
        launch("finance_options", night = true)
        screenshot("financial-options-dark")

        launch("finance_options", font = 1.5f)
        screenshot("financial-options-large")
    }

    @Test fun test02_budgetOverviewAndEditor() {
        launch("budgets")
        compose.onNodeWithText("Ngân sách").assertIsDisplayed()
        compose.onNodeWithText("Đặt giới hạn và theo dõi chi tiêu thực tế").assertIsDisplayed()
        screenshot("budget-overview-empty")

        // Month Navigation
        compose.onNodeWithContentDescription("Ngân sách tháng trước").performClick()
        compose.onNodeWithContentDescription("Ngân sách tháng sau").performClick()

        // Open Overall Budget Editor
        compose.onNodeWithText("Thiết lập ngân sách tháng ›").performClick()
        compose.onNodeWithText("Thiết lập ngân sách").assertIsDisplayed()
        screenshot("budget-editor-sheet")

        // Fill overall budget limit
        compose.onNodeWithText("Ngân sách mục tiêu (VND)").performTextInput("5000000")
        compose.onNodeWithText("Ghi chú").performTextInput("Hạn mức chung")
        compose.onNodeWithText("Lưu ngân sách").performClick()

        compose.waitUntil(5000) {
            val store = FinanceStore(fixture)
            runBlocking { store.load() }
            store.state.budgets.any { it.limit == 5000000L }
        }

        screenshot("budget-overview-saved")

        // Dark & Large Modes
        launch("budgets", night = true)
        screenshot("budget-overview-dark")

        launch("budgets", font = 1.5f)
        screenshot("budget-overview-large")
    }

    @Test fun test03_walletsManagementAndTransfer() {
        // Seed initial wallet
        runBlocking {
            val financeStore = FinanceStore(fixture).apply { load() }
            assertNull(financeStore.saveWallet(FinanceWallet("w1", "Tiền mặt", WalletKind.CASH, 2000000), true))
        }

        launch("wallets")
        compose.onNodeWithText("Quản lý ví").assertIsDisplayed()
        compose.onNodeWithText("Tiền mặt").assertIsDisplayed()
        screenshot("wallets-overview-light")

        // Add second wallet
        compose.onNodeWithText("+  Thêm ví mới").performClick()
        compose.onNodeWithText("Thêm ví mới").assertIsDisplayed()
        screenshot("wallet-editor-sheet")

        compose.onNodeWithText("Tên ví").performTextInput("Ngân hàng MB")
        compose.onNodeWithText("Số dư ban đầu (VND)").performTextInput("5000000")
        compose.onNodeWithText("Lưu ví").performClick()

        compose.waitUntil(5000) {
            val store = FinanceStore(fixture)
            runBlocking { store.load() }
            store.state.wallets.size == 2
        }

        // Transfer between wallets
        compose.onNodeWithText("Chuyển tiền giữa ví").performClick()
        compose.onAllNodesWithText("Chuyển tiền giữa ví")[0].assertIsDisplayed()
        screenshot("wallet-transfer-sheet")

        compose.onNodeWithText("Số tiền chuyển (VND)").performTextInput("500000")
        compose.onNodeWithText("Xác nhận chuyển").performClick()

        compose.waitUntil(5000) {
            val store = FinanceStore(fixture)
            runBlocking { store.load() }
            store.state.transfers.isNotEmpty()
        }

        screenshot("wallets-after-transfer")

        // Dark & Large Modes
        launch("wallets", night = true)
        screenshot("wallets-overview-dark")

        launch("wallets", font = 1.5f)
        screenshot("wallets-overview-large")
    }

    @Test fun test04_categoriesManagementAndSearch() {
        launch("categories")
        compose.onNodeWithText("Quản lý danh mục").assertIsDisplayed()
        compose.onAllNodesWithText("Chi tiêu")[0].assertIsDisplayed()
        screenshot("categories-overview-light")

        // Switch to Thu nhập tab
        compose.onAllNodesWithText("Thu nhập")[0].performClick()
        compose.onAllNodesWithText("Thu nhập")[0].assertIsDisplayed()

        // Switch back to Chi tiêu
        compose.onAllNodesWithText("Chi tiêu")[0].performClick()

        // Open Category Editor (scroll in LazyColumn)
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("+  Thêm danh mục"))
        compose.onNodeWithText("+  Thêm danh mục").performClick()
        compose.onNodeWithText("Thêm danh mục").assertIsDisplayed()
        screenshot("category-editor-sheet")

        compose.onNodeWithText("Tên danh mục").performTextInput("Học tập QA")
        compose.onNodeWithText("Lưu danh mục").performClick()

        compose.waitUntil(5000) {
            val store = FinanceStore(fixture)
            runBlocking { store.load() }
            store.state.categories.any { it.name == "Học tập QA" }
        }

        // Search category
        compose.onNodeWithText("Tìm kiếm danh mục...").performTextInput("Học tập")
        compose.onNodeWithText("Học tập QA").assertIsDisplayed()

        // Dark & Large Modes
        launch("categories", night = true)
        screenshot("categories-overview-dark")

        launch("categories", font = 1.5f)
        screenshot("categories-overview-large")
    }

    @Test fun test05_savingsGoalsFullLifecycle() {
        launch("savings_goals")
        compose.onNodeWithText("Mục tiêu tiết kiệm").assertIsDisplayed()
        compose.onNodeWithText("Chưa có mục tiêu tiết kiệm").assertIsDisplayed()
        screenshot("savings-list-empty")

        // Open Create Goal Form
        compose.onNodeWithText("+ Tạo mục tiêu tiết kiệm").performClick()
        compose.onNodeWithText("Tạo mục tiêu mới").assertIsDisplayed()
        screenshot("savings-create-form")

        // Fill form
        compose.onNodeWithText("Tên mục tiêu (vd: Mua Macbook, Đổi xe...)").performTextInput("Mua Laptop Gaming")
        compose.onNodeWithText("Số tiền mục tiêu (đ)").performTextInput("20000000")
        compose.onNodeWithText("Số tiền đã có sẵn (tùy chọn)").performTextInput("5000000")
        compose.onNodeWithText("Lưu mục tiêu").performClick()

        compose.waitUntil(5000) {
            val store = FinanceStore(fixture)
            runBlocking { store.load() }
            store.state.savingsGoals.any { it.name == "Mua Laptop Gaming" }
        }

        screenshot("savings-list-with-goal")

        // Click goal to open detail
        compose.onNodeWithText("Mua Laptop Gaming").performClick()
        compose.onNodeWithText("Chi tiết mục tiêu").assertIsDisplayed()
        compose.onNodeWithText("25%").assertIsDisplayed()
        screenshot("savings-detail-light")

        // Open deposit form
        compose.onNodeWithText("+ Thêm tiền tiết kiệm").performClick()
        compose.onNodeWithText("Nạp tiền tiết kiệm").assertIsDisplayed()
        screenshot("savings-deposit-form")

        // Deposit 15,000,000 to reach 100% (20,000,000)
        compose.onNodeWithText("Số tiền đóng góp (đ)").performTextInput("15000000")
        compose.onNodeWithText("Xác nhận nạp tiền").performClick()

        compose.waitUntil(5000) {
            val store = FinanceStore(fixture)
            runBlocking { store.load() }
            val goal = store.state.savingsGoals.find { it.name == "Mua Laptop Gaming" }
            goal != null && goal.status(store.state.savingsContributions) == GoalStatus.COMPLETED
        }

        compose.onNodeWithText("100%").assertExists()
        compose.onAllNodesWithText(GoalStatus.COMPLETED.label)[0].assertExists()
        screenshot("savings-detail-completed")

        // Filter tab verification on Goals List
        compose.onNodeWithContentDescription("Quay lại").performClick()
        compose.onAllNodesWithText("Hoàn thành")[0].performClick()
        compose.onNodeWithText("Mua Laptop Gaming").assertIsDisplayed()

        // Dark & Large Modes
        launch("savings_goals", night = true)
        screenshot("savings-list-dark")

        launch("savings_goals", font = 1.5f)
        screenshot("savings-list-large")
    }
}
