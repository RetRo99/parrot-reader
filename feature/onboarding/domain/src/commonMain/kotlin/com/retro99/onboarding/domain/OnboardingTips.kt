package com.retro99.onboarding.domain

data class TipsSnapshot(val finished: Boolean, val skipped: Boolean, val tipsSeen: List<StepId>, val variant: Variant? = null)

data class TipCard(val tip: StepId, val seen: Boolean)

/** Spec 2: the three "learn as you go" tips, opened from the library. */
object OnboardingTips {
    val all = listOf(StepId.Notes, StepId.Tour, StepId.Cloud)

    /** Only people who went through setup see cards; they go once every tip has been seen. */
    fun cards(snapshot: TipsSnapshot?): List<TipCard> {
        if (snapshot == null || !(snapshot.finished || snapshot.skipped)) return emptyList()
        val cards = all.map { TipCard(it, it in snapshot.tipsSeen) }
        return if (cards.all { it.seen }) emptyList() else cards
    }
}
