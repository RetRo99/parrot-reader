package com.retro99.reader.ui.navigator

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private const val ARRIVAL_TIMEOUT_MS = 5_000L

/**
 * Runs [go] to a place in resource [target], starting from resource [current]; [arrivals] is the
 * resource Readium reports the reader in. Readium 3.4.0's pager answers a change of resource like
 * a swipe (an earlier resource opens on its last page) and that sometimes wins over the place
 * (QA F3). A second go() once the resource has arrived moves no pager, so it lands.
 */
internal suspend fun goAcrossResources(
    target: String,
    current: String?,
    arrivals: Flow<String>,
    settle: suspend () -> Unit = {},
    go: suspend () -> Unit,
) {
    go()
    if (current != target) {
        withTimeoutOrNull(ARRIVAL_TIMEOUT_MS) { arrivals.first { it == target } } ?: return
        go()
    }
    settle()
}
