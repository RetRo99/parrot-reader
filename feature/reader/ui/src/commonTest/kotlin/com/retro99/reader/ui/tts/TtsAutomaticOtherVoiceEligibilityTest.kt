package com.retro99.reader.ui.tts

import com.retro99.base.file.systemFileSystem
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TtsAutomaticOtherVoiceEligibilityTest {
    private val otherSettings = PreparedVoiceSettings("saved", "v1", 1f, 1f)

    private val root = createTestDirectory("other-voice")
    private val source = (root.parent!! / (root.name + "-source.wav")).also { it.writeBytes(ByteArray(2_000) { 1 }) }
    private val store = testPreparedStore(root)
    private val id = PreparedChapterId("book", "server", "c2.xhtml")
    private val heard = PreparedVoiceSettings("kokoro:af_heart", "k1", 1f, 1f)
    private val keys = listOf("a", "b").map { TtsAudioCacheStore(root).key("kokoro:af_heart", "k1", 1f, 1f, it) }

    @AfterTest fun cleanup() { root.deleteTestTree(); systemFileSystem.delete(source) }

    private fun prepare(automatic: Boolean, complete: Boolean) {
        if (automatic) store.beginAutomatic(id, heard, keys) else store.begin(id, heard, keys)
        store.add(id, keys[0], source, 500)
        if (complete) { store.add(id, keys[1], source, 500); store.markComplete(id) }
    }

    private fun mustSkipFor(current: PreparedVoiceSettings) =
        automaticPreparationMustSkip(store.state(id, current), store.isPreparedAutomatically(id))

    @Test fun `a chapter complete with another voice counts as ready for the current voice`() {
        prepare(automatic = false, complete = true)
        assertTrue(mustSkipFor(PreparedVoiceSettings(null, null, 1f, 1f)))
    }

    @Test fun `a chapter complete at another rate or pitch counts as ready`() {
        prepare(automatic = true, complete = true)
        assertTrue(mustSkipFor(heard.copy(rate = 1.25f)))
        assertTrue(mustSkipFor(heard.copy(pitch = 0.8f)))
    }

    @Test fun `an automatic partial in another voice is prepared again - a hand-made one is left alone`() {
        prepare(automatic = true, complete = false)
        assertFalse(mustSkipFor(PreparedVoiceSettings(null, null, 1f, 1f)))
        store.delete(id)
        prepare(automatic = false, complete = false)
        assertTrue(mustSkipFor(PreparedVoiceSettings(null, null, 1f, 1f)))
    }

    @Test fun `complete other-settings audio is always skipped but automatic partials may resume`() {
        assertTrue(automaticPreparationMustSkip(
            PreparedChapterState.OtherSettings(otherSettings, complete = true, done = 2, total = 2),
            preparedAutomatically = false,
        ))
        assertTrue(automaticPreparationMustSkip(
            PreparedChapterState.OtherSettings(otherSettings, complete = true, done = 2, total = 2),
            preparedAutomatically = true,
        ))
        assertTrue(automaticPreparationMustSkip(
            PreparedChapterState.OtherSettings(otherSettings, complete = false, done = 1, total = 2),
            preparedAutomatically = false,
        ))
        assertFalse(automaticPreparationMustSkip(
            PreparedChapterState.OtherSettings(otherSettings, complete = false, done = 1, total = 2),
            preparedAutomatically = true,
        ))
        assertFalse(automaticPreparationMustSkip(PreparedChapterState.NotPrepared, preparedAutomatically = false))
    }
}
