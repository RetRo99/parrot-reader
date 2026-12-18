package com.retro99.base.ui.compose

import androidx.compose.runtime.Composable

/**
 * True while a touch screen reader (TalkBack) is on. Taps then go to the screen reader, not to
 * the app's own tap zones. Compose's recommended timeout cannot tell: on Android 10+ it returns
 * the user's "Time to take action" setting, not "never", with TalkBack on.
 */
@Composable
expect fun rememberScreenReaderOn(): Boolean
