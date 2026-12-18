package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.model.LocatorState

/** How the page came to move: a swipe, tap, scroll or volume key, or a deliberate go-to (QA-BUG-0724). */
internal enum class NavigationKind { SWIPE, JUMP }

/** Where Play starts. */
internal sealed interface PlayStart {
    /** Nothing is held (a stop, or never paused): read from the page shown. */
    data object FromPage : PlayStart

    /** The voice stopped in chapter [href]: resume its sentence, and the page goes back to it from [readerWas]. */
    data class ResumeVoice(val href: String, val readerWas: LocatorState?) : PlayStart

    /** A jump while paused moved the start to [spot]: the page goes back there from [readerWas], and reading starts from it. */
    data class FromJump(val spot: LocatorState, val readerWas: LocatorState?) : PlayStart
}

/**
 * The rule for Play after a pause (QA-BUG-0724). A swipe never moves where the voice stopped; a jump does, and after it
 * the start stays at the jump, whatever the reader swipes to next. A stop holds nothing, so Play reads the page shown.
 */
internal class PausedPlayStart {
    private var jump: LocatorState? = null
    private var awaitingLanding = false

    /** A jump is held: a later report of the same jump (it is reported by each layer it passes) is still that jump. */
    val hasJump: Boolean get() = jump != null || awaitingLanding

    /** A jump was reported while no page was known: the first place it lands on is the jump. */
    fun expectJump() {
        awaitingLanding = true
    }

    /**
     * The page moved to [spot] by [kind]; [heldAt] is the chapter the voice is held in now (null: nothing held, a stop).
     * A jump reported again (a landing that reports several places) moves the start to its latest.
     */
    fun navigated(kind: NavigationKind, spot: LocatorState, heldAt: String?) {
        if (kind == NavigationKind.JUMP && (heldAt != null || hasJump)) {
            jump = spot
            awaitingLanding = false
        }
    }

    /**
     * Where Play starts: [heldAt] is the chapter the voice is held in now (null: a stop, or a start in the page), [page]
     * the page shown, which the start reports as where the reader had been.
     */
    fun playStart(heldAt: String?, page: LocatorState?): PlayStart {
        jump?.let { return PlayStart.FromJump(it, page) }
        return if (heldAt != null) PlayStart.ResumeVoice(heldAt, page) else PlayStart.FromPage
    }

    /** A reading started or the voice stopped: nothing of an earlier pause is held. */
    fun clear() {
        jump = null
        awaitingLanding = false
    }
}

/** Play took the page back to chapter [toHref] from [readerWas], where the reader had left it (QA-BUG-0724). */
data class PlayWentBack(val toHref: String, val readerWas: LocatorState, val toJump: Boolean)
