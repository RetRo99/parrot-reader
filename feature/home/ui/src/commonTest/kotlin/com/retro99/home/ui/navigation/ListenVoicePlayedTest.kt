package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.reader.ListenTrouble
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** QA-BUG-1021: only a Listen whose hidden reader got its voice going is told to count reading time. */
@OptIn(ExperimentalCoroutinesApi::class)
class ListenVoicePlayedTest {
    private fun reader(book: String) =
        HomeDestination.Reader(serverId = "s", bookUuid = book, bookType = BookType.EBOOK, listenMode = true, listenWithDeviceVoice = true)

    private fun TestScope.coordinator(played: MutableList<String>) = ListenCoordinator(
        scope = backgroundScope,
        nowPlayingBook = MutableStateFlow<String?>(null),
        showVisibleReader = {},
        voicePlayed = { played += it.destination.bookUuid },
    )

    @Test fun `a started Listen counts its book`() = runTest {
        val played = mutableListOf<String>()
        val c = coordinator(played)
        val id = c.listen(reader("b1"))!!.id
        c.started(id)
        assertEquals(listOf("b1"), played)
    }

    @Test fun `a cancelled Listen counts nothing even when its start signal comes late`() = runTest {
        val played = mutableListOf<String>()
        val c = coordinator(played)
        val id = c.listen(reader("b1"))!!.id
        c.cancel()
        c.started(id)
        assertEquals(emptyList(), played)
    }

    @Test fun `a failed Listen counts nothing`() = runTest {
        val played = mutableListOf<String>()
        val c = coordinator(played)
        val id = c.listen(reader("b1"))!!.id
        c.trouble(id, ListenTrouble.Failed)
        c.started(id)
        assertEquals(emptyList(), played)
    }
}
