package com.retro99.reader.ui.reader

import android.app.Activity
import android.view.ActionMode
import android.view.KeyEvent
import android.view.View
import co.touchlab.kermit.Logger

/**
 * The window's key dispatch. [viaViews] is the usual one (the Activity's own, through the view tree).
 *
 * QA-BUG-0807: the book page's WebView is a View inside the Compose tree; after a tap on the text it holds view focus while
 * Compose holds none, and Compose's root takes an unhandled Back as a focus move, pulls focus into itself and consumes the key.
 * The Activity then never saw the first Back after Play. So a Back goes straight to the Activity (its OnBackPressedDispatcher, so
 * ReaderBack and the sheets' handlers) only while a view that is not Compose's own, and not a text editor, holds focus
 * ([backBypassesViews]). Anything else, including Compose's own focus (ComicReader's Back key handler, a Compose text field
 * dropping its focus first), a text editor and an open primary action mode, goes through the view tree as always.
 * Popups, dialogs and sheets are their own windows and still get their Back first; an open keyboard still takes it first.
 */
fun Activity.dispatchKeyEventKeepingBack(
    event: KeyEvent,
    primaryActionMode: ActionMode? = null,
    press: BackPress = BackPress(),
    viaViews: (KeyEvent) -> Boolean,
): Boolean {
    if (event.keyCode != KeyEvent.KEYCODE_BACK) return viaViews(event)
    val toActivity = press.bypasses(event) { backBypassesViews(window.decorView.findFocus(), primaryActionMode) }
    Logger.withTag("BackPress").d { "keyCode=${event.keyCode} action=${event.action} repeatCount=${event.repeatCount} route=${if (toActivity) "activity" else "views"}" }
    if (!toActivity) return viaViews(event)
    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) onUserInteraction()
    return event.dispatch(this, window.decorView.keyDispatcherState, this)
}

/**
 * Where one Back press goes, decided on its ACTION_DOWN and kept for its repeats and its ACTION_UP (or a cancelled up), so a focus
 * change between down and up cannot split the press. An up with no remembered down follows the current rule.
 */
class BackPress {
    private var bypass: Boolean? = null

    /** Forget the remembered choice: the press this belonged to can no longer finish (window focus lost, Activity paused). */
    fun reset() { bypass = null }

    internal fun bypasses(event: KeyEvent, current: () -> Boolean): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) return current().also { bypass = it }
        val remembered = bypass
        if (event.action == KeyEvent.ACTION_UP) bypass = null
        return remembered ?: current()
    }
}

/** True when [focus] is a plain View (a WebView page) and nothing in the view tree has a Back of its own to run. */
internal fun backBypassesViews(focus: View?, primaryActionMode: ActionMode?): Boolean =
    focus != null && primaryActionMode == null && !focus.onCheckIsTextEditor() && !focus.isComposeRoot()

// Compose's root view class is internal; its name is stable across the androidx.compose.ui versions this app uses.
private fun View.isComposeRoot() = javaClass.name == "androidx.compose.ui.platform.AndroidComposeView"
