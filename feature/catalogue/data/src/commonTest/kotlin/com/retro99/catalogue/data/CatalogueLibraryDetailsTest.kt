package com.retro99.catalogue.data

import com.retro99.catalogue.domain.CatalogueEntryIdentity
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.*

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class CatalogueLibraryDetailsTest {
    @Test fun an_exact_bundled_edition_already_on_device_needs_no_acquisition_history() = runTest {
        val h = QueueHarness(backgroundScope)
        val (address, hash) = com.retro99.catalogue.domain.bundledEditionHashes.entries.first()
        h.world.addToLibrary("p1", hash, "existing-copy")
        val lookup = DatabaseCatalogueLibraryLookup(h.session, h.sources) { h.world.activeProfile }
        val entry = CatalogueEntryIdentity(address)
        val source = com.retro99.server.api.PublicCatalogueSources.BUNDLED_ID
        assertEquals(com.retro99.catalogue.domain.CatalogueLibraryBook("existing-copy", null, false),
            lookup.libraryDetailsFor(source, listOf(entry))[entry])
        h.world.booksOnDevice.getValue("p1").clear()
        assertTrue(lookup.libraryDetailsFor(source, listOf(entry)).isEmpty())
    }

    @Test fun acquisition_date_survives_purging_downloads_and_a_removed_library_book_is_not_done() = runTest {
        val h = QueueHarness(backgroundScope)
        h.queue.request(bookRequest(1)); runCurrent()
        val provenance = h.sources.peek().single()
        h.world.time += com.retro99.catalogue.domain.CatalogueAcquisitionLimits.FINISHED_RETENTION_MILLIS + 1
        h.queue.purgeExpired()
        assertTrue(h.database.peek("p1").isEmpty())
        val lookup = DatabaseCatalogueLibraryLookup(h.session, h.sources) { h.world.activeProfile }
        val entry = CatalogueEntryIdentity("book-1")
        val details = lookup.libraryDetailsFor("source-1", listOf(entry)).getValue(entry)
        assertEquals(provenance.libraryBookId, details.libraryBookId)
        assertEquals(provenance.catalogueName, lookup.sourceNameForBook(details.libraryBookId))
        assertEquals(provenance.acquiredAt, details.acquiredAt)
        h.world.libraryBooks.getValue("p1").clear()
        assertTrue(lookup.libraryDetailsFor("source-1", listOf(entry)).isEmpty())
    }
}
