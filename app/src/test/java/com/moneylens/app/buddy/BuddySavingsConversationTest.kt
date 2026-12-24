package com.moneylens.app.buddy

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class BuddySavingsConversationTest {
    private val today = LocalDate.of(2026, 12, 21)
    private fun step(input: String, draft: BuddySavingsDraft? = null) =
        requireNotNull(BuddySavingsConversation.advance(input, draft, today))

    @Test fun screenshotConversationRetainsValuesAndOnlyAsksForTime() {
        val first = step("Mình muốn tiết kiệm 200k")
        assertEquals(200_000L, first.draft.target)
        assertNull(first.draft.saved)
        val second = step("50k", first.draft)
        assertEquals(50_000L, second.draft.saved)
        assertTrue(second.message.contains("thời hạn"))
        assertFalse(second.message.contains("hiện có bao nhiêu"))
        val repeated = step("Số tiền hiện có là 50k", second.draft)
        assertEquals(second.draft, repeated.draft)
        val final = step("30 ngày", repeated.draft)
        assertTrue(final.message.contains("150.000đ"))
        assertTrue(final.message.contains("5.000đ/ngày"))
    }

    @Test fun vietnameseAmountsAndCorrections() {
        for ((input, expected) in listOf("50k" to 50_000L, "50.000đ" to 50_000L,
                "1 triệu" to 1_000_000L, "1,5 triệu" to 1_500_000L)) {
            assertEquals(expected, step(input, BuddySavingsDraft(target = 2_000_000)).draft.saved)
        }
        val original = step("Mục tiêu 200k, hiện có 50k trong 30 ngày").draft
        val target = step("Sửa mục tiêu thành 300k", original).draft
        assertEquals(300_000L, target.target)
        assertEquals(50_000L, target.saved)
        val saved = step("Số tiền hiện có là 60k", target).draft
        assertEquals(60_000L, saved.saved)
        assertEquals(target.deadline, saved.deadline)
        assertTrue(step("30 ngày", saved).message.contains("8.000đ/ngày"))
    }

    @Test fun invalidInputDoesNotOverwriteAndNewSessionHasNoValues() {
        val draft = step("Mình muốn tiết kiệm 200k").draft
        for (bad in listOf("-50k", "0 ngày", "31/02/2027", "50kk", "999999999999999999999 triệu")) {
            val result = step(bad, draft)
            assertEquals(draft, result.draft)
        }
        assertNull(BuddySavingsConversation.advance("50k", null, today))
        assertNull(BuddySavingsConversation.advance("Hôm nay tôi đã chi bao nhiêu?", draft, today))
        val other = step("Mình muốn tiết kiệm 1 triệu")
        assertEquals(1_000_000L, other.draft.target)
        assertNull(other.draft.saved)
    }
}
