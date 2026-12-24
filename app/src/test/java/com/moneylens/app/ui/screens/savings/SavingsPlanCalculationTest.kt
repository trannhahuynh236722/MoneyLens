package com.moneylens.app.ui.screens.savings

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class SavingsPlanCalculationTest {
    private val today = LocalDate.of(2026, 12, 20)

    @Test fun roundsUpAndCapsWeeklyAtRemaining() {
        val plan = calculateSavingsPlan(100, 1, today.plusDays(8), today)
        assertEquals(99, plan.remaining)
        assertEquals(8, plan.daysRemaining)
        assertEquals(13, plan.perDay)
        assertEquals(87, plan.perWeek)
        val short = calculateSavingsPlan(100, 99, today.plusDays(2), today)
        assertEquals(1, short.perWeek)
    }

    @Test fun contributionRecalculatesPlan() {
        val before = calculateSavingsPlan(100, 0, today.plusDays(10), today)
        val after = calculateSavingsPlan(100, 50, today.plusDays(10), today)
        assertEquals(100, before.remaining)
        assertEquals(50, after.remaining)
        assertEquals(5, after.perDay)
        assertEquals(50.0, after.progressPercent, 0.001)
    }

    @Test fun completionAndOverSavingHaveZeroPlan() {
        for (saved in listOf(100L, 150L)) {
            val plan = calculateSavingsPlan(100, saved, today.plusDays(10), today)
            assertTrue(plan.completed)
            assertEquals(0, plan.remaining)
            assertEquals(0, plan.perDay)
            assertEquals(0, plan.perWeek)
            assertEquals(100.0, plan.progressPercent, 0.001)
        }
    }

    @Test fun overdueHasNoMisleadingRates() {
        val plan = calculateSavingsPlan(100, 20, today.minusDays(1), today)
        assertTrue(plan.overdue)
        assertEquals(0, plan.daysRemaining)
        assertEquals(0, plan.perDay)
        assertEquals(0, plan.perWeek)
    }

    @Test fun dueTodayRequiresWholeRemainingAmount() {
        val plan = calculateSavingsPlan(100, 20, today, today)
        assertFalse(plan.overdue)
        assertEquals(0, plan.daysRemaining)
        assertEquals(80, plan.perDay)
    }

    @Test fun rejectsInvalidAmounts() {
        for ((target, saved) in listOf(0L to 0L, -1L to 0L, 100L to -1L, (MAX_SAVINGS_MONETARY_AMOUNT + 1) to 0L)) {
            assertThrows(IllegalArgumentException::class.java) {
                calculateSavingsPlan(target, saved, today, today)
            }
        }
    }
}
