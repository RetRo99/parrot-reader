package com.retro99.books.domain.copy

import com.retro99.books.domain.model.links.BookLink
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** R1 step 3: a book is linked, never copied twice, and every copy is a new library book. */
class CopyJobDuplicatesTest {
    private val world = CopyJobWorld()

    private fun TestScope.copyJobs() =
        world.copyJobs(CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)))

    @Test
    fun aSourceAlreadyLinkedToALibraryCopyIsNotCopied() = runTest {
        val library = CopyKey(CopySource.Library, "lib-existing")
        world.links.links.value = listOf(BookLink("link-1", setOf(STORYTELLER_SOURCE, library)))

        val start = copyJobs().start(request())
        advanceUntilIdle()

        assertEquals(CopyStart.AlreadyLinked(library), start)
        assertTrue(world.jobs.all().isEmpty())
        assertTrue(world.calls.isEmpty())
    }

    @Test
    fun aSourceLinkedOnlyToOtherServersIsCopied() = runTest {
        val abs = CopyKey(CopySource.Audiobookshelf, "abs-1")
        world.links.links.value = listOf(BookLink("link-1", setOf(STORYTELLER_SOURCE, abs)))

        val start = copyJobs().start(request())
        advanceUntilIdle()

        assertTrue(start is CopyStart.Started)
        assertEquals(setOf(STORYTELLER_SOURCE, abs, CopyKey(CopySource.Library, "library-book-1")), world.links.links.value.single().members)
    }

    @Test
    fun aSecondStartWhileTheFirstCopyRunsReturnsTheSameJob() = runTest {
        world.fetcher.gate = CompletableDeferred()
        val copyJobs = copyJobs()
        val first = copyJobs.start(request())
        runCurrent()

        val second = copyJobs.start(request())

        assertEquals(first, second)
        assertEquals(1, world.jobs.all().size)
    }

    @Test
    fun theSameBytesAlreadyInTheLibraryAreLinkedNotCopiedAgain() = runTest {
        world.importer.booksByBytes[1_000] = "lib-same-bytes"
        val copyJobs = copyJobs()

        val start = copyJobs.start(request())
        advanceUntilIdle()

        val job = world.jobs.get((start as CopyStart.Started).jobId)
        assertEquals(CopyKey(CopySource.Library, "lib-same-bytes"), job?.targetKey)
        assertEquals(1, world.importer.booksByBytes.size, "no second library book")
        assertTrue("link:storyteller:st-uuid-1+library:lib-same-bytes" in world.calls)
        // The backup engine answers "already available" itself when Parrot Cloud has the bytes.
        assertTrue("upload:parrot-cloud:lib-same-bytes:ebook" in world.calls)
    }

    @Test
    fun theLinkIsWrittenAsSoonAsTheBookIsImportedBeforeTheBackup() = runTest {
        repeat(12) { world.transfers.failures += IllegalStateException("not synced") }

        copyJobs().start(request())
        advanceUntilIdle()

        assertEquals(
            setOf(STORYTELLER_SOURCE, CopyKey(CopySource.Library, "library-book-1")),
            world.links.links.value.single().members,
        )
        val importAt = world.calls.indexOfFirst { call -> call.startsWith("import:") }
        val linkAt = world.calls.indexOfFirst { call -> call.startsWith("link:") }
        val uploadAt = world.calls.indexOfFirst { call -> call.startsWith("upload:") }
        assertTrue(importAt < linkAt && linkAt < uploadAt, world.calls.toString())
    }

    @Test
    fun everyCopyIsANewLibraryBookNeverTheSourcesUuid() = runTest {
        val copyJobs = copyJobs()
        val abs = CopyKey(CopySource.Audiobookshelf, "abs-1")

        val first = copyJobs.start(request()) as CopyStart.Started
        advanceUntilIdle()
        world.fetcher.size = 2_000 // different bytes
        val second = copyJobs.start(request(source = abs)) as CopyStart.Started
        advanceUntilIdle()

        val firstTarget = world.jobs.get(first.jobId)?.targetKey
        val secondTarget = world.jobs.get(second.jobId)?.targetKey
        assertEquals(CopySource.Library, firstTarget?.source)
        assertNotEquals(firstTarget, secondTarget)
        assertNotEquals(STORYTELLER_SOURCE.id, firstTarget?.id)
        assertNotEquals(abs.id, secondTarget?.id)
        // Nothing of the source's id reaches the import: the staged file is named by the job.
        assertTrue(world.calls.filter { call -> call.startsWith("import:") }.none { call -> STORYTELLER_SOURCE.id in call || abs.id in call })
    }
}
