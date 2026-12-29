package com.retro99.reader.ui.reader

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.tts.TtsVoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** QA-BUG-2671: what the guide hears when the reader's controls show. */
class GuideControlsEventsTest {
    @Test
    fun `controls already up when the reader opens are heard but not as the person showing them`() {
        assertEquals(listOf("controls"), guideControlsEvents(previous = null, now = true))
    }

    @Test
    fun `controls shown after the reader was on screen are also the person using the middle zone`() {
        assertEquals(listOf("controls:toggled", "controls"), guideControlsEvents(previous = false, now = true))
    }

    @Test
    fun `hiding the controls says nothing`() {
        assertEquals(emptyList(), guideControlsEvents(previous = true, now = false))
        assertEquals(emptyList(), guideControlsEvents(previous = null, now = false))
    }

    @Test
    fun `controls staying up say nothing again`() {
        assertEquals(emptyList(), guideControlsEvents(previous = true, now = true))
    }
    @Test
    fun `reader playback readiness requires a playable voice for readable text`() {
        val system = TtsVoice(id = "system", name = "System voice", locale = "en")
        val neural = TtsVoice(id = "neural", name = "Neural voice", locale = "en", isNeural = true, isDownloaded = false)
        val state = ReaderViewState(bookType = BookType.EBOOK, bookUuid = "book", ttsVoices = listOf(system, neural))
        assertFalse(state.playbackReadyForGuide)
        val readable = state.copy(isTtsReadAloud = true)
        assertTrue(readable.playbackReadyForGuide)
        val neuralOnly = readable.copy(ttsVoices = listOf(neural))
        assertFalse(neuralOnly.playbackReadyForGuide)
        assertTrue(neuralOnly.copy(defaultVoiceReadyForGuide = true).playbackReadyForGuide)
        assertFalse(readable.copy(selectedTtsVoiceId = neural.id).playbackReadyForGuide)
        assertTrue(readable.copy(selectedTtsVoiceId = neural.id, ttsVoices = listOf(neural.copy(isDownloaded = true))).playbackReadyForGuide)
    }
}
