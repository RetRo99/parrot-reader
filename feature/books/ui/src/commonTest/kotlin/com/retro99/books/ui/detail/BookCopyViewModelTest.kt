package com.retro99.books.ui.detail

import com.retro99.books.domain.BookFileTransfer
import com.retro99.books.domain.BackupAllResult
import com.retro99.books.domain.BookFileTransferManager
import com.retro99.books.domain.copy.AudiobookshelfCopyTarget
import com.retro99.books.domain.copy.CopyJob
import com.retro99.books.domain.copy.CopyJobFailure
import com.retro99.books.domain.copy.CopyJobState
import com.retro99.books.domain.copy.CopyJobs
import com.retro99.books.domain.copy.CopyRefusal
import com.retro99.books.domain.copy.CopyRequest
import com.retro99.books.domain.copy.CopyStart
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.BookType
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkDecisionType
import com.retro99.books.domain.usecase.CancelBookFileTransferUseCase
import com.retro99.books.domain.usecase.DecideLinkUseCase
import com.retro99.books.domain.usecase.GetBooksUseCase
import com.retro99.books.domain.usecase.LinkBooksUseCase
import com.retro99.books.domain.usecase.ObserveBookFileTransferUseCase
import com.retro99.books.domain.usecase.ObserveLinkSuggestionsUseCase
import com.retro99.books.domain.usecase.RetryBookFileTransferUseCase
import com.retro99.books.ui.links.FakeBookLinksRepository
import com.retro99.books.ui.links.fakeRepositoryProvider
import com.retro99.books.ui.links.fakeServerBook
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.LinkedCopyUiModel
import com.retro99.cloudaccount.domain.model.UploadAttestationRecord
import com.retro99.books.domain.UploadRightsAttestation
import com.retro99.cloudaccount.domain.UploadRightsAttestationRepository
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BookCopyViewModelTest {
    private val source = CopyKey(CopySource.Storyteller, "st-1")
    private val links = FakeBookLinksRepository()
    private val jobs = FakeCopyJobs()
    private val abs = FakeAudiobookshelfCopies()
    private val attestations = FakeAttestations()
    private val transfers = FakeTransfers()
    private val opened = mutableListOf<Pair<String, String>>()
    private val libraryCopy = LinkedCopyUiModel(
        key = "library:lib-1", serverId = "local", uuid = "lib-1", title = "The Hobbit",
        home = BookHome.ParrotCloud, hasEbook = true, hasAudiobook = false, hasReadaloud = false,
        isDownloaded = true,
    )

    // Which targets show

    @Test
    fun `signed out of Parrot Cloud there is no target so no Copy to`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(book(), emptyList(), parrotActive = false))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().target)
    }

    @Test
    fun `a Dropbox book is not a copy source whatever Parrot Cloud holds`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(
            book().copy(serverId = "dropbox-1", serverType = ServerType.Dropbox), listOf(libraryCopy), parrotActive = true,
        ))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().target)
        assertEquals(emptyList(), classUnderTest.currentViewState().servers)
        assertEquals("Dropbox", classUnderTest.currentViewState().sourceKind)
    }

    @Test
    fun `signed out a linked copy is not shown as already in Parrot Cloud`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(book(), listOf(libraryCopy), parrotActive = false))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().target)
    }

    @Test
    fun `a book already in Parrot Cloud shows it there and Open opens that copy`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(book(), listOf(libraryCopy), parrotActive = true))
        advanceUntilIdle()
        classUnderTest.onIntent(BookCopyIntent.OnOpenCopyClicked(libraryCopy))

        assertEquals(CopyTarget.AlreadyThere(libraryCopy), classUnderTest.currentViewState().target)
        assertEquals(listOf("local" to "lib-1"), opened)
        assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
    }

    @Test
    fun `an audiobook-only book shows Parrot Cloud as not possible yet`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(
            book(ebook = false, audiobook = true), emptyList(), parrotActive = true,
        ))
        advanceUntilIdle()

        assertEquals(CopyTarget.AudiobookNotYet, classUnderTest.currentViewState().target)
    }

    @Test
    fun `an ebook with an audiobook copies the ebook only and its formats step disables the audiobook`() =
        runViewModelTest {
            val classUnderTest = viewModel()
            classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(
                book(audiobook = true), emptyList(), parrotActive = true,
            ))
            advanceUntilIdle()

            classUnderTest.onIntent(BookCopyIntent.OnCopyToClicked)
            classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
            advanceUntilIdle()

            val state = classUnderTest.currentViewState()
            assertEquals(CopyTarget.Possible(BookType.EBOOK, EBOOK_SIZE, audiobookLeftOut = true), state.target)
            assertEquals(CopyStep.Formats, state.step)
            assertEquals(
                listOf(
                    CopyFormatOption(BookType.EBOOK, EBOOK_SIZE, keepable = true),
                    CopyFormatOption(BookType.AUDIOBOOK, AUDIOBOOK_SIZE, keepable = false),
                ),
                state.formats,
            )
            assertEquals(BookType.EBOOK, state.selectedFormat)
        }

    @Test
    fun `a library book has no target in this run`() = runViewModelTest {
        val classUnderTest = viewModel()

        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(libraryBook(), emptyList(), parrotActive = true))
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().target)
    }

    // The steps, in order

    @Test
    fun `one format and no match go straight from Copy to the rights step`() = runViewModelTest {
        val classUnderTest = openedTargets()

        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        assertEquals(CopyStep.Rights, classUnderTest.currentViewState().step)
        assertEquals(false, classUnderTest.currentViewState().rightsAttested)
    }

    @Test
    fun `several formats show the formats step first with the readaloud picked`() = runViewModelTest {
        val classUnderTest = openedTargets(book(readaloud = true))

        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        val state = classUnderTest.currentViewState()
        assertEquals(CopyStep.Formats, state.step)
        assertEquals(BookType.READALOUD, state.selectedFormat)
        assertEquals(listOf(BookType.EBOOK, BookType.READALOUD), state.formats.map { option -> option.type })

        classUnderTest.onIntent(BookCopyIntent.OnFormatSelected(BookType.EBOOK))
        classUnderTest.onIntent(BookCopyIntent.OnFormatsConfirmed)
        advanceUntilIdle()

        assertEquals(CopyStep.Rights, classUnderTest.currentViewState().step)
        assertEquals(BookType.EBOOK, classUnderTest.currentViewState().selectedFormat)
    }

    @Test
    fun `the audiobook can't be picked in the formats step`() = runViewModelTest {
        val classUnderTest = openedTargets(book(audiobook = true))
        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnFormatSelected(BookType.AUDIOBOOK))

        assertEquals(BookType.EBOOK, classUnderTest.currentViewState().selectedFormat)
    }

    @Test
    fun `a title match with a library book shows the duplicate step before the rights`() = runViewModelTest {
        val classUnderTest = openedTargets(libraryBooks = listOf(fakeServerBook(
            "lib-1", ServerType.Local, "The Hobbit", author = "J. R. R. Tolkien",
        )))

        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        val state = classUnderTest.currentViewState()
        assertEquals(CopyStep.Duplicate, state.step)
        assertEquals(CopyMatch("library:lib-1", "The Hobbit", listOf("J. R. R. Tolkien"), confident = false), state.match)
    }

    @Test
    fun `Link to it links the two copies and copies nothing`() = runViewModelTest {
        val classUnderTest = openedTargets(libraryBooks = listOf(fakeServerBook(
            "lib-1", ServerType.Local, "The Hobbit", author = "J. R. R. Tolkien",
        )))
        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnLinkToMatchClicked)
        advanceUntilIdle()

        assertEquals(listOf(source to CopyKey(CopySource.Library, "lib-1")), links.linked)
        assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
        assertTrue(jobs.started.isEmpty())
    }

    @Test
    fun `Copy anyway on a title match marks them not the same book then asks for the rights`() =
        runViewModelTest {
            val classUnderTest = openedTargets(libraryBooks = listOf(fakeServerBook(
                "lib-1", ServerType.Local, "The Hobbit", author = "J. R. R. Tolkien",
            )))
            classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
            advanceUntilIdle()

            classUnderTest.onIntent(BookCopyIntent.OnCopyAnywayClicked)
            advanceUntilIdle()

            assertEquals(
                listOf(Triple(source, CopyKey(CopySource.Library, "lib-1"), LinkDecisionType.Never)),
                links.decided,
            )
            assertEquals(CopyStep.Rights, classUnderTest.currentViewState().step)
        }

    @Test
    fun `Copy anyway on a same-ISBN match records nothing`() = runViewModelTest {
        val classUnderTest = openedTargets(
            sourceIsbn = "9780261102217",
            libraryBooks = listOf(fakeServerBook("lib-1", ServerType.Local, "Hobbit", isbn = "9780261102217")),
        )
        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()
        assertEquals(true, classUnderTest.currentViewState().match?.confident)

        classUnderTest.onIntent(BookCopyIntent.OnCopyAnywayClicked)
        advanceUntilIdle()

        assertTrue(links.decided.isEmpty())
        assertEquals(CopyStep.Rights, classUnderTest.currentViewState().step)
    }

    @Test
    fun `Add in the rights step records the attestation and starts the copy and closes the sheet`() =
        runViewModelTest {
            attestations.required = true
            val classUnderTest = openedTargets()
            classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
            advanceUntilIdle()

            classUnderTest.onIntent(BookCopyIntent.OnRightsConfirmed)
            advanceUntilIdle()
            assertTrue(jobs.started.isEmpty(), "Add stays disabled until the box is ticked")

            classUnderTest.onIntent(BookCopyIntent.OnRightsAttestationChanged(true))
            classUnderTest.onIntent(BookCopyIntent.OnRightsConfirmed)
            advanceUntilIdle()

            assertEquals(listOf("profile-1"), attestations.recorded)
            assertEquals(
                listOf(CopyRequest(
                    source = source,
                    sourceServerId = "storyteller-1",
                    sourceFilePath = "/api/v2/books/st-1/files?format=ebook",
                    mediaType = "ebook",
                    title = "The Hobbit",
                    sizeBytes = EBOOK_SIZE,
                    localProfileId = "profile-1",
                )),
                jobs.started,
            )
            assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
        }

    @Test
    fun `a refusal from start keeps the sheet open on the target with the reason`() = runViewModelTest {
        jobs.startResult = CopyStart.Refused(CopyRefusal.ParrotCloudUnavailable)
        val classUnderTest = openedTargets()
        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRightsAttestationChanged(true))
        classUnderTest.onIntent(BookCopyIntent.OnRightsConfirmed)
        advanceUntilIdle()

        assertEquals(CopyStep.Targets, classUnderTest.currentViewState().step)
        assertEquals(CopyRefusal.ParrotCloudUnavailable, classUnderTest.currentViewState().refusal)
    }

    @Test
    fun `a rights refusal from start asks for the rights again`() = runViewModelTest {
        jobs.startResult = CopyStart.Refused(CopyRefusal.RightsAttestationRequired)
        val classUnderTest = openedTargets()
        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRightsAttestationChanged(true))
        classUnderTest.onIntent(BookCopyIntent.OnRightsConfirmed)
        advanceUntilIdle()

        assertEquals(CopyStep.Rights, classUnderTest.currentViewState().step)
        assertEquals(false, classUnderTest.currentViewState().rightsAttested)
    }

    @Test
    fun `start finding the book already linked shows Already on Parrot Cloud`() = runViewModelTest {
        jobs.startResult = CopyStart.AlreadyLinked(CopyKey(CopySource.Library, "lib-1"))
        val classUnderTest = openedTargets()
        classUnderTest.onIntent(BookCopyIntent.OnCopyClicked)
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRightsAttestationChanged(true))
        classUnderTest.onIntent(BookCopyIntent.OnRightsConfirmed)
        advanceUntilIdle()

        assertEquals(CopyStep.AlreadyThere, classUnderTest.currentViewState().step)
    }

    // Progress

    @Test
    fun `every job state maps to its row`() = runViewModelTest {
        val classUnderTest = openedTargets()
        val expected = mapOf(
            CopyJobState.Queued to CopyStage.Waiting,
            CopyJobState.Downloading to CopyStage.Getting,
            CopyJobState.Importing to CopyStage.UploadQueued,
            CopyJobState.Linking to CopyStage.UploadQueued,
            CopyJobState.Uploading to CopyStage.UploadQueued,
            CopyJobState.Failed to CopyStage.Failed,
            CopyJobState.Cancelled to null,
            CopyJobState.Done to null,
        )

        val actual = expected.keys.associateWith { state ->
            // Each its own copy, as if this screen opened on it.
            jobs.jobs.value = listOf(job(state, failure = CopyJobFailure.DownloadFailed.takeIf { state == CopyJobState.Failed })
                .copy(jobId = "job-$state"))
            advanceUntilIdle()
            classUnderTest.currentViewState().progress?.stage
        }

        assertEquals(expected, actual)
        assertEquals(null, classUnderTest.currentViewState().copiedKey, "a copy done before this screen opened says nothing")
    }

    @Test
    fun `a held copy reads Waiting to copy whatever its stored state`() = runViewModelTest {
        val classUnderTest = openedTargets()

        // R2c E2: a recovered copy held until Parrot is in front shows waiting, not its stored stage.
        jobs.held.value = setOf("job-1")
        val stages = listOf(CopyJobState.Downloading, CopyJobState.Importing, CopyJobState.Uploading).map { state ->
            jobs.jobs.value = listOf(job(state))
            advanceUntilIdle()
            classUnderTest.currentViewState().progress?.stage
        }

        assertEquals(List(3) { CopyStage.Waiting }, stages)
    }

    @Test
    fun `a failed job shows its cause`() = runViewModelTest {
        val classUnderTest = openedTargets()

        jobs.jobs.value = listOf(job(CopyJobState.Failed, failure = CopyJobFailure.OutOfParrotCloudSpace))
        advanceUntilIdle()

        assertEquals(CopyProgress("job-1", CopyStage.Failed, CopyJobFailure.OutOfParrotCloudSpace), classUnderTest.currentViewState().progress)
    }

    @Test
    fun `only this book's copies show`() = runViewModelTest {
        val classUnderTest = openedTargets()

        jobs.jobs.value = listOf(job(CopyJobState.Downloading).let { job ->
            job.copy(request = job.request.copy(source = CopyKey(CopySource.Storyteller, "other")))
        })
        advanceUntilIdle()

        assertNull(classUnderTest.currentViewState().progress)
    }

    @Test
    fun `once the engine has the upload its transfer shows and when it ends the copy is copied and linked`() =
        runViewModelTest {
            val classUnderTest = openedTargets()
            jobs.jobs.value = listOf(job(CopyJobState.Uploading))
            advanceUntilIdle()

            transfers.transfers.value = listOf(transfer("transferring", bytes = 50, total = 100))
            jobs.jobs.value = listOf(job(CopyJobState.Done))
            advanceUntilIdle()
            assertEquals(CopyStage.Uploading, classUnderTest.currentViewState().progress?.stage)
            assertEquals("transfer-1", classUnderTest.currentViewState().progress?.transfer?.transferId)

            transfers.transfers.value = listOf(transfer("finalizing"))
            advanceUntilIdle()
            assertEquals(CopyStage.Finishing, classUnderTest.currentViewState().progress?.stage)

            transfers.transfers.value = listOf(transfer("completed"))
            advanceUntilIdle()
            assertNull(classUnderTest.currentViewState().progress)
            assertEquals("library:lib-1", classUnderTest.currentViewState().copiedKey)
            assertEquals(listOf("parrot-cloud:lib-1"), transfers.observed.distinct())
        }

    @Test
    fun `an engine upload that failed shows as a failed copy`() = runViewModelTest {
        val classUnderTest = openedTargets()
        transfers.transfers.value = listOf(transfer("failed").copy(lastError = "quota_exceeded"))

        jobs.jobs.value = listOf(job(CopyJobState.Done))
        advanceUntilIdle()

        val progress = classUnderTest.currentViewState().progress
        assertEquals(CopyStage.Failed, progress?.stage)
        assertNull(progress?.failure)
        assertEquals("quota_exceeded", progress?.transfer?.lastError)
    }

    @Test
    fun `Cancel stops a running copy`() = runViewModelTest {
        val classUnderTest = openedTargets()
        jobs.jobs.value = listOf(job(CopyJobState.Downloading))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnCancelClicked)
        advanceUntilIdle()

        assertEquals(listOf("job-1"), jobs.cancelled)
    }

    @Test
    fun `Cancel on a failed copy drops it`() = runViewModelTest {
        val classUnderTest = openedTargets()
        jobs.jobs.value = listOf(job(CopyJobState.Failed, failure = CopyJobFailure.DownloadFailed))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnCancelClicked)
        advanceUntilIdle()

        assertEquals(listOf("job-1"), jobs.cancelled)
    }

    @Test
    fun `Cancel while the engine uploads cancels the engine's transfer`() = runViewModelTest {
        val classUnderTest = openedTargets()
        transfers.transfers.value = listOf(transfer("transferring", bytes = 1, total = 10))
        jobs.jobs.value = listOf(job(CopyJobState.Done))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnCancelClicked)
        advanceUntilIdle()

        assertEquals(listOf("cancel:transfer-1"), transfers.calls)
        assertTrue(jobs.cancelled.isEmpty())
    }

    @Test
    fun `Try again runs a failed copy again`() = runViewModelTest {
        val classUnderTest = openedTargets()
        jobs.jobs.value = listOf(job(CopyJobState.Failed, failure = CopyJobFailure.DownloadFailed))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRetryClicked)
        advanceUntilIdle()

        assertEquals(listOf("job-1"), jobs.retried)
    }

    @Test
    fun `Try again on a failed engine upload retries the transfer`() = runViewModelTest {
        val classUnderTest = openedTargets()
        transfers.transfers.value = listOf(transfer("failed"))
        jobs.jobs.value = listOf(job(CopyJobState.Done))
        advanceUntilIdle()

        classUnderTest.onIntent(BookCopyIntent.OnRetryClicked)
        advanceUntilIdle()

        assertEquals(listOf("retry:transfer-1"), transfers.calls)
    }

    @Test
    fun `Try again after the rights went out of date asks for them then runs the copy again`() =
        runViewModelTest {
            attestations.required = true
            val classUnderTest = openedTargets()
            classUnderTest.onIntent(BookCopyIntent.OnDismissed)
            jobs.jobs.value = listOf(job(CopyJobState.Failed, failure = CopyJobFailure.RightsAttestationRequired))
            advanceUntilIdle()

            classUnderTest.onIntent(BookCopyIntent.OnRetryClicked)
            advanceUntilIdle()
            assertEquals(CopyStep.Rights, classUnderTest.currentViewState().step)
            assertTrue(jobs.retried.isEmpty())

            classUnderTest.onIntent(BookCopyIntent.OnRightsAttestationChanged(true))
            classUnderTest.onIntent(BookCopyIntent.OnRightsConfirmed)
            advanceUntilIdle()

            assertEquals(listOf("profile-1"), attestations.recorded)
            assertEquals(listOf("job-1"), jobs.retried)
            assertTrue(jobs.started.isEmpty())
            assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step)
        }

    // Helpers

    // R3: a Storyteller book to Audiobookshelf

    @Test
    fun `a Storyteller book with an EPUB also lists Audiobookshelf and Copy there asks for the format with the audiobook disabled`() =
        runViewModelTest {
            abs.targets.value = listOf(AudiobookshelfCopyTarget("abs-1", "Shelf"))
            val classUnderTest = openedTargets(book(readaloud = true, audiobook = true))
            advanceUntilIdle()
            assertEquals(
                CopyServerTarget("abs-1", "Audiobookshelf", EBOOK_SIZE, ServerTargetStatus.Possible, CopySource.Audiobookshelf),
                classUnderTest.currentViewState().servers.single(),
            )

            classUnderTest.onIntent(BookCopyIntent.OnCopyToServerClicked("abs-1"))
            advanceUntilIdle()
            val state = classUnderTest.currentViewState()
            assertEquals(CopyStep.Formats, state.step)
            assertEquals("Audiobookshelf", state.targetKind)
            assertEquals(BookType.EBOOK, state.selectedFormat)
            assertEquals(listOf(true, true, false), state.formats.map { it.keepable })

            classUnderTest.onIntent(BookCopyIntent.OnFormatSelected(BookType.READALOUD))
            classUnderTest.onIntent(BookCopyIntent.OnFormatsConfirmed)
            advanceUntilIdle()
            val request = abs.started.single().first
            assertEquals(CopySource.Audiobookshelf, request.target)
            assertEquals("/api/v2/books/st-1/files?format=readaloud", request.sourceFilePath)
            assertEquals(listOf("J. R. R. Tolkien"), request.authors)
            assertEquals(CopyStep.Closed, classUnderTest.currentViewState().step, "no rights step for the user's own server")
            assertTrue(jobs.started.isEmpty())
        }

    @Test
    fun `an Audiobookshelf book gets no Audiobookshelf row`() = runViewModelTest {
        abs.targets.value = listOf(AudiobookshelfCopyTarget("abs-1", "Shelf"))
        val classUnderTest = openedTargets(book().copy(serverType = ServerType.Audiobookshelf))
        advanceUntilIdle()

        assertTrue(classUnderTest.currentViewState().servers.isEmpty())
    }

    @Test
    fun `a newer copy to Audiobookshelf shows instead of the Parrot Cloud one under its own name`() = runViewModelTest {
        val classUnderTest = viewModel()
        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(book(), emptyList(), parrotActive = true))
        jobs.jobs.value = listOf(job(CopyJobState.Failed, CopyJobFailure.DownloadFailed))
        abs.jobs.value = listOf(
            job(CopyJobState.Linking).copy(
                jobId = "abs-job", createdAt = "2026-10-16T11:00:00Z", targetKey = null,
                request = job(CopyJobState.Linking).request.copy(target = CopySource.Audiobookshelf, targetServerId = "abs-1"),
            ),
        )
        advanceUntilIdle()

        val progress = classUnderTest.currentViewState().progress
        assertEquals(CopyStage.WaitingForTarget, progress?.stage)
        assertEquals("Audiobookshelf", progress?.targetKind)
    }

    private fun book(
        ebook: Boolean = true,
        readaloud: Boolean = false,
        audiobook: Boolean = false,
    ) = BookUiModel.StorytellerBook(
        uuid = "st-1", serverId = "storyteller-1", serverType = ServerType.Storyteller,
        title = "The Hobbit", description = null, coverUrl = null, subtitle = null,
        authors = listOf("J. R. R. Tolkien"), series = emptyList(), tags = emptyList(),
        statusName = null, rating = null, publicationDate = null, dateAdded = null,
        hasEbook = ebook, hasAudiobook = audiobook, hasReadaloud = readaloud,
        ebookFilepath = "/api/v2/books/st-1/files?format=ebook".takeIf { ebook },
        audiobookFilepath = "/api/v2/books/st-1/files?format=audiobook".takeIf { audiobook },
        readaloudFilepath = "/api/v2/books/st-1/files?format=readaloud".takeIf { readaloud },
        mediaSizes = mapOf(
            BookType.EBOOK to EBOOK_SIZE, BookType.READALOUD to READALOUD_SIZE, BookType.AUDIOBOOK to AUDIOBOOK_SIZE,
        ),
    )

    private fun libraryBook() = BookUiModel.LibraryBook(
        uuid = "lib-2", serverId = "local", serverType = ServerType.Local, title = "Emma",
        description = null, coverUrl = null, author = null, publicationDate = null,
        addedAt = "2026-10-16T00:00:00Z", lastOpenedAt = null, home = BookHome.ThisDevice,
        mediaResources = emptyList(),
    )

    private fun job(state: CopyJobState, failure: CopyJobFailure? = null) = CopyJob(
        jobId = "job-1",
        request = CopyRequest(source, "storyteller-1", "/api/v2/books/st-1/files?format=ebook", "ebook", "The Hobbit", EBOOK_SIZE, "profile-1"),
        state = state,
        failure = failure,
        targetKey = CopyKey(CopySource.Library, "lib-1").takeIf { state in AFTER_IMPORT },
        transferId = "transfer-1".takeIf { state == CopyJobState.Done },
        createdAt = "2026-10-16T10:00:00Z",
        updatedAt = "2026-10-16T10:00:00Z",
    )

    private fun transfer(state: String, bytes: Long = 0, total: Long = 0) = BookFileTransfer(
        transferId = "transfer-1", serverId = "parrot-cloud", libraryBookId = "lib-1", direction = "upload",
        mediaType = "ebook", state = state, bytesTransferred = bytes, totalBytes = total, attemptCount = 0,
        lastError = null,
    )

    private suspend fun TestScope.openedTargets(
        book: BookUiModel = book(),
        sourceIsbn: String? = null,
        libraryBooks: List<ServerBook> = emptyList(),
    ): BookCopyViewModel {
        val classUnderTest = viewModel(
            listOf(fakeServerBook("st-1", ServerType.Storyteller, "The Hobbit", serverId = "storyteller-1",
                author = "J. R. R. Tolkien".takeIf { sourceIsbn == null }, isbn = sourceIsbn)) + libraryBooks,
        )
        classUnderTest.onIntent(BookCopyIntent.OnSourceChanged(book, emptyList(), parrotActive = true))
        advanceUntilIdle()
        classUnderTest.onIntent(BookCopyIntent.OnCopyToClicked)
        return classUnderTest
    }

    private fun TestScope.viewModel(books: List<ServerBook> = emptyList()): BookCopyViewModel {
        val suggestions = ObserveLinkSuggestionsUseCase(
            getBooksUseCase = GetBooksUseCase(fakeRepositoryProvider(*books.toTypedArray()), links),
            bookLinksRepository = links,
        ).also { useCase -> useCase.dispatcher = StandardTestDispatcher(testScheduler) }
        return BookCopyViewModel(
            onNavigateToBookDetail = { serverId, uuid -> opened += serverId to uuid },
            copyJobs = jobs,
            audiobookshelf = abs,
            observeLinkSuggestions = suggestions,
            linkBooks = LinkBooksUseCase(links),
            decideLink = DecideLinkUseCase(links),
            attestations = attestations,
            userRegistry = FakeUserRegistry(),
            observeTransfers = ObserveBookFileTransferUseCase(transfers),
            cancelTransfer = CancelBookFileTransferUseCase(transfers),
            retryTransfer = RetryBookFileTransferUseCase(transfers),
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
        const val READALOUD_SIZE = 9_000_000L
        const val AUDIOBOOK_SIZE = 50_000_000L
        val AFTER_IMPORT = setOf(CopyJobState.Linking, CopyJobState.Uploading, CopyJobState.Done)
    }
}

private class FakeCopyJobs : CopyJobs {
    val jobs = MutableStateFlow<List<CopyJob>>(emptyList())
    val held = MutableStateFlow<Set<String>>(emptySet())
    var startResult: CopyStart = CopyStart.Started("job-1")
    val started = mutableListOf<CopyRequest>()
    val cancelled = mutableListOf<String>()
    val retried = mutableListOf<String>()

    override fun observeJobs(): Flow<List<CopyJob>> = jobs

    override fun observeHeld(): Flow<Set<String>> = held

    override suspend fun start(request: CopyRequest): CopyStart {
        started += request
        return startResult
    }

    override suspend fun cancel(jobId: String) {
        cancelled += jobId
    }

    override suspend fun retry(jobId: String) {
        retried += jobId
    }
}

private class FakeAttestations : UploadRightsAttestationRepository {
    var required = false
    val recorded = mutableListOf<String>()

    override suspend fun current(localProfileId: String): UploadAttestationRecord? = null

    override suspend fun record(localProfileId: String): UploadAttestationRecord {
        recorded += localProfileId
        required = false
        return UploadAttestationRecord("2026-10-16T00:00:00Z", "tos-1", "attest-1")
    }

    override suspend fun requiresReattestation(localProfileId: String) = required
}

private class FakeTransfers : BookFileTransferManager {
    val transfers = MutableStateFlow<List<BookFileTransfer>>(emptyList())
    val observed = mutableListOf<String>()
    val calls = mutableListOf<String>()

    override fun supportsUpload(serverId: String) = true
    override fun supportsDownload(serverId: String) = true
    override fun supportsDeletion(serverId: String) = true
    override suspend fun enqueueUpload(
        serverId: String,
        libraryBookId: String,
        mediaType: String,
        rightsAttestation: UploadRightsAttestation,
    ): String = error("Unused")
    override suspend fun backupAll(serverId: String, rightsAttestation: UploadRightsAttestation): BackupAllResult =
        error("Unused")
    override suspend fun enqueueDownload(serverId: String, libraryBookId: String, mediaType: String): String =
        error("Unused")
    override suspend fun removeDownload(serverId: String, libraryBookId: String, mediaType: String) = error("Unused")
    override suspend fun deleteRemoteBackup(serverId: String, libraryBookId: String, mediaType: String) =
        error("Unused")
    override suspend fun invalidateCloudFile(cloudBookFileId: String) = error("Unused")
    override suspend fun cancel(serverId: String, libraryBookId: String) = error("Unused")
    override suspend fun cancelTransfer(transferId: String) {
        calls += "cancel:$transferId"
    }
    override suspend fun retry(transferId: String) {
        calls += "retry:$transferId"
    }
    override fun observeForBook(serverId: String, libraryBookId: String): Flow<List<BookFileTransfer>> {
        observed += "$serverId:$libraryBookId"
        return transfers.map { list -> list.filter { transfer -> transfer.libraryBookId == libraryBookId } }
    }
}

private class FakeUserRegistry : UserRegistry {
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
