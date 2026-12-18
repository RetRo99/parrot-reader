package com.retro99.books.ui.list

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.retro99.base.IosNetworkPath

/** The app's one path monitor (QA-BUG-0344); unknown before its first update counts as not costly here. */
@Composable
internal actual fun rememberIsOnMobileData(): Boolean {
    val snapshot by IosNetworkPath.snapshot.collectAsState()
    return snapshot?.costly == true
}
