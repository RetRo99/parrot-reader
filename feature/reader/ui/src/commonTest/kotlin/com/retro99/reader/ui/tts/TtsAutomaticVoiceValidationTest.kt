package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class TtsAutomaticVoiceValidationTest {
    @Test
    fun `changed or unresolvable System voice fails exact identity validation`() = runTest {
        val expected = TtsSystemVoiceIdentity("engine", "voice-a", "en-US")
        val job = job(TtsPreparationVoiceKind.SYSTEM, "en-us", expected)

        val changed = checkAutomaticVoice(
            job,
            resolveSystemVoice = { expected.copy(voiceName = "voice-b") },
            hasInstalledPack = { true },
            hasAcceptedTerms = { true },
        )
        val unresolved = checkAutomaticVoice(
            job,
            resolveSystemVoice = { null },
            hasInstalledPack = { true },
            hasAcceptedTerms = { true },
        )

        assertFalse(changed.systemVoiceMatches)
        assertFalse(unresolved.systemVoiceMatches)
        assertFalse(unresolved.hasVoice)
    }

    @Test
    fun `automatic job skips a missing neural pack or unaccepted terms without downloading`() = runTest {
        var packChecks = 0
        var termsChecks = 0
        val job = job(TtsPreparationVoiceKind.NEURAL, "supertonic:0", null)
        val missing = checkAutomaticVoice(
            job,
            resolveSystemVoice = { error("neural voices do not resolve through System TTS") },
            hasInstalledPack = { packChecks++; false },
            hasAcceptedTerms = { termsChecks++; false },
        )
        val termsMissing = checkAutomaticVoice(
            job,
            resolveSystemVoice = { error("neural voices do not resolve through System TTS") },
            hasInstalledPack = { packChecks++; true },
            hasAcceptedTerms = { termsChecks++; false },
        )

        assertFalse(missing.hasVoice)
        assertTrue(termsMissing.hasVoice)
        assertFalse(termsMissing.hasAcceptedTerms)
        assertEquals(2, packChecks)
        assertEquals(2, termsChecks)
    }

    private fun job(
        kind: TtsPreparationVoiceKind,
        voiceId: String?,
        systemVoice: TtsSystemVoiceIdentity?,
    ) = TtsPreparationJob(
        jobId = "auto",
        identity = TtsPreparationJobIdentity("book", null, "chapter.xhtml", voiceId, "v1", 100, 100),
        chapterTitle = null,
        voiceKind = kind,
        startSentenceIndex = 0,
        origin = TtsPreparationJobOrigin.AUTOMATIC,
        sequence = 1,
        status = TtsPreparationJobStatus.QUEUED,
        attemptCount = 0,
        extractionVersion = 1,
        systemVoiceIdentity = systemVoice,
    )
}
