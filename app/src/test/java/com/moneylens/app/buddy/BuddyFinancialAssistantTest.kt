package com.moneylens.app.buddy

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.GoalContribution
import com.moneylens.app.data.MonthlyBudget
import com.moneylens.app.data.SavingsGoal
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteMonthlyBudgetMonthState
import com.moneylens.app.data.RemoteMonthlyBudgetSummary
import com.moneylens.app.data.RemoteOverallBudgetSummary
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.YearMonth
import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.time.LocalDate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuddyFinancialAssistantTest {
    private val today = LocalDate.of(2026, 12, 20)
    private val goal = SavingsGoal("a", "Tai nghe", 500_000, 100_000, "2027-01-09")
    private val tx = TransactionUi(1, "Cà phê", "Ăn uống", 50_000,
        TransactionTypeUi.EXPENSE, "20/12/2026", "09:00", iconKey = "food")

    private fun ask(q: String, state: FinanceState, signedIn: Boolean = false,
                    financeReady: Boolean = true, transactionsReady: Boolean = true) =
        BuddyFinancialAssistant.answer(q, state, listOf(tx), today, signedIn, financeReady, transactionsReady)

    @Test fun goalUsesConfirmedSavingsAndMoneyLensPlan() {
        val result = ask("Mục tiêu Tai nghe còn thiếu bao nhiêu?",
            FinanceState(savingsGoals = listOf(goal),
                savingsContributions = listOf(GoalContribution("c", "a", 100_000, "2026-12-20"))))
        val text = (result as BuddyAssistantResult.Reply).text
        assertTrue(text.contains("300.000đ"))
        assertTrue(text.contains("15.000đ"))
        assertTrue(text.contains("40%"))
    }

    @Test fun localSpendingAndBudgetUseExistingCalculations() {
        val state = FinanceState(budgets = listOf(MonthlyBudget("2026-12", null, 200_000)))
        assertTrue((ask("Tháng này đã chi bao nhiêu?", state) as BuddyAssistantResult.Reply).text.contains("50.000đ"))
        assertTrue((ask("Ngân sách còn bao nhiêu?", state) as BuddyAssistantResult.Reply).text.contains("150.000đ"))
    }

    @Test fun signedInNeverAttributesDeviceLocalTransactionsToAccount() {
        val result = ask("Tháng này đã chi bao nhiêu?", FinanceState(), signedIn = true)
        assertTrue(result is BuddyAssistantResult.Unsupported)
        assertFalse((result as BuddyAssistantResult.Unsupported).message.contains("50.000đ"))
    }

    @Test fun accountSnapshotUsesOnlyRemoteRowsAndExactVnd() {
        val rows = listOf(
            RemoteTransaction(1, null, "EXPENSE", "Ăn", BigDecimal("50000"), null,
                LocalDateTime.of(2026, 12, 20, 9, 0), null, null),
            RemoteTransaction(2, null, "INCOME", "Lương", BigDecimal("200000"), null,
                LocalDateTime.of(2026, 12, 20, 9, 0), null, null),
            RemoteTransaction(3, null, "EXPENSE", "Tháng trước", BigDecimal("9000"), null,
                LocalDateTime.of(2026, 11, 20, 9, 0), null, null)
        )
        val overall = RemoteOverallBudgetSummary(1, "2026-12", 100_000, null,
            50_000, 50_000, 0, 50, BigDecimal("50"), false, false,
            RemoteBudgetCalculationStatus.AVAILABLE, null)
        val budget = RemoteMonthlyBudgetMonthState.Success("2026-12", emptyList(),
            RemoteMonthlyBudgetSummary("2026-12", today.withDayOfMonth(1), today.plusMonths(1).withDayOfMonth(1),
                RemoteBudgetCalculationStatus.AVAILABLE, null, 50_000, 0, 1, overall, emptyList()))
        val snapshot = buildBuddyAccountFinanceSnapshot(101, YearMonth.of(2026, 12), rows, budget)
        val spending = BuddyFinancialAssistant.answer("Đã chi bao nhiêu?", FinanceState(), listOf(tx),
            today, true, false, false, 101, snapshot) as BuddyAssistantResult.Reply
        assertTrue(spending.text.contains("50.000đ"))
        assertTrue(spending.text.contains("200.000đ"))
        val remaining = BuddyFinancialAssistant.answer("Ngân sách còn bao nhiêu?", FinanceState(), listOf(tx),
            today, true, false, false, 101, snapshot) as BuddyAssistantResult.Reply
        assertTrue(remaining.text.contains("50.000đ"))
        assertFalse(remaining.text.contains("150.000đ"))
    }

    @Test fun accountIsolationEmptyDataAndNetworkFailure() {
        val empty = buildBuddyAccountFinanceSnapshot(101, YearMonth.of(2026, 12), emptyList(), null)
        val reply = BuddyFinancialAssistant.answer("Đã chi bao nhiêu?", FinanceState(), listOf(tx),
            today, true, false, false, 101, empty) as BuddyAssistantResult.Reply
        assertTrue(reply.text.contains("0đ"))
        assertTrue(BuddyFinancialAssistant.answer("Ngân sách còn bao nhiêu?", FinanceState(), listOf(tx),
            today, true, false, false, 101, empty) is BuddyAssistantResult.Unsupported)
        assertTrue(BuddyFinancialAssistant.answer("Đã chi bao nhiêu?", FinanceState(), listOf(tx),
            today, true, false, false, 202, empty) is BuddyAssistantResult.Unsupported)
        val networkFailure = buildBuddyAccountFinanceSnapshot(101, YearMonth.of(2026, 12), null, null)
        assertTrue(BuddyFinancialAssistant.answer("Đã chi bao nhiêu?", FinanceState(), listOf(tx),
            today, true, false, false, 101, networkFailure) is BuddyAssistantResult.Unsupported)
    }

    @Test fun fractionalOrOverflowRemoteAmountsAreNotReported() {
        val month = YearMonth.of(2026, 12)
        val fractional = RemoteTransaction(1, null, "EXPENSE", "Invalid", BigDecimal("1.5"), null,
            LocalDateTime.of(2026, 12, 20, 9, 0), null, null)
        val tooLarge = fractional.copy(amount = BigDecimal.valueOf(Long.MAX_VALUE) + BigDecimal.ONE)
        for (row in listOf(fractional, tooLarge)) {
            val snapshot = buildBuddyAccountFinanceSnapshot(101, month, listOf(row), null)
            assertTrue(BuddyFinancialAssistant.answer("Đã chi bao nhiêu?", FinanceState(), emptyList(),
                today, true, true, true, 101, snapshot) is BuddyAssistantResult.Unsupported)
        }
    }

    @Test fun unavailableOrAmbiguousDataNeverInventsAmounts() {
        assertTrue(ask("ngân sách", FinanceState(), financeReady = false) is BuddyAssistantResult.Unsupported)
        assertTrue(ask("chi tiêu", FinanceState(), transactionsReady = false) is BuddyAssistantResult.Unsupported)
        val goals = FinanceState(savingsGoals = listOf(goal, goal.copy(id = "b", name = "Laptop")))
        val answer = ask("Mục tiêu tiết kiệm còn thiếu bao nhiêu?", goals)
        assertFalse((answer as BuddyAssistantResult.Reply).text.contains("500.000đ"))
    }

    @Test fun classificationAndFollowUpStayLocalWhenAmbiguous() {
        assertTrue(BuddyFinancialAssistant.classify("Tôi đã chi bao nhiêu?") == BuddyFinancialAssistant.Topic.PERSONAL)
        assertTrue(BuddyFinancialAssistant.classify("Quy tắc ngân sách 50/30/20 là gì?") == BuddyFinancialAssistant.Topic.GENERAL)
        assertTrue(BuddyFinancialAssistant.classify("Còn bao nhiêu?") == BuddyFinancialAssistant.Topic.UNCLEAR)
        val followUp = BuddyFinancialAssistant.resolveFollowUp("Còn bao nhiêu?", "Ngân sách tháng này của tôi")
        assertTrue(BuddyFinancialAssistant.classify(followUp) == BuddyFinancialAssistant.Topic.PERSONAL)
        assertTrue((ask(followUp, FinanceState(budgets = listOf(MonthlyBudget("2026-12", null, 200_000)))) as BuddyAssistantResult.Reply).text.contains("150.000đ"))
    }

    @Test fun signedInGoalNeverUsesDeviceWideSavings() {
        val result = ask("Mục tiêu Tai nghe còn thiếu bao nhiêu?", FinanceState(savingsGoals = listOf(goal)), signedIn = true)
        assertTrue(result is BuddyAssistantResult.Unsupported)
        assertFalse((result as BuddyAssistantResult.Unsupported).message.contains("500.000đ"))
    }
}
