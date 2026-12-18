package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * QA-BUG-0463: the copies ran in whatever order their threads reached the lock, so a copy launched
 * second could take it first and the first one then never ended (CopyForegroundServiceTest hung).
 */
class CopyJobQueueOrderTest {
    private fun job(id: String) = CopyJob(
        jobId = id,
        request = CopyRequest(
            source = CopyKey(CopySource.Library, id),
            sourceServerId = "parrot-cloud",
            sourceFilePath = "",
            mediaType = "ebook",
            title = id,
            sizeBytes = null,
            localProfileId = "p",
            target = CopySource.Storyteller,
            targetServerId = "st-1",
        ),
        state = CopyJobState.Queued,
        createdAt = "t",
        updatedAt = "t",
    )

    @Test
    fun `copies run in the order they were launched however their threads race`() = runTest {
        repeat(500) { round ->
            val queue = CopyJobQueue(null)
            val ran = mutableListOf<String>()
            withContext(Dispatchers.Default) {
                val scope = CoroutineScope(SupervisorJob())
                val copies = listOf("a", "b", "c").map { id -> queue.launch(scope, job(id)) { ran += id } }
                copies.forEach { it.join() }
            }
            assertEquals(listOf("a", "b", "c"), ran, "round $round")
        }
    }
}
