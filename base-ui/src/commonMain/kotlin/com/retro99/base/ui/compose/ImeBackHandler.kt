package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState

/**
 * With the soft keyboard up, the first Back only hides it (QA-BUG-0904: a sheet's window took the
 * Back and closed with the keyboard); the next Back reaches the sheet. [imeVisible] is a parameter
 * so a test can set it.
 */
@Composable
fun HideKeyboardOnBack(imeVisible: Boolean, onHide: () -> Unit) {
    // Composed only while the keyboard is up, so it registers after any handler already in the sheet and outranks it.
    if (imeVisible) {
        NavigationBackHandler(
            state = rememberNavigationEventState(NavigationEventInfo.None),
            onBackCompleted = onHide,
        )
    }
}

/** [HideKeyboardOnBack] for the window this is composed in; compose it inside a sheet's content. */
@Composable
fun HideKeyboardOnBack() {
    val keyboard = LocalSoftwareKeyboardController.current
    HideKeyboardOnBack(imeShown()) { keyboard?.hide() }
}
