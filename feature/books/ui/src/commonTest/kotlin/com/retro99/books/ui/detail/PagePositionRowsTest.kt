package com.retro99.books.ui.detail

import com.retro99.books.domain.model.BookHome
import com.retro99.books.domain.model.links.CopyKey
import com.retro99.books.domain.model.links.CopySource
import com.retro99.books.domain.model.links.LinkedCopy
import com.retro99.reader.domain.positions.CopyPositionRow
import com.retro99.reader.domain.positions.PositionSource
import kotlin.test.Test
import kotlin.test.assertEquals

class PagePositionRowsTest {
    private fun copy(id: String) = LinkedCopy(CopyKey(CopySource.Storyteller, id), "server", id,
        "The Lantern Ferry", BookHome.Storyteller, true, false, false, true)
    private fun row(id: String, candidate: String = id) = CopyPositionRow(copy(id), null,
        null, null, PositionSource.ThisDevice, false, false, null, candidateId = candidate)

    @Test
    fun `two linked copies give one line each`() {
        val rows = listOf(row("ebook"), row("audio"))
        assertEquals(rows, pagePositionRows(rows))
    }

    @Test
    fun `a lone copy shows no row`() {
        assertEquals(emptyList(), pagePositionRows(listOf(row("ebook"))))
        assertEquals(emptyList(), pagePositionRows(emptyList()))
    }

    @Test
    fun `a disagreeing copy shows its first candidate once`() {
        // ObserveCopyPositionsUseCase lists the newer candidate first.
        val server = row("ebook", "ebook|server")
        val local = row("ebook", "ebook|local")
        val audio = row("audio")
        assertEquals(listOf(server, audio), pagePositionRows(listOf(server, local, audio)))
    }
}
