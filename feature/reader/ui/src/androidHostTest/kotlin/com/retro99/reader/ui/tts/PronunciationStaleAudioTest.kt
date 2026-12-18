package com.retro99.reader.ui.tts

import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.pronunciation.PronunciationLexicon
import com.retro99.reader.domain.pronunciation.PronunciationRule
import com.retro99.reader.domain.pronunciation.PronunciationScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * What a new pronunciation fix does to audio prepared before it: prepared audio is found by the key of the text the
 * voice is given, so exactly the sentences that hold the word stop matching (read live, made again on the next Prepare)
 * and every other sentence keeps its prepared audio. Nothing is deleted and nothing is prepared again by itself.
 */
class PronunciationStaleAudioTest {

    private val root = Files.createTempDirectory("pronunciation-stale").toFile()
    private val cache = TtsAudioCacheStore(File(root, "cache").apply { mkdirs() }.toOkioPath())
    private val store = TtsPreparedStore(File(root, "store").apply { mkdirs() })
    private val generator = TtsAudioGeneratorCore(FakeTtsSynthesizer(), cache, store)
    private val audio = File(root, "sentence.m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    private val lexicon = PronunciationLexicon(InMemoryPreferences())
    private val settings = PreparedVoiceSettings("kokoro:heart", null, 1f, 1f)
    private val id = PreparedChapterId("book", "server", "chapter.xhtml")
    private val page = listOf("The wand was old.", "Hermione's wand was new.", "Nobody spoke.")

    @BeforeTest
    fun setUp() {
        SpokenTexts.testing = lexicon
    }

    @AfterTest
    fun cleanup() {
        SpokenTexts.testing = null
        root.deleteRecursively()
    }

    @Test
    fun `a new fix makes only the sentences holding the word stale`() = runTest {
        prepareChapter()
        assertEquals(listOf(true, true, true), matched(), "before the fix everything plays prepared")

        lexicon.save("book", PronunciationRule("Hermione", "her-MY-oh-nee"), PronunciationScope.Book)

        assertEquals(listOf(true, false, true), matched())
        assertNotNull(store.playableChapter(id), "the prepared chapter is kept, not deleted")
    }

    @Test
    fun `removing the fix makes the old prepared audio match again`() = runTest {
        prepareChapter()
        lexicon.save("book", PronunciationRule("Hermione", "her-MY-oh-nee"), PronunciationScope.Book)
        assertEquals(listOf(true, false, true), matched())

        lexicon.remove("book", "Hermione", PronunciationScope.Book)

        assertEquals(listOf(true, true, true), matched())
    }

    @Test
    fun `a chapter prepared with the fix plays prepared and a fix for another book changes nothing`() = runTest {
        lexicon.save("book", PronunciationRule("Hermione", "her-MY-oh-nee"), PronunciationScope.Book)
        lexicon.save("other", PronunciationRule("wand", "wond"), PronunciationScope.Book)
        prepareChapter()

        assertEquals(listOf(true, true, true), matched())
    }

    @Test
    fun `the prepared key is the key of the respelling`() {
        lexicon.save("book", PronunciationRule("Hermione", "her-MY-oh-nee"), PronunciationScope.Book)
        val spoken = SpokenTexts.spoken("book", page[1])

        assertEquals("her-MY-oh-nee's wand was new.", spoken)
        assertEquals(generator.preparedKeyFor(spoken, settings, null), keysOf(page)[1])
    }

    private fun keysOf(texts: List<String>) = texts.map { text -> generator.preparedKeyFor(SpokenTexts.spoken("book", text), settings, null) }

    private fun prepareChapter() {
        val keys = keysOf(page)
        store.begin(id, settings, keys)
        keys.forEach { key -> store.add(id, key, audio, 1_000L) }
        store.markComplete(id)
    }

    private suspend fun matched(): List<Boolean> {
        val playable = generator.preparedChapterForPlayback(
            id.bookId, id.serverId, id.chapterHref, page.map { text -> SpokenTexts.spoken("book", text) }, null,
        )
        return checkNotNull(playable).keys.map { key -> key != null }
    }
}
