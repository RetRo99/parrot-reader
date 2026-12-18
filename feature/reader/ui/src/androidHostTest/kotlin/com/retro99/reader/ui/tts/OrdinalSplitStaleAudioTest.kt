package com.retro99.reader.ui.tts

import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * The ordinal-dot fix moved a sentence boundary ("rodil 3." + "decembra 1800 v Vrbi." is now one sentence). A chapter
 * prepared with the old split has no audio under the new text: that sentence falls back to live synthesis, the
 * sentences that did not change keep their prepared audio, and nothing fails.
 */
class OrdinalSplitStaleAudioTest {

    private val root = Files.createTempDirectory("ordinal-split-stale").toFile()
    private val cache = TtsAudioCacheStore(File(root, "cache").apply { mkdirs() }.toOkioPath())
    private val store = TtsPreparedStore(File(root, "store").apply { mkdirs() })
    private val generator = TtsAudioGeneratorCore(FakeTtsSynthesizer(), cache, store)
    private val audio = File(root, "sentence.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    private val settings = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val oldSplit = listOf("France se je rodil 3.", "decembra 1800 v Vrbi.", "Umrl je leta 1849.")
    private val newSplit = listOf("France se je rodil 3. decembra 1800 v Vrbi.", "Umrl je leta 1849.")

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun `a chapter prepared with the old ordinal split plays the changed sentence live and keeps the rest`() = runTest {
        val keys = oldSplit.map { text -> generator.preparedKeyFor(text, settings, null) }
        store.begin(id, settings, keys)
        keys.forEach { key -> store.add(id, key, audio, 1_000L) }
        store.markComplete(id)

        val playable = checkNotNull(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, newSplit, null))

        assertEquals(listOf(false, true), playable.keys.map { key -> key != null })
        assertNotNull(store.playableChapter(id), "the prepared chapter is kept, not deleted")
    }
}
