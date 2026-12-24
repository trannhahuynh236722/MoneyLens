package com.moneylens.app.buddy

/** Advances only with the visible player's monotonic frame clock. */
internal class BuddyPetAmbient {
    data class Step(val clip: String, val reverse: Boolean = false)

    private val pending = ArrayDeque<Step>()
    private var elapsedNs = 0L
    private var tier = 0
    private var inputActive = false
    private var wakeRequested = false
    var reversed = false
        private set

    val canStroll: Boolean get() = !inputActive && elapsedNs < 24_000_000_000L

    fun advance(deltaNs: Long, clip: String) {
        if (!inputActive && clip !in interactionClips) {
            elapsedNs = (elapsedNs + deltaNs).coerceAtMost(SLEEP_NS)
        }
    }

    fun inputChanged(active: Boolean) {
        inputActive = active
        if (active) wake()
    }

    fun releaseInput() { inputActive = false }

    fun wake() {
        elapsedNs = 0L
        tier = 0
        wakeRequested = true
    }

    fun reset() {
        pending.clear()
        elapsedNs = 0L
        tier = 0
        inputActive = false
        wakeRequested = false
        reversed = false
    }

    fun onPose(clip: String, atEntryPose: Boolean): Step? {
        if (!atEntryPose) return null
        return when (clip) {
            "sleep_loop" -> if (wakeRequested) sequence(Step("wake_up"), Step("stretch"), Step("return_idle")) else null
            "relax_loop" -> if (wakeRequested || elapsedNs >= SLEEP_NS) sequence(Step("relax_exit")) else null
            "idle" -> {
                wakeRequested = false
                if (inputActive) return null
                when {
                    elapsedNs >= SLEEP_NS && tier < 3 -> {
                        tier = 3
                        sequence(Step("drowsy"), Step("yawn"), Step("lie_down"), Step("curl_up"), Step("sleep_loop"))
                    }
                    elapsedNs >= RELAX_NS && tier < 2 -> {
                        tier = 2
                        sequence(Step("relax_enter"), Step("relax_loop"))
                    }
                    elapsedNs >= DROWSY_NS && tier < 1 -> {
                        tier = 1
                        sequence(Step("drowsy"), Step("yawn"), Step("yawn", reverse = true), Step("drowsy", reverse = true))
                    }
                    else -> null
                }
            }
            else -> null
        }
    }

    fun onClipEnd(): Step? = pending.removeFirstOrNull().also { reversed = it?.reverse == true }

    private fun sequence(first: Step, vararg remainder: Step): Step {
        pending.clear()
        pending.addAll(remainder)
        reversed = first.reverse
        return first
    }

    private companion object {
        const val DROWSY_NS = 30_000_000_000L
        const val RELAX_NS = 60_000_000_000L
        const val SLEEP_NS = 120_000_000_000L
        val interactionClips = setOf("tap_reaction", "curious_left", "curious_right", "startle",
            "jump_happy", "pet_enter", "pet_loop", "pet_exit", "wake_up", "stretch", "return_idle", "relax_exit")
    }
}
