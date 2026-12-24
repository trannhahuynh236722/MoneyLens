package com.moneylens.app.ui.screens.savings

import com.moneylens.app.data.FinanceStore
import com.moneylens.app.data.GoalContribution
import com.moneylens.app.data.SavingsGoal
import java.time.LocalDate

internal const val MAX_SAVINGS_MONETARY_AMOUNT = 999_999_999_999_999L

data class SavingsPlan(val remaining: Long, val daysRemaining: Long, val perDay: Long, val perWeek: Long, val progressPercent: Double, val completed: Boolean, val overdue: Boolean)

fun calculateSavingsPlan(targetAmount: Long, savedAmount: Long, deadline: LocalDate, today: LocalDate): SavingsPlan {
    require(targetAmount in 1..MAX_SAVINGS_MONETARY_AMOUNT)
    require(savedAmount in 0..MAX_SAVINGS_MONETARY_AMOUNT)
    val remaining = (targetAmount - savedAmount).coerceAtLeast(0L)
    val days = java.time.temporal.ChronoUnit.DAYS.between(today, deadline).coerceAtLeast(0L)
    val divisor = days.coerceAtLeast(1L)
    fun ceilDiv(value: Long, by: Long) = value / by + if (value % by == 0L) 0L else 1L
    val completed = remaining == 0L
    val overdue = !completed && deadline.isBefore(today)
    val daily = if (overdue) 0L else ceilDiv(remaining, divisor)
    val weekly = if (overdue) 0L else ceilDiv(remaining * 7L, divisor).coerceAtMost(remaining)
    return SavingsPlan(remaining, days, daily, weekly,
        (savedAmount.toDouble() / targetAmount * 100).coerceIn(0.0, 100.0), completed, overdue)
}

data class LoadedSavingsGoalFormState(
    val name: String,
    val targetAmountText: String,
    val initialAmountText: String,
    val targetDateText: String,
    val selectedIcon: String,
    val selectedColor: Int,
    val note: String,
    val archived: Boolean,
    val missingGoal: Boolean
)

data class SavingsOverviewSummary(
    val totalSaved: Long,
    val totalTarget: Long,
    val overallProgress: Float,
    val hasOverflow: Boolean = false
)

sealed interface SavingsGoalSaveOutcome {
    data class Saved(val goal: SavingsGoal) : SavingsGoalSaveOutcome
    data class ValidationError(val message: String) : SavingsGoalSaveOutcome
    data class MissingGoal(val message: String) : SavingsGoalSaveOutcome
    data class StorageError(val message: String) : SavingsGoalSaveOutcome
}

sealed interface GoalContributionSaveOutcome {
    data class Saved(val contribution: GoalContribution) : GoalContributionSaveOutcome
    data class ValidationError(val message: String) : GoalContributionSaveOutcome
    data class MissingOrArchivedGoal(val message: String) : GoalContributionSaveOutcome
    data class StorageError(val message: String) : GoalContributionSaveOutcome
}

fun loadSavingsGoalFormInitialState(
    goalId: String?,
    goals: List<SavingsGoal>,
    defaultTargetDate: String
): LoadedSavingsGoalFormState {
    if (goalId != null) {
        val existing = goals.find { it.id == goalId }
        if (existing == null) {
            return LoadedSavingsGoalFormState(
                name = "",
                targetAmountText = "",
                initialAmountText = "",
                targetDateText = defaultTargetDate,
                selectedIcon = "target",
                selectedColor = 0,
                note = "",
                archived = false,
                missingGoal = true
            )
        }
        return LoadedSavingsGoalFormState(
            name = existing.name,
            targetAmountText = existing.targetAmount.toString(),
            initialAmountText = existing.initialAmount.toString(),
            targetDateText = existing.targetDate,
            selectedIcon = existing.icon,
            selectedColor = existing.color.coerceIn(0, 6),
            note = existing.note,
            archived = existing.archived,
            missingGoal = false
        )
    }

    return LoadedSavingsGoalFormState(
        name = "",
        targetAmountText = "",
        initialAmountText = "",
        targetDateText = defaultTargetDate,
        selectedIcon = "target",
        selectedColor = 0,
        note = "",
        archived = false,
        missingGoal = false
    )
}

suspend fun saveSavingsGoalForm(
    finance: FinanceStore,
    goalId: String?,
    draftGoalId: String,
    name: String,
    targetAmountText: String,
    initialAmountText: String,
    targetDateText: String,
    selectedIcon: String,
    selectedColor: Int,
    note: String
): SavingsGoalSaveOutcome {
    if (finance.loading) {
        return SavingsGoalSaveOutcome.StorageError("Đang đọc dữ liệu. Vui lòng chờ.")
    }
    finance.error?.let { err ->
        return SavingsGoalSaveOutcome.StorageError(err)
    }

    val existing = if (goalId != null) {
        finance.state.savingsGoals.find { it.id == goalId }
            ?: return SavingsGoalSaveOutcome.MissingGoal("Không tìm thấy mục tiêu tiết kiệm cần chỉnh sửa.")
    } else {
        null
    }

    val trimmedName = name.trim()
    if (trimmedName.isBlank()) {
        return SavingsGoalSaveOutcome.ValidationError("Vui lòng nhập tên mục tiêu.")
    }
    if (trimmedName.length > 50) {
        return SavingsGoalSaveOutcome.ValidationError("Tên mục tiêu tối đa 50 ký tự.")
    }

    val trimmedTarget = targetAmountText.trim()
    val parsedTarget = trimmedTarget.toLongOrNull()
    if (parsedTarget == null) {
        val message = if (trimmedTarget.isNotEmpty() && trimmedTarget.all(Char::isDigit)) {
            "Số tiền mục tiêu tối đa là 999.999.999.999.999đ."
        } else {
            "Số tiền mục tiêu phải lớn hơn 0đ."
        }
        return SavingsGoalSaveOutcome.ValidationError(message)
    }
    if (parsedTarget <= 0L) {
        return SavingsGoalSaveOutcome.ValidationError("Số tiền mục tiêu phải lớn hơn 0đ.")
    }
    if (parsedTarget > MAX_SAVINGS_MONETARY_AMOUNT) {
        return SavingsGoalSaveOutcome.ValidationError("Số tiền mục tiêu tối đa là 999.999.999.999.999đ.")
    }

    val initialAmount = if (existing != null) {
        existing.initialAmount
    } else {
        val trimmedInitial = initialAmountText.trim()
        if (trimmedInitial.isEmpty()) {
            0L
        } else {
            val parsedInitial = trimmedInitial.toLongOrNull()
                ?: return SavingsGoalSaveOutcome.ValidationError("Số tiền ban đầu không hợp lệ hoặc vượt quá giới hạn.")
            if (parsedInitial < 0L || parsedInitial > MAX_SAVINGS_MONETARY_AMOUNT) {
                return SavingsGoalSaveOutcome.ValidationError("Số tiền ban đầu phải từ 0 đến 999.999.999.999.999đ.")
            }
            parsedInitial
        }
    }

    val trimmedDate = targetDateText.trim()
    val validDate = runCatching { LocalDate.parse(trimmedDate) }.isSuccess
    if (!validDate) {
        return SavingsGoalSaveOutcome.ValidationError("Ngày hoàn thành chưa hợp lệ (định dạng YYYY-MM-DD).")
    }

    if (selectedColor !in 0..6) {
        return SavingsGoalSaveOutcome.ValidationError("Màu mục tiêu chưa hợp lệ.")
    }

    if (goalId != null && finance.state.savingsGoals.none { it.id == goalId }) {
        return SavingsGoalSaveOutcome.MissingGoal("Không tìm thấy mục tiêu tiết kiệm cần chỉnh sửa.")
    }

    val goalToSave = if (existing != null) {
        existing.copy(
            name = trimmedName,
            targetAmount = parsedTarget,
            targetDate = trimmedDate,
            icon = selectedIcon,
            color = selectedColor,
            note = note.trim()
        )
    } else {
        if (draftGoalId.isBlank()) {
            return SavingsGoalSaveOutcome.ValidationError("Mã mục tiêu chưa hợp lệ.")
        }
        SavingsGoal(
            id = draftGoalId,
            name = trimmedName,
            targetAmount = parsedTarget,
            initialAmount = initialAmount,
            targetDate = trimmedDate,
            icon = selectedIcon,
            color = selectedColor,
            note = note.trim(),
            archived = false
        )
    }

    val err = finance.saveSavingsGoal(goalToSave)
    return if (err == null) {
        SavingsGoalSaveOutcome.Saved(goalToSave)
    } else {
        SavingsGoalSaveOutcome.StorageError(err)
    }
}

suspend fun saveGoalContributionForm(
    finance: FinanceStore,
    goalId: String,
    draftContributionId: String,
    amountText: String,
    dateText: String,
    note: String
): GoalContributionSaveOutcome {
    if (finance.loading) {
        return GoalContributionSaveOutcome.StorageError("Đang đọc dữ liệu. Vui lòng chờ.")
    }
    finance.error?.let { err ->
        return GoalContributionSaveOutcome.StorageError(err)
    }

    val goal = finance.state.savingsGoals.find { it.id == goalId }
        ?: return GoalContributionSaveOutcome.MissingOrArchivedGoal("Không tìm thấy mục tiêu.")
    if (goal.archived) {
        return GoalContributionSaveOutcome.MissingOrArchivedGoal("Mục tiêu đã được lưu trữ. Không thể thêm đóng góp mới.")
    }

    val trimmedAmount = amountText.trim()
    val parsedAmount = trimmedAmount.toLongOrNull()
    if (parsedAmount == null) {
        val message = if (trimmedAmount.isNotEmpty() && trimmedAmount.all(Char::isDigit)) {
            "Số tiền đóng góp tối đa là 999.999.999.999.999đ."
        } else {
            "Vui lòng nhập số tiền đóng góp lớn hơn 0đ."
        }
        return GoalContributionSaveOutcome.ValidationError(message)
    }
    if (parsedAmount <= 0L) {
        return GoalContributionSaveOutcome.ValidationError("Vui lòng nhập số tiền đóng góp lớn hơn 0đ.")
    }
    if (parsedAmount > MAX_SAVINGS_MONETARY_AMOUNT) {
        return GoalContributionSaveOutcome.ValidationError("Số tiền đóng góp tối đa là 999.999.999.999.999đ.")
    }

    val trimmedDate = dateText.trim()
    val validDate = runCatching { LocalDate.parse(trimmedDate) }.isSuccess
    if (!validDate) {
        return GoalContributionSaveOutcome.ValidationError("Ngày đóng góp chưa hợp lệ (định dạng YYYY-MM-DD).")
    }

    if (draftContributionId.isBlank()) {
        return GoalContributionSaveOutcome.ValidationError("Mã đóng góp chưa hợp lệ.")
    }

    val contribution = GoalContribution(
        id = draftContributionId,
        goalId = goal.id,
        amount = parsedAmount,
        date = trimmedDate,
        note = note.trim()
    )
    val err = finance.addGoalContribution(contribution)
    return if (err == null) {
        GoalContributionSaveOutcome.Saved(contribution)
    } else {
        GoalContributionSaveOutcome.StorageError(err)
    }
}

fun sortGoalContributionsDescending(
    contributions: List<GoalContribution>,
    goalId: String
): List<GoalContribution> {
    return contributions
        .withIndex()
        .filter { it.value.goalId == goalId }
        .sortedWith(Comparator { a, b ->
            val dateA = runCatching { LocalDate.parse(a.value.date) }.getOrNull()
            val dateB = runCatching { LocalDate.parse(b.value.date) }.getOrNull()
            when {
                dateA != null && dateB == null -> return@Comparator -1
                dateA == null && dateB != null -> return@Comparator 1
                dateA != null && dateB != null && dateA != dateB -> return@Comparator dateB.compareTo(dateA)
            }
            val indexCmp = b.index.compareTo(a.index)
            if (indexCmp != 0) return@Comparator indexCmp
            b.value.id.compareTo(a.value.id)
        })
        .map { it.value }
}

fun buildSavingsGoalOverview(
    goals: List<SavingsGoal>,
    contributions: List<GoalContribution>
): SavingsOverviewSummary {
    val activeGoals = goals.filter { !it.archived }
    var totalTarget = 0L
    var totalSaved = 0L
    var overflow = false
    var exactTarget = java.math.BigDecimal.ZERO
    var exactSaved = java.math.BigDecimal.ZERO

    for (goal in activeGoals) {
        exactTarget += goal.targetAmount.toBigDecimal()
        val nextTarget = com.moneylens.app.data.safeAddLong(totalTarget, goal.targetAmount)
        if (nextTarget == null) overflow = true else totalTarget = nextTarget

        val goalSaved = goal.safeTotalSaved(contributions)
        if (goalSaved == null) {
            overflow = true
            exactSaved += contributions
                .asSequence()
                .filter { it.goalId == goal.id && it.amount >= 0L }
                .fold(goal.initialAmount.toBigDecimal()) { acc, item -> acc + item.amount.toBigDecimal() }
        } else {
            exactSaved += goalSaved.toBigDecimal()
            val nextSaved = com.moneylens.app.data.safeAddLong(totalSaved, goalSaved)
            if (nextSaved == null) overflow = true else totalSaved = nextSaved
        }
    }

    val progress = if (exactTarget > java.math.BigDecimal.ZERO) {
        exactSaved.divide(exactTarget, 6, java.math.RoundingMode.HALF_UP)
            .toFloat()
            .coerceIn(0f, 1f)
    } else {
        0f
    }
    return SavingsOverviewSummary(
        totalSaved = if (overflow) 0L else totalSaved,
        totalTarget = if (overflow) 0L else totalTarget,
        overallProgress = progress,
        hasOverflow = overflow
    )
}
