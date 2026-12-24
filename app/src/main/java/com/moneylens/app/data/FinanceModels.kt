package com.moneylens.app.data

import com.moneylens.app.ui.screens.transaction.TransactionTypeUi
import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.time.YearMonth
import java.util.UUID

data class FinanceCategory(
    val id: String, val name: String, val type: TransactionTypeUi,
    val icon: String = "food", val color: Int = 0, val archived: Boolean = false
)
enum class WalletKind(val label: String) { CASH("Tiền mặt"), BANK("Tài khoản ngân hàng"), EWALLET("Ví điện tử") }
data class FinanceWallet(
    val id: String, val name: String, val kind: WalletKind,
    val openingBalance: Long, val icon: String = "wallet", val archived: Boolean = false
)
data class MonthlyBudget(
    val month: String, val categoryId: String?, val limit: Long, val note: String = ""
)
data class WalletTransfer(
    val id: String, val fromWallet: String, val toWallet: String, val amount: Long, val date: String
)

enum class GoalStatus(val label: String) {
    IN_PROGRESS("Đang tiết kiệm"),
    COMPLETED("Hoàn thành 🎉"),
    ARCHIVED("Đã lưu trữ")
}

data class GoalContribution(
    val id: String,
    val goalId: String,
    val amount: Long,
    val date: String,
    val note: String = "",
    val walletId: String? = null
)

data class SavingsGoal(
    val id: String,
    val name: String,
    val targetAmount: Long,
    val initialAmount: Long = 0L,
    val targetDate: String,
    val icon: String = "target",
    val color: Int = 0,
    val note: String = "",
    val archived: Boolean = false
) {
    fun safeTotalSaved(contributions: List<GoalContribution>): Long? {
        var total = initialAmount
        for (contribution in contributions) {
            if (contribution.goalId != id) continue
            if (contribution.amount < 0L) return null
            total = safeAddLong(total, contribution.amount) ?: return null
        }
        return total
    }

    fun totalSaved(contributions: List<GoalContribution>): Long {
        val totalDeposited = contributions.filter { it.goalId == id }.sumOf { it.amount }
        return initialAmount + totalDeposited
    }

    fun status(contributions: List<GoalContribution>): GoalStatus {
        if (archived) return GoalStatus.ARCHIVED
        val safeSaved = safeTotalSaved(contributions)
        return if (safeSaved == null || safeSaved >= targetAmount) GoalStatus.COMPLETED else GoalStatus.IN_PROGRESS
    }

    fun progressPercentage(contributions: List<GoalContribution>): Float {
        if (targetAmount <= 0L) return 0f
        val safeSaved = safeTotalSaved(contributions)
        if (safeSaved != null) {
            return (safeSaved.toDouble() / targetAmount.toDouble()).toFloat().coerceIn(0f, 1f)
        }
        val exactTotal = contributions
            .asSequence()
            .filter { it.goalId == id && it.amount >= 0L }
            .fold(initialAmount.toBigDecimal()) { acc, item -> acc + item.amount.toBigDecimal() }
        return if (exactTotal >= targetAmount.toBigDecimal()) 1f else 0f
    }

    fun remainingAmount(contributions: List<GoalContribution>): Long {
        val safeSaved = safeTotalSaved(contributions) ?: return 0L
        return (targetAmount - safeSaved).coerceAtLeast(0L)
    }
}

data class FinanceState(
    val categories: List<FinanceCategory> = builtInCategories(),
    val wallets: List<FinanceWallet> = emptyList(),
    val budgets: List<MonthlyBudget> = emptyList(),
    val assignments: Map<Long, String> = emptyMap(),
    val transfers: List<WalletTransfer> = emptyList(),
    val savingsGoals: List<SavingsGoal> = emptyList(),
    val savingsContributions: List<GoalContribution> = emptyList(),
    val defaultWalletId: String? = null,
    val defaultExpenseCategoryId: String = "food"
)

fun builtInCategories() = listOf(
    FinanceCategory("food", "Ăn uống", TransactionTypeUi.EXPENSE, "food", 0),
    FinanceCategory("transport", "Di chuyển", TransactionTypeUi.EXPENSE, "car", 1),
    FinanceCategory("shopping", "Mua sắm", TransactionTypeUi.EXPENSE, "bag", 2),
    FinanceCategory("entertainment", "Giải trí", TransactionTypeUi.EXPENSE, "game", 3),
    FinanceCategory("housing", "Nhà ở", TransactionTypeUi.EXPENSE, "home", 4),
    FinanceCategory("health", "Sức khỏe", TransactionTypeUi.EXPENSE, "health", 2),
    FinanceCategory("study", "Học tập", TransactionTypeUi.EXPENSE, "study", 1),
    FinanceCategory("other", "Khác", TransactionTypeUi.EXPENSE, "other", 3),
    FinanceCategory("income", "Thu nhập", TransactionTypeUi.INCOME, "wallet", 4)
)

/** Preserve labels in old transactions, including categories not in the built-in catalog. */
fun FinanceState.allCategories(transactions: List<TransactionUi>): List<FinanceCategory> {
    val legacy = transactions.map { it.type to it.category }.distinct().filter { (type, name) ->
        categories.none { it.type == type && it.name == name }
    }.map { (type, name) ->
        FinanceCategory("legacy-" + UUID.nameUUIDFromBytes((type.name + ":" + name).toByteArray(Charsets.UTF_8)),
            name, type, if (type == TransactionTypeUi.INCOME) "wallet" else "other")
    }
    return categories + legacy
}

fun FinanceState.safeWalletBalance(walletId: String, transactions: List<TransactionUi>): Long? {
    var balance = wallets.find { it.id == walletId }?.openingBalance ?: 0L
    for (tx in transactions) {
        if (assignments[tx.id] != walletId) continue
        if (tx.amount < 0L) return null
        balance = when (tx.type) {
            TransactionTypeUi.INCOME -> safeAddLong(balance, tx.amount) ?: return null
            TransactionTypeUi.EXPENSE -> safeSubtractLong(balance, tx.amount) ?: return null
        }
    }
    for (transfer in transfers) {
        if (transfer.amount < 0L) return null
        if (transfer.toWallet == walletId) {
            balance = safeAddLong(balance, transfer.amount) ?: return null
        }
        if (transfer.fromWallet == walletId) {
            balance = safeSubtractLong(balance, transfer.amount) ?: return null
        }
    }
    return balance
}

fun FinanceState.safeTotalWalletBalance(
    transactions: List<TransactionUi>,
    includeArchived: Boolean = true
): Long? {
    var total = 0L
    for (wallet in wallets) {
        if (!includeArchived && wallet.archived) continue
        val walletBal = safeWalletBalance(wallet.id, transactions) ?: return null
        total = safeAddLong(total, walletBal) ?: return null
    }
    return total
}

fun FinanceState.walletBalance(walletId: String, transactions: List<TransactionUi>): Long {
    val opening = wallets.find { it.id == walletId }?.openingBalance ?: 0L
    val assigned = transactions.filter { assignments[it.id] == walletId }.sumOf {
        if (it.type == TransactionTypeUi.INCOME) it.amount else -it.amount
    }
    val transfersIn = transfers.filter { it.toWallet == walletId }.sumOf { it.amount }
    val transfersOut = transfers.filter { it.fromWallet == walletId }.sumOf { it.amount }
    return opening + assigned + transfersIn - transfersOut
}

fun FinanceState.overallBudget(month: YearMonth) = budgets.find { it.month == month.toString() && it.categoryId == null }

fun FinanceState.defaultExpenseName(transactions: List<TransactionUi>): String {
    val active = allCategories(transactions).filter { !it.archived && it.type == TransactionTypeUi.EXPENSE }
    return (active.find { it.id == defaultExpenseCategoryId } ?: active.firstOrNull())?.name ?: "Ăn uống"
}
