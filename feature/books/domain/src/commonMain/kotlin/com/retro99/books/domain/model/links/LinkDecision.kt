package com.retro99.books.domain.model.links

import kotlin.time.Instant

enum class LinkDecisionType(val value: String, val syncs: Boolean = true) {
    /** "Not the same book": the pair is never suggested again. */
    Never("never"),

    /** "Skip": the pair is hidden for a while. */
    Skip("skip"),

    /**
     * A plain "Unlink" (or Undo): the pair may still be suggested, but a copy's file is never linked to it
     * again by itself. Kept on this device only: Parrot Cloud's decisions hold "never" and "skip".
     */
    Unlinked("unlinked", syncs = false),

    /** This device linked the pair itself, from a copy's file, so the person never touched that link. Local only. */
    AutoLinked("auto", syncs = false),
    ;

    /** True when a copy's file must not link this pair by itself (the person took it apart or said it is not one book). */
    val blocksAutoLink: Boolean get() = this == Never || this == Unlinked

    companion object {
        fun fromValue(value: String): LinkDecisionType? =
            entries.firstOrNull { entry -> entry.value == value }
    }
}

/** What the user decided about a suggested pair. [pairKey] comes from [pairKey]. */
data class LinkDecision(
    val pairKey: String,
    val type: LinkDecisionType,
    val decidedAt: Instant,
)
