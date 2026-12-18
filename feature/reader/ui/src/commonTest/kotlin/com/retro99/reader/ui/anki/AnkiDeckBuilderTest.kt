package com.retro99.reader.ui.anki

import com.retro99.base.file.systemFileSystem
import com.retro99.epub.implementation.zip.ZipArchive
import com.retro99.epub.implementation.zip.openRandomAccessSource
import com.retro99.reader.ui.tts.createTestDirectory
import com.retro99.reader.ui.tts.deleteTestTree
import com.retro99.reader.ui.tts.listNames
import com.retro99.reader.ui.tts.readBytes
import com.retro99.reader.ui.tts.runInline
import com.retro99.reader.ui.tts.writeBytes
import com.retro99.saved.domain.SavedItemsExport
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path

class AnkiDeckBuilderTest {

    private val root: Path = createTestDirectory("anki-deck")
    private val work = root / "work"
    private val out = root / "out" / "deck.apkg"
    private val voice = AnkiVoice("kokoro:0", 1f, 1f)
    private val written = mutableListOf<AnkiCollection>()
    private val writer = AnkiCollectionWriter { file, collection ->
        written += collection
        file.writeBytes("collection".encodeToByteArray())
    }

    @AfterTest
    fun tearDown() {
        root.deleteTestTree()
    }

    /** A clip source that speaks every sentence into its own temporary file. */
    private fun speaker(calls: MutableList<String> = mutableListOf(), fail: (String) -> Boolean = { false }) = AnkiClipSource { text, _ ->
        calls += text
        if (fail(text)) return@AnkiClipSource null
        val file = root / "clips" / "clip-${calls.size}.m4a"
        file.writeBytes("audio:$text".encodeToByteArray())
        AnkiClip(file, temporary = true)
    }

    private fun builder(clips: AnkiClipSource, giveUpAfter: Int = 3, fileLanguage: suspend (String) -> String? = { null }) =
        AnkiDeckBuilder(clips, writer, systemFileSystem, { 1_700_000_000_000L }, giveUpAfter, fileLanguage)

    private suspend fun AnkiDeckBuilder.run(words: List<SavedItemsExport.AnkiWord>, progress: MutableList<Pair<Int, Int>> = mutableListOf()) =
        build(words, voice, work, out) { done, total -> progress += done to total }

    private fun entries(file: Path): Map<String, ByteArray> = runInline {
        ZipArchive.open(openRandomAccessSource(file.toString())!!).use { zip ->
            zip.directoryEntries.associate { it.name to zip.read(it.name, 1_000_000)!! }
        }
    }

    private fun entryNames(file: Path): List<String> = runInline {
        ZipArchive.open(openRandomAccessSource(file.toString())!!).use { zip -> zip.directoryEntries.map { it.name } }
    }

    @Test
    fun `the package holds the collection then the media map then the numbered audio files`() = runTest {
        val built = assertIs<AnkiBuild.Built>(builder(speaker()).run(listOf(ankiWord("mouse"), ankiWord("cat"))))

        val zip = entries(out)
        assertEquals(listOf("collection.anki2", "media", "0", "1"), zip.keys.toList())
        val map = Json.parseToJsonElement(zip.getValue("media").decodeToString()).jsonObject
        assertEquals(listOf("0", "1"), map.keys.toList())
        assertTrue(map.values.all { it.jsonPrimitive.content.matches(Regex("parrot-[0-9a-f]{16}\\.m4a")) })
        assertEquals("audio:The mouse was here.", zip.getValue("0").decodeToString())
        assertEquals("audio:The cat was here.", zip.getValue("1").decodeToString())
        assertEquals(2, built.cards)
        assertEquals(2, built.withAudio)
        assertEquals(out.toString(), built.file.toString())
        assertTrue(built.bytes > 0)
    }

    @Test
    fun `each note names its audio file in its sound tag and the media map has that file`() = runTest {
        builder(speaker()).run(listOf(ankiWord("mouse")))

        val map = Json.parseToJsonElement(entries(out).getValue("media").decodeToString()).jsonObject
        val name = map.getValue("0").jsonPrimitive.content
        assertEquals("[sound:$name]", written.single().notes.single().fields.split(AnkiCollection.FIELD_SEPARATOR).last())
    }

    @Test
    fun `a word saved without a sentence gets a card with no audio and no sound tag`() = runTest {
        val calls = mutableListOf<String>()
        val built = assertIs<AnkiBuild.Built>(builder(speaker(calls)).run(listOf(ankiWord("mouse"), ankiWord("cat", sentence = null))))

        assertEquals(listOf("The mouse was here."), calls, "no sentence is spoken for a word without one")
        assertEquals(2, built.cards)
        assertEquals(1, built.withAudio)
        assertEquals(1, built.noSentence)
        assertEquals(0, built.withoutAudio)
        val noSentence = written.single().notes.last().fields
        assertFalse("[sound:" in noSentence)
        assertEquals(listOf("collection.anki2", "media", "0"), entryNames(out))
    }

    @Test
    fun `a blank sentence counts as no sentence`() = runTest {
        val built = assertIs<AnkiBuild.Built>(builder(speaker()).run(listOf(ankiWord("mouse"), ankiWord("cat", sentence = "  \n "))))
        assertEquals(1, built.noSentence)
        assertEquals(1, built.withAudio)
    }

    @Test
    fun `two words in one sentence share one audio file`() = runTest {
        val calls = mutableListOf<String>()
        val built = assertIs<AnkiBuild.Built>(
            builder(speaker(calls)).run(listOf(ankiWord("mouse", sentence = "The mouse saw the cat."), ankiWord("cat", sentence = "The mouse saw the cat."))),
        )

        assertEquals(1, calls.size)
        assertEquals(2, built.withAudio)
        assertEquals(listOf("collection.anki2", "media", "0"), entryNames(out))
        val audio = written.single().notes.map { it.fields.split(AnkiCollection.FIELD_SEPARATOR).last() }
        assertEquals(audio[0], audio[1])
    }

    @Test
    fun `the same sentence in another book language is spoken again`() = runTest {
        val calls = mutableListOf<String>()
        builder(speaker(calls)).run(listOf(ankiWord("a", sentence = "Same.", language = "en"), ankiWord("b", sentence = "Same.", language = "de")))
        assertEquals(2, calls.size)
    }

    @Test
    fun `the same word saved twice in the same sentence is one card`() = runTest {
        val built = assertIs<AnkiBuild.Built>(builder(speaker()).run(listOf(ankiWord("mouse"), ankiWord("mouse"))))
        assertEquals(1, built.cards)
    }

    @Test
    fun `a sentence that could not be spoken keeps its card without audio and is counted`() = runTest {
        val built = assertIs<AnkiBuild.Built>(
            builder(speaker(fail = { it.contains("cat") })).run(listOf(ankiWord("mouse"), ankiWord("cat"))),
        )

        assertEquals(2, built.cards)
        assertEquals(1, built.withAudio)
        assertEquals(1, built.withoutAudio)
        assertFalse("[sound:" in written.single().notes.last().fields)
    }

    @Test
    fun `when the first sentences all fail the voice is blamed after three tries`() = runTest {
        val calls = mutableListOf<String>()
        val result = builder(speaker(calls, fail = { true })).run((1..10).map { ankiWord("w$it") })

        assertEquals(AnkiBuild.VoiceFailed, result)
        assertEquals(3, calls.size)
        assertFalse(systemFileSystem.exists(out))
    }

    @Test
    fun `one failure after a success does not stop the run`() = runTest {
        val result = builder(speaker(fail = { it.contains("w2") })).run((1..5).map { ankiWord("w$it") })
        assertEquals(4, assertIs<AnkiBuild.Built>(result).withAudio)
    }

    @Test
    fun `progress counts each distinct sentence from zero to the total`() = runTest {
        val progress = mutableListOf<Pair<Int, Int>>()
        builder(speaker()).run((1..3).map { ankiWord("w$it") } + ankiWord("none", sentence = null), progress)
        assertEquals(listOf(0 to 3, 1 to 3, 2 to 3, 3 to 3), progress)
    }

    @Test
    fun `a clip another feature owns is copied and left where it was`() = runTest {
        val prepared = root / "store" / "ready.m4a"
        prepared.writeBytes(byteArrayOf(1, 2, 3))
        val clips = AnkiClipSource { _, _ -> AnkiClip(prepared, temporary = false) }

        builder(clips).run(listOf(ankiWord("mouse")))

        assertTrue(systemFileSystem.exists(prepared), "the prepared file stays in its store")
        assertEquals(listOf<Byte>(1, 2, 3), entries(out).getValue("0").toList())
    }

    @Test
    fun `a temporary clip is gone after the run and the work folder with it`() = runTest {
        builder(speaker()).run(listOf(ankiWord("mouse"), ankiWord("cat")))

        assertEquals(emptyList(), (root / "clips").listNames().filter { it.endsWith(".m4a") })
        assertFalse(systemFileSystem.exists(work))
        assertEquals(listOf("deck.apkg"), out.parent!!.listNames())
    }

    @Test
    fun `cancelling stops after the sentence in flight and leaves nothing behind`() = runTest {
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val clips = AnkiClipSource { text, _ ->
            calls++
            val file = root / "clips" / "c$calls.m4a"
            file.writeBytes(text.encodeToByteArray())
            if (calls == 2) release.await()
            AnkiClip(file, temporary = true)
        }
        val job = launch { builder(clips).run((1..10).map { ankiWord("w$it") }) }
        advanceUntilIdle()
        assertEquals(2, calls)

        job.cancel()
        advanceUntilIdle()

        assertTrue(job.isCancelled)
        assertEquals(2, calls, "no further sentence is started")
        assertFalse(systemFileSystem.exists(work))
        assertFalse(systemFileSystem.exists(out), "a cancelled run publishes no package")
    }

    @Test
    fun `a collection that cannot be written leaves no package and no work folder`() = runTest {
        val failing = AnkiCollectionWriter { _, _ -> throw okio.IOException("disk full") }
        assertFailsWith<okio.IOException> {
            AnkiDeckBuilder(speaker(), failing, systemFileSystem, { 1L }).build(listOf(ankiWord("mouse")), voice, work, out) { _, _ -> }
        }
        assertFalse(systemFileSystem.exists(out))
        assertFalse(systemFileSystem.exists(work))
    }

    @Test
    fun `an earlier package of the same name is replaced`() = runTest {
        out.writeBytes(byteArrayOf(0))
        builder(speaker()).run(listOf(ankiWord("mouse")))
        assertTrue(out.readBytes().size > 10)
    }

    @Test
    fun `a book file on the phone with no known language is spoken in the language its file names`() = runTest {
        val spoken = mutableListOf<String?>()
        val clips = AnkiClipSource { text, language ->
            spoken += language
            speaker().clip(text, language)
        }
        val asked = mutableListOf<String>()

        builder(clips, fileLanguage = { path -> asked += path; "de" }).run(
            listOf(
                ankiWord("Haus", filePath = "/books/a.epub"),
                ankiWord("Maus", sentence = "Die Maus.", filePath = "/books/a.epub"),
                ankiWord("cat", sentence = "The cat.", language = "en", filePath = "/books/b.epub"),
                ankiWord("dog", sentence = "The dog."),
            ),
        )

        assertEquals(listOf("de", "de", "en", null), spoken)
        assertEquals(listOf("/books/a.epub"), asked, "a file is read once, and only for a book whose language is not known")
    }

    @Test
    fun `a book file whose language cannot be read is spoken as a book with no language`() = runTest {
        val spoken = mutableListOf<String?>()
        val clips = AnkiClipSource { text, language ->
            spoken += language
            speaker().clip(text, language)
        }
        builder(clips, fileLanguage = { null }).run(listOf(ankiWord("Haus", filePath = "/books/a.epub")))
        assertEquals(listOf<String?>(null), spoken)
    }

    @Test
    fun `two books with one title stay two decks and their words stay separate cards`() = runTest {
        val built = assertIs<AnkiBuild.Built>(
            builder(speaker()).run(listOf(ankiWord("mouse", bookId = "library:1"), ankiWord("mouse", bookId = "library:2"))),
        )

        assertEquals(2, built.cards)
        val collection = written.single()
        assertNotEquals(collection.notes[0].guid, collection.notes[1].guid)
        assertNotEquals(collection.cards[0].deckId, collection.cards[1].deckId)
    }

    @Test
    fun `a book keeps its notes and its deck when its title changes between exports`() = runTest {
        builder(speaker()).run(listOf(ankiWord("mouse", book = "Moby Dick", bookId = "library:7")))
        builder(speaker()).run(listOf(ankiWord("mouse", book = "Moby-Dick; or, The Whale", bookId = "library:7")))

        assertEquals(written[0].notes.single().guid, written[1].notes.single().guid)
        assertEquals(written[0].cards.single().deckId, written[1].cards.single().deckId)
    }

    @Test
    fun `prepared audio that is gone by the time it is copied is made again`() = runTest {
        val evicted = root / "store" / "evicted.m4a" // never written: the store dropped it after it was found
        var calls = 0
        val clips = AnkiClipSource { text, language ->
            calls++
            if (calls == 1) AnkiClip(evicted, temporary = false) else speaker().clip(text, language)
        }

        val built = assertIs<AnkiBuild.Built>(builder(clips).run(listOf(ankiWord("mouse"))))

        assertEquals(2, calls)
        assertEquals(1, built.withAudio)
        assertEquals(listOf("collection.anki2", "media", "0"), entryNames(out))
    }

    @Test
    fun `prepared audio that stays gone leaves the card without audio instead of failing the deck`() = runTest {
        val evicted = root / "store" / "evicted.m4a"
        val clips = AnkiClipSource { text, language ->
            if (text.contains("cat")) AnkiClip(evicted, temporary = false) else speaker().clip(text, language)
        }

        val built = assertIs<AnkiBuild.Built>(builder(clips).run(listOf(ankiWord("mouse"), ankiWord("cat"))))

        assertEquals(2, built.cards)
        assertEquals(1, built.withAudio)
        assertEquals(1, built.withoutAudio)
    }

    @Test
    fun `a copy that fails while the prepared file is still there is still a storage failure`() = runTest {
        val prepared = root / "store" / "ready.m4a"
        prepared.writeBytes(byteArrayOf(1))
        val fs = object : okio.ForwardingFileSystem(systemFileSystem) {
            override fun copy(source: Path, target: Path) = throw okio.IOException("disk full")
        }
        val clips = AnkiClipSource { _, _ -> AnkiClip(prepared, temporary = false) }
        assertFailsWith<okio.IOException> {
            AnkiDeckBuilder(clips, writer, fs, { 1L }).build(listOf(ankiWord("mouse")), voice, work, out) { _, _ -> }
        }
    }

    @Test
    fun `two thousand words make one package with an entry per distinct sentence`() = runTest {
        val words = (1..2_000).map { ankiWord("word$it", sentence = "Sentence number $it.") }
        val built = assertIs<AnkiBuild.Built>(builder(speaker()).run(words))

        assertEquals(2_000, built.cards)
        assertEquals(2_000, built.withAudio)
        val names = entryNames(out)
        assertEquals(2_002, names.size)
        assertEquals("1999", names.last())
    }
}
