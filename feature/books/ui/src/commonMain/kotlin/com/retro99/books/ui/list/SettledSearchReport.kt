package com.retro99.books.ui.list

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Reports a search once it has settled (QA-BUG-2206): the screen offers a key (query, filters, count) on
 * every keystroke and every books emission, and only the last one that stays for [settleMs] goes out,
 * and only if it differs from the one reported before. [flush] reports at once (a result was opened).
 */
internal class SettledSearchReport<K : Any>(
    private val scope: CoroutineScope,
    private val settleMs: Long,
    private val report: (K) -> Unit,
) {
    private var last: K? = null
    private var pending: Job? = null

    fun offer(key: K) {
        pending?.cancel()
        pending = scope.launch {
            delay(settleMs)
            fire(key)
        }
    }

    fun flush(key: K) {
        pending?.cancel()
        fire(key)
    }

    /** A new search session: the same key reports again. */
    fun reset() {
        pending?.cancel()
        last = null
    }

    private fun fire(key: K) {
        if (key == last) return
        last = key
        report(key)
    }
}
