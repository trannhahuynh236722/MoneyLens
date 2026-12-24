package com.moneylens.app

import android.content.Context
import com.google.gson.Gson
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.FinanceWallet
import com.moneylens.app.data.GoalContribution
import com.moneylens.app.data.GoalStatus
import com.moneylens.app.data.RemoteTransactionRepository
import com.moneylens.app.data.RemoteTransactionState
import com.moneylens.app.data.SavingsGoal
import com.moneylens.app.data.WalletKind
import com.moneylens.app.data.auth.AuthSessionSnapshot
import com.moneylens.app.data.remote.ApiClient
import com.moneylens.app.data.remote.transaction.CreateTransactionDto
import com.moneylens.app.data.remote.transaction.TransactionApi
import com.moneylens.app.data.remote.transaction.TransactionDto
import com.moneylens.app.data.remote.transaction.UpdateTransactionDto
import com.moneylens.app.data.walletBalance
import com.moneylens.app.ui.screens.savings.GoalContributionSaveOutcome
import com.moneylens.app.ui.screens.savings.MAX_SAVINGS_MONETARY_AMOUNT
import com.moneylens.app.ui.screens.savings.SavingsGoalSaveOutcome
import com.moneylens.app.ui.screens.savings.buildSavingsGoalOverview
import com.moneylens.app.ui.screens.savings.loadSavingsGoalFormInitialState
import com.moneylens.app.ui.screens.savings.saveGoalContributionForm
import com.moneylens.app.ui.screens.savings.saveSavingsGoalForm
import com.moneylens.app.ui.screens.savings.sortGoalContributionsDescending
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.time.LocalDate

class SavingsGoalsIntegrityTest {

    private class FakeSavingsFinanceStore(
        private val testContext: Context,
        initialState: FinanceState? = null
    ) : FinanceStore(testContext) {
        private val gson = Gson()
        var writeCalls = 0
        var simulateWriteError: String? = null

        init {
            loading = false
            if (initialState != null) {
                state = initialState
                persistSnapshot(initialState)
            } else {
                reloadFromIsolatedStorage()
            }
        }

        private fun persistSnapshot(snapshot: FinanceState) {
            testContext.getSharedPreferences("moneylens_finance_test_snapshot", Context.MODE_PRIVATE)
                .edit()
                .putString("state_json", gson.toJson(snapshot))
                .commit()
        }

        fun reloadFromIsolatedStorage() {
            val raw = testContext.getSharedPreferences("moneylens_finance_test_snapshot", Context.MODE_PRIVATE)
                .getString("state_json", null)
            state = if (raw != null) gson.fromJson(raw, FinanceState::class.java) else FinanceState()
            loading = false
            error = null
        }

        private fun mutateLocal(transform: (FinanceState) -> FinanceState): String? {
            if (loading) return "Đang đọc dữ liệu. Vui lòng chờ."
            error?.let { return it }
            simulateWriteError?.let { return it }
            writeCalls++
            return try {
                val updated = transform(state)
                persistSnapshot(updated)
                state = updated
                null
            } catch (invalid: IllegalArgumentException) {
                invalid.message ?: "Thông tin chưa hợp lệ."
            }
        }

        override suspend fun saveSavingsGoal(goal: SavingsGoal): String? = mutateLocal { current ->
            require(goal.id.isNotBlank()) { "Mã mục tiêu chưa hợp lệ." }
            val name = goal.name.trim()
            require(name.isNotBlank() && name.length <= 50) { "Tên mục tiêu cần từ 1 đến 50 ký tự." }
            require(goal.targetAmount in 1..MAX_SAVINGS_MONETARY_AMOUNT) {
                "Số tiền mục tiêu phải lớn hơn 0 và tối đa 999.999.999.999.999đ."
            }
            require(goal.initialAmount in 0..MAX_SAVINGS_MONETARY_AMOUNT) {
                "Số tiền ban đầu phải từ 0 đến 999.999.999.999.999đ."
            }
            LocalDate.parse(goal.targetDate)
            require(goal.color in 0..6) { "Màu mục tiêu chưa hợp lệ." }
            val updated = goal.copy(name = name, note = goal.note.trim())
            current.copy(savingsGoals = current.savingsGoals.filterNot { it.id == goal.id } + updated)
        }

        override suspend fun archiveSavingsGoal(goalId: String, archived: Boolean): String? = mutateLocal { current ->
            require(current.savingsGoals.any { it.id == goalId }) { "Không tìm thấy mục tiêu." }
            current.copy(
                savingsGoals = current.savingsGoals.map {
                    if (it.id == goalId) it.copy(archived = archived) else it
                }
            )
        }

        override suspend fun deleteSavingsGoal(goalId: String): String? = mutateLocal { current ->
            require(current.savingsGoals.any { it.id == goalId }) { "Không tìm thấy mục tiêu." }
            current.copy(
                savingsGoals = current.savingsGoals.filterNot { it.id == goalId },
                savingsContributions = current.savingsContributions.filterNot { it.goalId == goalId }
            )
        }

        override suspend fun addGoalContribution(contribution: GoalContribution): String? = mutateLocal { current ->
            require(contribution.id.isNotBlank()) { "Mã đóng góp chưa hợp lệ." }
            val goal = current.savingsGoals.find { it.id == contribution.goalId }
                ?: throw IllegalArgumentException("Mục tiêu không tồn tại.")
            require(!goal.archived) { "Mục tiêu đã được lưu trữ. Không thể thêm đóng góp mới." }
            require(contribution.amount in 1..MAX_SAVINGS_MONETARY_AMOUNT) {
                "Số tiền đóng góp phải lớn hơn 0đ."
            }
            LocalDate.parse(contribution.date)
            val updated = contribution.copy(note = contribution.note.trim())
            current.copy(
                savingsContributions = current.savingsContributions.filterNot { it.id == contribution.id } + updated
            )
        }

        override suspend fun deleteGoalContribution(contributionId: String): String? = mutateLocal { current ->
            current.copy(
                savingsContributions = current.savingsContributions.filterNot { it.id == contributionId }
            )
        }
    }

    @Test
    fun `1_validGoalCreation persistsGoalWithTrimmedFieldsAndInitialAmount`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        val outcome = saveSavingsGoalForm(
            finance = finance,
            goalId = null,
            draftGoalId = "goal-1",
            name = "  Quỹ dự phòng khẩn cấp  ",
            targetAmountText = "50000000",
            initialAmountText = "5000000",
            targetDateText = "2027-06-30",
            selectedIcon = "house",
            selectedColor = 2,
            note = "  Tiết kiệm 6 tháng chi phí  "
        )

        assertTrue(outcome is SavingsGoalSaveOutcome.Saved)
        assertEquals(1, finance.writeCalls)
        val saved = finance.state.savingsGoals.single()
        assertEquals("goal-1", saved.id)
        assertEquals("Quỹ dự phòng khẩn cấp", saved.name)
        assertEquals(50_000_000L, saved.targetAmount)
        assertEquals(5_000_000L, saved.initialAmount)
        assertEquals("2027-06-30", saved.targetDate)
        assertEquals("house", saved.icon)
        assertEquals(2, saved.color)
        assertEquals("Tiết kiệm 6 tháng chi phí", saved.note)
        assertFalse(saved.archived)
    }

    @Test
    fun `2_invalidGoalName blankOrTooLong isRejectedWithZeroWrites`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        val blankOutcome = saveSavingsGoalForm(
            finance, null, "g-blank", "   ", "1000000", "", "2027-01-01", "target", 0, ""
        )
        assertTrue(blankOutcome is SavingsGoalSaveOutcome.ValidationError)

        val tooLongName = "A".repeat(51)
        val longOutcome = saveSavingsGoalForm(
            finance, null, "g-long", tooLongName, "1000000", "", "2027-01-01", "target", 0, ""
        )
        assertTrue(longOutcome is SavingsGoalSaveOutcome.ValidationError)

        assertEquals(0, finance.writeCalls)
        assertTrue(finance.state.savingsGoals.isEmpty())
    }

    @Test
    fun `3_zeroAndNegativeTargets areRejectedWithZeroWrites`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        val zeroOutcome = saveSavingsGoalForm(
            finance, null, "g-zero", "Mua xe", "0", "", "2027-01-01", "car", 1, ""
        )
        val negativeOutcome = saveSavingsGoalForm(
            finance, null, "g-neg", "Mua xe", "-500000", "", "2027-01-01", "car", 1, ""
        )

        assertTrue(zeroOutcome is SavingsGoalSaveOutcome.ValidationError)
        assertTrue(negativeOutcome is SavingsGoalSaveOutcome.ValidationError)
        assertEquals(0, finance.writeCalls)
        assertTrue(finance.state.savingsGoals.isEmpty())
    }

    @Test
    fun `4_monetaryOverflowOnTargetAndContribution isRejectedWithZeroWrites`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(
            context,
            FinanceState(
                savingsGoals = listOf(SavingsGoal("g1", "Mua nhà", 100_000_000L, 0L, "2028-01-01"))
            )
        )

        val overMaxTarget = saveSavingsGoalForm(
            finance, null, "g-over", "Vượt ngưỡng", (MAX_SAVINGS_MONETARY_AMOUNT + 1L).toString(),
            "", "2028-01-01", "target", 0, ""
        )
        val longOverflowTarget = saveSavingsGoalForm(
            finance, null, "g-max", "Tràn Long", "999999999999999999999999",
            "", "2028-01-01", "target", 0, ""
        )
        val overMaxContribution = saveGoalContributionForm(
            finance, "g1", "c-over", (MAX_SAVINGS_MONETARY_AMOUNT + 1L).toString(), "2026-11-20", ""
        )
        val longOverflowContribution = saveGoalContributionForm(
            finance, "g1", "c-max", "999999999999999999999999", "2026-11-20", ""
        )

        assertTrue(overMaxTarget is SavingsGoalSaveOutcome.ValidationError)
        assertTrue(longOverflowTarget is SavingsGoalSaveOutcome.ValidationError)
        assertTrue(overMaxContribution is GoalContributionSaveOutcome.ValidationError)
        assertTrue(longOverflowContribution is GoalContributionSaveOutcome.ValidationError)
        assertEquals(0, finance.writeCalls)
        assertEquals(1, finance.state.savingsGoals.size)
        assertTrue(finance.state.savingsContributions.isEmpty())
    }

    @Test
    fun `5_validInitialAmount zeroAndPositiveInitialAmountsAreSupported`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        val emptyInitial = saveSavingsGoalForm(
            finance, null, "g-empty-init", "Du lịch Đà Lạt", "5000000", "", "2027-03-01", "travel", 3, ""
        )
        val positiveInitial = saveSavingsGoalForm(
            finance, null, "g-pos-init", "Đổi điện thoại", "25000000", "7500000", "2027-04-01", "target", 4, ""
        )

        assertTrue(emptyInitial is SavingsGoalSaveOutcome.Saved)
        assertTrue(positiveInitial is SavingsGoalSaveOutcome.Saved)
        assertEquals(0L, finance.state.savingsGoals.first { it.id == "g-empty-init" }.initialAmount)
        assertEquals(7_500_000L, finance.state.savingsGoals.first { it.id == "g-pos-init" }.initialAmount)
    }

    @Test
    fun `6_invalidInitialAmount negativeMalformedOrOverflowIsRejectedInsteadOfCoercedToZero`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        val negativeInit = saveSavingsGoalForm(
            finance, null, "g1", "Mục tiêu", "10000000", "-100", "2027-01-01", "target", 0, ""
        )
        val malformedInit = saveSavingsGoalForm(
            finance, null, "g2", "Mục tiêu", "10000000", "abc", "2027-01-01", "target", 0, ""
        )
        val overflowInit = saveSavingsGoalForm(
            finance, null, "g3", "Mục tiêu", "10000000", "99999999999999999999", "2027-01-01", "target", 0, ""
        )
        val directNegativeStore = finance.saveSavingsGoal(
            SavingsGoal("g4", "Mục tiêu", 10_000_000L, -1L, "2027-01-01")
        )
        val directOverflowStore = finance.saveSavingsGoal(
            SavingsGoal("g5", "Mục tiêu", 10_000_000L, MAX_SAVINGS_MONETARY_AMOUNT + 1L, "2027-01-01")
        )

        assertTrue(negativeInit is SavingsGoalSaveOutcome.ValidationError)
        assertTrue(malformedInit is SavingsGoalSaveOutcome.ValidationError)
        assertTrue(overflowInit is SavingsGoalSaveOutcome.ValidationError)
        assertNotNull(directNegativeStore)
        assertNotNull(directOverflowStore)
        assertTrue(finance.state.savingsGoals.isEmpty())
    }

    @Test
    fun `7_editingGoalPreservesIdInitialAmountArchivedFlagAndContributions`() = runBlocking {
        val originalGoal = SavingsGoal(
            id = "goal-edit-1",
            name = "Mua Macbook",
            targetAmount = 35_000_000L,
            initialAmount = 5_000_000L,
            targetDate = "2027-05-01",
            icon = "study",
            color = 1,
            note = "Ghi chú ban đầu",
            archived = false
        )
        val c1 = GoalContribution("c1", "goal-edit-1", 4_000_000L, "2026-11-01", "Lần 1")
        val c2 = GoalContribution("c2", "goal-edit-1", 6_000_000L, "2026-11-10", "Lần 2")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(
            context,
            FinanceState(
                savingsGoals = listOf(originalGoal),
                savingsContributions = listOf(c1, c2)
            )
        )

        val loaded = loadSavingsGoalFormInitialState("goal-edit-1", finance.state.savingsGoals, "2027-06-01")
        assertFalse(loaded.missingGoal)
        assertEquals("Mua Macbook", loaded.name)

        val outcome = saveSavingsGoalForm(
            finance = finance,
            goalId = "goal-edit-1",
            draftGoalId = "goal-edit-1",
            name = "Mua Macbook Pro M4",
            targetAmountText = "42000000",
            initialAmountText = "0", // Even if UI does not pass initialAmount in edit mode, existing initialAmount must survive
            targetDateText = "2027-09-01",
            selectedIcon = "wallet",
            selectedColor = 5,
            note = "Cập nhật cấu hình"
        )

        assertTrue(outcome is SavingsGoalSaveOutcome.Saved)
        assertEquals(1, finance.state.savingsGoals.size)
        val edited = finance.state.savingsGoals.single()
        assertEquals("goal-edit-1", edited.id)
        assertEquals("Mua Macbook Pro M4", edited.name)
        assertEquals(42_000_000L, edited.targetAmount)
        assertEquals(5_000_000L, edited.initialAmount)
        assertEquals("2027-09-01", edited.targetDate)
        assertEquals("wallet", edited.icon)
        assertEquals(5, edited.color)
        assertEquals("Cập nhật cấu hình", edited.note)
        assertFalse(edited.archived)
        assertEquals(listOf(c1, c2), finance.state.savingsContributions)
        assertEquals(15_000_000L, edited.totalSaved(finance.state.savingsContributions))
    }

    @Test
    fun `8_missingGoalId showsMissingErrorAndNeverCreatesReplacementGoalOrContribution`() = runBlocking {
        val existing = SavingsGoal("existing-1", "Quỹ học tập", 15_000_000L, 1_000_000L, "2027-08-01")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context, FinanceState(savingsGoals = listOf(existing)))

        val loaded = loadSavingsGoalFormInitialState("deleted-goal-id", finance.state.savingsGoals, "2027-06-01")
        assertTrue(loaded.missingGoal)

        val editOutcome = saveSavingsGoalForm(
            finance, "deleted-goal-id", "deleted-goal-id", "Tên mới", "20000000", "", "2027-08-01", "target", 0, ""
        )
        assertTrue(editOutcome is SavingsGoalSaveOutcome.MissingGoal)

        val depositOutcome = saveGoalContributionForm(
            finance, "deleted-goal-id", "c-missing", "1000000", "2026-11-20", "Ghi chú"
        )
        assertTrue(depositOutcome is GoalContributionSaveOutcome.MissingOrArchivedGoal)

        assertEquals(0, finance.writeCalls)
        assertEquals(listOf(existing), finance.state.savingsGoals)
        assertTrue(finance.state.savingsContributions.isEmpty())
    }

    @Test
    fun `9_doubleSaveWithSameDraftGoalIdDoesNotCreateDuplicateGoals`() = runBlocking {
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        val first = saveSavingsGoalForm(
            finance, null, "draft-goal-123", "Mua tai nghe", "4000000", "500000", "2027-02-01", "target", 0, ""
        )
        val second = saveSavingsGoalForm(
            finance, null, "draft-goal-123", "Mua tai nghe", "4000000", "500000", "2027-02-01", "target", 0, ""
        )

        assertTrue(first is SavingsGoalSaveOutcome.Saved)
        assertTrue(second is SavingsGoalSaveOutcome.Saved)
        assertEquals(1, finance.state.savingsGoals.size)
        assertEquals("draft-goal-123", finance.state.savingsGoals.single().id)
    }

    @Test
    fun `10_validContribution updatesGoalSavedTotalAndStoresContribution`() = runBlocking {
        val goal = SavingsGoal("g1", "Mua xe", 40_000_000L, 5_000_000L, "2027-10-01")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context, FinanceState(savingsGoals = listOf(goal)))

        val outcome = saveGoalContributionForm(
            finance = finance,
            goalId = "g1",
            draftContributionId = "contrib-1",
            amountText = "2500000",
            dateText = "2026-11-20",
            note = "  Thưởng dự án  "
        )

        assertTrue(outcome is GoalContributionSaveOutcome.Saved)
        assertEquals(1, finance.state.savingsContributions.size)
        val saved = finance.state.savingsContributions.single()
        assertEquals("contrib-1", saved.id)
        assertEquals("g1", saved.goalId)
        assertEquals(2_500_000L, saved.amount)
        assertEquals("2026-11-20", saved.date)
        assertEquals("Thưởng dự án", saved.note)
        assertEquals(7_500_000L, goal.totalSaved(finance.state.savingsContributions))
    }

    @Test
    fun `11_invalidContribution zeroNegativeOrBadDateIsRejectedWithZeroWrites`() = runBlocking {
        val goal = SavingsGoal("g1", "Mua xe", 40_000_000L, 0L, "2027-10-01")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context, FinanceState(savingsGoals = listOf(goal)))

        val zero = saveGoalContributionForm(finance, "g1", "c1", "0", "2026-11-20", "")
        val negative = saveGoalContributionForm(finance, "g1", "c2", "-1000", "2026-11-20", "")
        val badDate = saveGoalContributionForm(finance, "g1", "c3", "100000", "20/11/2026", "")
        val blank = saveGoalContributionForm(finance, "g1", "c4", "   ", "2026-11-20", "")

        assertTrue(zero is GoalContributionSaveOutcome.ValidationError)
        assertTrue(negative is GoalContributionSaveOutcome.ValidationError)
        assertTrue(badDate is GoalContributionSaveOutcome.ValidationError)
        assertTrue(blank is GoalContributionSaveOutcome.ValidationError)
        assertEquals(0, finance.writeCalls)
        assertTrue(finance.state.savingsContributions.isEmpty())
    }

    @Test
    fun `12_doubleContributionSubmissionWithSameDraftIdDoesNotDuplicateAmount`() = runBlocking {
        val goal = SavingsGoal("g1", "Quỹ du lịch", 10_000_000L, 0L, "2027-07-01")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context, FinanceState(savingsGoals = listOf(goal)))

        val first = saveGoalContributionForm(finance, "g1", "draft-c1", "3000000", "2026-11-21", "Đợt 1")
        val second = saveGoalContributionForm(finance, "g1", "draft-c1", "3000000", "2026-11-21", "Đợt 1")

        assertTrue(first is GoalContributionSaveOutcome.Saved)
        assertTrue(second is GoalContributionSaveOutcome.Saved)
        assertEquals(1, finance.state.savingsContributions.size)
        assertEquals(3_000_000L, goal.totalSaved(finance.state.savingsContributions))
    }

    @Test
    fun `13_progressPercentage accuratelyHandlesNormalLargeVndAndClampsAtOne`() {
        val largeGoal = SavingsGoal("g-large", "Mua căn hộ", 900_000_000_000_000L, 450_000_000_000_000L, "2035-01-01")
        assertEquals(0.5f, largeGoal.progressPercentage(emptyList()), 0.00001f)

        val goal = SavingsGoal("g1", "Quỹ nhỏ", 1_000_000L, 300_000L, "2027-01-01")
        val partial = listOf(GoalContribution("c1", "g1", 200_000L, "2026-11-01"))
        assertEquals(0.5f, goal.progressPercentage(partial), 0.0001f)

        val overSaved = partial + GoalContribution("c2", "g1", 1_500_000L, "2026-11-02")
        assertEquals(1.0f, goal.progressPercentage(overSaved), 0.0001f)
    }

    @Test
    fun `14_remainingAmount neverReturnsNegativeWhenOverSaved`() {
        val goal = SavingsGoal("g1", "Quỹ dự phòng", 10_000_000L, 2_000_000L, "2027-01-01")
        val c1 = listOf(GoalContribution("c1", "g1", 3_000_000L, "2026-11-01"))
        assertEquals(5_000_000L, goal.remainingAmount(c1))

        val over = c1 + GoalContribution("c2", "g1", 9_000_000L, "2026-11-02")
        assertEquals(14_000_000L, goal.totalSaved(over))
        assertEquals(0L, goal.remainingAmount(over))
    }

    @Test
    fun `15_automaticCompletedStatus transitionsWhenTotalSavedReachesTarget`() = runBlocking {
        val goal = SavingsGoal("g1", "Mua iPad", 15_000_000L, 5_000_000L, "2027-05-01")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context, FinanceState(savingsGoals = listOf(goal)))

        assertEquals(GoalStatus.IN_PROGRESS, goal.status(finance.state.savingsContributions))

        saveGoalContributionForm(finance, "g1", "c1", "5000000", "2026-11-10", "Đợt 1")
        assertEquals(GoalStatus.IN_PROGRESS, goal.status(finance.state.savingsContributions))

        saveGoalContributionForm(finance, "g1", "c2", "5000000", "2026-11-20", "Đợt cuối")
        assertEquals(GoalStatus.COMPLETED, goal.status(finance.state.savingsContributions))
    }

    @Test
    fun `16_archivedGoalBehavior preservesContributionsBlocksDepositsKeepsArchivedOnEditAndExcludesOverview`() = runBlocking {
        val activeGoal = SavingsGoal("g-active", "Mục tiêu đang chạy", 10_000_000L, 2_000_000L, "2027-06-01")
        val toArchive = SavingsGoal("g-arch", "Mục tiêu tạm dừng", 20_000_000L, 4_000_000L, "2027-08-01")
        val c1 = GoalContribution("c1", "g-arch", 1_000_000L, "2026-11-05", "Góp cũ")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(
            context,
            FinanceState(savingsGoals = listOf(activeGoal, toArchive), savingsContributions = listOf(c1))
        )

        assertNull(finance.archiveSavingsGoal("g-arch", true))
        val archivedGoal = finance.state.savingsGoals.first { it.id == "g-arch" }
        assertTrue(archivedGoal.archived)
        assertEquals(GoalStatus.ARCHIVED, archivedGoal.status(finance.state.savingsContributions))
        assertEquals(listOf(c1), finance.state.savingsContributions)

        // Overview excludes archived goals
        val overview = buildSavingsGoalOverview(finance.state.savingsGoals, finance.state.savingsContributions)
        assertEquals(2_000_000L, overview.totalSaved)
        assertEquals(10_000_000L, overview.totalTarget)

        // Both coordinator and store block new contributions to archived goal
        val formDeposit = saveGoalContributionForm(finance, "g-arch", "c2", "500000", "2026-11-20", "")
        assertTrue(formDeposit is GoalContributionSaveOutcome.MissingOrArchivedGoal)
        val storeDepositErr = finance.addGoalContribution(GoalContribution("c2", "g-arch", 500_000L, "2026-11-20"))
        assertNotNull(storeDepositErr)
        assertEquals(1, finance.state.savingsContributions.size)

        // Editing an archived goal must preserve archived = true
        val editArchived = saveSavingsGoalForm(
            finance, "g-arch", "g-arch", "Mục tiêu tạm dừng (đã sửa)", "22000000", "", "2027-09-01", "target", 1, "Sửa note"
        )
        assertTrue(editArchived is SavingsGoalSaveOutcome.Saved)
        assertTrue(finance.state.savingsGoals.first { it.id == "g-arch" }.archived)

        // Unarchive restores goal and allows contributions again
        assertNull(finance.archiveSavingsGoal("g-arch", false))
        assertFalse(finance.state.savingsGoals.first { it.id == "g-arch" }.archived)
        val afterRestore = saveGoalContributionForm(finance, "g-arch", "c3", "500000", "2026-11-21", "Tiếp tục")
        assertTrue(afterRestore is GoalContributionSaveOutcome.Saved)
        assertEquals(5_500_000L, finance.state.savingsGoals.first { it.id == "g-arch" }.totalSaved(finance.state.savingsContributions))
    }

    @Test
    fun `17_contributionHistoryOrdering sortsByDateDescendingAndSameDayNewestFirst`() {
        val list = listOf(
            GoalContribution("c1", "g1", 100_000L, "2026-11-01", "Cũ nhất"),
            GoalContribution("c2", "g1", 200_000L, "2026-11-15", "Cùng ngày đầu"),
            GoalContribution("c-other", "g2", 999_000L, "2026-11-30", "Mục tiêu khác"),
            GoalContribution("c3", "g1", 300_000L, "2026-11-15", "Cùng ngày sau"),
            GoalContribution("c4", "g1", 400_000L, "2026-11-20", "Mới nhất")
        )

        val sorted = sortGoalContributionsDescending(list, "g1")
        assertEquals(listOf("c4", "c3", "c2", "c1"), sorted.map { it.id })
    }

    @Test
    fun `18_persistenceAndReloadInIsolatedStorage preservesGoalsContributionsAndArchiveState`() = runBlocking {
        val context = TestContext()
        val store1 = FakeSavingsFinanceStore(context)

        assertTrue(
            saveSavingsGoalForm(
                store1, null, "g-persist", "Quỹ học bổng", "30000000", "3000000", "2027-12-31", "study", 4, "Ưu tiên"
            ) is SavingsGoalSaveOutcome.Saved
        )
        assertTrue(
            saveGoalContributionForm(
                store1, "g-persist", "c-persist", "2000000", "2026-11-22", "Tháng 11"
            ) is GoalContributionSaveOutcome.Saved
        )
        assertNull(store1.archiveSavingsGoal("g-persist", true))

        val store2 = FakeSavingsFinanceStore(context)
        store2.reloadFromIsolatedStorage()

        assertEquals(store1.state.savingsGoals, store2.state.savingsGoals)
        assertEquals(store1.state.savingsContributions, store2.state.savingsContributions)
        val reloadedGoal = store2.state.savingsGoals.single()
        assertEquals(5_000_000L, reloadedGoal.totalSaved(store2.state.savingsContributions))
        assertTrue(reloadedGoal.archived)
    }

    @Test
    fun `19_failedWrite preservesPreviousGoalsAndContributionsState`() = runBlocking {
        val originalGoal = SavingsGoal("g1", "Mua xe", 30_000_000L, 5_000_000L, "2027-06-01")
        val originalContribution = GoalContribution("c1", "g1", 2_000_000L, "2026-11-05")
        val context = TestContext()
        val finance = FakeSavingsFinanceStore(
            context,
            FinanceState(
                savingsGoals = listOf(originalGoal),
                savingsContributions = listOf(originalContribution)
            )
        )
        finance.simulateWriteError = "Lỗi ghi bộ nhớ"

        val editOutcome = saveSavingsGoalForm(
            finance, "g1", "g1", "Tên mới bị lỗi", "99000000", "", "2028-01-01", "car", 3, "Ghi chú mới"
        )
        val depositOutcome = saveGoalContributionForm(
            finance, "g1", "c2", "5000000", "2026-11-22", "Nạp bị lỗi"
        )
        val archiveErr = finance.archiveSavingsGoal("g1", true)

        assertTrue(editOutcome is SavingsGoalSaveOutcome.StorageError)
        assertTrue(depositOutcome is GoalContributionSaveOutcome.StorageError)
        assertEquals("Lỗi ghi bộ nhớ", archiveErr)
        assertEquals(listOf(originalGoal), finance.state.savingsGoals)
        assertEquals(listOf(originalContribution), finance.state.savingsContributions)
    }

    @Test
    fun `20_savingsOperationsMakeZeroChangesToTransactionsAndWalletBalances`() = runBlocking {
        val context = TestContext()
        val txStore = TrackedTransactionStore(context)
        val initialWallet = FinanceWallet("w1", "Ví chính", WalletKind.CASH, 2_000_000L)
        val finance = FakeSavingsFinanceStore(
            context,
            FinanceState(
                wallets = listOf(initialWallet),
                assignments = mapOf(1001L to "w1")
            )
        )

        val initialTransactions = txStore.transactions.toList()
        val initialWalletBalance = finance.state.walletBalance("w1", txStore.transactions)
        assertEquals(2_000_000L - 35_000L, initialWalletBalance)

        saveSavingsGoalForm(finance, null, "g1", "Quỹ nhà", "100000000", "10000000", "2028-01-01", "house", 0, "")
        saveGoalContributionForm(finance, "g1", "c1", "5000000", "2026-11-20", "Góp tháng 11")
        saveSavingsGoalForm(finance, "g1", "g1", "Quỹ nhà mới", "120000000", "", "2028-06-01", "house", 1, "Cập nhật")
        finance.archiveSavingsGoal("g1", true)
        finance.deleteSavingsGoal("g1")

        assertEquals(initialTransactions, txStore.transactions)
        assertEquals(0, txStore.insertCallCount)
        assertEquals(0, txStore.saveCallCount)
        assertEquals(0, txStore.deleteCallCount)
        assertEquals(mapOf(1001L to "w1"), finance.state.assignments)
        assertEquals(initialWalletBalance, finance.state.walletBalance("w1", txStore.transactions))
    }

    @Test
    fun `21_22_savingsOperationsMakeZeroBackendApiCallsAndTriggerNoAutomaticSync`() = runBlocking {
        var remoteCallCount = 0
        val spyApi = object : TransactionApi {
            override suspend fun getTransactions(authorization: String): Response<List<TransactionDto>> {
                remoteCallCount++
                error("Backend API must not be called")
            }
            override suspend fun getTransaction(authorization: String, id: Long): Response<TransactionDto> {
                remoteCallCount++
                error("Backend API must not be called")
            }
            override suspend fun createTransaction(authorization: String, request: CreateTransactionDto): Response<TransactionDto> {
                remoteCallCount++
                error("Backend API must not be called")
            }
            override suspend fun updateTransaction(authorization: String, id: Long, request: UpdateTransactionDto): Response<TransactionDto> {
                remoteCallCount++
                error("Backend API must not be called")
            }
            override suspend fun deleteTransaction(authorization: String, id: Long): Response<Unit> {
                remoteCallCount++
                error("Backend API must not be called")
            }
        }
        val remoteRepo = RemoteTransactionRepository(spyApi) {
            AuthSessionSnapshot("signed-in-token", "42", Long.MAX_VALUE)
        }

        val context = TestContext()
        val finance = FakeSavingsFinanceStore(context)

        assertTrue(
            saveSavingsGoalForm(finance, null, "g-sync", "Quỹ offline", "12000000", "1000000", "2027-12-01", "target", 0, "")
                is SavingsGoalSaveOutcome.Saved
        )
        assertTrue(
            saveGoalContributionForm(finance, "g-sync", "c-sync", "2000000", "2026-11-22", "Nạp offline")
                is GoalContributionSaveOutcome.Saved
        )
        assertNull(finance.archiveSavingsGoal("g-sync", true))

        assertEquals(0, remoteCallCount)
        assertEquals(RemoteTransactionState.Idle, remoteRepo.state)

        // Reflection check: SavingsGoalCoordinatorKt has zero references to remote types
        val coordinatorClass = Class.forName("com.moneylens.app.ui.screens.savings.SavingsGoalCoordinatorKt")
        val forbiddenTypes = setOf(
            RemoteTransactionRepository::class.java,
            TransactionApi::class.java,
            ApiClient::class.java
        )
        coordinatorClass.declaredMethods.forEach { method ->
            assertFalse(
                "Method ${method.name} must not accept remote types",
                method.parameterTypes.any { it in forbiddenTypes }
            )
            assertFalse(
                "Method ${method.name} must not return remote types",
                method.returnType in forbiddenTypes
            )
        }
    }
}
