package com.retro99.reader.ui.tts

import kotlin.test.Test
import kotlin.test.assertEquals

class PreparedChapterOperationSettingsTest {

    private val current = PreparedVoiceSettings("en-us", null, 1f, 1f)
    private val saved = PreparedVoiceSettings("en-us", null, 1.2f, 1.3f)

    @Test
    fun `cloud backup and delete use the local manifest settings when current settings differ`() {
        val local = PreparedChapterState.OtherSettings(saved, complete = true, done = 2, total = 2)

        assertEquals(saved, preparedChapterSettingsForOperations(local, current))
    }

    @Test
    fun `cloud backup and delete keep current settings when the local chapter is exact`() {
        assertEquals(current, preparedChapterSettingsForOperations(PreparedChapterState.Partial(1, 2), current))
    }

    @Test
    fun `same voice partial continues at the manifest rate and pitch`() {
        val local = PreparedChapterState.OtherSettings(saved, complete = false, done = 1, total = 2)

        assertEquals(saved, preparedChapterSettingsForContinue(local, current, currentModelVersion = null))
    }

    @Test
    fun `another voice partial stays out of the same voice continue path`() {
        val otherVoice = PreparedVoiceSettings("kokoro:heart", "v1", 1f, 1f)
        val local = PreparedChapterState.OtherSettings(otherVoice, complete = false, done = 1, total = 2)

        assertEquals(current, preparedChapterSettingsForContinue(local, current, currentModelVersion = null))
    }

    // ---- the own voice never reaches preparation by a back door (round 5, item 5) ----
    // Every place that prepares reads the voice from preparedVoiceSettings() (voiceId = voiceForBook, which gives way to the
    // device voice) or continues a half-prepared chapter of another voice only through savedVoiceCanContinue, so a saved
    // "ownvoice:me" on a phone that cannot run it cannot start or continue a job.

    private val device = TtsVoice(id = "en-local", name = "en", locale = "en-US")
    private val ownVoice = OWN_VOICE_ENTRY.copy(isDownloaded = true)

    @Test
    fun `a half prepared chapter in the own voice is not continued where the voice is not listed`() {
        assertEquals(false, savedVoiceCanContinue(OWN_VOICE_ID, "v1", listOf(device)) { "v1" })
    }

    @Test
    fun `a half prepared chapter in the own voice is continued where the phone can run it`() {
        assertEquals(true, savedVoiceCanContinue(OWN_VOICE_ID, "v1", listOf(device, ownVoice)) { "v1" })
    }

    @Test
    fun `a half prepared chapter is not continued at another model version`() {
        assertEquals(false, savedVoiceCanContinue(OWN_VOICE_ID, "v1", listOf(ownVoice)) { "v2" })
    }

    @Test
    fun `the device default voice always continues`() {
        assertEquals(true, savedVoiceCanContinue(null, null, emptyList()) { null })
    }

    @Test
    fun `a saved own voice never becomes the voice the continue path prepares in`() {
        val current = PreparedVoiceSettings(voiceForBook(OWN_VOICE_ID, "en", { listOf(device) }, { "en-local" }), null, 1f, 1f)
        val ownPartial = PreparedChapterState.OtherSettings(PreparedVoiceSettings(OWN_VOICE_ID, "v1", 1f, 1f), complete = false, done = 1, total = 2)
        assertEquals("en-local", preparedChapterSettingsForContinue(ownPartial, current, currentModelVersion = null).voiceId)
    }
}
