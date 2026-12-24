package com.moneylens.app.buddy

import com.moneylens.app.data.FinanceState
import com.moneylens.app.data.RemoteTransaction
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class BuddyChatFinalTest {
    private val today = LocalDate.of(2027, 1, 3)
    private fun row(day: LocalDate, amount: String) = RemoteTransaction(1, null, "EXPENSE", "QA",
        BigDecimal(amount), null, day.atTime(10, 0), null, null)
    private val rows = listOf(row(today, "10000"), row(today.minusDays(1), "20000"),
        row(today.minusDays(3), "30000"), row(today.minusDays(8), "40000"), row(today.plusDays(1), "99999"))
    private fun ask(q: String, id: Long = 1, data: List<RemoteTransaction>? = rows): BuddyAssistantResult {
        val snapshot = buildBuddyAccountFinanceSnapshot(1, YearMonth.from(today), data, null)
        return BuddyFinancialAssistant.answer(q, FinanceState(), emptyList(), today, true, false, false, id, snapshot)
    }
    private fun reply(result: BuddyAssistantResult) = (result as BuddyAssistantResult.Reply).text

    @Test fun periodBoundariesAndAccountIsolation() {
        assertTrue(reply(ask("Hôm nay tôi đã chi bao nhiêu?")).contains("10.000đ"))
        assertTrue(reply(ask("Tuần này tôi đã chi bao nhiêu?")).contains("60.000đ"))
        assertTrue(reply(ask("Tháng này tôi đã chi bao nhiêu?")).contains("30.000đ"))
        assertTrue(ask("Hôm nay đã chi bao nhiêu?", id = 2) is BuddyAssistantResult.Unsupported)
        assertTrue(ask("Hôm nay đã chi bao nhiêu?", data = null) is BuddyAssistantResult.Unsupported)
        assertTrue(ask("Hôm nay đã chi bao nhiêu?", data = listOf(row(today, "1.5"))) is BuddyAssistantResult.Unsupported)
    }

    @Test fun deviceZoneDeterminesToday() {
        val instant = Instant.parse("2027-01-02T18:00:00Z")
        assertEquals(today, buddyToday(Clock.fixed(instant, ZoneId.of("Asia/Ho_Chi_Minh"))))
        assertEquals(today.minusDays(1), buddyToday(Clock.fixed(instant, ZoneId.of("UTC"))))
    }

    @Test fun freePlanAsksForMissingInformationAndRoundsUp() {
        assertTrue(reply(ask("Tôi muốn tiết kiệm 5 triệu")).contains("hiện có"))
        val resolved = BuddyFinancialAssistant.resolveFollowUp("Trong 30 ngày, đã có 1 triệu", "Tôi muốn tiết kiệm 5 triệu")
        val result = reply(ask(resolved))
        assertTrue(result.contains("4.000.000đ"))
        assertTrue(result.contains("133.334đ/ngày"))
        assertTrue(reply(ask("Tôi muốn tiết kiệm 5 triệu trong 30 ngày từ 0")).contains("166.667đ/ngày"))
    }

    @Test fun followUpGreetingAndPrivacy() {
        assertTrue(reply(ask("Xin chào!")).contains("Xin chào"))
        val follow = BuddyFinancialAssistant.resolveFollowUp("Còn tuần này thì sao?", "Hôm nay tôi đã chi bao nhiêu?")
        assertTrue(reply(ask(follow)).contains("60.000đ"))
        assertEquals(BuddyFinancialAssistant.Topic.PERSONAL, BuddyFinancialAssistant.classify("Giải thích vì sao tôi đã chi 500.000đ"))
        assertEquals(BuddyFinancialAssistant.Topic.UNCLEAR, BuddyFinancialAssistant.classify("Giải thích mã 123456 là gì?"))
        assertEquals(BuddyFinancialAssistant.Topic.GENERAL, BuddyFinancialAssistant.classify("Quy tắc ngân sách 50/30/20 là gì?"))
    }
}
