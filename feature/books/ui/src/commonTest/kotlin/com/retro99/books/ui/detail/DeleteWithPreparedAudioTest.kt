package com.retro99.books.ui.detail

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.reader.domain.tts.PreparedAudioStorage
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** RA-42: a book's queue rows go only once the book has; a failed delete keeps its queue going. */
class DeleteWithPreparedAudioTest {
    private val calls = mutableListOf<String>()

    /** The wait for the book's run to stop; swallowed as the platform storages swallow it. */
    private var holdWait: suspend () -> Unit = {}
    private val storage = object : PreparedAudioStorage {
        override suspend fun totalBytes() = 0L
        override suspend fun deleteAll() = Unit
        override suspend fun stopPreparing(libraryBookId: String) {
            calls += "stop $libraryBookId"
            runCatching { holdWait() }
        }
        override suspend fun resumePreparing(libraryBookId: String) { calls += "resume $libraryBookId" }
        override suspend fun deleteBook(libraryBookId: String) { calls += "delete audio and rows $libraryBookId" }
    }

    @Test fun `the run stops first and the rows and audio go after the book`() = runTest {
        deleteWithPreparedAudio(storage, "book-1") { calls += "delete book"; Ok(Unit) }

        assertEquals(listOf("stop book-1", "delete book", "delete audio and rows book-1"), calls)
    }

    @Test fun `a delete that fails keeps the book's queue and lets it carry on`() = runTest {
        deleteWithPreparedAudio(storage, "book-1") { calls += "delete book"; Err(AppError.UnknownError(Throwable("disk"))) }

        assertEquals(listOf("stop book-1", "delete book", "resume book-1"), calls)
    }

    // RA-42 round 3: a held book is let go of whatever ends the delete.
    @Test fun `leaving the screen during the wait lets the book's queue carry on`() = runTest {
        holdWait = { awaitCancellation() }
        val deleting = launch {
            deleteWithPreparedAudio(storage, "book-1") { calls += "delete book"; delay(1); Ok(Unit) }
        }
        runCurrent()

        deleting.cancel()
        deleting.join()

        assertEquals(listOf("stop book-1", "delete book", "resume book-1"), calls)
    }

    @Test fun `a delete that throws lets the book's queue carry on`() = runTest {
        assertFailsWith<IllegalStateException> {
            deleteWithPreparedAudio<Unit>(storage, "book-1") { calls += "delete book"; error("database") }
        }

        assertEquals(listOf("stop book-1", "delete book", "resume book-1"), calls)
    }
}
