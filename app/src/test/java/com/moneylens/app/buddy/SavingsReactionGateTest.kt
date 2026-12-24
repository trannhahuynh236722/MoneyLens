package com.moneylens.app.buddy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavingsReactionGateTest {
    @Test fun doesNotReplayAfterRecompositionOrReload() {
        val gate = SavingsReactionGate()
        assertTrue(gate.accept("contribution:abc", true, false, false))
        assertFalse(gate.accept("contribution:abc", true, false, false))
        assertTrue(gate.accept("contribution:def", true, false, false))
    }

    @Test fun hiddenPausedOrReducedMotionNeverConsumeEvent() {
        val gate = SavingsReactionGate()
        assertFalse(gate.accept("goal:1", false, false, false))
        assertFalse(gate.accept("goal:1", true, true, false))
        assertFalse(gate.accept("goal:1", true, false, true))
        assertTrue(gate.accept("goal:1", true, false, false))
        assertFalse(gate.accept("", true, false, false))
    }
}
