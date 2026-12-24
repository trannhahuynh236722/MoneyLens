package com.moneylens.app.buddy

import java.math.BigDecimal
import java.text.NumberFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** In-memory values for one chat session. A correction replaces the corresponding value. */
internal data class BuddySavingsDraft(val target: Long? = null, val saved: Long? = null, val deadline: LocalDate? = null)
internal data class BuddySavingsStep(val draft: BuddySavingsDraft, val message: String)

internal object BuddySavingsConversation {
    private val amount = Regex("(?<![a-z0-9.,-])(\\d+(?:[.,]\\d+)*)\\s*(trieu|tr|nghin|ngan|k|vnd|dong|d)(?![a-z])")
    private val duration = Regex("(?<![a-z0-9-])(\\d+)\\s*(ngay|tuan|thang|nam)\\b")
    private val date = Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})\\b")
    private val targetWords = Regex("(?:muc tieu|muon tiet kiem|can tiet kiem|tiet kiem de|so tien muc tieu)")
    private val savedWords = Regex("(?:hien co|da co|co san|da tiet kiem|da de danh|so tien (?:hien co|da co)|toi co|minh co)")
    private val startWords = Regex("(?:muon tiet kiem|can tiet kiem|tiet kiem de|lap ke hoach|ke hoach tiet kiem|gia su|vi du|muc tieu.*\\d)")

    fun advance(input: String, previous: BuddySavingsDraft?, today: LocalDate): BuddySavingsStep? {
        val q = BuddyFinancialAssistant.key(input.trim())
        val starts = startWords.containsMatchIn(q) && ("tiet kiem" in q || "muc tieu" in q)
        val hasAmount = amount.containsMatchIn(q)
        val hasDuration = duration.containsMatchIn(q) || date.containsMatchIn(q)
        val hasLabel = targetWords.containsMatchIn(q) || savedWords.containsMatchIn(q)
        val shortValue = q.length <= 35 && (hasAmount || hasDuration || q == "0")
        val otherTopic = listOf("chi tieu", "da chi", "ngan sach", "hom nay", "tuan nay", "thang nay", "xin chao", "hello").any(q::contains)
        val shortReply = q.length <= 25 && !otherTopic && q !in setOf("chao", "hi")
        if (!starts && (previous == null || !(shortValue || (hasLabel && (hasAmount || hasDuration)) ||
                    q.startsWith("sua ") || q.startsWith("doi ") || shortReply))) return null
        val newPlan = previous == null || ("muon tiet kiem" in q && !q.startsWith("sua ") && !q.startsWith("doi "))
        var draft = if (newPlan) BuddySavingsDraft() else previous ?: BuddySavingsDraft()
        fun invalid(message: String) = BuddySavingsStep(draft, message)

        // Reject malformed values before updating any part of the draft.
        if (Regex("-\\s*\\d").containsMatchIn(q)) return invalid("Số tiền và thời hạn cần là số không âm. Bạn nhập lại giúp mình nhé?")
        val amounts = amount.findAll(q).toList()
        val updates = mutableListOf<Pair<Boolean, Long>>()
        var lastEnd = 0
        for (match in amounts) {
            val raw = match.groupValues[1]
            val unit = match.groupValues[2]
            val normalized = if (Regex("\\d{1,3}(?:[.,]\\d{3})+").matches(raw)) raw.replace(".", "").replace(",", "") else raw.replace(',', '.')
            val factor = when (unit) { "trieu", "tr" -> 1_000_000L; "nghin", "ngan", "k" -> 1_000L; else -> 1L }
            val value = runCatching { BigDecimal(normalized).multiply(BigDecimal.valueOf(factor)).longValueExact() }.getOrNull()
                ?: return invalid("Số tiền chưa hợp lệ hoặc quá lớn. Bạn nhập lại bằng đồng, k hoặc triệu nhé?")
            val prefix = q.substring(lastEnd, match.range.first)
            val isSaved = savedWords.containsMatchIn(prefix)
            val isTarget = targetWords.containsMatchIn(prefix)
            val role = when {
                isSaved -> true
                isTarget -> false
                amounts.size > 1 -> return invalid("Bạn cho biết khoản nào là mục tiêu và khoản nào đã có nhé?")
                draft.target == null -> false
                draft.saved == null -> true
                value == draft.saved -> true
                value == draft.target -> false
                else -> return invalid("Bạn muốn sửa số tiền mục tiêu hay số tiền hiện có?")
            }
            if (!role && value <= 0) return invalid("Mục tiêu cần lớn hơn 0đ. Bạn muốn tiết kiệm bao nhiêu?")
            updates.add(role to value)
            lastEnd = match.range.last + 1
        }
        if (q == "0" && draft.target != null && draft.saved == null) updates.add(true to 0L)
        if (Regex("(?:tu 0|bat dau tu 0|chua co gi|chua tiet kiem)").containsMatchIn(q) && updates.none { it.first }) updates.add(true to 0L)
        var end: LocalDate? = null
        val dateMatch = date.find(q)
        val durationMatch = duration.find(q)
        if (dateMatch != null) {
            end = runCatching { LocalDate.of(dateMatch.groupValues[3].toInt(), dateMatch.groupValues[2].toInt(), dateMatch.groupValues[1].toInt()) }.getOrNull()
                ?: return invalid("Ngày đích không hợp lệ. Bạn nhập lại theo dd/MM/yyyy nhé?")
        } else if (durationMatch != null) {
            val count = durationMatch.groupValues[1].toLongOrNull()
            if (count == null || count !in 1..3650) return invalid("Thời hạn cần là số dương hợp lệ. Bạn muốn hoàn thành trong bao lâu?")
            end = runCatching { when (durationMatch.groupValues[2]) {
                "ngay" -> today.plusDays(count)
                "tuan" -> today.plusWeeks(count)
                "thang" -> today.plusMonths(count)
                else -> today.plusYears(count)
            } }.getOrNull() ?: return invalid("Thời hạn chưa hợp lệ.")
        }
        if (end != null && end <= today) return invalid("Ngày đích cần sau hôm nay. Bạn muốn hoàn thành vào ngày nào?")
        for ((saved, value) in updates) draft = if (saved) draft.copy(saved = value) else draft.copy(target = value)
        if (end != null) draft = draft.copy(deadline = end)
        if (!starts && updates.isEmpty() && end == null) return invalid("Mình chưa nhận ra thông tin cần sửa. Bạn có thể ghi rõ số tiền mục tiêu, số đã có hoặc thời hạn nhé?")
        val target = draft.target
        val saved = draft.saved
        val deadline = draft.deadline
        val format = NumberFormat.getIntegerInstance(Locale.forLanguageTag("vi-VN"))
        fun money(value: Long) = format.format(value) + "đ"
        val message = when {
            target == null -> "Bạn muốn tiết kiệm tổng cộng bao nhiêu tiền?"
            saved == null -> "Mục tiêu ${money(target)}. Bạn hiện có bao nhiêu tiền (có thể là 0đ)?"
            deadline == null || deadline <= today -> "Mục tiêu ${money(target)}, hiện có ${money(saved)}. Bạn muốn đặt thời hạn bao lâu?"
            else -> {
                val remaining = (target - saved).coerceAtLeast(0L)
                val days = ChronoUnit.DAYS.between(today, deadline)
                val daily = remaining / days + if (remaining % days == 0L) 0 else 1
                if (remaining == 0L) "Bạn đã đủ tiền cho mục tiêu này."
                else "Bạn còn thiếu ${money(remaining)} trong $days ngày. Cần tối thiểu ${money(daily)}/ngày (làm tròn lên)."
            }
        }
        return BuddySavingsStep(draft, message)
    }
}
