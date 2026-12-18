package com.retro99.reader.ui.tts

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath

/** QA-BUG-2495: what a half-prepared chapter in voice A means once the reader uses voice B. */
class TtsPreparedOtherVoiceTest {
    private val root = Files.createTempDirectory("prepared-other-voice").toFile()
    private val cache = TtsAudioCacheStore(File(root, "cache").apply { mkdirs() }.toOkioPath())
    private val store = TtsPreparedStore(File(root, "store").apply { mkdirs() })
    private val generator = TtsAudioGeneratorCore(FakeTtsSynthesizer(), cache, store)
    private val id = PreparedChapterId("book", "server", "c1.xhtml")
    private val voiceA = PreparedVoiceSettings("kokoro:af", "v1", 1f, 1f)
    private val voiceB = PreparedVoiceSettings("supertonic:9", "s1", 1f, 1f)

    @AfterTest fun cleanup() { root.deleteRecursively() }

    private fun prepareHalf(settings: PreparedVoiceSettings): String {
        val audio = File(root, "a.m4a").apply { writeBytes(ByteArray(64) { 1 }) }
        val key = generator.preparedKeyFor(TEXT, settings, null)
        store.begin(id, settings, listOf(key, generator.preparedKeyFor("Second.", settings, null)))
        store.add(id, key, audio, 500)
        return key
    }

    @Test fun `a half-prepared chapter in voice A is not played as prepared audio for voice B`() = runTest {
        prepareHalf(voiceA)

        assertNull(store.playableChapter(id), "an unfinished chapter is never played from")
        assertNull(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, listOf(TEXT), null))
        assertIs<PreparedChapterState.OtherSettings>(store.state(id, voiceB))
    }

    @Test fun `voice A's sentence key finds nothing for voice B`() {
        val keyA = prepareHalf(voiceA)

        assertNotEquals(keyA, generator.preparedKeyFor(TEXT, voiceB, null))
        assertNull(store.findAudio(id, generator.preparedKeyFor(TEXT, voiceB, null), markUsed = false))
        assertEquals(keyA, generator.preparedKeyFor(TEXT, voiceA, null))
    }

    private companion object { const val TEXT = "First sentence." }
}
