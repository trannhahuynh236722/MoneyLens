package com.moneylens.app

import android.content.ContextWrapper
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.GoalContribution
import com.moneylens.app.data.GoalStatus
import com.moneylens.app.data.LocalFinanceStore
import com.moneylens.app.data.SavingsGoal
import com.moneylens.app.ui.screens.savings.SavingsGoalDepositScreen
import com.moneylens.app.ui.screens.savings.SavingsGoalFormScreen
import com.moneylens.app.ui.screens.savings.SavingsGoalsScreen
import com.moneylens.app.ui.theme.MoneyLensTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/** QA-only Android instrumentation integrity tests using an isolated SharedPreferences namespace. */
@RunWith(AndroidJUnit4::class)
class SavingsGoalsUiIntegrityTest {
    @get:Rule val compose = createComposeRule()

    private val base get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "moneylens_qa_savings_${UUID.randomUUID()}"
    private val isolatedFilesDir by lazy {
        File(base.cacheDir, "qa_savings_files_$prefix").apply { mkdirs() }
    }
    private val isolated by lazy {
        object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("$prefix-$name", mode)

            override fun getFilesDir(): File = isolatedFilesDir
        }
    }

    private lateinit var finance: FinanceStore
    private var originalTransactionHash: String? = null
    private var originalFinanceHash: String? = null

    private fun digest(name: String): String? {
        val file = File(base.applicationInfo.dataDir, "shared_prefs/$name.xml")
        return if (!file.exists()) null else MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
    }

    @Before
    fun prepare() {
        originalTransactionHash = digest("transactions")
        originalFinanceHash = digest("moneylens_finance")
        finance = FinanceStore(isolated)
        runBlocking { finance.load() }
    }

    @After
    fun cleanup() {
        base.deleteSharedPreferences("$prefix-moneylens_finance")
        base.deleteSharedPreferences("$prefix-transactions")
        isolatedFilesDir.deleteRecursively()
        assertEquals(originalTransactionHash, digest("transactions"))
        assertEquals(originalFinanceHash, digest("moneylens_finance"))
    }

    @Test
    fun realFinanceStorePersistsArchiveRestoreAndBlocksDepositToArchivedGoal() = runBlocking {
        val goal = SavingsGoal("g1", "Mua xe", 50_000_000L, 5_000_000L, "2027-08-01", "car", 1, "Xe mới")
        assertNull(finance.saveSavingsGoal(goal))
        assertNull(finance.addGoalContribution(GoalContribution("c1", "g1", 3_000_000L, "2026-11-10", "Đợt 1")))
        assertNull(finance.archiveSavingsGoal("g1", true))

        // Deposit to archived goal must fail and keep contributions unchanged
        assertNotNull(finance.addGoalContribution(GoalContribution("c2", "g1", 1_000_000L, "2026-11-12", "Bị chặn")))
        assertEquals(1, finance.state.savingsContributions.size)

        // Reload via real org.json encoder/decoder
        val reloaded = FinanceStore(isolated)
        reloaded.load()
        assertNull(reloaded.error)
        val loadedGoal = reloaded.state.savingsGoals.single()
        assertTrue(loadedGoal.archived)
        assertEquals(GoalStatus.ARCHIVED, loadedGoal.status(reloaded.state.savingsContributions))
        assertEquals(8_000_000L, loadedGoal.totalSaved(reloaded.state.savingsContributions))

        // Restore unarchives cleanly
        assertNull(reloaded.archiveSavingsGoal("g1", false))
        assertFalse(reloaded.state.savingsGoals.single().archived)
    }

    @Test
    fun missingGoalIdFormShowsErrorDisablesSaveAndCreatesNoGoal() {
        val existing = SavingsGoal("g-real", "Quỹ dự phòng", 20_000_000L, 1_000_000L, "2027-12-31")
        runBlocking { assertNull(finance.saveSavingsGoal(existing)) }

        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(LocalFinanceStore provides finance) {
                    Scaffold { padding ->
                        Box(Modifier.padding(padding)) {
                            SavingsGoalFormScreen(
                                goalId = "missing-goal-id",
                                onBack = {},
                                onSaveSuccess = {}
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Không tìm thấy mục tiêu tiết kiệm cần chỉnh sửa.").assertIsDisplayed()
        compose.onNodeWithText("Lưu mục tiêu").performScrollTo().assertIsNotEnabled()
        assertEquals(1, finance.state.savingsGoals.size)
    }

    @Test
    fun archivedGoalDepositScreenShowsErrorAndDisablesSubmit() {
        val archivedGoal = SavingsGoal(
            id = "g-archived",
            name = "Quỹ đã khóa",
            targetAmount = 10_000_000L,
            initialAmount = 2_000_000L,
            targetDate = "2027-05-01",
            archived = true
        )
        runBlocking { assertNull(finance.saveSavingsGoal(archivedGoal)) }

        compose.setContent {
            MoneyLensTheme {
                CompositionLocalProvider(LocalFinanceStore provides finance) {
                    Scaffold { padding ->
                        Box(Modifier.padding(padding)) {
                            SavingsGoalDepositScreen(
                                goalId = "g-archived",
                                onBack = {},
                                onDepositSuccess = {}
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Mục tiêu đã được lưu trữ. Khôi phục mục tiêu trước khi thêm đóng góp.").assertIsDisplayed()
        compose.onNodeWithText("Xác nhận nạp tiền").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun navControllerPopBackStackRunsOnMainThreadForCreateEditDepositAndDoesNotNavigateOnFailure() {
        var currentRoute: String? = null
        val failingStore = object : FinanceStore(isolated) {
            var failSaves = false
            override suspend fun saveSavingsGoal(goal: SavingsGoal): String? {
                return if (failSaves) "Lỗi ghi mục tiêu giả lập." else super.saveSavingsGoal(goal)
            }

            override suspend fun addGoalContribution(contribution: GoalContribution): String? {
                return if (failSaves) "Lỗi ghi đóng góp giả lập." else super.addGoalContribution(contribution)
            }
        }
        runBlocking { failingStore.load() }

        compose.setContent {
            MoneyLensTheme {
                val navController = rememberNavController()
                androidx.compose.runtime.LaunchedEffect(navController) {
                    navController.addOnDestinationChangedListener { _, destination, _ ->
                        currentRoute = destination.route
                    }
                }
                CompositionLocalProvider(LocalFinanceStore provides failingStore) {
                    Scaffold { padding ->
                        Box(Modifier.padding(padding)) {
                            NavHost(navController = navController, startDestination = "savings_goals") {
                                composable("savings_goals") {
                                    SavingsGoalsScreen(
                                        onBack = { navController.popBackStack() },
                                        onCreateGoal = { navController.navigate("savings_goal_add") },
                                        onGoalClick = { id -> navController.navigate("savings_goal_edit/$id") },
                                        onDepositClick = { id -> navController.navigate("savings_goal_deposit/$id") }
                                    )
                                }
                                composable("savings_goal_add") {
                                    SavingsGoalFormScreen(
                                        onBack = { navController.popBackStack() },
                                        onSaveSuccess = { navController.popBackStack() }
                                    )
                                }
                                composable(
                                    route = "savings_goal_edit/{goalId}",
                                    arguments = listOf(navArgument("goalId") { type = NavType.StringType })
                                ) { entry ->
                                    SavingsGoalFormScreen(
                                        goalId = entry.arguments?.getString("goalId"),
                                        onBack = { navController.popBackStack() },
                                        onSaveSuccess = { navController.popBackStack() }
                                    )
                                }
                                composable(
                                    route = "savings_goal_deposit/{goalId}",
                                    arguments = listOf(navArgument("goalId") { type = NavType.StringType })
                                ) { entry ->
                                    SavingsGoalDepositScreen(
                                        goalId = entry.arguments?.getString("goalId") ?: "",
                                        onBack = { navController.popBackStack() },
                                        onDepositSuccess = { navController.popBackStack() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        // Navigate to create screen -> failed save must stay on form screen
        compose.onNodeWithText("Tạo mới").performClick()
        compose.waitUntil(5000) { currentRoute == "savings_goal_add" }
        compose.onNodeWithText("Tạo mục tiêu mới").assertIsDisplayed()
        compose.onNodeWithText("Tên mục tiêu (vd: Mua Macbook, Đổi xe...)").performTextInput("Quỹ khẩn cấp")
        compose.onNodeWithText("Số tiền mục tiêu (đ)").performTextInput("10000000")
        failingStore.failSaves = true
        compose.onNodeWithText("Lưu mục tiêu").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Lỗi ghi mục tiêu giả lập.").assertIsDisplayed()
        compose.onNodeWithText("Đã hiểu").performClick()
        assertEquals("savings_goal_add", currentRoute)

        // Successful create must pop back cleanly on main thread
        failingStore.failSaves = false
        compose.onNodeWithText("Lưu mục tiêu").performScrollTo().performClick()
        compose.waitUntil(5000) { currentRoute == "savings_goals" }
        compose.onNodeWithText("Quỹ khẩn cấp").assertIsDisplayed()

        // Edit goal must pop back cleanly on main thread
        compose.onNodeWithText("Quỹ khẩn cấp").performClick()
        compose.waitUntil(5000) { currentRoute == "savings_goal_edit/{goalId}" }
        compose.onNodeWithText("Sửa mục tiêu tiết kiệm").assertIsDisplayed()
        compose.onNodeWithText("Quỹ khẩn cấp").performTextReplacement("Quỹ khẩn cấp V2")
        compose.onNodeWithText("Lưu mục tiêu").performScrollTo().performClick()
        compose.waitUntil(5000) { currentRoute == "savings_goals" }
        compose.onNodeWithText("Quỹ khẩn cấp V2").assertIsDisplayed()

        // Failed deposit stays on deposit screen; successful deposit pops back on main thread
        compose.onNodeWithText("Thêm tiền tiết kiệm").performScrollTo().performClick()
        compose.waitUntil(5000) { currentRoute == "savings_goal_deposit/{goalId}" }
        compose.onNodeWithText("Nạp tiền tiết kiệm").assertIsDisplayed()
        compose.onNodeWithText("Số tiền đóng góp (đ)").performTextInput("2000000")
        failingStore.failSaves = true
        compose.onNodeWithText("Xác nhận nạp tiền").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Lỗi ghi đóng góp giả lập.").assertIsDisplayed()
        compose.onNodeWithText("Đã hiểu").performClick()
        assertEquals("savings_goal_deposit/{goalId}", currentRoute)

        failingStore.failSaves = false
        compose.onNodeWithText("Xác nhận nạp tiền").performScrollTo().performClick()
        compose.waitUntil(5000) { currentRoute == "savings_goals" }
        compose.onNodeWithText("Quỹ khẩn cấp V2").assertIsDisplayed()
    }
}
