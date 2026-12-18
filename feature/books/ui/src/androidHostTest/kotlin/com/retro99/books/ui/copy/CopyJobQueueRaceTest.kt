package com.retro99.books.ui.copy

import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobQueue
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyKeepAlive
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread
import kotlin.test.assertTrue

/**
 * R2c fix round 2, E1: at a cold start the in-front collector and the resume run on different
 * threads. A copy launched while Parrot was not yet in front is either started at once or taken by
 * the setInFront(true) racing it, never left held. Real threads (JVM), so the interleaving happens.
 */
class CopyJobQueueRaceTest {
    private val request = CopyRequest(
        source = CopyKey(CopySource.Library, "lib-1"),
        sourceServerId = "parrot-cloud",
        sourceFilePath = "",
        mediaType = "ebook",
        title = "A Book",
        sizeBytes = null,
        localProfileId = "p",
        target = CopySource.Storyteller,
        targetServerId = "st-1",
    )
    private val job = CopyJob(jobId = "job-1", request = request, state = CopyJobState.Queued, createdAt = "t", updatedAt = "t")

    @Test
    fun aLaunchRacingSetInFrontTrueNeverLeavesTheCopyHeld() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            repeat(ROUNDS) { round ->
                val queue = CopyJobQueue(object : CopyKeepAlive { override fun start() = true })
                val ran = CompletableDeferred<Unit>()
                val barrier = CyclicBarrier(2)
                val launcher = thread { barrier.await(); queue.launch(scope, job) { ran.complete(Unit) } }
                val front = thread { barrier.await(); queue.setInFront(true) }
                launcher.join()
                front.join()
                val started = runBlocking { withTimeoutOrNull(2_000) { ran.await() } } != null
                assertTrue(started, "round $round: the copy was left held although Parrot is in front")
            }
        } finally {
            scope.cancel()
        }
    }

    private companion object {
        const val ROUNDS = 20_000
    }
}
