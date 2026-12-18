package com.retro99.reader.ui.tts

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** C1: a per-sentence lookup is a memory read, and the in-memory index never disagrees with the disk. */
class TtsPreparedStoreIndexTest {
    private val root = Files.createTempDirectory("prepared-index").toFile()
    private val audio = File(root.parentFile, "${root.name}-audio.m4a").apply { writeBytes(ByteArray(64) { 7 }) }
    private val settings = PreparedVoiceSettings("kokoro:0", "v1", 1f, 1f)

    @AfterTest fun cleanup() {
        root.deleteRecursively()
        audio.delete()
    }

    private fun chapter(n: Int) = PreparedChapterId("book-${n % 3}", "server", "chapter-$n.xhtml")
    private fun key(chapter: Int, sentence: Int) = "%064x".format(chapter * 1_000L + sentence + 1)
    private fun File.audioFor(key: String) = File(this, "$key.$PREPARED_AUDIO_EXTENSION")

    @Test fun `per sentence lookups read no manifest once the store has started`() {
        val store = TtsPreparedStore(root)
        repeat(20) { c ->
            val keys = List(30) { s -> key(c, s) }
            store.begin(chapter(c), settings, keys)
            keys.forEach { k -> store.add(chapter(c), k, audio, durationMs = 900) }
            store.markComplete(chapter(c))
        }
        assertNotNull(store.lookup(key(0, 0))) // the one start-up scan
        val before = store.manifestReads

        repeat(30) { s ->
            assertNotNull(store.lookup(key(5, s)))
            assertNotNull(store.findAudio(key(5, s), markUsed = false))
            assertNotNull(store.lookup(chapter(5), key(5, s), markUsed = true))
            assertNotNull(store.findAudio(chapter(5), key(5, s), markUsed = true))
        }
        assertNull(store.lookup("%064x".format(999_999L)))

        assertEquals(0, store.manifestReads - before, "manifest reads during 121 per-sentence lookups")
    }

    @Test fun `the index follows writes, deletes, a second instance and half written files`() {
        val a = TtsPreparedStore(root)
        val id = chapter(1)
        val keys = List(3) { s -> key(1, s) }
        a.begin(id, settings, keys)
        a.add(id, keys[0], audio, 900)
        assertNotNull(a.lookup(keys[0]))
        assertNull(a.lookup(keys[1]))

        a.add(id, keys[1], audio, 900)
        assertNotNull(a.lookup(keys[1]), "a write is visible to the global lookup")
        assertEquals(setOf(keys[0], keys[1]), a.preparedKeys(id))

        a.delete(id)
        assertNull(a.lookup(keys[0]), "a delete leaves nothing behind in the index")
        assertNull(a.lookup(id, keys[0]))
        assertEquals(PreparedChapterState.NotPrepared, a.state(id, settings))

        a.begin(id, settings, keys)
        a.add(id, keys[0], audio, 900)
        val b = TtsPreparedStore(root)
        assertNotNull(b.lookup(keys[0]), "a new instance reads the disk at start-up")
        assertEquals(setOf(keys[0]), b.preparedKeys(id))

        b.add(id, keys[2], audio, 900)
        assertNotNull(a.lookup(id, keys[2]), "per-chapter reads see another instance's write")
        assertEquals(setOf(keys[0], keys[2]), a.preparedKeys(id))

        // A crash between moving the audio into place and writing the manifest, and a staging file.
        val folder = a.chapterFolder(id)
        folder.audioFor(keys[1]).writeBytes(ByteArray(10))
        File(folder, "audio-123.part").writeBytes(ByteArray(5))
        assertNull(a.lookup(keys[1]), "an audio file without its manifest entry is not prepared")
        assertNull(a.lookup(id, keys[1]))
        val c = TtsPreparedStore(root)
        assertNull(c.lookup(keys[1]))
        assertEquals(PreparedChapterState.Partial(2, 3), c.state(id, settings))
        assertFalse(folder.audioFor(keys[1]).exists(), "the start-up read removes the unlisted file")

        // An audio file cut short on disk behind the store's back.
        folder.audioFor(keys[0]).writeBytes(ByteArray(3))
        assertNull(a.lookup(id, keys[0]), "a short file is never handed to the player")
        assertNull(a.lookup(keys[0]))
        assertEquals(setOf(keys[2]), a.preparedKeys(id))
    }
}
