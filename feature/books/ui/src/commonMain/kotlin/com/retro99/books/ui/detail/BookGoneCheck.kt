package com.retro99.books.ui.detail

import com.retro99.base.result.AppError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Book details leave when a book they showed is gone, but the book watch can miss a book for a
 * while: a cloud-only book drops out while Parrot Cloud's state or its file rows change in a
 * sync, however long that sync takes, and its row can lag the sync status. So a miss waits a short
 * settle (a sync about to start, a lagging row), then waits while a sync runs, then looks the book
 * up once: not found leaves, found stays. A removal this page started that finds a miss waiting
 * skips the rest of the settle but still waits while a sync runs (a removal that keeps the book can
 * miss it mid-sync too); it keeps no flag for later misses, since a removal that keeps the book
 * usually reports found before it finishes and a kept flag would skip the wait on the next sync.
 *
 * Remaining: the sync status also reports file transfers of other books as running, so a long
 * transfer holds a gone book's page open until it ends; and it reports Failed while a sync runs if
 * a transfer has an error, so that sync is not waited for. A look-up error other than not found
 * keeps the page until the book watch emits again.
 */
internal class BookGoneCheck(
    private val scope: CoroutineScope,
    private val syncRunning: Flow<Boolean>,
    private val lookUpAgain: suspend () -> AppError?,
    private val onGone: () -> Unit,
) {
    private var job: Job? = null

    fun missed() = lookUp(settle = true)

    fun found() {
        job?.cancel()
        job = null
    }

    /** A removal this page started has finished: a miss already waiting skips the rest of the settle. */
    fun removalFinished() {
        if (job?.isActive != true) return
        found()
        lookUp(settle = false)
    }

    private fun lookUp(settle: Boolean) {
        if (job?.isActive == true) return
        job = scope.launch {
            if (settle) delay(SETTLE_MILLIS)
            syncRunning.first { running -> !running }
            if (lookUpAgain() is AppError.NotFoundError) onGone()
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 2_000L
    }
}
