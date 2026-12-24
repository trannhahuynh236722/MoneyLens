package com.moneylens.app.buddy

import com.moneylens.app.data.DateRange
import com.moneylens.app.data.RemoteTransaction
import com.moneylens.app.data.RemoteMonthlyBudgetMonthState
import com.moneylens.app.data.RemoteBudgetCalculationStatus
import java.math.BigDecimal
import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.evaluateBudget
import com.moneylens.app.data.overallBudget
import com.moneylens.app.data.summarizeSpending
import com.moneylens.app.ui.screens.savings.calculateSavingsPlan
import com.moneylens.app.ui.screens.transaction.TransactionUi
import java.text.Normalizer
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters

internal data class BuddyAccountFinanceSnapshot(
    val loginId: Long,
    val month: String,
    val income: Long?,
    val expense: Long?,
    val budgetLimit: Long?,
    val budgetSpent: Long?,
    val budgetAvailable: Boolean,
    val budgetLoaded: Boolean = false,
    val transactions: List<RemoteTransaction>? = null
)

/** Converts account-scoped read responses to exact VND totals; rejects fractional or overflow values. */
internal fun buildBuddyAccountFinanceSnapshot(
    loginId: Long, month: YearMonth,
    transactions: List<RemoteTransaction>?,
    budget: RemoteMonthlyBudgetMonthState.Success?
): BuddyAccountFinanceSnapshot {
    fun total(type: String): Long? = transactions?.asSequence()
        ?.filter { it.transactionDate.toLocalDate().let { date -> YearMonth.from(date) == month } && it.transactionType == type }
        ?.fold(BigDecimal.ZERO) { sum, item -> sum + item.amount }
        ?.takeIf { it.signum() >= 0 }
        ?.let { runCatching { it.longValueExact() }.getOrNull() }
    val summary = budget?.takeIf { it.month == month.toString() }?.summary
    val overall = summary?.overallBudget
    return BuddyAccountFinanceSnapshot(
        loginId, month.toString(), total("INCOME"), total("EXPENSE"),
        overall?.limitAmount, overall?.spentAmount,
        summary?.overallSpendingStatus == RemoteBudgetCalculationStatus.AVAILABLE &&
            overall?.calculationStatus == RemoteBudgetCalculationStatus.AVAILABLE,
        budget != null && summary != null, transactions?.toList()
    )
}

/** All answers are derived on-device from the current session's loaded snapshot. */
internal object BuddyFinancialAssistant {
    private val locale = Locale.forLanguageTag("vi-VN")
    internal fun key(value: String): String = Normalizer.normalize(value.lowercase(locale), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace('đ', 'd')
    private fun money(value: Long): String = "%,dđ".format(locale, value)

    enum class Topic { PERSONAL, GENERAL, UNCLEAR }

    fun classify(question: String): Topic {
        val q = key(question.trim()).replace(Regex("[^a-z0-9]+"), " ").trim()
        if (q.isEmpty()) return Topic.UNCLEAR
        val words = " $q "
        val personal = listOf(" toi ", " minh ", " em ", " cua em ", " cua toi ", " cua minh ", " hom nay ", " tuan nay ",
            " thang nay ", " tai khoan ", " giao dich ", " so du ", " da chi ", " con thieu ",
            " ngan sach cua ", " muc tieu cua ", " thu nhap cua ", " thu chi cua ").any(words::contains)
        if (personal || listOf("muon tiet kiem", "can tiet kiem", "tiet kiem de", "da chi", "chi tieu hom", "chi tieu tuan", "ngan sach thang").any(q::contains)
            || Regex("\\d+\\s*(?:trieu|tr|k|vnd|dong|d)\\b").containsMatchIn(q)) return Topic.PERSONAL
        val sensitive = listOf("so du", "tai khoan", "mat khau", "email", "so dien thoai", "vnd", "dong", "trieu", "nghin", "giao dich", "thu nhap", "da chi").any(q::contains) ||
            q.replace("50 30 20", "").any(Char::isDigit) || '@' in question
        val general = !sensitive && listOf(" la gi", " nhu the nao", " cach ", " quy tac ", " vi sao ",
            " giai thich ", " nen hieu ", " what is ", " how to ").any(words::contains)
        return if (general) Topic.GENERAL else Topic.UNCLEAR
    }

    fun isPersonalFinanceQuestion(question: String) = classify(question) == Topic.PERSONAL

    fun resolveFollowUp(question: String, previousQuestion: String?): String {
        val q = key(question.trim())
        if (previousQuestion != null) {
            val previous = key(previousQuestion)
            val period = when {
                "hom nay" in q -> "hôm nay"
                "tuan nay" in q -> "tuần này"
                "thang nay" in q -> "tháng này"
                else -> null
            }
            if (period != null && q.length < 35 && listOf("chi", "thu").any(previous::contains))
                return "Tôi đã chi và thu bao nhiêu $period?"
            if (listOf("muc tieu", "tiet kiem").any(previous::contains) && q.any(Char::isDigit) &&
                !listOf("muc tieu", "tiet kiem").any(q::contains)) return "$previousQuestion. $question"
        }
        if (previousQuestion == null || !listOf("con bao nhieu", "the con", "thi sao", "con lai").any(q::contains)) return question
        val previous = key(previousQuestion)
        val topic = when {
            listOf("muc tieu", "tiet kiem").any(previous::contains) -> "mục tiêu tiết kiệm"
            listOf("ngan sach", "han muc").any(previous::contains) -> "ngân sách"
            listOf("chi tieu", "da chi", "thu chi").any(previous::contains) -> "chi tiêu"
            else -> return question
        }
        return "$previousQuestion — $topic: $question"
    }

    fun answer(
        question: String,
        finance: FinanceState,
        transactions: List<TransactionUi>,
        today: LocalDate,
        accountSignedIn: Boolean,
        financeReady: Boolean,
        transactionsReady: Boolean,
        accountLoginId: Long? = null,
        accountSnapshot: BuddyAccountFinanceSnapshot? = null
    ): BuddyAssistantResult {
        val q = key(question.trim())
        if (q.isBlank()) return BuddyAssistantResult.Unsupported("Hãy nhập câu hỏi về chi tiêu, ngân sách hoặc tiết kiệm.")
        if (Regex("^(xin chao|chao|hello|hi|chao buddy)[!?. ]*$").matches(q))
            return reply("Xin chào! Mình có thể giúp bạn xem chi tiêu hoặc lập kế hoạch tiết kiệm.")
        if (classify(question) == Topic.GENERAL)
            return reply("Bạn có thể lập ngân sách, theo dõi chi tiêu và dành một phần thu nhập đều đặn để tiết kiệm. Nếu cần tính kế hoạch cụ thể, hãy cho mình số tiền và thời hạn.")
        val asksGoal = listOf("muc tieu", "tiet kiem", "con thieu").any(q::contains)
        val asksBudget = listOf("ngan sach", "han muc").any(q::contains)
        val asksSpending = listOf("chi tieu", "da chi", "tieu bao nhieu", "chi bao nhieu", "thu nhap", "thu chi", "tong chi", "hom nay chi", "tuan nay chi").any(q::contains)
        if (asksSpending && listOf("hom qua", "tuan truoc", "thang truoc", "nam ngoai", "nam nay", "quy nay", "quy truoc").any(q::contains))
            return BuddyAssistantResult.Unsupported("Hiện mình hỗ trợ hôm nay, tuần này và tháng này. Bạn muốn xem kỳ nào?")
        if (!asksGoal && !asksBudget && !asksSpending) {
            return BuddyAssistantResult.Unsupported("Bạn muốn xem chi tiêu hôm nay, tuần này, tháng này hay lập kế hoạch tiết kiệm?")
        }
        if (asksGoal) {
            buddyFreeSavingsPlan(q, today)?.let { return reply(it) }
        }
        if ((asksGoal || (!accountSignedIn && asksBudget)) && !financeReady) return BuddyAssistantResult.Unsupported("Dữ liệu tài chính của phiên hiện tại chưa sẵn sàng.")
        if (asksGoal) {
            if (accountSignedIn) return BuddyAssistantResult.Unsupported("Dữ liệu mục tiêu theo tài khoản chưa được tải; hãy xem Mục tiêu tiết kiệm. Buddy không dùng dữ liệu thiết bị cho tài khoản này.")
            val goals = finance.savingsGoals.filterNot { it.archived }
            if (goals.isEmpty()) return reply("Bạn chưa có mục tiêu tiết kiệm đang hoạt động.")
            val matching = goals.filter { q.contains(key(it.name)) }
            val selected = when {
                matching.size == 1 -> matching.single()
                goals.size == 1 -> goals.single()
                else -> null
            }
            if (selected == null) return reply("Bạn có ${goals.size} mục tiêu đang hoạt động. Hãy hỏi kèm tên mục tiêu để xem tiến độ.")
            val saved = selected.safeTotalSaved(finance.savingsContributions)
                ?: return BuddyAssistantResult.Unsupported("Số liệu mục tiêu chưa hợp lệ; hãy kiểm tra trong Mục tiêu tiết kiệm.")
            val deadline = runCatching { LocalDate.parse(selected.targetDate) }.getOrNull()
                ?: return BuddyAssistantResult.Unsupported("Thời hạn mục tiêu chưa hợp lệ.")
            val plan = runCatching { calculateSavingsPlan(selected.targetAmount, saved, deadline, today) }.getOrNull()
                ?: return BuddyAssistantResult.Unsupported("Số liệu mục tiêu chưa hợp lệ.")
            val progress = "%.0f".format(locale, plan.progressPercent)
            val detail = when {
                plan.completed -> "Mục tiêu đã hoàn thành."
                plan.overdue -> "Mục tiêu đã quá hạn; bạn cần gia hạn."
                else -> "Còn thiếu ${money(plan.remaining)}; cần ${money(plan.perDay)} mỗi ngày hoặc ${money(plan.perWeek)} mỗi tuần."
            }
            return reply("${selected.name}: đã tiết kiệm ${money(saved)}/${money(selected.targetAmount)} ($progress%). $detail")
        }
        // The local transaction store is device-wide. Never attribute it to a signed-in account.
        if (accountSignedIn) {
            val monthKey = YearMonth.from(today).toString()
            val snapshot = accountSnapshot?.takeIf { it.loginId == accountLoginId && it.month == monthKey }
                ?: return BuddyAssistantResult.Unsupported("Dữ liệu thu chi theo tài khoản chưa được tải. Hãy kết nối và mở lại Buddy.")
            if (asksBudget) {
                if (!snapshot.budgetLoaded) return BuddyAssistantResult.Unsupported("Dữ liệu ngân sách tài khoản chưa được tải.")
                val limit = snapshot.budgetLimit ?: return reply("Tháng này bạn chưa đặt ngân sách tổng.")
                val spent = snapshot.budgetSpent
                if (!snapshot.budgetAvailable || spent == null) return BuddyAssistantResult.Unsupported("Số liệu ngân sách tài khoản chưa sẵn sàng.")
                val evaluation = evaluateBudget(limit, spent)
                if (!evaluation.isAvailable) return BuddyAssistantResult.Unsupported("Không tính được ngân sách tài khoản.")
                return reply("Ngân sách tháng này ${money(limit)}; đã chi ${money(spent)}; " +
                    if (evaluation.isOverspent) "vượt ${money(evaluation.overspentAmount!!)}."
                    else "còn ${money(evaluation.remaining!!)}.")
            }
            val period = spendingPeriod(q, today)
            val totals = snapshot.transactions?.let { remoteTotals(it, period.range) }
                ?: if (snapshot.transactions == null && period.label == "Tháng này" && snapshot.expense != null && snapshot.income != null)
                    snapshot.expense to snapshot.income else null
            if (totals == null) return BuddyAssistantResult.Unsupported("Số liệu thu chi tài khoản chưa hợp lệ hoặc chưa được tải.")
            return reply("${period.label} bạn đã chi ${money(totals.first)} và thu ${money(totals.second)}.")
        }
        if (!transactionsReady) return BuddyAssistantResult.Unsupported("Giao dịch offline chưa sẵn sàng.")
        val month = YearMonth.from(today)
        val period = spendingPeriod(q, today)
        val summary = summarizeSpending(transactions, if (asksBudget) DateRange(month.atDay(1), month.plusMonths(1).atDay(1)) else period.range)
        if (summary.hasOverflow || summary.invalidDateCount > 0) {
            return BuddyAssistantResult.Unsupported("Dữ liệu giao dịch chưa đủ tin cậy để tính tổng chính xác.")
        }
        if (asksBudget) {
            val budget = finance.overallBudget(month)
                ?: return reply("Tháng này bạn chưa đặt ngân sách tổng.")
            val evaluation = evaluateBudget(budget.limit, summary.expense)
            if (!evaluation.isAvailable) return BuddyAssistantResult.Unsupported("Không tính được ngân sách từ dữ liệu hiện tại.")
            return reply("Ngân sách tháng này ${money(evaluation.limit)}; đã chi ${money(evaluation.spent!!)}; " +
                if (evaluation.isOverspent) "vượt ${money(evaluation.overspentAmount!!)}."
                else "còn ${money(evaluation.remaining!!)}.")
        }
        return reply("${period.label} bạn đã chi ${money(summary.expense)} và thu ${money(summary.income)}.")
    }

    private data class SpendingPeriod(val label: String, val range: DateRange)

    private fun spendingPeriod(q: String, today: LocalDate): SpendingPeriod {
        val start = when {
            "hom nay" in q -> today
            "tuan nay" in q -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            else -> today.withDayOfMonth(1)
        }
        val label = when {
            "hom nay" in q -> "Hôm nay"
            "tuan nay" in q -> "Tuần này"
            else -> "Tháng này"
        }
        return SpendingPeriod(label, DateRange(start, today.plusDays(1)))
    }

    private fun remoteTotals(rows: List<RemoteTransaction>, range: DateRange): Pair<Long, Long>? {
        var expense = 0L
        var income = 0L
        try {
            for (row in rows) {
                if (row.transactionDate.toLocalDate() !in range) continue
                val amount = row.amount.longValueExact()
                if (amount < 0) return null
                when (row.transactionType) {
                    "EXPENSE" -> expense = Math.addExact(expense, amount)
                    "INCOME" -> income = Math.addExact(income, amount)
                    else -> return null
                }
            }
        } catch (_: ArithmeticException) { return null }
        return expense to income
    }

    private fun reply(text: String) = BuddyAssistantResult.Reply(text, locale)
}
