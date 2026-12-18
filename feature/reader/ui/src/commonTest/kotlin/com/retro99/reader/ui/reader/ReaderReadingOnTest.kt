package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * One state drives every read-aloud control (D1, RA-1): while the session runs and the next
 * sentence is being made nothing is audible, yet reading is on and the button must say Pause.
 */
class ReaderReadingOnTest {
    private val waiting = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        isListening = true,
        isPlaying = false,
        isSessionRunning = true,
    )

    @Test
    fun `a session waiting for its next sentence is on and busy`() {
        assertTrue(waiting.isReadingOn, "the wait shows Play although reading is on")
        assertTrue(waiting.isAwaitingAudio, "the wait shows no busy sign")
    }

    @Test
    fun `a start on its way is on and busy`() {
        val starting = waiting.copy(isSessionRunning = false, isNarrationStartPending = true, isNarrationLoading = true)
        assertTrue(starting.isReadingOn)
        assertTrue(starting.isAwaitingAudio)
    }

    @Test
    fun `audible audio is on and not busy and a pause is neither`() {
        val playing = waiting.copy(isPlaying = true)
        assertTrue(playing.isReadingOn)
        assertFalse(playing.isAwaitingAudio)
        val paused = waiting.copy(isSessionRunning = false)
        assertFalse(paused.isReadingOn)
        assertFalse(paused.isAwaitingAudio)
    }

    @Test
    fun `Listen with auto play during a wait keeps reading on`() {
        var playbackRequests = 0
        ReaderListeningStart({}, {}, { playbackRequests++ }).start(
            source = ListenSource.DEVICE_VOICE,
            hasNarration = false,
            readAloudAvailable = true,
            voicesLoaded = true,
            readAloudEnabled = true,
            isPlaying = waiting.isReadingOn,
            autoPlay = true,
        )
        assertEquals(0, playbackRequests, "a Listen press in the wait toggled the running session off")
    }

    @Test
    fun `the falling-behind line shows only while reading is on`() {
        val behind = waiting.copy(isLiveFallingBehind = true)
        assertTrue(behind.showsLiveFallingBehind, "reading on")
        assertFalse(behind.copy(isSessionRunning = false).showsLiveFallingBehind, "the line stays while paused")
    }
}
