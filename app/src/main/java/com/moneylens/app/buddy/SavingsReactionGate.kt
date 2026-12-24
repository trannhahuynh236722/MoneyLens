package com.moneylens.app.buddy

/** Process-local idempotency for confirmed Savings reactions. */
internal class SavingsReactionGate {
    private val shown = LinkedHashSet<String>()

    fun accept(eventId: String, visible: Boolean, paused: Boolean, reducedMotion: Boolean): Boolean {
        if (eventId.isBlank() || !visible || paused || reducedMotion || !shown.add(eventId)) return false
        if (shown.size > 512) shown.remove(shown.first())
        return true
    }
}
