package com.retro99.reader.ui.reader

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.retro99.base.ui.replay.noSessionReplay
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/**
 * What ReaderScreen wraps its page in, for a reader the user sees and for Home's hidden Listen alike (QA-BUG-0860, round 4
 * item 6, tested in HiddenListenHostTest): the system Back handler (the hardware Back closes the reader after saving the audio place)
 * and the page's semantics. A [host] that is hidden registers no Back handler, so Back stays the app's, and clears the page's
 * semantics, so TalkBack reads nothing of a page nobody sees.
 */
@Composable
internal fun ReaderHostFrame(host: ReaderHostBehaviour, onSystemBack: () -> Unit, content: @Composable () -> Unit) {
    if (host.registersBackHandler) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = onSystemBack,
        )
    }
    // The clear strips the text a recording blanks by, so the mask stands in front of it (ClearedSemanticsGuardTest).
    Box(if (host.exposedToAccessibility) Modifier else Modifier.noSessionReplay().clearAndSetSemantics { }) { content() }
}

/** The page's box that takes the keyboard (page keys): focused when the reader is shown to the user, never for a hidden one. */
@Composable
internal fun ReaderKeyBox(host: ReaderHostBehaviour, onKeyEvent: (KeyEvent) -> Boolean, content: @Composable BoxScope.() -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        if (host.requestsFocus) focusRequester.requestFocus()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .focusRequester(focusRequester)
            .then(if (host.requestsFocus) Modifier.focusable() else Modifier)
            .onKeyEvent(onKeyEvent),
        content = content,
    )
}
