package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertIs

class TtsPreparedSavedKeyTest {
    private val root = Files.createTempDirectory("prepared-saved-key").toFile()

    @AfterTest fun cleanup() { root.deleteRecursively() }

    @Test fun `prepared key uses the saved model version instead of the active pack`() {
        val cache = TtsAudioCacheStore(File(root, "cache").toOkioPath())
        val generator = TtsAudioGeneratorCore(PreparationTestSynth(), cache)
        val settings = PreparedVoiceSettings("voice", "not-installed", 1.25f, 0.9f)
        val text = "A saved sentence."

        assertEquals(
            cache.key("voice", "not-installed", 1.25f, 0.9f, text),
            generator.preparedKeyFor(text, settings, language = null),
        )
        assertNotEquals(generator.preparedKey(text, "voice", 1.25f, 0.9f, language = null), generator.preparedKeyFor(text, settings, language = null))
    }

    @Test fun `other settings expose the complete chapter byte count`() {
        val storeRoot = File(root, "prepared").apply { mkdirs() }
        val audio = File(root, "audio.m4a").apply { writeBytes(ByteArray(257) { 1 }) }
        val store = TtsPreparedStore(storeRoot)
        val id = PreparedChapterId("book", "server", "chapter.xhtml")
        val settings = PreparedVoiceSettings("saved", "v1", 1f, 1f)
        val key = TtsAudioCacheStore(root.toOkioPath()).key("saved", "v1", 1f, 1f, "Sentence.")
        store.begin(id, settings, listOf(key))
        store.add(id, key, audio, 500)
        store.markComplete(id)

        val other = assertIs<PreparedChapterState.OtherSettings>(
            store.state(id, settings.copy(voiceId = "current")),
        )

        assertEquals(audio.length(), other.bytes)
    }
}
