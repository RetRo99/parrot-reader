package com.retro99.catalogue.ui.publication

import com.retro99.catalogue.domain.*
import com.retro99.catalogue.ui.browse.*
import com.retro99.catalogue.ui.navigation.CatalogueBookPlace
import com.retro99.server.api.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CatalogueBookPageTest {
    private class Queue : CatalogueAcquisitionManager {
        val rows = MutableStateFlow<List<CatalogueAcquisition>>(emptyList())
        val requests = mutableListOf<CatalogueAcquisitionRequest>()
        var admission: CompletableDeferred<Unit>? = null
        val cancelled = mutableListOf<String>()
        val actions = mutableListOf<String>()
        override fun observeAcquisitions() = rows
        override suspend fun request(request: CatalogueAcquisitionRequest): CatalogueRequestOutcome {
            admission?.await()
            requests += request
            val row = acquisition(AcquisitionState.Waiting)
            rows.value = listOf(row)
            return CatalogueRequestOutcome.Queued(row)
        }
        override suspend fun cancel(requestId: String): Boolean { cancelled += requestId; rows.value = emptyList(); return true }
        override suspend fun retry(requestId: String): Boolean { actions += "retry"; return true }
        override suspend fun dismiss(requestId: String): Boolean { actions += "dismiss"; rows.value = emptyList(); return true }
        override suspend fun startAgain(requestId: String): Boolean { actions += "startAgain"; return true }
        override suspend fun signedIn(sourceId: String) { actions += "signedIn" }
        override suspend fun start() {}
        override suspend fun restoreAfterRestart() {}
        override suspend fun finishedInLast24Hours() = emptyList<CatalogueAcquisition>()

        override suspend fun purgeExpired() {}
    }
    private class Harness(scope: TestScope, missing: Boolean = false, val publications: List<CataloguePublication> = listOf(book("Treasure Island"))) {
        val gateway = FakeGateway()
        val queue = Queue()
        val libraryRows = mutableMapOf<CatalogueEntryIdentity, String>()
        val library = object : CatalogueLibraryLookup {
            override suspend fun libraryBooksFor(sourceId: String, entries: Collection<CatalogueEntryIdentity>) = libraryRows.filterKeys { it in entries }
        }
        val page = CatalogueBookPage(SOURCE, if (missing) null else CatalogueBookPlace(feed("listing", books = publications), publications), gateway, library, queue, scope.backgroundScope)
        val state get() = page.state.value

    }

    @Test fun read_now_on_a_downloaded_audio_file_opens_the_player_not_the_reader() = runTest {
        val audio = book("Treasure Island").let { b ->
            val link = b.acquisitionChoices.single().link.copy(mediaType = CatalogueMediaType("audio", "mpeg", emptyMap()))
            b.copy(acquisitionChoices = listOf(CatalogueFileChoice(link, CatalogueAcquisitionAction.Download(link), isOpenable = true)))
        }
        val h = Harness(this, publications = listOf(audio)); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Done).copy(libraryBookId = "uuid", representationKey = "audio/mpeg#1")); runCurrent()
        h.page.readNow()
        assertEquals(BookNavigation.Read("uuid", audiobook = true), h.state.navigation)
    }

    @Test fun aSavedAudiobookOpensThePlayerEvenWhenTheListingDefaultsToAnEbook() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Done).copy(libraryBookId = "audio", representationKey = "audio/mpeg#1"))
        runCurrent()
        h.page.readNow()
        assertEquals(BookNavigation.Read("audio", audiobook = true), h.state.navigation)
    }

    @Test fun read_now_on_a_downloaded_epub_opens_the_reader() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Done).copy(libraryBookId = "uuid", completedAt = 1)); runCurrent()
        h.page.readNow()
        assertEquals(BookNavigation.Read("uuid", audiobook = false), h.state.navigation)
    }

    @Test fun main_action_updates_live_through_every_state_and_cancel_returns_to_download() = runTest {
        val h = Harness(this); runCurrent()
        assertIs<BookMainAction.Download>(h.state.action)
        h.page.download(); runCurrent()
        assertIs<BookMainAction.Waiting>(h.state.action)
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Downloading)); runCurrent()
        val known = assertIs<BookMainAction.Downloading>(h.state.action)
        assertEquals(500_000, known.bytes); assertEquals(1_200_000, known.total)
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Downloading).copy(expectedSizeBytes = null, bytesSoFar = 1_400_000)); runCurrent()
        assertNull(assertIs<BookMainAction.Downloading>(h.state.action).total)
        for (adding in listOf(AcquisitionState.Checking, AcquisitionState.Adding)) {
            h.queue.rows.value = listOf(acquisition(adding)); runCurrent()
            assertEquals(BookMainAction.Adding, h.state.action)
            h.page.cancelDownload(); runCurrent(); assertTrue(h.queue.cancelled.isEmpty())
        }
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Done).copy(libraryBookId = "uuid", completedAt = 123)); runCurrent()
        assertEquals(BookMainAction.Done("uuid"), h.state.action)
        h.page.cancelDownload(); runCurrent(); assertTrue(h.queue.cancelled.isEmpty())
        h.page.readNow(); assertEquals(BookNavigation.Read("uuid"), h.state.navigation)
        for (cancellable in listOf(AcquisitionState.Waiting, AcquisitionState.Downloading)) {
            h.queue.rows.value = listOf(acquisition(cancellable)); runCurrent()
            h.page.cancelDownload(); runCurrent(); assertIs<BookMainAction.Download>(h.state.action)
        }
        assertEquals(listOf("request", "request"), h.queue.cancelled)
    }

    @Test fun oneTapUsesTheListingWhileTheDetailIsLoadingAndSurvivesBack() = runTest {
        val partial = withFullEntry(book("Treasure Island"))
        val h = Harness(this, publications = listOf(partial))
        val admission = CompletableDeferred<Unit>()
        h.queue.admission = admission
        runCurrent()
        val firstFrame = h.state
        h.page.download()
        val afterTap = h.state.action
        h.page.download()
        runCurrent()
        h.page.download()
        h.page.cancel()
        backgroundScope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()
        admission.complete(Unit)
        h.gateway.repository.answer("full", failure(CatalogueErrorKind.Timeout))
        runCurrent()

        assertEquals("Treasure Island", firstFrame.book!!.title.display())
        assertIs<BookMainAction.Download>(firstFrame.action)
        assertNotNull(afterTap)
        assertFalse(afterTap is BookMainAction.Download)
        assertEquals(listOf("full"), h.gateway.repository.requested)
        val request = h.queue.requests.single()
        assertEquals("$ORIGIN/listing", request.listingUrl)
        assertEquals("id:Treasure Island", request.publicationKey)
        assertEquals("application/epub+zip#1", request.representationKey)
    }

    private fun withFullEntry(book: CataloguePublication) = book.copy(links = listOf(
        link("full", relations = listOf("alternate")).copy(mediaType = CatalogueMediaType(
            "application", "atom+xml", mapOf("type" to "entry", "profile" to "opds-catalog")))))

    @Test fun requiredDetailsWaitForLocalNetworkConsentAndADirectFileNeedsNoPrompt() = runTest {
        for (files in listOf(0, 1)) {
            val partial = withFullEntry(book("Treasure Island", files = files))
            val local = partial.links.single().copy(resolvedHref = "http://192.168.1.25/book")
            val h = Harness(this, publications = listOf(partial.copy(links = listOf(local))))
            runCurrent()
            val untilConsent = h.gateway.repository.requested.toList()
            val shown = h.state
            if (files == 0) h.page.confirmLocalNetwork()
            runCurrent()
            if ("full" in h.gateway.repository.waiting) {
                h.gateway.repository.answer("full", bookDocument(book("Treasure Island"), "full"))
                runCurrent()
            }
            assertTrue(untilConsent.isEmpty())
            if (files == 0) {
                assertEquals("192.168.1.25", shown.localNetworkHost)
                assertEquals(listOf("full"), h.gateway.repository.requested)
            } else assertNull(shown.localNetworkHost)
            assertIs<BookMainAction.Download>(h.state.action)
            assertTrue(h.queue.requests.isEmpty())
        }
    }

    @Test fun unknownFilesStayInPlaceUntilTheDetailConfirmsAUsableEdition() = runTest {
        val partial = withFullEntry(book("Treasure Island", files = 0))
        val h = Harness(this, publications = listOf(partial))
        runCurrent()
        val whileLoading = h.state.action
        h.page.download()
        h.gateway.repository.answer("full", bookDocument(book("Treasure Island"), "full"))
        runCurrent()
        assertEquals(BookMainAction.CheckingFiles, whileLoading)
        assertIs<BookMainAction.Download>(h.state.action)
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun unresolvedOfferCanRetryAndThenShowThatThereIsNoDownloadableEdition() = runTest {
        val stub = withFullEntry(book("Treasure Island", files = 0))
        val h = Harness(this, publications = listOf(stub))
        runCurrent()
        h.gateway.repository.answer("full", failure(CatalogueErrorKind.Timeout))
        runCurrent()
        val afterFailure = h.state.loadContent
        h.page.retryLoad()
        runCurrent()
        h.gateway.repository.answer("full", bookDocument(book("Treasure Island", files = 0), "full"))
        runCurrent()
        assertEquals(CatalogueBrowseContent.Failed(CataloguePageFailure.TimedOut), afterFailure)
        assertEquals(BookMainAction.NoDownload, h.state.action)
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun savedCopyIsReadableEvenWhileOptionalDetailsAreLoading() = runTest {
        val h = Harness(this, publications = listOf(withFullEntry(book("Treasure Island"))))
        h.libraryRows[CatalogueEntryIdentity("id:Treasure Island")] = "library-uuid"
        runCurrent()
        val beforeDetail = h.state.action
        h.page.download()
        h.gateway.repository.answer("full", failure(CatalogueErrorKind.Timeout))
        runCurrent()
        assertEquals(BookMainAction.Done("library-uuid"), beforeDetail)
        assertEquals(beforeDetail, h.state.action)
        h.page.readNow()
        assertEquals(BookNavigation.Read("library-uuid"), h.state.navigation)
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun partial_entry_follows_its_full_entry_link_and_download_uses_that_document() = runTest {
        val partial = book("Treasure Island").copy(links = listOf(link("full", relations = listOf("alternate")).copy(
            mediaType = CatalogueMediaType("application", "atom+xml", mapOf("type" to "entry", "profile" to "opds-catalog")))))
        val h = Harness(this, publications = listOf(partial)); runCurrent()
        val beforeDetail = h.state.action
        val full = partial.copy(summary = text("Full description"), acquisitionChoices = book("Treasure Island", files = 2).acquisitionChoices)
        h.gateway.repository.answer("full", bookDocument(full, "full")); runCurrent()
        assertEquals(listOf("full"), h.gateway.repository.requested)
        assertIs<BookMainAction.Download>(beforeDetail)
        assertEquals("Full description", h.state.book!!.summary.display())
        assertEquals(2, h.state.files.size)
        h.page.download(); runCurrent()
        assertEquals("$ORIGIN/full", h.queue.requests.single().listingUrl)
    }

    @Test fun standaloneAlternateForAnotherIdCannotReplaceOrAddOverTheSelectedPublication() = runTest {
        val original = withFullEntry(book("Treasure Island"))
        val h = Harness(this, publications = listOf(original))
        runCurrent()
        val beforeDetail = h.state.book!!.publicationKey
        val other = book("Treasure Island", id = "unrelated-edition")
        h.gateway.repository.answer("full", bookDocument(other, "full"))
        runCurrent()
        h.page.download()
        runCurrent()

        assertEquals(beforeDetail, h.state.book!!.publicationKey)
        assertEquals(original.publicationKey, h.queue.requests.single().publicationKey)
        assertEquals("$ORIGIN/listing", h.queue.requests.single().listingUrl)
    }

    @Test fun retryKeepsTheKnownListingFileWhenItsPreviouslyValidAlternateChangesBooks() = runTest {
        val original = withFullEntry(book("Treasure Island"))
        val h = Harness(this, publications = listOf(original))
        runCurrent()
        h.gateway.repository.answer("full", bookDocument(original, "full"))
        runCurrent()
        h.page.retryLoad()
        runCurrent()
        val unrelated = book("Treasure Island", id = "unrelated-edition")
        h.gateway.repository.answer("full", bookDocument(unrelated, "full"))
        runCurrent()
        h.page.download()
        runCurrent()

        assertEquals(original.publicationKey, h.state.book!!.publicationKey)
        val request = h.queue.requests.single()
        assertEquals(original.publicationKey, request.publicationKey)
        assertEquals("$ORIGIN/listing", request.listingUrl)
    }

    @Test fun retryOfAnUnresolvedEditionNeverOffersOrQueuesADifferentPublicationId() = runTest {
        val original = withFullEntry(book("Treasure Island", files = 0))
        val h = Harness(this, publications = listOf(original))
        runCurrent()
        h.gateway.repository.answer("full", failure(CatalogueErrorKind.Timeout))
        runCurrent()
        h.page.retryLoad()
        runCurrent()
        val unrelated = book("Treasure Island", id = "unrelated-edition")
        h.gateway.repository.answer("full", bookDocument(unrelated, "full"))
        runCurrent()
        h.page.download()
        runCurrent()

        assertEquals(original.publicationKey, h.state.book!!.publicationKey)
        assertFalse(h.state.action is BookMainAction.Download)
        assertTrue(h.queue.requests.isEmpty())
    }

    @Test fun failing_full_entry_keeps_the_partial_entry_from_the_listing() = runTest {
        val partial = book("Treasure Island").copy(links = listOf(link("full", relations = listOf("alternate")).copy(
            mediaType = CatalogueMediaType("application", "atom+xml", mapOf("type" to "entry", "profile" to "opds-catalog")))))
        val h = Harness(this, publications = listOf(partial)); runCurrent()
        h.gateway.repository.answer("full", failure(CatalogueErrorKind.Timeout)); runCurrent()
        assertFalse(h.state.loadFailed)
        assertEquals("Treasure Island", h.state.book!!.title.display())
        h.page.download(); runCurrent()
        assertEquals("$ORIGIN/listing", h.queue.requests.single().listingUrl)
    }

    @Test fun full_entry_that_lists_other_books_keeps_the_partial_entry_from_the_listing() = runTest {
        val partial = book("Treasure Island").copy(links = listOf(link("full", relations = listOf("alternate")).copy(
            mediaType = CatalogueMediaType("application", "atom+xml", mapOf("type" to "entry", "profile" to "opds-catalog")))))
        val h = Harness(this, publications = listOf(partial)); runCurrent()
        h.gateway.repository.answer("full", feed("full", books = listOf(book("Kidnapped")))); runCurrent()
        assertFalse(h.state.loadFailed)
        h.page.download(); runCurrent()
        assertEquals("$ORIGIN/listing", h.queue.requests.single().listingUrl)
    }

    @Test fun completed_mapping_stays_live_when_finished_queue_rows_are_removed() = runTest {
        val h = Harness(this); runCurrent()
        h.libraryRows[CatalogueEntryIdentity("id:Treasure Island")] = "library-uuid"
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Done).copy(libraryBookId = "library-uuid")); runCurrent()
        h.queue.rows.value = emptyList(); runCurrent()
        assertEquals(BookMainAction.Done("library-uuid"), h.state.action)
    }

    @Test fun removing_the_library_copy_lets_the_open_book_page_request_it_again() = runTest {
        val h = Harness(this)
        runCurrent()
        h.libraryRows[CatalogueEntryIdentity("id:Treasure Island")] = "library-uuid"
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Done).copy(libraryBookId = "library-uuid"))
        runCurrent()
        assertIs<BookMainAction.Done>(h.state.action)

        h.libraryRows.clear()
        h.queue.rows.value = emptyList()
        runCurrent()
        assertIs<BookMainAction.Download>(h.state.action)
        h.page.download()
        runCurrent()
        assertEquals("id:Treasure Island", h.queue.requests.single().publicationKey)
    }

    @Test fun waiting_counts_only_other_running_downloads() = runTest {
        val h = Harness(this); runCurrent()
        for (count in 1..2) {
            h.queue.rows.value = listOf(acquisition(AcquisitionState.Waiting)) + (1..count).map { acquisition(AcquisitionState.Downloading).copy(requestId = "other$it", publicationKey = "other$it") }
            runCurrent(); assertEquals(count, assertIs<BookMainAction.Waiting>(h.state.action).otherDownloads)
        }
    }

    @Test fun file_selection_is_guarded_and_download_snapshots_the_selected_edition() = runTest {
        val first = book("Treasure Island", files = 2, edition = "Illustrated")
        val second = book("Treasure Island", id = "edition2", files = 2)
        val unavailable = second.acquisitionChoices.last().let { it.copy(isOpenable = false, action = CatalogueAcquisitionAction.NotAvailable(CatalogueUnavailableReason.UnsupportedFormat)) }
        val h = Harness(this, publications = listOf(first, second.copy(acquisitionChoices = listOf(second.acquisitionChoices.first(), unavailable))))
        runCurrent()
        assertEquals(1, h.state.selectedOrdinal)
        h.page.openFiles(); assertTrue(h.state.chooseFile)
        h.page.chooseFile(4); assertEquals(1, h.state.selectedOrdinal)
        h.page.chooseFile(3); assertEquals(3, h.state.selectedOrdinal)
        h.page.download(); runCurrent()
        assertFalse(h.state.chooseFile)
        assertEquals("edition2", h.queue.requests.single().publicationKey)
        assertEquals("application/epub+zip#1", h.queue.requests.single().representationKey)
    }

    @Test fun blocked_card_never_queues_even_a_sample_and_page_without_rights_has_no_invented_metadata() = runTest {
        for (reason in CatalogueUnavailableReason.entries) {
            val p = book("Treasure Island", author = null, files = 0).copy(acquisitionAction = CatalogueAcquisitionAction.NotAvailable(reason),
                unsupportedMediaType = CatalogueMediaType("application", "fictionbook+xml", emptyMap()).takeIf { reason == CatalogueUnavailableReason.UnsupportedFormat })
            val h = Harness(this, publications = listOf(p)); runCurrent()
            assertEquals(reason, assertIs<BookMainAction.Blocked>(h.state.action).blocked.reason)
            h.page.download(); runCurrent(); assertTrue(h.queue.requests.isEmpty())
            assertNull(h.state.book!!.rights); assertTrue(h.state.book!!.languages.isEmpty())
        }
    }

    @Test fun late_sign_in_answer_after_profile_change_never_saves_details_or_resumes_a_queue() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(AcquisitionFailureReason.SignIn))); runCurrent()
        h.page.signIn("rok", "secret"); runCurrent()
        h.gateway.source.value = CatalogueBrowseSource("different-profile", "Different", ORIGIN); runCurrent()
        assertTrue(h.state.closed, "profile change did not close page")
        h.gateway.repository.answer("listing", feed("listing", books = h.publications)); runCurrent()
        assertTrue(h.gateway.savedAccounts.isEmpty(), "late answer saved credentials")
        assertTrue(h.queue.actions.isEmpty(), "late answer resumed queue: ${h.queue.actions}")
        assertTrue(h.state.closed, "closed page reopened: ${h.state}")
    }

    @Test fun failure_actions_follow_downloads_copy_and_are_not_cancel() = runTest {
        val h = Harness(this); runCurrent()
        for (reason in AcquisitionFailureReason.entries) {
            h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(reason))); runCurrent()
            val action = assertIs<BookMainAction.Failed>(h.state.action)
            assertEquals(reason, action.acquisition.state.failureReason)
            h.page.cancelDownload(); runCurrent(); assertTrue(h.queue.cancelled.isEmpty())
            h.page.failureAction(); runCurrent()
            if (reason == AcquisitionFailureReason.SignIn) assertNotNull(h.state.signIn)
            else assertEquals(if (reason in listOf(AcquisitionFailureReason.TooLarge, AcquisitionFailureReason.ConversionTooLarge, AcquisitionFailureReason.Invalid, AcquisitionFailureReason.Protected)) "dismiss" else "retry", h.queue.actions.last())
        }
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Interrupted)); runCurrent()
        h.page.failureAction(); runCurrent(); assertEquals("startAgain", h.queue.actions.last())
    }

    @Test fun refused_credential_write_ends_book_sign_in_without_resuming_downloads() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(AcquisitionFailureReason.SignIn))); runCurrent()
        h.gateway.settings.failWrites = true
        h.page.signIn("reader", "secret"); runCurrent()
        h.gateway.repository.answer("listing", feed("listing", books = h.publications)); runCurrent()
        assertTrue(h.gateway.savedAccounts.isEmpty())
        assertNull(h.state.signIn)
        assertEquals(CatalogueBrowseContent.Failed(CataloguePageFailure.SaveRefused), h.state.loadContent)
        assertTrue(h.queue.actions.isEmpty())
    }

    @Test fun a_failed_credential_save_that_is_not_a_refused_write_shows_the_generic_error_and_does_not_crash() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(AcquisitionFailureReason.SignIn))); runCurrent()
        h.gateway.saveFailure = IllegalStateException("keystore broke")
        h.page.signIn("reader", "secret"); runCurrent()
        h.gateway.repository.answer("listing", feed("listing", books = h.publications)); runCurrent()
        assertNull(h.state.signIn)
        assertEquals(CatalogueBrowseContent.Failed(CataloguePageFailure.CatalogueError), h.state.loadContent)
        assertTrue(h.queue.actions.isEmpty())
    }

    @Test fun a_cancelled_credential_save_is_not_reported() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(AcquisitionFailureReason.SignIn))); runCurrent()
        h.gateway.saveFailure = kotlinx.coroutines.CancellationException("closed")
        h.page.signIn("reader", "secret"); runCurrent()
        h.gateway.repository.answer("listing", feed("listing", books = h.publications)); runCurrent()
        assertNull(h.state.loadContent)
    }

    @Test fun sign_in_is_not_saved_until_success_and_continues_the_download() = runTest {
        val h = Harness(this); runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(AcquisitionFailureReason.SignIn))); runCurrent()
        assertNotNull(h.state.signIn)
        h.page.signIn("rok", "wrong"); runCurrent()
        assertTrue(h.gateway.savedAccounts.isEmpty())
        h.gateway.repository.answer("listing", failure(CatalogueErrorKind.SignInNeeded)); runCurrent()
        assertTrue(h.gateway.savedAccounts.isEmpty()); assertTrue(h.state.signIn!!.wrongDetails)
        h.page.signIn("rok", ""); runCurrent()
        h.gateway.repository.answer("listing", feed("listing", books = listOf(book("Treasure Island")))); runCurrent()
        assertEquals(listOf(OpdsAccountDetails("rok", "")), h.gateway.savedAccounts)
        assertEquals(listOf("signedIn"), h.queue.actions); assertNull(h.state.signIn)
    }

    @Test fun returning_rechecks_library_and_leaving_does_not_cancel_queue() = runTest {
        val h = Harness(this); runCurrent()
        h.libraryRows[CatalogueEntryIdentity("id:Treasure Island")] = "library-uuid"
        h.page.onReturn(); runCurrent()
        assertEquals(BookMainAction.Done("library-uuid"), h.state.action)
        h.libraryRows.clear(); h.page.onReturn(); runCurrent()
        assertIs<BookMainAction.Download>(h.state.action)
        h.page.cancel(); assertTrue(h.queue.cancelled.isEmpty())
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Downloading)); runCurrent()
        assertIs<BookMainAction.Download>(h.state.action)
    }

    @Test fun lost_reference_returns_to_catalogue_root() = runTest {
        val h = Harness(this, missing = true); runCurrent()
        assertEquals(BookNavigation.CatalogueRoot, h.state.navigation)
        assertTrue(h.gateway.repository.requested.isEmpty())
    }

    @Test fun disabled_source_or_changed_profile_closes_without_canceling_another_profiles_queue() = runTest {
        for (next in listOf(null, CatalogueBrowseSource("profile-2", "Other", ORIGIN))) {
            val h = Harness(this); runCurrent()
            h.gateway.source.value = next; runCurrent()
            assertTrue(h.state.closed); assertNull(h.state.book)
            assertTrue(h.queue.cancelled.isEmpty())
        }
    }

    companion object {
        fun acquisition(state: AcquisitionState) = CatalogueAcquisition("request", SOURCE, "id:Treasure Island", "application/epub+zip#1", null, "Treasure Island", "Robert Louis Stevenson", null, "Project Gutenberg", state, 1, 1_200_000, 500_000, null, null, null, 0, 0, null, 1)
    }

    @Test fun sign_in_to_a_local_http_server_asks_before_the_password_is_sent() = runTest {
        val h = Harness(this)
        h.gateway.source.value = CatalogueBrowseSource("profile-1", "NAS", "http://192.168.1.5/dav", webdav = true)
        runCurrent()
        h.queue.rows.value = listOf(acquisition(AcquisitionState.Failed(AcquisitionFailureReason.SignIn))); runCurrent()
        h.page.signIn("rok", "secret"); runCurrent()
        assertEquals(CatalogueSignInState(askPlainHttp = true), h.state.signIn)
        assertTrue(h.gateway.repository.requested.isEmpty())
        h.page.confirmPlainHttp(); runCurrent()
        assertEquals(listOf("listing"), h.gateway.repository.requested)
        h.gateway.repository.answer("listing", feed("listing", books = h.publications)); runCurrent()
        assertEquals(listOf(OpdsAccountDetails("rok", "secret")), h.gateway.savedAccounts)
    }
}
