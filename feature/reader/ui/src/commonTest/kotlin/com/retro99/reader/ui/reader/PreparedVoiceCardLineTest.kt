package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import com.retro99.reader.ui.tts.PreparedReadLive
import resources.translations.reader_tts_prepared_read_live_card_line
import resources.translations.reader_tts_prepared_voice_card_line

class PreparedVoiceCardLineTest {

    @Test
    fun `another voice line names the voice whose prepared audio is playing`() {
        assertEquals(
            PreparedVoiceCardLine(StringRes.reader_tts_prepared_voice_card_line, listOf("F1")),
            preparedVoiceCardLine("F1"),
        )
    }

    @Test
    fun `no line is shown when prepared audio from another voice is not playing`() {
        assertNull(preparedVoiceCardLine(null))
    }

    @Test
    fun `RA-15 review - sentences read live are told - with how many`() {
        assertEquals(
            PreparedVoiceCardLine(StringRes.reader_tts_prepared_read_live_card_line, listOf(3, 40)),
            preparedReadLiveCardLine(PreparedReadLive(sentences = 3, of = 40)),
        )
        assertNull(preparedReadLiveCardLine(null))
    }
}
