package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookDomainModel
import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.pairing.PairStage
import com.retro99.books.domain.pairing.PairState
import com.retro99.books.ui.model.BookUiModel
import com.retro99.books.ui.model.MediaResourceUiModel
import com.retro99.server.api.MediaResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PairLogicTest {
    private fun ui(vararg types: String) = BookUiModel.LibraryBook(
        uuid = "b", serverId = "local", serverType = null, title = "Book", description = null, coverUrl = null,
        author = null, publicationDate = null, addedAt = "2026-10-01", lastOpenedAt = null, home = BookHome.ThisDevice,
        mediaResources = types.map { MediaResourceUiModel(it, "/p", "none", null, null, null) },
    )

    private fun dom(id: String, title: String, vararg types: String) = BookDomainModel.LibraryBook(
        uuid = id, serverId = "local", serverType = null, title = title, description = null, coverUrl = null,
        author = "Jane Doe", publicationDate = null, addedAt = "2026-10-01", lastOpenedAt = null,
        mediaResources = types.map { MediaResource(it, "/p") },
    )

    @Test
    fun `an ebook page offers pairing with an audiobook`() {
        assertEquals(PairRow.PairWithAudiobook, pairRow(ui("ebook"), hasPairer = true, hasNarrated = false))
    }

    @Test
    fun `an audiobook page offers pairing with an ebook`() {
        assertEquals(PairRow.PairWithEbook, pairRow(ui("audiobook"), hasPairer = true, hasNarrated = false))
    }

    @Test
    fun `a read-aloud or a book with both offers nothing`() {
        assertEquals(PairRow.None, pairRow(ui("ebook", "readaloud"), true, false))
        assertEquals(PairRow.None, pairRow(ui("ebook", "audiobook"), true, false))
    }

    @Test
    fun `without a pairer the page only says it is unavailable`() {
        assertEquals(PairRow.Unavailable, pairRow(ui("ebook"), hasPairer = false, hasNarrated = false))
        assertEquals(PairRow.None, pairRow(ui("ebook", "audiobook"), hasPairer = false, hasNarrated = false))
    }

    @Test
    fun `a book with a narrated edition shows open and unpair`() {
        assertEquals(PairRow.Narrated, pairRow(ui("ebook"), hasPairer = true, hasNarrated = true))
    }

    @Test
    fun `candidates for an ebook are library audiobooks that are not read-alouds and not itself`() {
        val all = listOf(dom("b", "Book", "ebook"), dom("a1", "Book", "audiobook"), dom("a2", "Other", "audiobook", "readaloud"), dom("e1", "Else", "ebook"))
        assertEquals(listOf("a1"), pairCandidates(ui("ebook"), all).map { it.book.id })
    }

    @Test
    fun `candidates for an audiobook are library ebooks and the likely one comes first`() {
        val all = listOf(dom("e0", "Zebra", "ebook"), dom("e1", "Book", "ebook"), dom("a1", "Book", "audiobook"))
        val ranked = pairCandidates(ui("audiobook"), all)
        assertEquals(listOf("e1", "e0"), ranked.map { it.book.id })
        assertEquals(listOf(true, false), ranked.map { it.likely })
    }

    @Test
    fun `the percent of a working pair follows its fraction`() {
        fun w(f: Float) = PairState.Working("p", "e", "a", PairStage.Speech, f)
        assertEquals(42, pairPercent(w(0.425f)))
        assertEquals(100, pairPercent(w(1.7f)))
        assertEquals(0, pairPercent(w(-1f)))
    }

    @Test
    fun `a state belongs to a book when it is the ebook or the audiobook of the pair`() {
        val w = PairState.Working("p", "e", "a", PairStage.Model, 0f)
        assertEquals(w, pairStateFor(w, "e"))
        assertEquals(w, pairStateFor(w, "a"))
        assertNull(pairStateFor(w, "x"))
        assertNull(pairStateFor(PairState.Idle, "e"))
    }
}
