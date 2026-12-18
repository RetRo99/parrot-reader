package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.LocatorState
import com.retro99.reader.ui.navigator.ReadAloudPageFollower
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Back to listening": the control shows while read aloud is on or paused and the page is not following the voice. */
class BackToListeningTest {
    private fun state(
        isListening: Boolean = true,
        isPlaying: Boolean = true,
        isAwayFromVoice: Boolean = true,
        activeSource: ListenSource? = null,
        isAwayFromRecordedNarration: Boolean = false,
    ) = ReaderViewState(
        bookType = BookType.EBOOK,
        bookUuid = "book",
        isListening = isListening,
        isPlaying = isPlaying,
        isAwayFromVoice = isAwayFromVoice,
        activeSource = activeSource,
        isAwayFromRecordedNarration = isAwayFromRecordedNarration,
    )

    @Test
    fun `playing and off screen shows the control`() {
        assertTrue(state(isPlaying = true, isAwayFromVoice = true).showsBackToListening)
    }

    @Test
    fun `paused and off screen shows the control`() {
        assertTrue(state(isPlaying = false, isAwayFromVoice = true).showsBackToListening)
    }

    @Test
    fun `the voice on screen hides the control`() {
        assertFalse(state(isAwayFromVoice = false).showsBackToListening)
    }

    @Test
    fun `stopped read aloud hides the control even when the page was left behind`() {
        assertFalse(state(isListening = false, isPlaying = false, isAwayFromVoice = true).showsBackToListening)
    }

    @Test
    fun `recorded return needs active recorded audio and its own away state`() {
        assertFalse(state(activeSource = ListenSource.NARRATION).showsBackToListening)
        assertTrue(state(activeSource = ListenSource.NARRATION, isAwayFromRecordedNarration = true).showsBackToListening)
        assertFalse(state(isPlaying = false, activeSource = ListenSource.NARRATION, isAwayFromRecordedNarration = true).showsBackToListening)
        assertFalse(state(isAwayFromVoice = false, isAwayFromRecordedNarration = true).showsBackToListening)
    }

    @Test
    fun `Listening return handles a paused built in voice and requires a recorded destination`() {
        val paused = state(isPlaying = false, isAwayFromVoice = false)
        assertTrue(paused.copy(listeningPreview = ListeningPreview(hasPausedPlaceAway = true)).canGoToListeningPlace)
        val recorded = paused.copy(activeSource = ListenSource.NARRATION, isAwayFromRecordedNarration = true)
        assertFalse(recorded.canGoToListeningPlace)
        for (destination in listOf(
            RecordedListeningReturn(chapterTitle = "Chapter 2", hasPreciseSync = true, pageNumber = 3),
            RecordedListeningReturn(chapterTitle = "Chapter 2", hasPreciseSync = false),
        )) {
            val mapped = recorded.copy(recordedListeningReturn = destination)
            assertTrue(mapped.canGoToListeningPlace)
            assertFalse(mapped.copy(isListening = false).canGoToListeningPlace)
        }
    }

    @Test
    fun `the tap follows the voice again and the control hides`() = runTest {
        val onPage = mutableSetOf("s1")
        val follower = ReadAloudPageFollower(
            isOnPage = { id -> id in onPage },
            highlight = { locator, _, goToSentence, _, _ -> if (goToSentence) onPage += locator.fragments!!.single() },
        )
        follower.onSentence(sentence("s1"), pageHref = "one", durationMs = 1_000)
        onPage.clear() // the reader scrolled away
        follower.onPageShown(pageHref = "one", narratedHref = "one")
        assertTrue(state(isAwayFromVoice = !follower.isFollowing.value).showsBackToListening)

        follower.backToVoice() // what the control's tap does

        assertTrue(follower.isFollowing.value)
        assertTrue("s1" in onPage, "the page went to the sentence being read")
        assertFalse(state(isAwayFromVoice = !follower.isFollowing.value).showsBackToListening)
    }

    private fun sentence(id: String) = LocatorState(
        href = "one", type = "application/xhtml+xml", title = null, progression = null,
        position = null, totalProgression = null, fragments = listOf(id),
    )
}
