package com.moneylens.app

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.moneylens.app.data.*
import com.moneylens.app.ui.screens.transaction.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FinanceStoreTest {
    private fun isolated(block: suspend (Context, Context, String) -> Unit) = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "moneylens_qa_finance_${UUID.randomUUID()}"
        val wrapper = object : ContextWrapper(base) {
            override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$prefix-$name", mode)
        }
        try { block(wrapper, base, prefix) }
        finally { base.deleteSharedPreferences("$prefix-moneylens_finance"); base.deleteSharedPreferences("$prefix-transactions") }
    }

    @Test fun metadataPersistsAndNeverRewritesLegacyTransactions() = isolated { context, _, _ ->
        val legacy = """[{"id":1,"title":"Legacy","category":"Ăn uống","amount":100,"type":"EXPENSE","date":"06/11/2026","time":"14:20","note":"original","icon":"restaurant"}]"""
        val txPreferences = context.getSharedPreferences("transactions", Context.MODE_PRIVATE)
        assertTrue(txPreferences.edit().putString("items", legacy).commit())
        val transactions = TransactionStore(context)
        transactions.load()
        val finance = FinanceStore(context)
        finance.load()
        assertTrue(finance.state.wallets.isEmpty())
        assertNull(finance.saveWallet(FinanceWallet("a", "Tiền mặt", WalletKind.CASH, 1000), true))
        assertNull(finance.saveWallet(FinanceWallet("b", "Ngân hàng", WalletKind.BANK, 500), false))
        assertEquals(1000L, finance.state.walletBalance("a", transactions.transactions))
        assertNull(finance.assignTransaction(1, "a"))
        assertEquals(900L, finance.state.walletBalance("a", transactions.transactions))
        assertNull(finance.transfer("a", "b", 200, transactions.transactions))
        assertEquals(700L, finance.state.walletBalance("a", transactions.transactions))
        assertEquals(700L, finance.state.walletBalance("b", transactions.transactions))
        assertEquals(100L, summarizeSpending(transactions.transactions, reportingRange(java.time.LocalDate.of(2026,11,6), ReportingPeriod.MONTH)).expense)
        assertNull(finance.saveBudget("2026-11", null, 5000, "Monthly"))
        assertNull(finance.saveBudget("2026-11", "food", 1000, "Food"))
        val reloaded = FinanceStore(context)
        reloaded.load()
        assertEquals(finance.state, reloaded.state)
        assertEquals("a", reloaded.state.defaultWalletId)
        assertEquals(legacy, txPreferences.getString("items", null))
        val backup = context.getSharedPreferences("moneylens_finance", Context.MODE_PRIVATE).getString("rollback_before_first_change_v1", null)
        assertTrue(backup!!.contains("initiallyAbsent"))
        assertNull(finance.archiveWallet("a", true))
        assertNull(finance.state.defaultWalletId)
        assertEquals(700L, finance.state.walletBalance("a", transactions.transactions))
        assertNotNull(finance.assignTransaction(2, "a"))
        assertNull(finance.archiveWallet("a", false))
        assertEquals(backup, context.getSharedPreferences("moneylens_finance", Context.MODE_PRIVATE).getString("rollback_before_first_change_v1", null))
    }

    @Test fun validationRejectsInvalidTransfersDuplicatesAndHistoricalRename() = isolated { context, _, _ ->
        val finance = FinanceStore(context)
        finance.load()
        assertNotNull(finance.saveWallet(FinanceWallet("a", "", WalletKind.CASH, 100), false))
        assertNull(finance.saveWallet(FinanceWallet("a", "Cash", WalletKind.CASH, 100), false))
        assertNotNull(finance.saveWallet(FinanceWallet("b", "cash", WalletKind.BANK, 100), false))
        assertNull(finance.saveWallet(FinanceWallet("b", "Bank", WalletKind.BANK, 0), false))
        assertNotNull(finance.transfer("a", "a", 1, emptyList()))
        assertNotNull(finance.transfer("a", "b", 101, emptyList()))
        assertNotNull(finance.transfer("a", "b", 0, emptyList()))
        assertTrue(finance.state.transfers.isEmpty())
        assertNotNull(finance.saveBudget("2026-11", null, 0, ""))
        val legacy = TransactionUi(1, "Legacy", "Ăn uống", 10, TransactionTypeUi.EXPENSE, "06/11/2026", "12:00", iconKey = "restaurant")
        val food = finance.state.categories.single { it.id == "food" }
        assertNotNull(finance.saveCategory(food.copy(name = "Renamed"), true, listOf(legacy)))
        assertNull(finance.saveCategory(food.copy(icon = "bag", color = 2), true, listOf(legacy)))
        assertNull(finance.archiveCategory("food", true, listOf(legacy)))
        assertEquals("Ăn uống", legacy.category)
        assertTrue(finance.state.allCategories(listOf(legacy)).single { it.id == "food" }.archived)
        assertNotEquals("food", finance.state.defaultExpenseCategoryId)
    }

    @Test fun unknownVersionIsReadOnlyAndRawDocumentSurvives() = isolated { context, _, _ ->
        val preferences = context.getSharedPreferences("moneylens_finance", Context.MODE_PRIVATE)
        val raw = """{"version":99,"preserve":"untouched"}"""
        assertTrue(preferences.edit().putString("document_v1", raw).commit())
        val finance = FinanceStore(context)
        finance.load()
        assertNotNull(finance.error)
        assertNotNull(finance.saveWallet(FinanceWallet("a", "Wallet", WalletKind.CASH, 100), false))
        assertEquals(raw, preferences.getString("document_v1", null))
        assertFalse(preferences.contains("rollback_before_first_change_v1"))
    }

    @Test fun savingsGoalsPersistReloadAndValidateNegativeOrInvalidInputs() = isolated { context, _, _ ->
        val finance = FinanceStore(context)
        finance.load()
        assertTrue(finance.state.savingsGoals.isEmpty())

        // Validation checks
        assertNotNull(finance.saveSavingsGoal(SavingsGoal("g1", "", 10_000_000L, 0L, "2026-12-31"))) // Blank name
        assertNotNull(finance.saveSavingsGoal(SavingsGoal("g1", "Goal", 0L, 0L, "2026-12-31"))) // Zero target
        assertNotNull(finance.saveSavingsGoal(SavingsGoal("g1", "Goal", -500L, 0L, "2026-12-31"))) // Negative target
        assertNotNull(finance.saveSavingsGoal(SavingsGoal("g1", "Goal", 10_000_000L, -100L, "2026-12-31"))) // Negative initial
        assertNotNull(finance.saveSavingsGoal(SavingsGoal("g1", "Goal", 10_000_000L, 0L, "invalid-date"))) // Bad date format
        assertNotNull(finance.saveSavingsGoal(SavingsGoal("g1", "Goal", 1_000_000_000_000_000L, 0L, "2026-12-31"))) // Over max limit
        assertTrue(finance.state.savingsGoals.isEmpty())

        // Save valid goal
        val goal = SavingsGoal("g1", "Mua xe cộ", 50_000_000L, 10_000_000L, "2027-01-01", "car", 1, "Xe đi làm")
        assertNull(finance.saveSavingsGoal(goal))
        assertEquals(1, finance.state.savingsGoals.size)

        // Validate deposit contributions
        assertNotNull(finance.addGoalContribution(GoalContribution("c1", "non-existent-goal", 1000L, "2026-11-07")))
        assertNotNull(finance.addGoalContribution(GoalContribution("c1", "g1", 0L, "2026-11-07"))) // Zero amount
        assertNotNull(finance.addGoalContribution(GoalContribution("c1", "g1", -5000L, "2026-11-07"))) // Negative amount
        assertNotNull(finance.addGoalContribution(GoalContribution("c1", "g1", 5000L, "bad-date"))) // Bad date

        // Add valid deposit
        val contribution = GoalContribution("c1", "g1", 5_000_000L, "2026-11-07", "Thưởng tháng")
        assertNull(finance.addGoalContribution(contribution))
        assertEquals(15_000_000L, finance.state.savingsGoals.first().totalSaved(finance.state.savingsContributions))

        // Persistence & Reload check
        val reloaded = FinanceStore(context)
        reloaded.load()
        assertEquals(finance.state.savingsGoals, reloaded.state.savingsGoals)
        assertEquals(finance.state.savingsContributions, reloaded.state.savingsContributions)

        // Delete contribution
        assertNull(finance.deleteGoalContribution("c1"))
        assertEquals(10_000_000L, finance.state.savingsGoals.first().totalSaved(finance.state.savingsContributions))

        // Delete goal
        assertNull(finance.deleteSavingsGoal("g1"))
        assertTrue(finance.state.savingsGoals.isEmpty())
        assertTrue(finance.state.savingsContributions.isEmpty())
    }
}
