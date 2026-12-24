package com.moneylens.app.buddy

import java.time.Clock
import java.time.LocalDate

internal fun buddyToday(clock: Clock = Clock.systemDefaultZone()): LocalDate = LocalDate.now(clock)

internal fun buddyFreeSavingsPlan(question: String, today: LocalDate): String? =
    BuddySavingsConversation.advance(question, null, today)?.message