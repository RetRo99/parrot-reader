package com.retro99.reader.ui.reader

import com.retro99.reader.ui.tts.TtsVoice
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** The voice picker names a book's language ("Slovenian") even when the phone has no voice for it. */
class VoiceLanguageLabelTest {
    private val saved = Locale.getDefault()

    @BeforeTest
    fun english() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest
    fun restore() = Locale.setDefault(saved)

    @Test
    fun `a language with no phone voice is named and not shown as its code`() {
        assertEquals("Slovenian", voiceLanguageLabel("sl", systemLabel = null))
        assertEquals("Croatian", voiceLanguageLabel("hr", systemLabel = null))
    }

    @Test
    fun `the phone's own name for a language wins`() {
        assertEquals("Slovenščina", voiceLanguageLabel("sl", systemLabel = "Slovenščina"))
    }

    @Test
    fun `the name follows the app's language`() {
        Locale.setDefault(Locale.GERMAN)
        assertEquals("Slowenisch", voiceLanguageLabel("sl", systemLabel = null))
    }
}

/** The voice card under "Listening" names the language the voice really reads, not its "en" tag. */
class VoiceCardLanguageTest {
    private val saved = Locale.getDefault()

    @BeforeTest
    fun english() = Locale.setDefault(Locale.ENGLISH)

    @AfterTest
    fun restore() = Locale.setDefault(saved)

    private val supertonic = TtsVoice(id = "supertonic:0", name = "F1", locale = "en", isNeural = true)
    private val kokoro = TtsVoice(id = "kokoro:af_heart", name = "Heart", locale = "en-US", isNeural = true)
    private val system = TtsVoice(id = "system:sl-si-x-abc", name = "Slovenian", locale = "sl-SI")

    @Test
    fun `a Supertonic voice on a Slovenian book says Slovenian`() {
        assertEquals("Slovenian", voiceCardLanguage(supertonic, "sl", slovenian = true))
        assertEquals("Slovenian", voiceCardLanguage(supertonic, "sl-SI", slovenian = true))
    }

    @Test
    fun `a Supertonic voice on a Slovenian book keeps its tag while the voice is hidden`() {
        assertEquals("en", voiceCardLanguage(supertonic, "sl"))
    }

    @Test
    fun `a Supertonic voice on an English or unknown book keeps its tag`() {
        assertEquals("en", voiceCardLanguage(supertonic, "en-GB"))
        assertEquals("en", voiceCardLanguage(supertonic, null))
        assertEquals("en", voiceCardLanguage(supertonic, "zh"))
    }

    @Test
    fun `Kokoro and phone voices keep their own locale`() {
        assertEquals("en-US", voiceCardLanguage(kokoro, "sl"))
        assertEquals("sl-SI", voiceCardLanguage(system, "sl"))
    }

    @Test
    fun `no voice has no language`() {
        assertEquals(null, voiceCardLanguage(null, "sl"))
    }
}
