package com.retro99.home.ui.navigation

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.playback.NowPlayingInfo
import com.retro99.reader.ui.reader.ListenPlayerAction
import com.retro99.reader.ui.reader.listenPlayerControls
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OnePlayerContractTest {
    @Test fun `every kind shares control order and localized names`() {
        for (kind in BookType.entries) {
            for (play in listOf("Play", "Pause", "Continues shortly", "Abspielen")) {
                val controls = listenPlayerControls(kind, play, "Show listening controls")
                assertEquals(listOf(ListenPlayerAction.Play, ListenPlayerAction.Open), controls.map { it.action })
                assertEquals(listOf(play, "Show listening controls"), controls.map { it.label })
            }
        }
    }
    @Test fun `no book produces no mini player controls`() {
        assertTrue(listenPlayerControls(null, "Play", "Show listening controls").isEmpty())
        assertEquals(MiniPlayerPlacement.Hidden, miniPlayerPlacement(isInReader = false, info = null, frameShowsTabs = false))
        assertNull(miniPlayerDestination(null))
    }
    @Test fun `each kind opens its existing book or audio player without starting playback`() {
        for (kind in BookType.entries) {
            val info = NowPlayingInfo("server", "book", kind, "Book", null)
            val destination = miniPlayerDestination(info)!!
            assertEquals("server", destination.serverId)
            assertEquals("book", destination.bookUuid)
            assertEquals(kind, destination.bookType)
            assertEquals(kind == BookType.AUDIOBOOK, destination.opensAudiobookPlayer())
            assertFalse(destination.listenMode)
            assertEquals(kind == BookType.EBOOK || kind == BookType.READALOUD, destination.showListeningControls)
            assertEquals(MiniPlayerPlacement.Floating, miniPlayerPlacement(isInReader = false, info, frameShowsTabs = false))
            assertEquals(MiniPlayerPlacement.Hidden, miniPlayerPlacement(isInReader = true, info, frameShowsTabs = true))
            val wide = if (kind == BookType.AUDIOBOOK) MiniPlayerPlacement.Floating else MiniPlayerPlacement.Frame
            assertEquals(wide, miniPlayerPlacement(isInReader = false, info, frameShowsTabs = true))
        }
    }
}
