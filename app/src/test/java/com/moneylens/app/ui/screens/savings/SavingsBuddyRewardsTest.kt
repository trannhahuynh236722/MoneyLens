package com.moneylens.app.ui.screens.savings

import org.junit.Assert.assertEquals
import org.junit.Test

class SavingsBuddyRewardsTest {
    @Test fun ordinaryContribution() {
        assertEquals(SavingsBuddyReaction.CONTRIBUTED, contributionReaction(100, 10, 20))
    }

    @Test fun crossesHalfwayOnlyOnce() {
        assertEquals(SavingsBuddyReaction.HALFWAY, contributionReaction(100, 40, 10))
        assertEquals(SavingsBuddyReaction.CONTRIBUTED, contributionReaction(100, 50, 10))
    }

    @Test fun completionTakesPriorityOverHalfway() {
        assertEquals(SavingsBuddyReaction.COMPLETED, contributionReaction(100, 40, 60))
        assertEquals(SavingsBuddyReaction.CONTRIBUTED, contributionReaction(100, 100, 10))
    }

    @Test fun invalidValuesYieldErrorAndLargeValuesDoNotOverflow() {
        assertEquals(SavingsBuddyReaction.ERROR, contributionReaction(0, 0, 1))
        assertEquals(SavingsBuddyReaction.ERROR, contributionReaction(100, -1, 1))
        assertEquals(SavingsBuddyReaction.ERROR, contributionReaction(100, 1, 0))
        assertEquals(SavingsBuddyReaction.COMPLETED, contributionReaction(Long.MAX_VALUE, Long.MAX_VALUE - 1, 10))
    }
}
