package com.retro99.reader.ui.reader

import com.retro99.reader.ui.navigator.TtsVoiceFallback
import com.retro99.reader.ui.tts.KOKORO_VOICES
import com.retro99.reader.ui.tts.NeuralVoicePackage
import com.retro99.reader.ui.tts.SUPERTONIC_VOICES
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Round 4: where the low-memory message shows, and that a failed update still says "Download failed". */
class ReaderVoiceFallbackNoticeTest {

    private val kokoro = KOKORO_VOICES.first()
    private val supertonic = SUPERTONIC_VOICES.first()

    @Test
    fun a_failed_update_of_a_downloaded_voice_is_a_failed_download_not_low_memory() {
        // Android, and iPhone when its guard refused nothing: the prepare returned false for another reason.
        val end = ttsVoicePreparationEnd(isPrepared = false, refusal = null)

        assertEquals(TtsVoicePreparationEnd.Failed, end)
        assertEquals(true, resolveTtsVoicePreparationEnd(end, null).showFailedPackage)
    }

    @Test
    fun only_the_iphone_memory_guards_refusal_ends_as_a_load_refusal() {
        assertEquals(TtsVoicePreparationEnd.LoadRefused, ttsVoicePreparationEnd(isPrepared = false, refusal = TtsVoiceFallback.LOW_MEMORY))
        assertEquals(TtsVoicePreparationEnd.Prepared, ttsVoicePreparationEnd(isPrepared = true, refusal = null))
    }

    @Test
    fun a_memory_message_goes_to_the_open_sheet_not_to_the_snackbar() {
        assertNull(voiceFallbackToShow(TtsVoiceFallback.LOW_MEMORY, sheetVisible = true))
        assertNull(voiceFallbackToShow(TtsVoiceFallback.LOAD_FAILED, sheetVisible = true))
        assertEquals(TtsVoiceFallback.LOW_MEMORY, voiceFallbackToShow(TtsVoiceFallback.LOW_MEMORY, sheetVisible = false))
    }

    @Test
    fun the_other_fallbacks_still_show_as_a_snackbar_with_the_sheet_open() {
        assertEquals(TtsVoiceFallback.TOO_SLOW, voiceFallbackToShow(TtsVoiceFallback.TOO_SLOW, sheetVisible = true))
        assertEquals(TtsVoiceFallback.COULD_NOT_START, voiceFallbackToShow(TtsVoiceFallback.COULD_NOT_START, sheetVisible = true))
    }

    @Test
    fun the_sheet_notice_is_only_for_the_voice_it_concerns() {
        val fallbacks = mapOf(NeuralVoicePackage.KOKORO to TtsVoiceFallback.LOW_MEMORY)

        assertEquals(TtsVoiceFallback.LOW_MEMORY, voiceNoticeFor(kokoro, fallbacks))
        assertNull(voiceNoticeFor(supertonic, fallbacks))
        assertNull(voiceNoticeFor(null, fallbacks))
    }

    @Test
    fun a_voice_whose_pack_just_downloaded_but_was_refused_for_memory_is_still_selected_and_clears_the_pending_pick() {
        val decision = resolveTtsVoicePreparationEnd(TtsVoicePreparationEnd.LoadRefused, "kokoro:3")

        assertEquals("kokoro:3", decision.selectVoiceId)
        assertEquals(false, decision.showFailedPackage)
    }

    // ---- Round 5, item F ----

    @Test
    fun a_load_refused_because_the_other_voice_is_in_use_is_its_own_outcome_not_low_memory() {
        val end = ttsVoicePreparationEnd(isPrepared = false, refusal = TtsVoiceFallback.OTHER_VOICE_IN_USE)

        assertEquals(TtsVoicePreparationEnd.OtherVoiceInUse, end)
        val decision = resolveTtsVoicePreparationEnd(end, "supertonic:0")
        assertEquals("supertonic:0", decision.selectVoiceId, "The pack is there: the voice the user picked is still selected")
        assertEquals(false, decision.showFailedPackage)
    }

    @Test
    fun the_other_voice_in_use_notice_is_never_a_snackbar_and_never_the_low_memory_one() {
        val fallbacks = mapOf(NeuralVoicePackage.SUPERTONIC to TtsVoiceFallback.OTHER_VOICE_IN_USE)

        assertEquals(TtsVoiceFallback.OTHER_VOICE_IN_USE, voiceNoticeFor(supertonic, fallbacks))
        assertNull(voiceFallbackToShow(TtsVoiceFallback.OTHER_VOICE_IN_USE, sheetVisible = false))
        assertNull(voiceFallbackToShow(TtsVoiceFallback.OTHER_VOICE_IN_USE, sheetVisible = true))
    }

    @Test
    fun the_voice_that_reads_is_the_system_voice_while_the_chosen_neural_voice_gave_way() {
        // QA-BUG-0312: the mini player named Kokoro while the system voice read.
        val gaveWay = mapOf(NeuralVoicePackage.KOKORO to TtsVoiceFallback.LOW_MEMORY)

        assertNull(readingVoice(kokoro, gaveWay))
        assertNull(readingVoice(kokoro, mapOf(NeuralVoicePackage.KOKORO to TtsVoiceFallback.OTHER_VOICE_IN_USE)))
        assertEquals(kokoro, readingVoice(kokoro, emptyMap()))
        assertEquals(supertonic, readingVoice(supertonic, gaveWay))
        assertNull(readingVoice(null, gaveWay))
    }
}
