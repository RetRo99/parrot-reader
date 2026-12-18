package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsTrace
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import com.retro99.base.ui.compose.GuideEvents
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the reader does with a tap on the page while read aloud may turn two taps into a double tap (QA-BUG-0891). */
internal enum class ZoneTapStep {
    /** Run the tap's action at once; double taps are not told apart. */
    NOW,

    /** Run it at once, and take it back if a second tap follows within the window. */
    NOW_UNDOABLE,

    /** Hold it for the window; a second tap drops it. */
    AFTER_WINDOW,

    /** The second tap of a double tap whose first is still held: drop the first. */
    DOUBLE,

    /** The second tap of a double tap whose first already ran: take the first back. */
    DOUBLE_UNDO,
}

/**
 * The decision for one tap. [undoable]: the tap only shows or hides the bars, so it can run at once and be taken back (a
 * page turn cannot: the second tap would land on another page). [lastRanNow]: the tap before it ran at once and has not
 * been taken back.
 */
internal fun planZoneTap(
    detectDoubleTaps: Boolean,
    sinceLastTapMs: Long,
    windowMs: Int,
    undoable: Boolean,
    lastRanNow: Boolean,
): ZoneTapStep = when {
    !detectDoubleTaps -> ZoneTapStep.NOW
    sinceLastTapMs < windowMs -> if (lastRanNow) ZoneTapStep.DOUBLE_UNDO else ZoneTapStep.DOUBLE
    undoable -> ZoneTapStep.NOW_UNDOABLE
    else -> ZoneTapStep.AFTER_WINDOW
}

/** The pause before the bars start to fade, while double taps are told apart: a show or hide taken back by a double tap is not seen. */
internal const val BARS_FADE_DELAY_MS = 120

/** How long the bars take to fade and slide, after the delay. */
internal const val BARS_FADE_MS = 220

/**
 * Whether a tap that [onlyMovesBars] runs at once and is taken back by a double tap. E-ink has no fade to hide the take-back in,
 * and TalkBack has no such taps: both keep the old wait.
 */
internal fun barsTapRunsAtOnce(onlyMovesBars: Boolean, isEink: Boolean, screenReaderOn: Boolean): Boolean =
    onlyMovesBars && !isEink && !screenReaderOn

/**
 * Delay before the bars' fade starts: only where a bars tap runs at once and a double tap can take it back, so never with
 * TalkBack (no tap zones, no double tap to wait for) or on e-ink (no fade), and not when double taps are not told apart.
 */
internal fun barsFadeDelayMs(detectDoubleTaps: Boolean, isEink: Boolean, screenReaderOn: Boolean): Int =
    if (detectDoubleTaps && barsTapRunsAtOnce(onlyMovesBars = true, isEink = isEink, screenReaderOn = screenReaderOn)) BARS_FADE_DELAY_MS else 0

/**
 * Whether the overlay pulls hidden bars up by itself: a sleep-timer prompt does. A read-aloud start on its way does not: a
 * sentence double tap starts one with the bars hidden, and bars rising 0.3 s later are the late bars it must not show
 * ([barsHeldByStart] only keeps shown bars from hiding meanwhile).
 */
internal fun barsForcedUp(startPending: Boolean, sleepPrompt: Boolean): Boolean = sleepPrompt

/** A start on its way keeps bars that are shown from hiding by themselves. */
internal fun barsHeldByStart(startPending: Boolean): Boolean = startPending

/** Whether the bars stay up whatever the idle timer says: a coach mark pointing at one of their controls holds them (QA-BUG-2710). */
internal fun controlsHeld(
    hovered: Boolean, toolbarFocused: Boolean, panelFocused: Boolean, windowHeld: Boolean, scrubbing: Boolean, tipShowing: Boolean,
): Boolean = hovered || toolbarFocused || panelFocused || windowHeld || scrubbing || tipShowing

/** Whether a page tap really moves the bars: not the find bar's toggle, not with the bars pinned, not a hide when they are already hidden. */
internal fun tapMovesBars(action: PageTap, searchActive: Boolean, persistentControls: Boolean, barsVisible: Boolean): Boolean =
    !searchActive && !persistentControls && (action == PageTap.TOGGLE_BARS || (action == PageTap.HIDE_BARS && barsVisible))

/**
 * Tells the guide that a page tap moved the bars, once the tap is final: a tap that ran at once can still be taken back by a
 * double tap within [windowMs], so its dismissal waits that long and [undone] cancels it. A page-turn tap never reaches it:
 * the tip and bars stay up until Got it (a deliberate change).
 */
internal class BarsTapTip(private val guide: GuideEvents, private val scope: CoroutineScope) {
    private var pending: Job? = null

    fun tapped(movesBars: Boolean, undoable: Boolean, windowMs: Long) {
        if (!movesBars) return
        pending?.cancel()
        if (!undoable || windowMs <= 0) { pending = null; guide.tipTapped(); return }
        pending = scope.launch { delay(windowMs); guide.tipTapped() }
    }

    fun undone() { pending?.cancel(); pending = null }
}

/** The bars as they were before a tap that ran at once: shown or not, and when they were last used (the auto-hide clock). */
internal data class BarsBefore(val visible: Boolean, val lastInteractionMs: Long)

/** Remembers the bars before the last tap that may be taken back; [takeBack] gives them once, null when there is nothing to take back. */
internal class BarsTapUndo {
    private var before: BarsBefore? = null

    fun ran(visible: Boolean, lastInteractionMs: Long) {
        before = BarsBefore(visible, lastInteractionMs)
    }

    fun takeBack(): BarsBefore? = before.also { before = null }
}

/** How long a tap waits for the page to say whether it landed on a saved mark (a few ms on a phone, 76 at most in QA-BUG-2700's walks). Raised to 600 for slow E-ink phones, where no timing exists. */
internal const val SAVED_TAP_CHECK_MS = 600L

/**
 * Whether the page says the tap landed on a saved mark ([check] returns what to do about it, or null for no mark). The answer comes from the page's WebView and may never come (Readium
 * waits for the page to finish loading first), so a page that is silent for [SAVED_TAP_CHECK_MS] counts as "no mark": the tap
 * goes on to its zone instead of being lost while swipes still turn pages (QA-BUG-2700).
 */
internal suspend fun savedTapHit(check: suspend () -> (() -> Unit)?): Boolean {
    val hit = withTimeoutOrNull(SAVED_TAP_CHECK_MS) { check() ?: NO_MARK }
    if (hit == null) TtsTrace.log("tap.content.timeout", "afterMs" to SAVED_TAP_CHECK_MS)
    // What the mark does runs here, after the wait: an answer at the bound must not open the mark and also run the zone's action.
    if (hit == null || hit === NO_MARK) return false
    hit()
    return true
}

private val NO_MARK: () -> Unit = {}

/**
 * What the page says about a press that ended after a long hold: whether it landed on a link, footnote or image
 * ([onInteractive]), the text selected now ([selection]) and the text selected when the finger went down ([selectionAtDown]).
 */
@Serializable
internal data class PagePress(val onInteractive: Boolean, val selection: String, val selectionAtDown: String) {
    /** A selection the press started: one that was already there before it does not count. */
    val selectionStarted: Boolean get() = selection.isNotEmpty() && selection != selectionAtDown
}

/** Whether a press held past the long-press timeout still acts as a tap (QA-BUG-2700): [probe] asks the page, within the bound. */
internal suspend fun longPressActsAsTap(probe: suspend () -> PagePress?): Boolean {
    val press = withTimeoutOrNull(SAVED_TAP_CHECK_MS) { probe() }
    val acts = press != null && !press.onInteractive && !press.selectionStarted
    TtsTrace.log("tap.longPress", *longPressTraceFields(press, acts))
    return acts
}

/** The fields a long press logs: what the page answered and what was decided, never the page's text. */
internal fun longPressTraceFields(press: PagePress?, acts: Boolean): Array<Pair<String, Any?>> =
    arrayOf(
        "answered" to (press != null),
        "onInteractive" to press?.onInteractive,
        "selectionStarted" to press?.selectionStarted,
        "acts" to acts,
    )
