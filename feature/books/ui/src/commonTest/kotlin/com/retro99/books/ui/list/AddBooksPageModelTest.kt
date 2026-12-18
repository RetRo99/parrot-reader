package com.retro99.books.ui.list

import resources.translations.*
import kotlin.test.Test
import kotlin.test.assertEquals

/** The Add books page's pure shape (redesign A6): its sections and which rows a platform has. */
class AddBooksPageModelTest {
    @Test
    fun `helpers are the audiobook folder only where the platform keeps audiobooks then paste`() {
        assertEquals(listOf(HelperRow.Paste), helperRows(audioFolder = false))
        assertEquals(listOf(HelperRow.AudioFolder, HelperRow.Paste), helperRows(audioFolder = true))
    }

    @Test
    fun `link import says Needs internet only while offline and only where links are supported`() {
        assertEquals(true, linkNeedsInternet(linksWork = true, offline = true))
        assertEquals(false, linkNeedsInternet(linksWork = true, offline = false))
        // The web and iPhone read no links, so the paste field never needs the network there.
        assertEquals(false, linkNeedsInternet(linksWork = false, offline = true))
    }
}

/** Redesign A6 round 1: how the page draws what an import said. */
class AddBooksPageMessageKindTest {
    private val failure = com.retro99.translations.StringRes.books_import_failure_generic

    @Test
    fun `a batch with a lost file is a problem even when others went in`() {
        assertEquals(com.retro99.base.ui.compose.StatusKind.Problem, importSummaryKind(ImportBatchSummary(3, 0, listOf("a.epub" to failure))))
        assertEquals(com.retro99.base.ui.compose.StatusKind.Problem, importSummaryKind(ImportBatchSummary(0, 0, listOf("a.epub" to failure))))
    }

    @Test
    fun `a batch that added books is a result and one that only found them there is a note`() {
        assertEquals(com.retro99.base.ui.compose.StatusKind.Done, importSummaryKind(ImportBatchSummary(2, 1, emptyList())))
        assertEquals(com.retro99.base.ui.compose.StatusKind.Note, importSummaryKind(ImportBatchSummary(0, 2, emptyList())))
    }

    @Test
    fun `only the already in your library refusal is a note`() {
        assertEquals(com.retro99.base.ui.compose.StatusKind.Note, importRefusalKind(com.retro99.translations.StringRes.books_import_already_on_shelf))
        assertEquals(com.retro99.base.ui.compose.StatusKind.Problem, importRefusalKind(com.retro99.translations.StringRes.read_text_empty))
        assertEquals(com.retro99.base.ui.compose.StatusKind.Problem, importRefusalKind(failure))
        assertEquals(com.retro99.base.ui.compose.StatusKind.Problem, importRefusalKind(com.retro99.translations.StringRes.read_link_unsupported_here))
    }
}
