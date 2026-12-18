package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsVoice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppleVoicesTest {

    private val zoe = "com.apple.voice.premium.en-US.Zoe"

    @Test
    fun `a synced Apple voice this device lacks is named from its id`() {
        assertEquals("Zoe", missingAppleVoiceName(zoe, emptyList()))
        assertEquals("Samantha", missingAppleVoiceName("com.apple.ttsbundle.Samantha-compact", emptyList()))
    }

    @Test
    fun `an installed voice or the system voice or another engine voice is not missing`() {
        assertNull(missingAppleVoiceName(zoe, listOf(TtsVoice(zoe, "Zoe", "en-US"))))
        assertNull(missingAppleVoiceName(null, emptyList()))
        assertNull(missingAppleVoiceName("kokoro_af_heart", emptyList()))
    }

    @Test
    fun `a region lists Premium then Enhanced then Default then by name`() {
        fun row(name: String, quality: Int) = SystemVoiceRow(TtsVoice(name, name, "en-US", quality = quality, ownName = name), 1)
        val rows = listOf(row("Alex", 300), row("Zoe", 500), row("Ava", 400), row("Evan", 500))
        assertEquals(listOf("Evan", "Zoe", "Ava", "Alex"), rows.sortedAppleFirst().map { it.voice.name })
    }
}
