package com.retro99.base.ui.compose

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * A page with unsaved input (the catalogue form) asks before anything leaves it. The page sets [ask] while it holds input;
 * the host passes every leaving action that bypasses the page's own Back (site-header links) through [guarded].
 */
class LeaveGuard {
    /**
     * Shows the page's question: [proceed] runs the action if the person agrees to discard, [keep] runs if they keep editing.
     * Returns true when the action was taken over (asked, or held back), false when there is nothing to ask.
     */
    var ask: ((proceed: () -> Unit, keep: () -> Unit) -> Boolean)? = null

    private var proceeding = false

    /**
     * Runs [action] once: at once when nothing is asked, else after the person agrees. An accepted action may itself pass
     * through [guarded] (a tab link that switches tab, then shows a page); that inner call does not ask again.
     */
    fun guarded(action: () -> Unit) = guarded({}, action)

    /** As [guarded], and [onKeep] runs when the person keeps editing instead. */
    fun guarded(onKeep: () -> Unit, action: () -> Unit) {
        if (proceeding) return action()
        val run = { proceeding = true; try { action() } finally { proceeding = false } }
        if (ask?.invoke(run, onKeep) != true) run()
    }
}

val LocalLeaveGuard = staticCompositionLocalOf<LeaveGuard?> { null }
