package com.retro99.reader.ui.reader

/**
 * How long after the setup started (the reader opened) a Play press is still acted on (QA-BUG-0882). It guards a setup that
 * hangs, so that a press from minutes ago never starts reading; it is not a guess at how fast a phone is. A limit counted from
 * the press made a slow phone lose it: a setup that took 6 s after a press at 0.5 s started nothing. Measured on the Galaxy S24,
 * cold start, the smoke book: the dock shows 2.5 to 4.5 s after launch (Mac under load 20) and the press waited 1.06 to 1.44 s
 * (`ui.earlyPlay waitedMs`); 20 s is four times the slowest dock.
 */
internal const val EARLY_PLAY_LIMIT_MS = 20_000L

/**
 * A Play press that came before read aloud was set up on a freshly opened book (QA-BUG-0882): the dock shows Play at once,
 * the voices are listed a moment later, and a press in between used to reach nobody. It is kept and acted on when the
 * setup is done. A second press while it waits changes nothing: one start, however many impatient taps.
 */
internal class EarlyPlayPress(private val limitMs: Long = EARLY_PLAY_LIMIT_MS, private val setupStartedAtMs: Long = 0L) {
    private var source: ListenSource? = null
    private var pressedAt = 0L

    fun remainingMs(nowMs: Long): Long = limitMs - (nowMs - setupStartedAtMs)

    /** A Play press for [source] at [nowMs] while the voices are not set up. */
    fun pressed(source: ListenSource, nowMs: Long) {
        this.source = source
        pressedAt = nowMs
    }

    /** Milliseconds the press has waited at [nowMs]; null when none waits. */
    fun waitedMs(nowMs: Long): Long? = source?.let { nowMs - pressedAt }

    /**
     * The setup is done as [source] at [nowMs]: true once when a press for that source is waiting and the setup took no longer
     * than the limit from its own start. A later setup, or one for another source, starts nothing; the press is spent either way.
     */
    fun setUp(source: ListenSource, nowMs: Long): Boolean {
        waitedMs(nowMs) ?: return false
        val pressedFor = this.source
        clear()
        return pressedFor == source && remainingMs(nowMs) >= 0
    }

    /** The press is given up: Stop, the sheet dismissed, another source, the book left. */
    fun clear() {
        source = null
    }
}
