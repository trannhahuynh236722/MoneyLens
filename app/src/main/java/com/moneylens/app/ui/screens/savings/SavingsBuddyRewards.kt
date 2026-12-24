package com.moneylens.app.ui.screens.savings

import android.content.Context
import com.moneylens.app.buddy.BuddyEvent
import com.moneylens.app.buddy.BuddyPreferencesStore
import com.moneylens.app.buddy.BuddyRuntimeHolder
import java.math.BigInteger

internal enum class SavingsBuddyReaction(val clipId: String) {
    CREATED("jump_happy"),
    CONTRIBUTED("tap_reaction"),
    HALFWAY("jump_happy"),
    COMPLETED("jump_happy"),
    OVERDUE("startle"),
    ERROR("error")
}

/** Classify a confirmed contribution from the balance before and after the write. */
internal fun contributionReaction(target: Long, before: Long, amount: Long): SavingsBuddyReaction {
    if (target <= 0 || before < 0 || amount <= 0) return SavingsBuddyReaction.ERROR
    val previous = BigInteger.valueOf(before)
    val current = previous + BigInteger.valueOf(amount)
    val targetValue = BigInteger.valueOf(target)
    return when {
        previous < targetValue && current >= targetValue -> SavingsBuddyReaction.COMPLETED
        previous * BigInteger.valueOf(2) < targetValue &&
            current * BigInteger.valueOf(2) >= targetValue -> SavingsBuddyReaction.HALFWAY
        else -> SavingsBuddyReaction.CONTRIBUTED
    }
}

internal fun showSavingsBuddyReaction(context: Context, eventId: String, reaction: SavingsBuddyReaction) {
    if (!BuddyPreferencesStore.getInstance(context).state.value.enabled) return
    BuddyRuntimeHolder.getInstance(context).homeController.dispatch(
        BuddyEvent.SavingsReaction(eventId, reaction.clipId)
    )
}
