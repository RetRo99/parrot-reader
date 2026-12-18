package com.retro99.hardcover

import com.retro99.sync.data.SyncDestination
import com.retro99.sync.domain.SyncPhaseReporter
import com.retro99.sync.domain.SyncRequest
import com.retro99.sync.domain.SyncResult
import com.retro99.sync.domain.SyncTriggerReason
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

/**
 * Hardcover as one more destination of the app-wide sync request, like KOReader sync: its trouble is reported on its own and never
 * changes the library sync's result. Runs on close, background, foreground and the rest, never on a page turn.
 */
@Single(binds = [SyncDestination::class])
class HardcoverSyncDestination(
    @Provided private val service: HardcoverService,
) : SyncDestination {
    override val id = "hardcover"
    override val label = HARDCOVER_SYNC_LABEL
    override val isolatesFailures = true

    override fun onIssue(listener: (String?) -> Unit) {
        // Every change of the problem (a pass, a new token, a disconnect) is stored as a code, never as words: the screen translates it.
        service.problemSink = { problem -> listener(problem?.issueCode()) }
    }

    override suspend fun execute(request: SyncRequest, reportPhase: SyncPhaseReporter): SyncResult? {
        if (request.reason in WHILE_READING) return null
        return when (val pass = service.pass()) {
            HardcoverPass.Idle -> null
            is HardcoverPass.Sent -> SyncResult.Completed(pushedMutationCount = pass.books, pulledChangeCount = 0, pendingMutationCount = pass.pending)
            is HardcoverPass.Trouble ->
                if (pass.problem == HardcoverProblem.Offline) SyncResult.Offline(pass.pending) else SyncResult.Failed(pass.problem.issueCode())
        }
    }

    private companion object {
        /** Fired on every page turn: the place goes out when the book is closed or the app goes to the background. */
        val WHILE_READING = setOf(SyncTriggerReason.ROUTINE_PROGRESS, SyncTriggerReason.LOCAL_CHANGE)
    }
}

/** The destination's name in the sync issues (a map by label). */
const val HARDCOVER_SYNC_LABEL = "Hardcover"

/** What a sync issue holds for a Hardcover problem: a code, never words (the screen translates it). */
fun HardcoverProblem.issueCode(): String = "$ISSUE_PREFIX$name"

/** The problem a stored sync issue [code] names; null for none, and for text an older build kept. */
fun HardcoverProblem.Companion.ofIssue(code: String?): HardcoverProblem? =
    code?.removePrefix(ISSUE_PREFIX)?.takeIf { code.startsWith(ISSUE_PREFIX) }?.let { name -> HardcoverProblem.entries.firstOrNull { it.name == name } }

private const val ISSUE_PREFIX = "hardcover:"
