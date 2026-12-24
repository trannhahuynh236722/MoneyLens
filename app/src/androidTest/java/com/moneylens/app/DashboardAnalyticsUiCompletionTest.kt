package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.LocalTransactionStore
import com.moneylens.app.data.TransactionSaveResult
import com.moneylens.app.data.TransactionStore
import com.moneylens.app.data.money
import com.moneylens.app.ui.screens.analytics.ManHinhThongKe
import com.moneylens.app.ui.screens.analytics.SpendingCalendarScreen
import com.moneylens.app.ui.screens.home.ManHinhTrangChu
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Isolated Compose UI verification for MVP-05C2 (Home, Analytics, SpendingCalendar).
 * Uses UUID-prefixed SharedPreferences and asserts real user preference files remain untouched.
 */
@RunWith(AndroidJUnit4::class)
class DashboardAnalyticsUiCompletionTest {

    @get:Rule
    val compose = createComposeRule()

    private class FakeStateTransactionStore(
        context: Context,
        initialTransactions: List<TransactionUi> = emptyList(),
        initialLoading: Boolean = false,
        initialError: String? = null
    ) : TransactionStore(context) {
        init {
            transactions = initialTransactions
            loading = initialLoading
            error = initialError
        }
    }

    private class FakeStateFinanceStore(
        context: Context,
        initialState: FinanceState = FinanceState(),
        initialLoading: Boolean = false,
        initialError: String? = null
    ) : FinanceStore(context) {
        init {
            state = initialState
            loading = initialLoading
            error = initialError
        }
    }

    private fun isolatedContext(prefix: String): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        return object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("${prefix}_$name", mode)
        }
    }

    private fun sha256(file: File): String {
        if (!file.exists()) return "absent"
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val buf = ByteArray(8192)
            var read: Int
            while (stream.read(buf).also { read = it } >= 0) md.update(buf, 0, read)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun withIsolatedPrefs(block: (Context, TransactionStore, FinanceStore) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "qa_05c2_${UUID.randomUUID()}"
        val iso = isolatedContext(prefix)
        val realTx = File(base.filesDir.parentFile, "shared_prefs/transactions.xml")
        val realFin = File(base.filesDir.parentFile, "shared_prefs/moneylens_finance.xml")
        val beforeTx = sha256(realTx)
        val beforeFin = sha256(realFin)
        try {
            val txStore = TransactionStore(iso)
            val finStore = FinanceStore(iso)
            runBlocking {
                txStore.load()
                finStore.load()
            }
            block(iso, txStore, finStore)
        } finally {
            listOf("transactions", "moneylens_finance", "moneylens_home").forEach { name ->
                base.deleteSharedPreferences("${prefix}_$name")
            }
            assertEquals(beforeTx, sha256(realTx))
            assertEquals(beforeFin, sha256(realFin))
        }
    }

    private fun sampleTx(
        id: Long,
        title: String,
        amount: Long,
        category: String = "Ăn uống",
        type: TransactionTypeUi = TransactionTypeUi.EXPENSE,
        date: LocalDate = LocalDate.now(),
        time: String = "10:00"
    ) = TransactionUi(
        id = id,
        title = title,
        category = category,
        amount = amount,
        type = type,
        dateLabel = date.format(DateTimeFormatter.ofPattern("dd/MM/yyyy")),
        time = time,
        iconKey = if (type == TransactionTypeUi.INCOME) "wallet" else "restaurant"
    )

    @Test
    fun scenario1_3_7_homeEmptyAndBudgetUnsetAndQuickAddNavigation() = withIsolatedPrefs { _, txStore, finStore ->
        var addCalls = 0
        var quickCat: String? = null
        var budgetCalls = 0

        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(
                    LocalTransactionStore provides txStore,
                    LocalFinanceStore provides finStore
                ) {
                    ManHinhTrangChu(
                        onAddTransaction = { addCalls++ },
                        onQuickCategory = { quickCat = it },
                        onOpenBudget = { budgetCalls++ }
                    )
                }
            }
        }

        compose.onNodeWithText("Chưa có ngân sách").assertIsDisplayed()
        compose.onNodeWithText("Chưa thiết lập ngân sách").assertIsDisplayed()
        compose.onNodeWithText("0đ").assertIsDisplayed()

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Chưa có giao dịch"))
        compose.onNodeWithText("Thêm khoản thu chi đầu tiên của bạn.").assertIsDisplayed()
        compose.onNode(hasText("Thêm giao dịch") and hasClickAction()).performClick()
        assertEquals(1, addCalls)

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Thêm nhanh"))
        compose.onNode(hasText("Ăn uống") and hasClickAction()).performClick()
        assertEquals("Ăn uống", quickCat)

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Chưa có ngân sách"))
        compose.onNodeWithText("Chưa có ngân sách").performClick()
        assertEquals(1, budgetCalls)
    }

    @Test
    fun scenario2_3_5_6_homePopulatedWithinAndOverspentBudgetCalendarAndRecentOrder() = withIsolatedPrefs { _, txStore, finStore ->
        val today = LocalDate.now()
        val olderDate = if (today.dayOfMonth > 1) today.minusDays(1) else today
        runBlocking {
            assertTrue(txStore.save(sampleTx(10L, "Cà phê sáng", 100_000L, date = today, time = "08:00")) is TransactionSaveResult.Inserted)
            assertTrue(txStore.save(sampleTx(11L, "Bữa trưa", 200_000L, date = today, time = "12:30")) is TransactionSaveResult.Inserted)
            assertTrue(txStore.save(sampleTx(12L, "Ăn tối", 150_000L, date = today, time = "12:30")) is TransactionSaveResult.Inserted)
            assertTrue(txStore.save(sampleTx(13L, "Hôm qua", 50_000L, date = olderDate, time = "20:00")) is TransactionSaveResult.Inserted)
            assertEquals(null, finStore.saveBudget(YearMonth.from(today).toString(), null, 1_000_000L, ""))
        }

        var clickedTxId: Long? = null
        var openCalendarCalls = 0
        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(
                    LocalTransactionStore provides txStore,
                    LocalFinanceStore provides finStore
                ) {
                    ManHinhTrangChu(
                        onOpenCalendar = { openCalendarCalls++ },
                        onTransactionClick = { clickedTxId = it }
                    )
                }
            }
        }

        // Within limit: 500.000đ / 1.000.000đ = 50%
        compose.onNodeWithText("50% ngân sách").assertIsDisplayed()
        compose.onNodeWithText("Còn trong ngân sách").assertIsDisplayed()
        compose.onAllNodesWithText("500.000đ").onFirst().assertIsDisplayed()

        // Weekly calendar interaction
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Lịch chi tiêu tuần"))
        compose.onNodeWithContentDescription("${today.dayOfMonth}/${today.monthValue}: ${money(450_000L)}").performClick()
        compose.onAllNodesWithText("Bữa trưa", substring = true).onFirst().assertIsDisplayed()
        compose.onNodeWithText("Xem tháng ›").performClick()
        assertEquals(1, openCalendarCalls)

        // Recent transaction navigation
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Giao dịch gần đây"))
        compose.onAllNodesWithText("Ăn tối")[1].performClick()
        assertEquals(12L, clickedTxId)

        // Overspent check via FinanceStore update
        compose.runOnIdle {
            runBlocking { assertEquals(null, finStore.saveBudget(YearMonth.from(today).toString(), null, 400_000L, "")) }
        }
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Đã vượt ngân sách"))
        compose.onNodeWithText("125% ngân sách").assertIsDisplayed()
        compose.onNodeWithText("100.000đ").assertIsDisplayed()
    }

    @Test
    fun scenario4_loadingErrorAndOverflowRenderingOnHomeAndAnalytics() {
        val ctx = isolatedContext("qa_05c2_states_${UUID.randomUUID()}")
        try {
            val loadingTx = FakeStateTransactionStore(ctx, initialLoading = true)
            val loadingFin = FakeStateFinanceStore(ctx, initialLoading = true)
            val errTx = FakeStateTransactionStore(ctx, initialError = "Lỗi đọc giao dịch thử nghiệm")
            val errFin = FakeStateFinanceStore(ctx, initialError = "Lỗi đọc ngân sách thử nghiệm")
            val overflowTxs = listOf(
                sampleTx(1L, "Max1", Long.MAX_VALUE - 5L),
                sampleTx(2L, "Max2", 100L)
            )
            val overflowTxStore = FakeStateTransactionStore(ctx, initialTransactions = overflowTxs)

            var phase by mutableIntStateOf(0)
            compose.setContent {
                MoneyLensTheme {
                    when (phase) {
                        0 -> CompositionLocalProvider(
                            LocalTransactionStore provides loadingTx,
                            LocalFinanceStore provides loadingFin
                        ) { ManHinhTrangChu() }
                        1 -> CompositionLocalProvider(
                            LocalTransactionStore provides errTx,
                            LocalFinanceStore provides errFin
                        ) { ManHinhThongKe() }
                        else -> CompositionLocalProvider(
                            LocalTransactionStore provides overflowTxStore
                        ) { ManHinhThongKe() }
                    }
                }
            }

            compose.onNodeWithText("Đang tải...").assertIsDisplayed()
            compose.onNodeWithText("Đang tải dữ liệu ngân sách...").assertIsDisplayed()

            compose.runOnIdle { phase = 1 }
            compose.onNodeWithText("Lỗi đọc giao dịch thử nghiệm").assertIsDisplayed()
            compose.onNodeWithText("Không thể hiển thị biểu đồ do lỗi đọc dữ liệu.").assertIsDisplayed()

            compose.runOnIdle { phase = 2 }
            compose.onNodeWithText("Tổng số tiền vượt quá giới hạn tính toán an toàn. Dữ liệu gốc vẫn được giữ nguyên.").assertIsDisplayed()
        } finally {
            ctx.deleteSharedPreferences("moneylens_home")
        }
    }

    @Test
    fun scenario8_9_10_11_analyticsPeriodsCategoryBreakdownTrendAndInvalidDateWarning() = withIsolatedPrefs { _, txStore, _ ->
        val today = LocalDate.now()
        runBlocking {
            assertTrue(txStore.save(sampleTx(1L, "Ăn trưa", 600_000L, "Ăn uống", TransactionTypeUi.EXPENSE, today)) is TransactionSaveResult.Inserted)
            assertTrue(txStore.save(sampleTx(2L, "Xe buýt", 400_000L, "Di chuyển", TransactionTypeUi.EXPENSE, today)) is TransactionSaveResult.Inserted)
            assertTrue(txStore.save(sampleTx(3L, "Lương", 2_000_000L, "Thu nhập", TransactionTypeUi.INCOME, today)) is TransactionSaveResult.Inserted)
            assertTrue(
                txStore.save(
                    TransactionUi(4L, "Ngày lỗi", "Ăn uống", 50_000L, TransactionTypeUi.EXPENSE, "31/02/2026", "09:00", iconKey = "restaurant")
                ) is TransactionSaveResult.Inserted
            )
        }

        var calendarClicked = 0
        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(LocalTransactionStore provides txStore) {
                    ManHinhThongKe(onOpenCalendar = { calendarClicked++ })
                }
            }
        }

        compose.onNodeWithText("1 giao dịch có ngày không hợp lệ, chưa được tính vào biểu đồ.").assertIsDisplayed()
        compose.onNodeWithText("Chênh lệch thu - chi trong kỳ: +1.000.000đ").assertIsDisplayed()
        compose.onNodeWithText("60%").assertIsDisplayed()
        compose.onNodeWithText("40%").assertIsDisplayed()
        compose.onNodeWithText("Chi: 600.000đ").assertIsDisplayed()

        compose.onNode(hasText("Quý") and hasClickAction()).performClick()
        compose.onNodeWithText("Theo tháng trong quý").assertIsDisplayed()
        compose.onNode(hasText("Năm") and hasClickAction()).performClick()
        compose.onNodeWithText("Theo tháng trong năm").assertIsDisplayed()
        compose.onNodeWithContentDescription("Kỳ trước").performClick()
        compose.onNodeWithText("Chưa có chi tiêu trong kỳ này").assertIsDisplayed()
        compose.onNodeWithContentDescription("Kỳ sau").performClick()
        compose.onNode(hasText("Tháng") and hasClickAction()).performClick()

        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Lịch chi tiêu"))
        compose.onNode(hasText("Lịch chi tiêu") and hasClickAction()).performClick()
        assertEquals(1, calendarClicked)
    }

    @Test
    fun scenario12_13_14_darkModeSmallScreenAndLargeTextOnHomeAnalyticsAndCalendar() = withIsolatedPrefs { _, txStore, finStore ->
        val today = LocalDate.now()
        runBlocking {
            assertTrue(txStore.save(sampleTx(1L, "Chi tiêu lớn", 1_500_000L, "Ăn uống", TransactionTypeUi.EXPENSE, today)) is TransactionSaveResult.Inserted)
            assertTrue(finStore.saveBudget(YearMonth.from(today).toString(), null, 2_000_000L, "") == null)
        }

        var screenIndex by mutableIntStateOf(0)
        compose.setContent {
            MoneyLensTheme(darkTheme = true) {
                CompositionLocalProvider(
                    LocalTransactionStore provides txStore,
                    LocalFinanceStore provides finStore,
                    LocalDensity provides Density(density = 2.5f, fontScale = 1.5f)
                ) {
                    when (screenIndex) {
                        0 -> Box(Modifier.width(360.dp)) { ManHinhTrangChu() }
                        1 -> Scaffold { padding ->
                            Box(Modifier.padding(padding).width(360.dp)) { ManHinhThongKe() }
                        }
                        else -> Box(Modifier.width(360.dp)) {
                            SpendingCalendarScreen(onBack = {}, onTransactionClick = {})
                        }
                    }
                }
            }
        }

        // Home: Dark + 360dp + 1.5x fontScale
        compose.onNodeWithText("75% ngân sách").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Thêm nhanh"))
        compose.onNodeWithText("Ăn uống").assertIsDisplayed()

        // Analytics: Dark + 360dp + 1.5x fontScale
        compose.runOnIdle { screenIndex = 1 }
        compose.onNodeWithText("Phân bổ chi tiêu").assertIsDisplayed()
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Xu hướng chi tiêu"))
        compose.onNodeWithText("Xu hướng chi tiêu").assertIsDisplayed()

        // SpendingCalendar: Dark + 360dp + 1.5x fontScale
        compose.runOnIdle { screenIndex = 2 }
        compose.onNodeWithText("Lịch chi tiêu").assertIsDisplayed()
        compose.onNodeWithContentDescription("Quay lại").assertIsDisplayed()
        compose.onNodeWithText("1.500.000đ").assertIsDisplayed()
    }
}
