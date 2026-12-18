package com.retro99.books.ui.list

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.books.domain.model.BookHome
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.queue.AudiobookQueue
import com.retro99.reader.domain.queue.FixedQueueProfile
import com.retro99.reader.domain.queue.QueuedAudiobook
import com.retro99.reader.domain.tts.PreparedAudioStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Select mode, Select all and the library's bulk Delete (web-ux-check 02-library #1, #3, #10). */
class BulkDeleteTest {
    private val local = libraryBook("a", "Alpha", localPath = "/books/a.epub", remote = "None")
    private val local2 = libraryBook("b", "Beta", localPath = "/books/b.epub", remote = "None")
    private val cloud = libraryBook("c", "Gamma", localPath = null, remote = "Available", cloudFileId = "f-c")
    private val library = BooksListViewState(books = listOf(local, local2, cloud), isLoading = false)

    @Test
    fun `Select enters selection mode with nothing picked`() {
        val selecting = library.enteringSelection()
        assertTrue(selecting.isSelecting)
        assertEquals(emptySet(), selecting.shownPicks())
    }

    @Test
    fun `a tap in selection mode toggles the book and unticking the last keeps the mode`() {
        val one = library.enteringSelection().toggling("a")
        assertEquals(setOf("a"), one.shownPicks())
        val none = one.toggling("a")
        assertTrue(none.isSelecting)
        assertEquals(emptySet(), none.shownPicks())
    }

    @Test
    fun `Select all picks every shown book and then Deselect all clears them and keeps the mode`() {
        val all = library.enteringSelection().toggling("a").withAllShownToggled()
        assertTrue(all.allShownPicked)
        assertEquals(setOf("a", "b", "c"), all.shownPicks())
        val cleared = all.withAllShownToggled()
        assertFalse(cleared.allShownPicked)
        assertTrue(cleared.isSelecting)
        assertEquals(emptySet(), cleared.shownPicks())
    }

    @Test
    fun `only books with a Delete or a Remove from Parrot Cloud are removable`() {
        val nothing = libraryBook("d", "Delta", localPath = null, remote = "None")
        assertEquals(listOf(local, cloud), listOf(local, nothing, cloud).removable())
    }

    @Test
    fun `bulk delete deletes local books from the device and removes cloud books from Parrot Cloud`() = runTest {
        val calls = mutableListOf<String>()
        val failed = removeBooks(
            listOf(local, cloud),
            deleteFromDevice = { book -> calls += "device ${book.libraryBookId}"; Ok(Unit) },
            removeFromParrotCloud = { id, types -> calls += "cloud $id $types" },
            preparedAudio = PreparedAudioStorage.None,
        )
        assertEquals(emptySet(), failed)
        assertEquals(listOf("device a", "cloud c [ebook]"), calls)
    }

    @Test
    fun `a failure is reported for that book and the rest still go`() = runTest {
        val calls = mutableListOf<String>()
        val failed = removeBooks(
            listOf(local, local2, cloud),
            deleteFromDevice = { book ->
                calls += "device ${book.libraryBookId}"
                if (book.uuid == "a") Err(AppError.UnknownError(Throwable("disk"))) else Ok(Unit)
            },
            removeFromParrotCloud = { id, _ -> calls += "cloud $id"; error("offline") },
            preparedAudio = PreparedAudioStorage.None,
        )
        assertEquals(setOf("a", "c"), failed)
        assertEquals(listOf("device a", "device b", "cloud c"), calls)
    }

    @Test
    fun `a device delete that throws counts as that book failing and the rest still go`() = runTest {
        val calls = mutableListOf<String>()
        val failed = removeBooks(
            listOf(local, local2, cloud),
            deleteFromDevice = { book ->
                calls += "device ${book.libraryBookId}"
                if (book.uuid == "a") error("disk") else Ok(Unit)
            },
            removeFromParrotCloud = { id, _ -> calls += "cloud $id" },
            preparedAudio = PreparedAudioStorage.None,
        )
        assertEquals(setOf("a"), failed)
        assertEquals(listOf("device a", "device b", "cloud c"), calls)
    }

    @Test
    fun `a delete that removed every pick ends selection mode with a Deleted notice`() {
        val done = library.enteringSelection().toggling("a").toggling("b").afterBulkDelete(removed = listOf(local, local2), failed = emptyList())
        assertFalse(done.isSelecting)
        assertEquals(emptySet(), done.selectedBookUuids)
        assertEquals(BulkNotice.Deleted(books = 2, failedTitles = emptyList()), done.bulkNotice)
    }

    @Test
    fun `after a delete the picks stay minus the books removed and the notice names the failed`() {
        // "a" failed, "c" could not be deleted here, "h" is hidden by a filter: all three stay picked.
        val done = library.withSelection(setOf("a", "b", "c", "h")).afterBulkDelete(removed = listOf(local2), failed = listOf(local))
        assertTrue(done.isSelecting)
        assertEquals(setOf("a", "c", "h"), done.selectedBookUuids)
        assertEquals(BulkNotice.Deleted(books = 1, failedTitles = listOf("Alpha")), done.bulkNotice)
    }

    @Test
    fun `a delete runs on in the view model's scope after the selection is cleared and ends with its notice`() = runTest {
        var state = library.enteringSelection().toggling("a").toggling("b").toggling("c")
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        launchBulkDelete(
            listOf(local, local2, cloud),
            deleteFromDevice = { book ->
                calls += book.uuid
                if (book.uuid == "a") gate.await()
                Ok(Unit)
            },
            removeFromParrotCloud = { id, _ -> calls += id },
            preparedAudio = PreparedAudioStorage.None,
            update = { state = it(state) },
        )
        runCurrent()
        assertTrue(state.bulkDeleting)
        assertEquals(listOf("a"), calls)
        // The header X or Back while the first book is still going.
        state = state.copy(isSelecting = false, selectedBookUuids = emptySet())
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("a", "b", "c"), calls)
        assertFalse(state.bulkDeleting)
        assertFalse(state.isSelecting)
        assertEquals(BulkNotice.Deleted(books = 3, failedTitles = emptyList()), state.bulkNotice)
    }

    @Test
    fun `books a bulk delete removed leave the Up next queue and one that failed stays`() = runTest {
        val queue = AudiobookQueue(InMemoryPreferences(), FixedQueueProfile())
        val kept = QueuedAudiobook("parrot", "kept")
        listOf("a", "b", "c").forEach { queue.add(QueuedAudiobook("parrot", it)) }
        queue.add(kept)
        launchBulkDelete(
            listOf(local, local2, cloud),
            deleteFromDevice = { book -> if (book.uuid == "a") Err(AppError.UnknownError(Throwable("disk"))) else Ok(Unit) },
            removeFromParrotCloud = { _, _ -> },
            preparedAudio = PreparedAudioStorage.None,
            update = {},
            queue = queue,
        )
        advanceUntilIdle()
        assertEquals(listOf(QueuedAudiobook("parrot", "a"), kept), queue.entries.value)
    }

    @Test
    fun `the confirm names up to three books then and N more`() {
        val more: (Int) -> String = { "$it more" }
        assertEquals("“A”", quotedTitles(listOf("A"), "and", more))
        assertEquals("“A” and “B”", quotedTitles(listOf("A", "B"), "and", more))
        assertEquals("“A”, “B” and “C”", quotedTitles(listOf("A", "B", "C"), "and", more))
        assertEquals("“A”, “B”, “C” and 2 more", quotedTitles(listOf("A", "B", "C", "D", "E"), "and", more))
    }

    private fun libraryBook(uuid: String, title: String, localPath: String?, remote: String, cloudFileId: String? = null) =
        BookUiModel.LibraryBook(
            uuid = uuid,
            serverId = "parrot",
            serverType = null,
            title = title,
            description = null,
            coverUrl = null,
            author = null,
            publicationDate = null,
            addedAt = "2026-10-19",
            lastOpenedAt = null,
            home = BookHome.ThisDevice,
            mediaResources = listOf(
                MediaResourceUiModel(
                    mediaType = "ebook",
                    localPath = localPath,
                    remoteAvailability = remote,
                    size = null,
                    contentHash = null,
                    contentHashAlgorithm = null,
                    cloudBookFileId = cloudFileId,
                ),
            ),
        )
}
