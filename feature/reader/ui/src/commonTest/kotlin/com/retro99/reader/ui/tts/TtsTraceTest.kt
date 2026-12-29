package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TtsTraceTest {

    @Test
    fun ownVoiceHasItsOwnPlaybackTraceLabel() {
        assertEquals("own_voice", OWN_VOICE_ID.traceEngineName().lowercase())
        assertEquals("system", "en-us-device".traceEngineName().lowercase())
        assertEquals("supertonic", "supertonic:9".traceEngineName().lowercase())
    }

    @Test
    fun aLineParsesBackIntoItsFields() {
        val line = TtsTrace.line(1234L, "audio.start", "ch" to "ch02.xhtml", "idx" to 7, "voice" to "kokoro", "el" to null)
        assertEquals("1234 audio.start ch=ch02.xhtml idx=7 voice=kokoro el=null", line)
        assertEquals(
            Triple(1234L, "audio.start", mapOf("ch" to "ch02.xhtml", "idx" to "7", "voice" to "kokoro", "el" to "null")),
            TtsTrace.parse(line),
        )
    }

    @Test
    fun spacesInAValueDoNotSplitIt() {
        val parsed = TtsTrace.parse(TtsTrace.line(1L, "place.reading", "ch" to "Chapter 2.xhtml"))
        assertEquals("Chapter_2.xhtml", parsed?.third?.get("ch"))
    }

    @Test
    fun aLineWithoutATimeIsNotATraceLine() {
        assertNull(TtsTrace.parse("audio.start idx=1"))
    }
}
