package com.retro99.reader.ui.reader

import com.retro99.translations.StringRes
import kotlin.test.Test
import kotlin.test.assertEquals
import resources.translations.reader_audio_natural_web
import resources.translations.endpoint_audio_line
import resources.translations.reader_audio_no_narration
import resources.translations.reader_audio_no_narration_web
import resources.translations.reader_audio_prepared_web

/** The Listening panel's line under the voice card names the voice that really reads. */
class DeviceVoiceLineTest {

    @Test
    fun `a natural voice on the web is not called the browser voice`() {
        assertEquals(StringRes.reader_audio_natural_web, deviceVoiceLine(isWeb = true, playingPrepared = false, naturalVoice = true))
    }

    @Test
    fun `the browser voice on the web keeps its line`() {
        assertEquals(StringRes.reader_audio_no_narration_web, deviceVoiceLine(isWeb = true, playingPrepared = false, naturalVoice = false))
    }

    @Test
    fun `prepared audio on the web wins over a natural voice`() {
        assertEquals(StringRes.reader_audio_prepared_web, deviceVoiceLine(isWeb = true, playingPrepared = true, naturalVoice = true))
    }

    @Test
    fun `phones keep their line whatever the voice`() {
        assertEquals(StringRes.reader_audio_no_narration, deviceVoiceLine(isWeb = false, playingPrepared = false, naturalVoice = true))
    }

    @Test
    fun `the speech server's voice is named as the reader of the book on a phone`() {
        assertEquals(StringRes.endpoint_audio_line, deviceVoiceLine(isWeb = false, playingPrepared = false, naturalVoice = true, speechServer = true))
        assertEquals(StringRes.reader_audio_no_narration, deviceVoiceLine(isWeb = false, playingPrepared = false, naturalVoice = true, speechServer = false))
    }
}
