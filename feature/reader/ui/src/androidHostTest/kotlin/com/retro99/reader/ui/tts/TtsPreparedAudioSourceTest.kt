package com.retro99.reader.ui.tts

import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class TtsPreparedAudioSourceTest {

    private val root = Files.createTempDirectory("prepared-source").toFile()
    private val audio = File(root, "sentence.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val texts = listOf("Sentence one.", "Sentence two.")
    private val settings = PreparedVoiceSettings("kokoro:heart", "old-model", 1f, 1f)
    private val cache = TtsAudioCacheStore(File(root, "cache").apply { mkdirs() }.toOkioPath())
    private val synthesizer = FakeTtsSynthesizer()
    private val choiceRoot = File(root, "choice").apply { mkdirs() }

    @AfterTest
    fun cleanup() {
        root.deleteRecursively()
    }

    @Test
    fun `no partial audio from another voice is offered as a playable prepared chapter`() = runTest {
        val store = TtsPreparedStore(File(root, "store").apply { mkdirs() })
        val generator = TtsAudioGeneratorCore(synthesizer, cache, store)
        val keys = texts.map { text -> generator.preparedKeyFor(text, settings, language = null) }
        store.begin(id, settings, keys)
        store.add(id, keys.first(), audio, 10_000L)

        assertNull(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null))

        store.add(id, keys.last(), audio, 20_000L)
        store.markComplete(id)
        val playable = generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null)

        assertEquals(settings.voiceId, playable?.voiceId)
        assertEquals(settings.modelVersion, playable?.modelVersion)
        assertEquals(keys, playable?.keys)
        assertEquals(listOf(10_000L, 20_000L), playable?.durationsMs)
        // RA-15: a sentence added since keeps the others prepared; only it is read live.
        assertEquals(keys + null, generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts + "Changed.", language = null)?.keys)
    }

    @Test
    fun `RA-56 - a Supertonic chapter prepared at 2 point 0 says the rate its audio was made at - 1 point 5 now, 2 point 0 before the cap`() = runTest {
        val supertonic = PreparedVoiceSettings("supertonic:9", null, 2f, 1f)
        val store = TtsPreparedStore(File(root, "cap").apply { mkdirs() })
        val generator = TtsAudioGeneratorCore(synthesizer, cache, store)
        val keys = texts.map { text -> generator.preparedKeyFor(text, supertonic, language = null) }
        store.begin(id, supertonic, keys)
        keys.forEach { key -> store.add(id, key, audio, 1_000L) }
        store.markComplete(id)

        val now = generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null)

        assertEquals(keys, now?.keys)
        assertEquals(2f, now?.rate, "the manifest keeps the rate the user picked")
        assertEquals(1.5f, now?.synthesisRate)

        // Made before the cap: the same settings, its keys hashed at the real 2.0.
        val oldId = PreparedChapterId("book", "server", "old.xhtml")
        val oldKeys = texts.map { text -> cache.key("supertonic:9", null, 2f, 1f, text) }
        store.begin(oldId, supertonic, oldKeys)
        oldKeys.forEach { key -> store.add(oldId, key, audio, 1_000L) }
        store.markComplete(oldId)

        val old = generator.preparedChapterForPlayback(oldId.bookId, oldId.serverId, oldId.chapterHref, texts, language = null)

        assertEquals(oldKeys, old?.keys, "not thrown away")
        assertEquals(2f, old?.synthesisRate)
    }

    @Test
    fun `RA-15 - a sentence split differently since preparing keeps every unchanged sentence's prepared audio`() = runTest {
        val store = TtsPreparedStore(File(root, "split").apply { mkdirs() })
        val generator = TtsAudioGeneratorCore(synthesizer, cache, store)
        val prepared = listOf("Sentence one.", "Sentence two, and more.", "Sentence three.")
        val keys = prepared.map { text -> generator.preparedKeyFor(text, settings, language = null) }
        store.begin(id, settings, keys)
        keys.forEachIndexed { index, key -> store.add(id, key, audio, 1_000L * (index + 1)) }
        store.markComplete(id)
        // The reader now splits the middle sentence in two.
        val now = listOf("Sentence one.", "Sentence two,", "and more.", "Sentence three.")

        val playable = generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, now, language = null)

        assertEquals(listOf(keys[0], null, null, keys[2]), playable?.keys)
        assertEquals(listOf(1_000L, 0L, 0L, 3_000L), playable?.durationsMs)
        // RA-15 review: every sentence changed is still a prepared chapter, so the reader can say it is read live.
        val allChanged = generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, listOf("Other one.", "Other two."), language = null)
        assertEquals(listOf(null, null), allChanged?.keys)
    }

    @Test
    fun `RA-25 review - a recorded encoder priming is kept in the manifest and skipped in playback, an unrecorded file plays whole`() = runTest {
        val folder = File(root, "priming").apply { mkdirs() }
        val store = TtsPreparedStore(folder)
        val generator = TtsAudioGeneratorCore(synthesizer, cache, store)
        val keys = texts.map { text -> generator.preparedKeyFor(text, settings, language = null) }
        store.begin(id, settings, keys)
        store.add(id, keys[0], audio.toOkioPath(), 1_085L, encoder = "c2.android.aac.encoder", primingUs = 85_333L)
        store.add(id, keys[1], audio.toOkioPath(), 2_000L)
        store.markComplete(id)

        val reopened = TtsAudioGeneratorCore(synthesizer, cache, TtsPreparedStore(folder))
        val recorded = reopened.preparedAudioForPlayback(id.bookId, id.serverId, id.chapterHref, keys[0])
        val unrecorded = reopened.preparedAudioForPlayback(id.bookId, id.serverId, id.chapterHref, keys[1])

        assertEquals(85_333L, recorded?.primingUs)
        assertEquals(1_000L, recorded?.durationMs, "the length as played, without the priming")
        assertNull(unrecorded?.primingUs)
        assertEquals(2_000L, unrecorded?.durationMs)
        assertEquals(
            listOf(1_000L, 2_000L),
            reopened.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null)?.durationsMs,
            "the chapter's timeline uses the lengths as played, so seeks land where they did",
        )
        assertEquals("c2.android.aac.encoder", TtsPreparedStore(folder).findAudio(id, keys[0])?.encoder)
    }

    @Test
    fun `complete audio opts out of a different voice by default and keeps the saved recording`() = runTest {
        val store = TtsPreparedStore(choiceRoot)
        val source = TtsAudioGeneratorCore(synthesizer, cache, store)
        val keys = texts.map { source.preparedKeyFor(it, settings, language = null) }
        store.begin(id, settings, keys)
        keys.forEach { store.add(id, it, audio, 10_000L) }
        store.markComplete(id)

        val prepared = checkNotNull(
            source.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null),
        )
        assertTrue(prepared.readLive, "A different current voice should read live by default")
        assertNotNull(store.findAudio(id, keys.first()))
        store.setReadLive(id, false)
        assertFalse(TtsPreparedStore(choiceRoot).readLive(id), "Using the saved voice is an explicit choice")
        assertNotNull(store.findAudio(id, keys.first()))
    }

    @Test
    fun `read live choice survives store restart switches back to prepared and is forgotten on deletion or replacement`() = runTest {
        val store = TtsPreparedStore(choiceRoot)
        val keys = texts.map { text -> cache.key(settings.voiceId.orEmpty(), settings.modelVersion, settings.rate, settings.pitch, text) }
        store.begin(id, settings, keys)
        texts.forEachIndexed { index, _ -> store.add(id, keys[index], audio, 10_000L) }
        store.markComplete(id)
        store.setReadLive(id, true)

        val reopened = TtsPreparedStore(choiceRoot)
        val generator = TtsAudioGeneratorCore(synthesizer, cache, reopened)
        assertTrue(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null)!!.readLive)
        reopened.setReadLive(id, false)
        assertFalse(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null)!!.readLive)

        val replacement = settings.copy(rate = 1.2f)
        val replacementKeys = texts.map { text -> generator.preparedKeyFor(text, replacement, language = null) }
        reopened.begin(id, replacement, replacementKeys)
        assertFalse(reopened.readLive(id))

        reopened.setReadLive(id, false)
        reopened.delete(id)
        reopened.begin(id, settings, keys)
        assertNull(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null))
        reopened.delete(id)
        reopened.begin(id, settings, keys)
        texts.forEachIndexed { index, _ -> reopened.add(id, keys[index], audio, 10_000L) }
        reopened.markComplete(id)
        assertTrue(generator.preparedChapterForPlayback(id.bookId, id.serverId, id.chapterHref, texts, language = null)!!.readLive)
    }
}
