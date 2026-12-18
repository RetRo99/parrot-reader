package com.retro99.books.ui.detail

import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopyStart
import com.retro99.books.domain.copy.StorytellerCopies
import com.retro99.books.domain.copy.StorytellerCopyTarget
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.DecideLinkUseCase
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.ui.links.FakeBookLinksRepository
import com.retro99.books.ui.links.fakeRepositoryProvider
import com.retro99.books.ui.links.fakeServerBook
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.server.api.ServerBook
import com.retro99.server.api.ServerType
import com.retro99.user.api.UserProfile
import com.retro99.user.api.UserRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** R2b: "Copy to…" for a library EPUB, to the active profile's Storyteller servers. */
@OptIn(ExperimentalCoroutinesApi::class)
class BookLibraryCopyViewModelTest {
    private val source = CopyKey(CopySource.Library, "lib-2")
    private val newBook = CopyKey(CopySource.Storyteller, "new-uuid")
    private val links = FakeBookLinksRepository()
    private val storyteller = FakeStorytellerCopies()
    private val abs = FakeAudiobookshelfCopies()
    private val opened = mutableListOf<Pair<String, String>>()

    // Entry and Target

    @Test
    fun `a library EPUB lists the signed-in Storyteller server with the ebook's size and Copy to shows`() =
        runViewModelTest {
            val classUnderTest = viewModel()

            classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), emptyList(), parrotActive = false))
            advanceUntilIdle()

            val state = classUnderTest.currentViewState()
            assertEquals(listOf(CopyServerTarget("st-1", "Storyteller", EBOOK_SIZE, ServerTargetStatus.Possible)), state.servers)
            assertTrue(state.hasTargets)
            assertTrue(state.fromLibrary)
            assertNull(state.target)
        }

    @Test
    fun `without a signed-in Storyteller server there is no Copy to`() = runViewModelTest {
        storyteller.targets.value = emptyList()
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), emptyList(), parrotActive = true))
        advanceUntilIdle()

        assertFalse(classUnderTest.currentViewState().hasTargets)
    }

    @Test
    fun `a library book without an ebook has no Storyteller target in this run`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(ebook = false), emptyList(), parrotActive = true))
        advanceUntilIdle()

        assertFalse(classUnderTest.currentViewState().hasTargets)
    }

    @Test
    fun `a narrated edition lists Storyteller and Audiobookshelf and never Parrot Cloud`() = runViewModelTest {
        abs.targets.value = listOf(AudiobookshelfCopyTarget("abs-1", "Shelf"))
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(type = "readaloud"), emptyList(), parrotActive = true))
        advanceUntilIdle()

        val state = classUnderTest.currentViewState()
        assertEquals(listOf("st-1", "abs-1"), state.servers.map { it.serverId })
        assertEquals(listOf(EBOOK_SIZE, EBOOK_SIZE), state.servers.map { it.sizeBytes })
        assertNull(state.target)
    }

    @Test
    fun `a narrated edition is copied as a readaloud`() = runViewModelTest {
        val classUnderTest = viewModel()
        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(type = "readaloud"), emptyList(), parrotActive = true))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("st-1"))
        advanceUntilIdle()

        assertEquals("readaloud", storyteller.started.single().first.mediaType)
    }

    @Test
    fun `a server book is not this view model's`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(storytellerBook(), emptyList(), parrotActive = true))
        advanceUntilIdle()

        assertFalse(classUnderTest.currentViewState().hasTargets)
    }

    @Test
    fun `two Storyteller entries are told apart by their names`() = runViewModelTest {
        storyteller.targets.value = listOf(StorytellerCopyTarget("st-1", "Home"), StorytellerCopyTarget("st-2", "Work"))
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), emptyList(), parrotActive = true))
        advanceUntilIdle()

        assertEquals(listOf("Storyteller · Home", "Storyteller · Work"), classUnderTest.currentViewState().servers.map { it.name })
    }

    @Test
    fun `an account that can't add books shows the no-permission row once the sheet opens`() = runViewModelTest {
        storyteller.permissions["st-1"] = false
        val classUnderTest = opened()

        val state = classUnderTest.currentViewState()
        assertEquals(CopyStep.Targets, state.step)
        assertEquals(ServerTargetStatus.NoPermission, state.servers.single().status)
    }

    @Test
    fun `a server that can't say counts as able to add books`() = runViewModelTest {
        storyteller.permissions["st-1"] = null
        val classUnderTest = opened()

        assertEquals(ServerTargetStatus.Possible, classUnderTest.currentViewState().servers.single().status)
    }

    @Test
    fun `a book linked to a Storyteller copy shows Already there on that server and Open opens it`() =
        runViewModelTest {
            val linked = linkedStoryteller()
            val classUnderTest = viewModel()
            classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), listOf(linked), parrotActive = true))
            advanceUntilIdle()

            classUnderTest.onIntent(BookCopyIntent.OnOpenCopyClicked(linked))

            assertEquals(ServerTargetStatus.AlreadyThere(linked), classUnderTest.currentViewState().servers.single().status)
            assertEquals(listOf("st-1" to "st-9"), opened)
        }

    // Copy

    @Test
    fun `Copy starts the copy to that server with no rights step and the sheet closes`() = runViewModelTest {
        val classUnderTest = opened()

        classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("st-1"))
        advanceUntilIdle()

        val (request, anyway) = storyteller.started.single()
        assertEquals(
            CopyRequest(
                source = source, sourceServerId = "local", sourceFilePath = "", mediaType = "ebook", title = "Emma",
                sizeBytes = EBOOK_SIZE, localProfileId = "profile-1", target = CopySource.Storyteller,
                targetServerId = "st-1", authors = listOf("Jane Austen"),
            ),
            request,
        )
        assertFalse(anyway)
        assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
    }

    @Test
    fun `a book the job finds linked already opens the already-there sheet for Storyteller`() = runViewModelTest {
        storyteller.startResult = CopyStart.AlreadyLinked(CopyKey(CopySource.Storyteller, "st-9"))
        val classUnderTest = opened()

        classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("st-1"))
        advanceUntilIdle()

        val state = classUnderTest.currentViewState()
        assertEquals(CopyStep.AlreadyThere, state.step)
        assertEquals("Storyteller", state.targetKind)
    }

    @Test
    fun `a match on Storyteller shows the duplicate step and nothing is uploaded before the choice`() =
        runViewModelTest {
            storyteller.startResult = CopyStart.MatchOnTarget(CopyKey(CopySource.Storyteller, "st-9"))
            val classUnderTest = opened(storytellerMatch())

            classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("st-1"))
            advanceUntilIdle()

            val state = classUnderTest.currentViewState()
            assertEquals(CopyStep.Duplicate, state.step)
            assertEquals("Storyteller", state.targetKind)
            assertEquals(CopyMatch("storyteller:st-9", "Emma", listOf("Jane Austen"), confident = false), state.match)
            assertEquals(listOf(false), storyteller.started.map { it.second })
        }

    @Test
    fun `Link to it links the library book to the Storyteller book and copies nothing`() = runViewModelTest {
        storyteller.startResult = CopyStart.MatchOnTarget(CopyKey(CopySource.Storyteller, "st-9"))
        val classUnderTest = opened(storytellerMatch())
        classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("st-1"))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnLinkToMatchClicked)
        advanceUntilIdle()

        assertEquals(listOf(source to CopyKey(CopySource.Storyteller, "st-9")), links.linked)
        assertEquals(1, storyteller.started.size)
        assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
    }

    @Test
    fun `Copy anyway on a title match marks them not the same book and copies anyway`() = runViewModelTest {
        storyteller.startResult = CopyStart.MatchOnTarget(CopyKey(CopySource.Storyteller, "st-9"))
        val classUnderTest = opened(storytellerMatch())
        classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("st-1"))
        advanceUntilIdle()
        storyteller.startResult = CopyStart.Started("job-1")

        classUnderTest.onIntent(BookCopyIntent.OnCopyAnywayClicked)
        advanceUntilIdle()

        assertEquals(listOf(Triple(source, CopyKey(CopySource.Storyteller, "st-9"), LinkDecisionType.Never)), links.decided)
        assertEquals(listOf(false, true), storyteller.started.map { it.second })
        assertEquals("st-1", storyteller.started.last().first.targetServerId)
        assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
    }

    // Progress

    @Test
    fun `a queued copy waits and one getting the book from Parrot Cloud says so`() = runViewModelTest {
        val classUnderTest = shown()

        storyteller.jobs.value = listOf(job(CopyJobState.Queued))
        advanceUntilIdle()
        assertEquals(CopyProgress("job-1", CopyStage.Waiting), classUnderTest.currentViewState().progress)
        assertEquals("Parrot Cloud", classUnderTest.currentViewState().sourceKind)

        storyteller.jobs.value = listOf(job(CopyJobState.Downloading))
        advanceUntilIdle()
        assertEquals(CopyStage.Getting, classUnderTest.currentViewState().progress?.stage)
    }

    @Test
    fun `while sending the row has the bytes the server holds of the book's size`() = runViewModelTest {
        val classUnderTest = shown()

        storyteller.jobs.value = listOf(job(CopyJobState.Uploading, uploaded = 500_000))
        advanceUntilIdle()

        assertEquals(
            CopyProgress("job-1", CopyStage.Sending, sentBytes = 500_000, totalBytes = EBOOK_SIZE),
            classUnderTest.currentViewState().progress,
        )
        assertEquals("Storyteller", classUnderTest.currentViewState().targetKind)
    }

    @Test
    fun `an upload that went on from where it stopped is marked picked up`() = runViewModelTest {
        val classUnderTest = shown()

        storyteller.resumed.value = setOf("job-1")
        storyteller.jobs.value = listOf(job(CopyJobState.Uploading, uploaded = 1_500_000))
        advanceUntilIdle()

        assertEquals(
            CopyProgress("job-1", CopyStage.Sending, sentBytes = 1_500_000, totalBytes = EBOOK_SIZE, resumed = true),
            classUnderTest.currentViewState().progress,
        )
    }

    @Test
    fun `a held copy reads Waiting to copy whatever its stored state`() = runViewModelTest {
        val classUnderTest = shown()

        // R2c E2: a recovered copy held until Parrot is in front, left Uploading by an earlier run.
        storyteller.held.value = setOf("job-1")
        storyteller.jobs.value = listOf(job(CopyJobState.Uploading, uploaded = 1_500_000))
        advanceUntilIdle()

        assertEquals(CopyProgress("job-1", CopyStage.Waiting), classUnderTest.currentViewState().progress)

        storyteller.held.value = emptySet()
        advanceUntilIdle()

        assertEquals(CopyStage.Sending, classUnderTest.currentViewState().progress?.stage, "once it starts it shows sending")
    }

    @Test
    fun `while linking the row shows everything sent`() = runViewModelTest {
        val classUnderTest = shown()

        storyteller.jobs.value = listOf(job(CopyJobState.Linking))
        advanceUntilIdle()

        assertEquals(
            CopyProgress("job-1", CopyStage.Sending, sentBytes = EBOOK_SIZE, totalBytes = EBOOK_SIZE),
            classUnderTest.currentViewState().progress,
        )
    }

    @Test
    fun `each failure keeps its cause for the row`() = runViewModelTest {
        val classUnderTest = shown()
        listOf(
            CopyJobFailure.NoPermission, CopyJobFailure.ServerOffline, CopyJobFailure.FileMissing,
            CopyJobFailure.UploadFailed, CopyJobFailure.MetadataNotSaved,
        ).forEach { failure ->
            storyteller.jobs.value = listOf(job(CopyJobState.Failed, failure = failure))
            advanceUntilIdle()

            assertEquals(CopyProgress("job-1", CopyStage.Failed, failure = failure), classUnderTest.currentViewState().progress)
        }
    }

    @Test
    fun `a finished copy seen running marks the new Also on row Copied and linked`() = runViewModelTest {
        val classUnderTest = shown()
        storyteller.jobs.value = listOf(job(CopyJobState.Uploading, uploaded = 1))
        advanceUntilIdle()

        storyteller.jobs.value = listOf(job(CopyJobState.Done))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().progress)
        assertEquals(newBook.value, classUnderTest.currentViewState().copiedKey)
    }

    @Test
    fun `a cancelled copy leaves no row`() = runViewModelTest {
        val classUnderTest = shown()

        storyteller.jobs.value = listOf(job(CopyJobState.Cancelled))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().progress)
    }

    @Test
    fun `copies into Parrot Cloud and of other books are not shown here`() = runViewModelTest {
        val classUnderTest = shown()

        storyteller.jobs.value = listOf(
            job(CopyJobState.Uploading).let { it.copy(request = it.request.copy(target = CopySource.Library)) },
            job(CopyJobState.Uploading).let { it.copy(request = it.request.copy(source = CopyKey(CopySource.Library, "other"))) },
        )
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().progress)
    }

    @Test
    fun `Cancel and Try again go to the Storyteller copy`() = runViewModelTest {
        val classUnderTest = shown()
        storyteller.jobs.value = listOf(job(CopyJobState.Failed, failure = CopyJobFailure.ServerOffline))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRetryClicked)
        classUnderTest.onIntent(BookCopyIntent.OnCancelClicked)
        advanceUntilIdle()

        assertEquals(listOf("job-1"), storyteller.retried)
        assertEquals(listOf("job-1"), storyteller.cancelled)
    }

    // Helpers

    private fun libraryEpub(ebook: Boolean = true, type: String = if (ebook) "ebook" else "audiobook") = BookUiModel.LibraryBook(
        uuid = "lib-2", serverId = "local", serverType = ServerType.Local, title = "Emma",
        description = null, coverUrl = null, author = "Jane Austen", publicationDate = null,
        addedAt = "2026-10-16T00:00:00Z", lastOpenedAt = null, home = BookHome.ThisDevice,
        mediaResources = listOf(
            MediaResourceUiModel(
                mediaType = type, localPath = "/library/lib-2_ebook.epub",
                remoteAvailability = "none", size = EBOOK_SIZE, contentHash = null, contentHashAlgorithm = null,
            ),
        ),
    )

    private fun storytellerBook() = BookUiModel.StorytellerBook(
        uuid = "st-1", serverId = "st-1", serverType = ServerType.Storyteller,
        title = "Emma", description = null, coverUrl = null, subtitle = null,
        authors = listOf("Jane Austen"), series = emptyList(), tags = emptyList(),
        statusName = null, rating = null, publicationDate = null, dateAdded = null,
        hasEbook = true, hasAudiobook = false, hasReadaloud = false,
        ebookFilepath = "/api/v2/books/st-1/files?format=ebook", audiobookFilepath = null, readaloudFilepath = null,
    )

    private fun linkedStoryteller() = LinkedCopyUiModel(
        key = "storyteller:st-9", serverId = "st-1", uuid = "st-9", title = "Emma",
        home = BookHome.Storyteller, hasEbook = true, hasAudiobook = false, hasReadaloud = false,
        isDownloaded = false,
    )

    private fun storytellerMatch() = listOf(
        fakeServerBook("lib-2", ServerType.Local, "Emma", serverId = "local", author = "Jane Austen"),
        fakeServerBook("st-9", ServerType.Storyteller, "Emma", serverId = "st-1", author = "Jane Austen"),
    )

    // R3: Audiobookshelf

    private val absItem = CopyKey(CopySource.Audiobookshelf, "item-1")

    private fun absJob(state: CopyJobState, uploadUrl: String? = null, targetKey: CopyKey? = null) = job(state).let { job ->
        job.copy(
            jobId = "abs-job",
            request = job.request.copy(target = CopySource.Audiobookshelf, targetServerId = "abs-1"),
            targetKey = targetKey,
            uploadUrl = uploadUrl,
            createdAt = "2026-10-16T11:00:00Z",
        )
    }

    @Test
    fun `a library EPUB lists the Audiobookshelf entry after Storyteller's`() = runViewModelTest {
        abs.targets.value = listOf(AudiobookshelfCopyTarget("abs-1", "Shelf"))
        val classUnderTest = opened()

        assertEquals(
            CopyServerTarget("abs-1", "Audiobookshelf", EBOOK_SIZE, ServerTargetStatus.Possible, CopySource.Audiobookshelf),
            classUnderTest.currentViewState().servers.last(),
        )
    }

    @Test
    fun `an Audiobookshelf account without upload or a book over the web cap gets no button and nothing starts`() = runViewModelTest {
        abs.targets.value = listOf(AudiobookshelfCopyTarget("abs-1", "Shelf"))
        abs.permissions["abs-1"] = false
        assertEquals(ServerTargetStatus.NoPermission, opened().currentViewState().servers.last().status)

        abs.permissions["abs-1"] = true
        abs.cap = EBOOK_SIZE - 1
        assertEquals(ServerTargetStatus.TooBigForWeb, opened().currentViewState().servers.last().status)
        assertTrue(abs.started.isEmpty())
    }

    @Test
    fun `Copy on the Audiobookshelf row starts a copy to Audiobookshelf and its folder there stops it`() = runViewModelTest {
        abs.targets.value = listOf(AudiobookshelfCopyTarget("abs-1", "Shelf"))
        abs.startResult = CopyStart.FolderExists
        val classUnderTest = opened()

        classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("abs-1"))
        advanceUntilIdle()

        val request = abs.started.single().first
        assertEquals(CopySource.Audiobookshelf, request.target)
        assertEquals("abs-1", request.targetServerId)
        assertEquals(listOf("Jane Austen"), request.authors)
        assertTrue(storyteller.started.isEmpty())
        assertEquals(CopyStep.FolderExists, classUnderTest.currentViewState().step)
        assertEquals("Audiobookshelf", classUnderTest.currentViewState().targetKind)
    }

    @Test
    fun `a copy to Audiobookshelf shows sending and started again and waiting and not linked yet and cancelled`() = runViewModelTest {
        val classUnderTest = shown()
        fun progress() = classUnderTest.currentViewState().progress

        abs.jobs.value = listOf(absJob(CopyJobState.Uploading).copy(uploadedBytes = 500))
        abs.restarted.value = setOf("abs-job")
        advanceUntilIdle()
        assertEquals(CopyStage.Sending, progress()?.stage)
        assertTrue(progress()?.restarted == true)
        assertEquals("Audiobookshelf", progress()?.targetKind)

        abs.jobs.value = listOf(absJob(CopyJobState.Linking, uploadUrl = "lib/fol/Jane Austen/Emma"))
        advanceUntilIdle()
        assertEquals(CopyStage.WaitingForTarget, progress()?.stage)

        abs.jobs.value = listOf(absJob(CopyJobState.Done))
        advanceUntilIdle()
        assertEquals(CopyStage.NotLinked, progress()?.stage)

        abs.jobs.value = listOf(absJob(CopyJobState.Cancelled, uploadUrl = "lib/fol/Jane Austen/Emma"))
        advanceUntilIdle()
        assertEquals(CopyStage.Cancelled, progress()?.stage)
        classUnderTest.onIntent(BookCopyIntent.OnOkClicked)
        advanceUntilIdle()
        assertEquals(listOf("abs-job"), abs.dismissed)

        abs.jobs.value = listOf(absJob(CopyJobState.Cancelled))
        advanceUntilIdle()
        assertNull(progress(), "a copy cancelled before its upload leaves no notice")
    }

    @Test
    fun `Cancel and Try again on an Audiobookshelf copy go to Audiobookshelf`() = runViewModelTest {
        val classUnderTest = shown()
        abs.jobs.value = listOf(absJob(CopyJobState.Failed).copy(failure = CopyJobFailure.TooBigForWeb))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRetryClicked)
        classUnderTest.onIntent(BookCopyIntent.OnCancelClicked)
        advanceUntilIdle()

        assertEquals(CopyJobFailure.TooBigForWeb, classUnderTest.currentViewState().progress?.failure)
        assertEquals(listOf("abs-job"), abs.retried)
        assertEquals(listOf("abs-job"), abs.cancelled)
        assertTrue(storyteller.retried.isEmpty() && storyteller.cancelled.isEmpty())
    }

    @Test
    fun `not linked yet goes once the book has an Audiobookshelf link`() = runViewModelTest {
        val classUnderTest = viewModel()
        abs.jobs.value = listOf(absJob(CopyJobState.Done))
        val linked = linkedStoryteller().copy(key = absItem.value, serverId = "abs-1", uuid = "item-1")
        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), listOf(linked), parrotActive = true))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().progress)
    }

    private fun job(state: CopyJobState, failure: CopyJobFailure? = null, uploaded: Long? = null) = CopyJob(
        jobId = "job-1",
        request = CopyRequest(
            source, "local", "", "ebook", "Emma", EBOOK_SIZE, "profile-1",
            target = CopySource.Storyteller, targetServerId = "st-1", authors = listOf("Jane Austen"),
        ),
        state = state,
        failure = failure,
        targetKey = newBook,
        uploadedBytes = uploaded,
        createdAt = "2026-10-16T10:00:00Z",
        updatedAt = "2026-10-16T10:00:00Z",
    )

    private suspend fun TestScope.shown(): BookLibraryCopyViewModel {
        val classUnderTest = viewModel()
        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), emptyList(), parrotActive = true))
        advanceUntilIdle()
        return classUnderTest
    }

    private suspend fun TestScope.opened(books: List<ServerBook> = emptyList()): BookLibraryCopyViewModel {
        val classUnderTest = viewModel(books)
        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryEpub(), emptyList(), parrotActive = true))
        advanceUntilIdle()
        classUnderTest.onIntent(BookCopyIntent.OnCopyToClicked)
        advanceUntilIdle()
        return classUnderTest
    }

    private fun TestScope.viewModel(books: List<ServerBook> = emptyList()): BookLibraryCopyViewModel {
        val suggestions = ObserveLinkSuggestionsUseCase(
            getBooksUseCase = GetBooksUseCase(fakeRepositoryProvider(*books.toTypedArray()), links),
            bookLinksRepository = links,
        ).also { useCase -> useCase.dispatcher = StandardTestDispatcher(testScheduler) }
        return BookLibraryCopyViewModel(
            onNavigateToBookDetail = { serverId, uuid -> opened += serverId to uuid },
            storyteller = storyteller,
            audiobookshelf = abs,
            observeLinkSuggestions = suggestions,
            linkBooks = LinkBooksUseCase(links),
            decideLink = DecideLinkUseCase(links),
            userRegistry = ProfileOne(),
        )
    }

    private fun runViewModelTest(block: suspend TestScope.() -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            block()
        } finally {
            Dispatchers.resetMain()
        }
    }

    private companion object {
        const val EBOOK_SIZE = 2_000_000L
    }
}

private class FakeStorytellerCopies : StorytellerCopies {
    val jobs = MutableStateFlow<List<CopyJob>>(emptyList())
    val targets = MutableStateFlow(listOf(StorytellerCopyTarget("st-1", "Home")))
    val resumed = MutableStateFlow<Set<String>>(emptySet())
    val held = MutableStateFlow<Set<String>>(emptySet())
    val permissions = mutableMapOf<String, Boolean?>()
    var startResult: CopyStart = CopyStart.Started("job-1")
    val started = mutableListOf<Pair<CopyRequest, Boolean>>()
    val cancelled = mutableListOf<String>()
    val retried = mutableListOf<String>()

    override fun observeJobs(): Flow<List<CopyJob>> = jobs
    override fun observeTargets(): Flow<List<StorytellerCopyTarget>> = targets
    override fun observeResumed(): Flow<Set<String>> = resumed
    override fun observeHeld(): Flow<Set<String>> = held
    override suspend fun canAddBooks(serverId: String): Boolean? = permissions.getOrElse(serverId) { true }

    override suspend fun start(request: CopyRequest, copyAnyway: Boolean): CopyStart {
        started += request to copyAnyway
        return startResult
    }

    override suspend fun cancel(jobId: String) {
        cancelled += jobId
    }

    override suspend fun retry(jobId: String) {
        retried += jobId
    }
}

private class ProfileOne : UserRegistry {
    override fun observeAllProfiles(): Flow<List<UserProfile>> = flowOf(emptyList())
    override suspend fun getAllProfiles(): List<UserProfile> = emptyList()
    override suspend fun createProfile(id: String?, name: String, avatarId: Int?): UserProfile = error("Unused")
    override suspend fun updateProfile(profile: UserProfile) = Unit
    override suspend fun deleteProfile(profileId: String) = Unit
    override suspend fun getProfile(profileId: String): UserProfile? = null
    override fun observeActiveProfile(): Flow<UserProfile?> = emptyFlow()
    override suspend fun getActiveProfile(): UserProfile? = null
    override fun getActiveProfileId(): String = "profile-1"
    override suspend fun setActiveProfile(profileId: String) = Unit
    override suspend fun clearActiveProfile() = Unit
    override suspend fun hasProfiles(): Boolean = true
    override fun isProfileActive(): Boolean = true
}
