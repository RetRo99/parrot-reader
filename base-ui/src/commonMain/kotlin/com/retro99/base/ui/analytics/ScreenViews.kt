package com.retro99.base.ui.analytics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import com.retro99.analytics.api.AppScreen
import com.retro99.analytics.api.ScreenNavigationMethod
import com.retro99.analytics.api.ScreenViewTracker

/**
 * The app's one [ScreenViewTracker], provided by the root navigation. Null in previews, tests and
 * hosts that do not report screens; then the report calls below do nothing.
 */
val LocalScreenViewTracker = staticCompositionLocalOf<ScreenViewTracker?> { null }

/**
 * False inside a navigation entry that is composed but not the top of its back stack: the page
 * under a predictive back gesture, or under a sheet. Reports there wait until it is the top.
 */
private val LocalIsCurrentScreenEntry = compositionLocalOf { true }

/**
 * Marks [content] as a navigation entry that is the top of its back stack ([isCurrent]) or not.
 * Nested layers combine: an entry is current only when every layer around it is.
 */
@Composable
fun ScreenViewEntry(isCurrent: Boolean, content: @Composable () -> Unit) {
    val current = LocalIsCurrentScreenEntry.current && isCurrent
    CompositionLocalProvider(LocalIsCurrentScreenEntry provides current, content = content)
}

/**
 * Reports [screen] as the visible page once per [key]: a recomposition or a rotation with the same
 * key sends nothing, and nothing is sent while the entry is not the top ([ScreenViewEntry]).
 * [inferred] is how the caller's own back stack says the page was reached.
 */
@Composable
fun ReportScreenView(
    screen: AppScreen,
    key: Any = screen,
    inferred: ScreenNavigationMethod? = null,
) {
    val tracker = LocalScreenViewTracker.current ?: return
    val isCurrent = LocalIsCurrentScreenEntry.current
    LaunchedEffect(tracker, key, isCurrent) {
        if (isCurrent) tracker.show(screen, key, inferred)
    }
}

/**
 * Reports the top of a navigation layer's [backStack] as [screen] once per [key], and works out
 * how it was reached from the stack it saw before: Back when that stack was popped to this one,
 * Tab when [stackId] (the tab) changed, else Open. [screen] null means the page is not one
 * [AppScreen] lists; it then counts as part of the page before it and nothing is sent.
 */
@Composable
fun ReportScreenView(
    screen: AppScreen?,
    key: Any,
    backStack: List<Any?>,
    stackId: Any? = null,
) {
    val tracker = LocalScreenViewTracker.current ?: return
    val seen = remember { SeenStack() }
    val isCurrent = LocalIsCurrentScreenEntry.current
    LaunchedEffect(tracker, key, isCurrent) {
        if (!isCurrent) return@LaunchedEffect
        val inferred = when {
            seen.stack == null -> null
            seen.stackId != stackId -> ScreenNavigationMethod.Tab
            else -> ScreenNavigationMethod.between(seen.stack, backStack)
        }
        if (screen != null) tracker.show(screen, key, inferred)
        seen.stack = backStack.toList() // a copy: the caller's list may be a live one
        seen.stackId = stackId
    }
}

private class SeenStack {
    var stack: List<Any?>? = null
    var stackId: Any? = null
}

/**
 * Reports a sheet or panel listed in [AppScreen] while it is open over the page; null when none
 * is. Closing it reports the page under it again, reached by Back.
 */
@Composable
fun ReportScreenOverlay(screen: AppScreen?) {
    val tracker = LocalScreenViewTracker.current ?: return
    val isCurrent = LocalIsCurrentScreenEntry.current
    LaunchedEffect(tracker, screen, isCurrent) {
        if (!isCurrent) return@LaunchedEffect
        if (screen != null) tracker.showOverlay(screen) else tracker.closeOverlay()
    }
}
