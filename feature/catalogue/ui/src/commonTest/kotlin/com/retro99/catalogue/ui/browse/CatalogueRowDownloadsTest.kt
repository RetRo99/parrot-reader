package com.retro99.catalogue.ui.browse

import com.retro99.catalogue.domain.*
import com.retro99.catalogue.ui.downloads.*
import com.retro99.catalogue.ui.navigation.CataloguePlace
import com.retro99.server.api.*
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CatalogueRowDownloadsTest {
    private class Harness(scope: TestScope, flagged: Boolean = false, val books: List<CataloguePublication> = listOf(book("One"), book("Untapped"))) {
        val gateway = FakeGateway().also { it.source.value = it.source.value!!.copy(listEntriesAreBooks = flagged) }
        val queue = TestDownloadQueue()
        val library = FakeLibrary()
        val browser = CatalogueBrowser(SOURCE, CataloguePlace(FakeTarget("list"), "List", false, null), gateway, library, scope.backgroundScope, queue = queue)
        val rows get() = (browser.state.value.content as CatalogueBrowseContent.Loaded).books
        suspend fun loaded(scope: TestScope) {
            scope.runCurrent(); gateway.repository.answer("list", feed("list", books = books, next = "next")); scope.runCurrent()
        }
    }

    @Test fun quickAddIsOfferedOnlyForAnOpenableDownloadAmongTheListedFormats() = runTest {
        val noFile = book("Details only", files = 0).copy(links = listOf(link("full", relations = listOf("alternate")).copy(
            mediaType = CatalogueMediaType("application", "opds-publication+json", emptyMap()),
        )))
        val restricted = CatalogueUnavailableReason.entries.map { reason ->
            val book = book(reason.name)
            val file = book.acquisitionChoices.single()
            val action = CatalogueAcquisitionAction.NotAvailable(reason)
            book.copy(acquisitionAction = action, acquisitionChoices = listOf(file.copy(action = action)))
        }
        val unsupported = book("Unknown encoding").let { book ->
            book.copy(acquisitionChoices = listOf(book.acquisitionChoices.single().copy(isOpenable = false)))
        }
        val mixed = book("Sample and complete edition").let { book ->
            book.copy(acquisitionChoices = restricted.first().acquisitionChoices + book.acquisitionChoices)
        }
        val h = Harness(this, books = listOf(noFile, unsupported) + restricted + mixed)
        h.loaded(this)

        assertEquals(listOf(mixed.displayTitle()), h.rows.filter { it.download == ListDownloadState.Available }.map { it.title })
        for (row in h.rows.dropLast(1)) {
            h.browser.downloadBook(row.key)
            assertEquals(ListDownloadState.DetailsOnly, h.rows.single { it.key == row.key }.download)
            h.browser.openBook(row.key)
            assertEquals(row.title, assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation).book.publications.single().displayTitle())
            h.browser.navigationHandled()
        }
        assertTrue(h.queue.requests.isEmpty())
        assertEquals(listOf("list"), h.gateway.repository.requested)
    }

    @Test fun onlyTappedBookLoadsDetailsThenFirstOpenableFileStartsAndNoticeAppears() = runTest {
        val h = Harness(this); h.loaded(this)
        h.browser.downloadBook(h.rows.first().key)
        assertEquals(ListDownloadState.GettingReady, h.rows.first().download)
        runCurrent(); assertEquals(listOf("list", "list"), h.gateway.repository.requested)
        val p = h.books.first(); val unsupported = p.acquisitionChoices.first().copy(isOpenable = false)
        val full = p.copy(acquisitionChoices = listOf(unsupported) + book("One", files = 2).acquisitionChoices)
        h.gateway.repository.answer("list", feed("list", books = listOf(full, h.books.last()))); runCurrent()
        assertEquals(1, h.queue.requests.size)
        assertEquals("id:One", h.queue.requests.single().publicationKey)
        assertEquals("profile-1", h.queue.requests.single().expectedProfileId)
        assertEquals(ListDownloadState.Waiting, h.rows.first().download)
        assertEquals(ListDownloadState.Available, h.rows.last().download)
    }

    @Test fun gettingReadyCancelDropsEvenNonCooperativeLateAnswerAndDoesNotQueue() = runTest {
        val h = Harness(this); h.loaded(this)
        val key = h.rows.first().key
        h.browser.downloadBook(key); runCurrent(); h.browser.cancelDownload(key)
        assertEquals(ListDownloadState.Available, h.rows.first().download)
        h.gateway.repository.answer("list", feed("list", books = h.books)); runCurrent()
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun unsupportedFallsBackSilentlyAndNormalTapStillOpensBook() = runTest {
        val h = Harness(this); h.loaded(this)
        val key = h.rows.first().key
        h.browser.downloadBook(key); runCurrent()
        val resolved = feed("list", books = listOf(book("One", files = 0)))
        h.gateway.repository.answer("list", resolved); runCurrent()
        val openBook = assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation)
        assertSame(resolved, openBook.book.document)
        assertEquals(ListDownloadState.Available, h.rows.first().download)
        assertTrue(h.queue.requests.isEmpty())
        h.browser.navigationHandled(); h.browser.openBook(key)
        assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation)
    }

    @Test fun queueUpdatesEveryStateAndCancelNeverTouchesCheckingAddingOrDone() = runTest {
        val h = Harness(this); h.loaded(this)
        val key = h.rows.first().key
        val expected = listOf(
            AcquisitionState.Waiting to ListDownloadState.Waiting,
            AcquisitionState.Downloading to ListDownloadState.Downloading(500_000, 1_200_000),
            AcquisitionState.Checking to ListDownloadState.Adding,
            AcquisitionState.Adding to ListDownloadState.Adding,
            AcquisitionState.Interrupted to ListDownloadState.Failed(DownloadAction.StartAgain),
        ) + AcquisitionFailureReason.entries.map { AcquisitionState.Failed(it) to ListDownloadState.Failed(failureAction(it)) }
        for ((state, presentation) in expected) {
            h.queue.rows.value = listOf(downloadFixture(state).copy(sourceId = SOURCE, publicationKey = "id:One")); runCurrent()
            assertEquals(presentation, h.rows.first().download)
            if (state == AcquisitionState.Waiting || state == AcquisitionState.Downloading) {
                h.browser.cancelDownload(key); runCurrent(); assertEquals(ListDownloadState.Available, h.rows.first().download)
            } else {
                val before = h.queue.actions.size; h.browser.cancelDownload(key); runCurrent(); assertEquals(before, h.queue.actions.size)
            }
        }
        h.queue.rows.value = listOf(downloadFixture(AcquisitionState.Downloading).copy(sourceId = SOURCE, publicationKey = "id:One", expectedSizeBytes = null)); runCurrent()
        assertEquals(ListDownloadState.Downloading(500_000, null), h.rows.first().download)
        h.library.inLibrary = setOf("id:One")
        h.queue.rows.value = listOf(downloadFixture(AcquisitionState.Done).copy(sourceId = SOURCE, publicationKey = "id:One")); runCurrent()
        assertEquals(ListDownloadState.InLibrary, h.rows.first().download)
        h.queue.rows.value = emptyList(); runCurrent(); assertEquals(ListDownloadState.InLibrary, h.rows.first().download)
    }

    @Test fun linkedEntryWithSeveralEditionsOpensBookPageAndPreservesListingIdentityWhenOneFileStarts() = runTest {
        for (count in 1..2) {
            val entry = folder("One", "details", subtitle = "Author")
            val gateway = FakeGateway().also { it.source.value = it.source.value!!.copy(listEntriesAreBooks = true) }
            val queue = TestDownloadQueue()
            val browser = CatalogueBrowser(SOURCE, CataloguePlace(FakeTarget("list"), "List", false, null), gateway, FakeLibrary(), backgroundScope, queue = queue)
            runCurrent(); gateway.repository.answer("list", feed("list", folders = listOf(entry), next = "next")); runCurrent()
            val row = (browser.state.value.content as CatalogueBrowseContent.Loaded).books.single()
            assertEquals(ListDownloadState.Available, row.download)
            browser.downloadBook(row.key); runCurrent()
            assertEquals(listOf("list", "details"), gateway.repository.requested)
            val editions = (1..count).map { book("One", id = "edition$it") }
            val child = if (count == 1) bookDocument(editions.single(), "details") else feed("details", books = editions)
            gateway.repository.answer("details", child); runCurrent()
            if (count == 2) {
                val navigation = assertIs<CatalogueBrowseNavigation.OpenBook>(browser.state.value.navigation)
                assertEquals(2, navigation.book.publications.size); assertTrue(queue.requests.isEmpty())
                assertEquals("nav:One", navigation.book.listingIdentity)
            } else {
                assertEquals("nav:One", queue.requests.single().detailIdentity)
                assertEquals("edition1", queue.requests.single().publicationKey)
            }
        }
    }

    @Test fun linkedQuickAddOpensDetailsWhenTheChildOnlyOffersASample() = runTest {
        val h = Harness(this, flagged = true)
        val linked = folder("One", "details", subtitle = "Author")
        runCurrent()
        h.gateway.repository.answer("list", feed("list", folders = listOf(linked), next = "next"))
        runCurrent()

        val row = h.rows.single()
        assertEquals(ListDownloadState.Available, row.download)
        h.browser.downloadBook(row.key)
        runCurrent()
        val sample = book("One", files = 0).copy(
            acquisitionAction = CatalogueAcquisitionAction.NotAvailable(CatalogueUnavailableReason.SampleOnly),
        )
        val resolved = bookDocument(sample, "details")
        h.gateway.repository.answer("details", resolved)
        runCurrent()

        val page = assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation).book
        assertEquals(linked.publicationKey, page.listingIdentity)
        assertSame(resolved, page.document)
        assertEquals(listOf(sample), page.publications)
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun partialEntryLoadsOnlyItsFullEntryAndDuplicateTapDoesNotFetchTwice() = runTest {
        val partial = book("One").copy(links = listOf(link("full", relations = listOf("alternate")).copy(mediaType = CatalogueMediaType("application", "atom+xml", mapOf("type" to "entry")))))
        val h = Harness(this, books = listOf(partial, book("Untapped"))); h.loaded(this)
        val key = h.rows.first().key
        h.browser.downloadBook(key); h.browser.downloadBook(key); runCurrent()
        assertEquals(listOf("list", "full"), h.gateway.repository.requested)
        h.gateway.repository.answer("full", bookDocument(partial, "full")); runCurrent()
        assertEquals("$ORIGIN/full", h.queue.requests.single().listingUrl)
    }

    @Test fun failingFullEntryFallsBackToTheListingAndStillDownloads() = runTest {
        val partial = book("One").copy(links = listOf(link("full", relations = listOf("alternate")).copy(mediaType = CatalogueMediaType("application", "atom+xml", mapOf("type" to "entry")))))
        val h = Harness(this, books = listOf(partial, book("Untapped"))); h.loaded(this)
        h.browser.downloadBook(h.rows.first().key); runCurrent()
        h.gateway.repository.answer("full", failure(CatalogueErrorKind.Timeout)); runCurrent()
        h.gateway.repository.answer("list", feed("list", books = h.books)); runCurrent()
        assertEquals(listOf("list", "full", "list"), h.gateway.repository.requested)
        assertEquals("$ORIGIN/list", h.queue.requests.single().listingUrl)
    }

    @Test fun fullEntryThatListsOtherBooksFallsBackToTheListing() = runTest {
        val partial = book("One").copy(links = listOf(link("full", relations = listOf("alternate")).copy(mediaType = CatalogueMediaType("application", "atom+xml", mapOf("type" to "entry")))))
        val h = Harness(this, books = listOf(partial, book("Untapped"))); h.loaded(this)
        h.browser.downloadBook(h.rows.first().key); runCurrent()
        h.gateway.repository.answer("full", feed("full", books = listOf(book("Someone else")))); runCurrent()
        h.gateway.repository.answer("list", feed("list", books = h.books)); runCurrent()
        assertEquals("$ORIGIN/list", h.queue.requests.single().listingUrl)
    }

    @Test fun rowQuickAddIgnoresAStandaloneAlternateForAnotherPublicationId() = runTest {
        val original = book("One").copy(links = listOf(link("full", relations = listOf("alternate")).copy(
            mediaType = CatalogueMediaType("application", "opds-publication+json", emptyMap()),
        )))
        val h = Harness(this, books = listOf(original))
        h.loaded(this)
        h.browser.downloadBook(h.rows.single().key)
        runCurrent()
        val other = book("One", id = "unrelated-edition")
        h.gateway.repository.answer("full", bookDocument(other, "full"))
        runCurrent()
        if ("list" in h.gateway.repository.waiting) {
            h.gateway.repository.answer("list", feed("list", books = listOf(original)))
            runCurrent()
        }

        assertEquals(original.publicationKey, h.queue.requests.single().publicationKey)
        assertEquals("$ORIGIN/list", h.queue.requests.single().listingUrl)
    }

    @Test fun directRowQuickAddCannotQueueASwappedStandaloneListing() = runTest {
        val h = Harness(this)
        h.loaded(this)
        h.browser.downloadBook(h.rows.first().key)
        runCurrent()
        val other = book("One", id = "unrelated-edition")
        h.gateway.repository.answer("list", bookDocument(other, "list"))
        runCurrent()

        assertFalse(h.queue.requests.any { it.publicationKey == other.publicationKey })
        val fallback = assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation)
        assertEquals(h.books.first().publicationKey, fallback.book.publications.single().publicationKey)
    }

    @Test fun profileChangeDropsLateRowDetailsWithoutStartingDownload() = runTest {
        val h = Harness(this); h.loaded(this)
        h.browser.downloadBook(h.rows.first().key); runCurrent()
        h.gateway.source.value = h.gateway.source.value!!.copy(profileId = "other"); runCurrent()
        h.gateway.repository.answer("list", feed("list", books = h.books)); runCurrent()
        assertTrue(h.browser.state.value.closed); assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun failedRequestOpensBookPageForItsRepairActionInsteadOfPretendingItStarted() = runTest {
        val h = Harness(this); h.loaded(this)
        h.queue.rows.value = listOf(downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.SignIn)).copy(sourceId = SOURCE, publicationKey = "id:One")); runCurrent()
        h.browser.downloadBook(h.rows.first().key); runCurrent()
        h.gateway.repository.answer("list", feed("list", books = h.books)); runCurrent()
        assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation)
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun retryOnAFailedRowRestartsItInPlaceAndStartAgainAfterAnInterruption() = runTest {
        val h = Harness(this); h.loaded(this)
        val key = h.rows.first().key
        h.queue.rows.value = listOf(downloadFixture(AcquisitionState.Failed(AcquisitionFailureReason.Connection), "r1").copy(sourceId = SOURCE, publicationKey = "id:One")); runCurrent()
        h.browser.retryDownload(key); runCurrent()
        assertEquals(listOf("retry:r1"), h.queue.actions)
        h.queue.rows.value = listOf(downloadFixture(AcquisitionState.Interrupted, "r2").copy(sourceId = SOURCE, publicationKey = "id:One")); runCurrent()
        h.browser.retryDownload(key); runCurrent()
        assertEquals(listOf("retry:r1", "startAgain:r2"), h.queue.actions)
        assertNull(h.browser.state.value.navigation)
    }

    @Test fun onlyRetryAndStartAgainPutAButtonOnAFailedRow() {
        assertEquals(DownloadAction.Retry, ListDownloadState.Failed(DownloadAction.Retry).rowButton)
        assertEquals(DownloadAction.StartAgain, ListDownloadState.Failed(DownloadAction.StartAgain).rowButton)
        assertNull(ListDownloadState.Failed(DownloadAction.SignIn).rowButton)
        assertNull(ListDownloadState.Failed(DownloadAction.Dismiss).rowButton)
        assertNull(ListDownloadState.Failed(null).rowButton)
        // A sign-in, too-large, invalid or protected file has no Retry on the row, and every other reason does.
        val withButton = AcquisitionFailureReason.entries.filter { ListDownloadState.Failed(failureAction(it)).rowButton != null }
        assertEquals(AcquisitionFailureReason.entries - setOf(AcquisitionFailureReason.SignIn, AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.ConversionTooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected), withButton)
    }

    @Test fun aFailureThatNeedsMoreThanRetryHasNoRowButtonAndNeverStartsADownload() = runTest {
        for (reason in listOf(AcquisitionFailureReason.SignIn, AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.ConversionTooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected)) {
            val h = Harness(this); h.loaded(this)
            h.queue.rows.value = listOf(downloadFixture(AcquisitionState.Failed(reason)).copy(sourceId = SOURCE, publicationKey = "id:One")); runCurrent()
            assertNull((h.rows.first().download as ListDownloadState.Failed).rowButton, reason.name)
            h.browser.retryDownload(h.rows.first().key); runCurrent()
            assertTrue(h.queue.actions.isEmpty(), reason.name)
            assertTrue(h.queue.requests.isEmpty(), reason.name)
            assertNull(h.browser.state.value.navigation, reason.name)
            // Opening the row is what leads to the book page, whose error box offers Sign in or Dismiss.
            h.browser.openBook(h.rows.first().key)
            assertIs<CatalogueBrowseNavigation.OpenBook>(h.browser.state.value.navigation)
        }
    }

    private fun failureAction(reason: AcquisitionFailureReason) = when (reason) {
        AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.ConversionTooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected -> DownloadAction.Dismiss
        AcquisitionFailureReason.SignIn -> DownloadAction.SignIn
        else -> DownloadAction.Retry
    }
}
