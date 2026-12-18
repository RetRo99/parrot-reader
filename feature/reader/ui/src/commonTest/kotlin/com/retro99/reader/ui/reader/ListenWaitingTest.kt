package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The dock says "Starting…" only while the engine waits for the first audio of a session (a start on its way, or the
 * first clip being made, also after a voice change); never in the gap between two sentences of a running session.
 */
class ListenWaitingTest {
    private val running = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", isListening = true, isSessionRunning = true)

    private fun dockState(v: ReaderViewState) = listenState(
        isListening = v.isListening, isReadingOn = v.isReadingOn, isAwaitingAudio = v.isWaitingForFirstAudio,
        hasFailed = false, isOffline = false,
    )

    @Test fun `between sentences while playing the state is PLAYING`() {
        val gap = running.copy(isPlaying = false, isNarrationLoading = false, isNarrationStartPending = false)
        assertTrue(gap.isReadingOn)
        assertFalse(gap.isWaitingForFirstAudio, "the gap between two sentences counts as waiting for first audio")
        assertEquals(ListenState.PLAYING, dockState(gap))
    }

    @Test fun `a start on its way is LOADING`() {
        val start = running.copy(isSessionRunning = false, isNarrationStartPending = true)
        assertEquals(ListenState.LOADING, dockState(start))
    }

    @Test fun `the first clip being made is LOADING also after a voice change`() {
        assertEquals(ListenState.LOADING, dockState(running.copy(isNarrationLoading = true)))
    }

    @Test fun `audible audio and a pause are never LOADING`() {
        assertEquals(ListenState.PLAYING, dockState(running.copy(isPlaying = true, isNarrationLoading = true)))
        assertEquals(ListenState.PAUSED, dockState(running.copy(isSessionRunning = false, isNarrationLoading = true)))
    }
}
