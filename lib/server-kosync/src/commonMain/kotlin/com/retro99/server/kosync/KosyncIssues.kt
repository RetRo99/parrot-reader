package com.retro99.server.kosync

import org.koin.core.annotation.Single
import kotlin.concurrent.Volatile

/**
 * Where the parts of KOReader sync that are not the sync run (the position mirror, the adapter's late answers, an account
 * removed) report trouble: one listener, set by the adapter's `onIssue`. A message replaces the last; null clears it.
 */
@Single
class KosyncIssues {
    private var listener: ((String?) -> Unit)? = null

    /** How many opens gave up waiting for the server with no answer yet (one per open, so a later open cannot clear another's wait). */
    @Volatile
    private var waiting: Int = 0

    /** An open gave up waiting for the server and its answer has not come yet: Pull now says "still checking". */
    val openStillWaiting: Boolean get() = waiting > 0

    // shortcut: read-modify-write is not atomic; opens give up on one dispatcher in practice, upgrade to an atomic if that changes.
    fun waitBegan() { waiting++ }

    fun waitEnded() { if (waiting > 0) waiting-- }

    fun listen(listener: (String?) -> Unit) {
        this.listener = listener
    }

    fun report(message: String?) {
        listener?.invoke(message)
    }
}
