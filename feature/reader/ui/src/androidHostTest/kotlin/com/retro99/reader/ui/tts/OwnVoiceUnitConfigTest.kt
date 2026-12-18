package com.retro99.reader.ui.tts

import com.k2fsa.sherpa.onnx.GenerationConfig
import com.retro99.base.ownvoice.OWN_VOICE_SHORT_TEMPERATURE
import com.retro99.base.ownvoice.ownVoiceCapChars
import com.retro99.base.ownvoice.ownVoiceConfigFor
import com.retro99.base.ownvoice.ownVoiceEngineExtra
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** QA-BUG-0658 wiring: what the synthesizer hands the engine for one unit. */
class OwnVoiceUnitConfigTest {
    private val base = GenerationConfig(speed = 1f, referenceSampleRate = 24000, silenceScale = 0f)

    @Test
    fun `a short unit is handed the low temperature`() {
        val config = ownVoiceUnitConfig(base, "Yes.", ownVoiceCapChars("Yes."))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, config.extra?.get("temperature"))
        assertEquals(ownVoiceEngineExtra("Yes.", ownVoiceCapChars("Yes.")), config.extra)
    }

    @Test
    fun `a unit of four words or more is handed no temperature`() {
        val unit = "The river was cold and wide."
        val config = ownVoiceUnitConfig(base, unit, ownVoiceCapChars(unit))
        assertNull(config.extra?.get("temperature"))
        assertEquals(setOf("max_frames"), config.extra?.keys)
    }

    @Test
    fun `the retry of a short unit after a run-on is not sampled at the low temperature`() {
        val config = ownVoiceUnitConfig(base, "Yes.", ownVoiceCapChars("Yes."), retry = true)
        assertNull(config.extra?.get("temperature"))
        assertEquals(setOf("max_frames"), config.extra?.keys)
    }

    @Test
    fun `the shared reference settings are kept`() {
        val config = ownVoiceUnitConfig(base, "Yes.", 4)
        assertEquals(24000, config.referenceSampleRate)
        assertEquals(0f, config.silenceScale)
    }

    @Test
    fun `attempt 1 gets the low-temperature config and attempt 2 the retry config`() {
        val unit = ownVoiceUnitConfig(base, "Yes.", 4)
        val retry = ownVoiceUnitConfig(base, "Yes.", 4, retry = true)
        assertSame(unit, ownVoiceConfigFor(1, unit, retry))
        assertSame(retry, ownVoiceConfigFor(2, unit, retry))
        assertEquals(OWN_VOICE_SHORT_TEMPERATURE, ownVoiceConfigFor(1, unit, retry).extra?.get("temperature"))
        assertNull(ownVoiceConfigFor(2, unit, retry).extra?.get("temperature"))
    }
}
