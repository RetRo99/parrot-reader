package com.retro99.sync.data

import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncPhaseReporter

/**
 * A destination that can participate in the application-wide sync request.
 *
 * A destination returns null when it has no configured/authenticated target
 * for the current profile. This lets the coordinator preserve the result of
 * the existing cloud pass when optional server destinations are unavailable.
 */
interface SyncDestination {
    /** Who this destination is across releases and renames: what its saved state is kept under. A destination that [isolatesFailures] must override it (the label can be renamed). */
    val id: String get() = label

    /** What the person calls this destination, for [com.retro99.sync.domain.SyncRepository.observeDestinationIssues]. */
    val label: String get() = "Sync"

    /**
     * True for a destination that is an extra and not the library's sync (KOReader sync): its failure, or its server
     * being offline, is reported on its own and never changes the run's result or status, so nothing retries the whole
     * run (connectivity retries, the recovery worker) on its account. Its completed work still counts.
     */
    val isolatesFailures: Boolean get() = false

    /**
     * Where an isolated destination reports trouble that appears between runs (a slow answer failing after the open gave up
     * waiting for it). The coordinator sets it once; the message replaces the destination's earlier one, and null
     * says it has nothing to report any more (its account was removed).
     */
    fun onIssue(listener: (String?) -> Unit) {}

    suspend fun execute(
        request: SyncRequest,
        reportPhase: SyncPhaseReporter,
    ): SyncResult?
}
