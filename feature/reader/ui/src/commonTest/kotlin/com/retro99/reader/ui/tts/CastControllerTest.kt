package com.retro99.reader.ui.tts

import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppResult
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastDatabase
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.EpubTocEntry
import com.retro99.preferences.testing.InMemoryPreferences
import com.retro99.reader.domain.cast.CastJob
import com.retro99.reader.domain.cast.CastPlanSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MemoryCastDatabase : CastDatabase {
    val people = ArrayList<CastCharacterEntity>()
    val quotes = HashMap<String, MutableList<CastQuoteEntity>>()
    val done = LinkedHashMap<String, Int>()
    override suspend fun characters(bookId: String) = people.toList()
    override suspend fun saveCharacters(bookId: String, characters: List<CastCharacterEntity>) { people.clear(); people += characters }
    override suspend fun quotes(bookId: String, chapterHref: String) = quotes[chapterHref].orEmpty().sortedBy { it.start }
    override suspend fun saveChapter(bookId: String, chapterHref: String, quotes: List<CastQuoteEntity>, revision: Int) {
        val keep = this.quotes[chapterHref].orEmpty().filter { it.source == "user" }
        this.quotes[chapterHref] = (keep + quotes.filter { q -> keep.none { it.start == q.start } }).toMutableList()
        done[chapterHref] = revision
    }
    override suspend fun doneChapters(bookId: String) = done.toMap()
    override suspend fun correctQuote(bookId: String, chapterHref: String, quote: CastQuoteEntity) {
        quotes.getOrPut(chapterHref) { ArrayList() }.let { l -> l.removeAll { it.start == quote.start }; l += quote }
        done[chapterHref] = (done[chapterHref] ?: 0) + 1
    }
    override suspend fun quoteCounts(bookId: String) = quotes.values.flatten().mapNotNull { it.characterId }.groupingBy { it }.eachCount()
    override suspend fun setVoice(bookId: String, characterId: Long, voiceId: String?, locked: Boolean) {
        val i = people.indexOfFirst { it.id == characterId }; people[i] = people[i].copy(voiceId = voiceId, voiceLocked = locked)
    }
    override suspend fun upsertCharacter(bookId: String, character: CastCharacterEntity) { people.removeAll { it.id == character.id }; people += character }
    override suspend fun reopenChapters(bookId: String) { done.clear() }
    override suspend fun clearBook(bookId: String) { people.clear(); quotes.clear(); done.clear() }
    override suspend fun clearAllData() = clearBook("")
}

private class MemoryBook(val chapters: List<Pair<String, String>>) : EpubTextReader, EpubSpineReader, com.retro99.epub.api.EpubWebManifestReader {
    override suspend fun readWebManifest(filePath: String): AppResult<String> = Ok("{}")
    override suspend fun readLanguage(filePath: String): AppResult<String?> = Ok("en")
    val read = ArrayList<String>()
    override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = Ok(chapters.map { EpubChapterText(it.first, null, it.second, emptyList()) })
    override suspend fun forEachChapterText(filePath: String, onChapter: suspend (String, String?) -> Unit): AppResult<Unit> {
        chapters.forEach { read += it.first; onChapter(it.first, it.second) }
        return Ok(Unit)
    }
    override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Ok(chapters.map { it.first })
    override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Ok(chapters.map { it.first })
    override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Ok(null)
    override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(emptyList())
}

private class VoiceListSynthesizer(private val voices: List<TtsVoice>) : TtsSynthesizer {
    override fun isReady() = true
    override suspend fun awaitReady(timeoutMs: Long) = true
    override fun availableVoices() = voices
    override fun defaultVoice() = voices.firstOrNull()
    override suspend fun synthesize(text: String, voiceId: String?, rate: Float, pitch: Float, outputFile: okio.Path, language: String?) =
        TtsSynthesisResult(status = TtsSynthesisStatus.ERROR)
    override fun stop() = Unit
    override suspend fun release() = Unit
}

/** The cast controller the reader drives: the switch, the voices, "This is X", and finishing the analysis without the reader. */
@OptIn(ExperimentalCoroutinesApi::class)
class CastControllerTest {
    private val href = "OEBPS/ch1.xhtml"
    private val filler = "The rain went on and on over the fields, and nobody in the long grey house had anything more to say about the weather that day."
    private fun para(i: Int) = "“Good morning, Mr. Darcy,” said Elizabeth. He bowed.\n“Good morning,” said Mr. Darcy to Elizabeth number $i."
    private val book = MemoryBook(listOf(
        href to (1..12).joinToString("\n") { para(it) },
        "OEBPS/ch2.xhtml" to "She said nothing.\n“Indeed,” cried Elizabeth, “I am sure.”\n“And I,” replied Mr. Darcy. Mr. Darcy bowed to Elizabeth and she smiled.",
    ))
    private val db = MemoryCastDatabase()
    private val prefs = InMemoryPreferences()
    private val voices = listOf(
        TtsVoice("narr", "Narrator", "en-US"), TtsVoice("female-1", "Voice female 1", "en-US"),
        TtsVoice("male-1", "Voice male 1", "en-US"), TtsVoice("male-2", "Voice male 2", "en-US"),
    )
    private var engine: TtsReadAloudEngine? = null

    @BeforeTest fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @AfterTest fun tearDown() { engine?.close(); Dispatchers.resetMain() }

    private fun TestScope.controller(list: List<TtsVoice> = voices, plansBook: MemoryBook = book): CastController {
        val synth = VoiceListSynthesizer(list)
        val e = TtsReadAloudEngine(
            synthesizer = synth, audioGenerator = FakeSentenceAudioSource(createTestDirectory("cast-controller")), mediaSession = FakeReadAloudMediaSession(),
            playerProvider = FakeTtsEnginePlayerProvider(FakeTtsEnginePlayer()), mainContext = StandardTestDispatcher(testScheduler),
        ).also { engine?.close(); engine = it }
        return CastController(e, synth, CastJob(plansBook, plansBook, db, plansBook), CastPlanSource(plansBook, db), db, prefs).also { it.narratorHint = "narr"; it.castMode = true }
    }

    private suspend fun CastController.untilReady() = withContext(Dispatchers.Default) { withTimeout(20_000) { status.first { it is CastStatus.Ready } } }

    private val info = TtsPlaybackInfo("local", "book-1", com.retro99.books.domain.model.BookType.EBOOK, "Book", "Chapter", null, href)
    private val sentences = listOf("“Good morning,” said Mr. Darcy to Elizabeth number 1.", "He bowed.")

    @Test fun `turning Cast on finds the people and the engine then gets the quote in a character's voice and turning it off gives the narrator`() = runTest {
        val cast = controller()
        cast.attach("book-1", "f.epub")
        assertEquals(CastStatus.Off, cast.status.value)
        cast.setEnabled(true)
        val ready = cast.untilReady() as CastStatus.Ready
        assertTrue(ready.characters >= 2, "found $ready")
        val on = engine!!.castSource!!.invoke(info, sentences, "narr")
        assertNotNull(on, "the cast plan is given")
        val darcy = on[0]!!.first { it.text.startsWith("“Good morning,”") }
        assertTrue(darcy.voiceId in listOf("male-1", "male-2"), "Mr. Darcy reads in a male voice: ${darcy.voiceId}")
        cast.setEnabled(false)
        assertEquals(CastStatus.Off, cast.status.value)
        assertNull(engine!!.castSource!!.invoke(info, sentences, "narr"), "off: the narrator reads everything")
    }

    @Test fun `with Cast mode off nothing runs and the narrator reads even for a book with Cast on`() = runTest {
        val cast = controller().also { it.castMode = false }
        prefs.putBoolean(com.retro99.preferences.api.PreferencesKey.CastEnabled("book-1"), true)
        cast.attach("book-1", "f.epub")
        cast.setEnabled(true)
        assertEquals(CastStatus.Off, cast.status.value)
        assertEquals(false, cast.isEnabled("book-1"))
        assertNull(engine!!.castSource!!.invoke(info, sentences, "narr"), "off: the narrator reads everything")
        assertEquals(emptyMap(), db.done, "no job ran")
    }

    @Test fun `the count in the header is the number of people the lists show`() = runTest {
        val cast = controller()
        cast.attach("book-1", "f.epub"); cast.setEnabled(true); cast.untilReady()
        db.upsertCharacter("book-1", CastCharacterEntity(77, "Mr. Nobody", setOf("Mr. Nobody"), "Male", null, null, false))
        cast.refresh()
        val ready = cast.status.value as CastStatus.Ready
        assertTrue(cast.roster.value.any { it.quotes == 0 }, "someone with no line is in the roster")
        assertEquals(cast.roster.value.count { it.quotes > 0 }, ready.characters)
    }

    @Test fun `a book Cast was left on for carries on when the reader opens it again`() = runTest {
        val first = controller()
        first.attach("book-1", "f.epub"); first.setEnabled(true); first.untilReady()
        val again = controller()
        again.attach("book-1", "f.epub")
        again.untilReady()
        assertNotNull(engine!!.castSource!!.invoke(info, sentences, "narr"))
    }

    @Test fun `a voice picked for a character is kept as theirs and read in`() = runTest {
        val cast = controller()
        cast.attach("book-1", "f.epub"); cast.setEnabled(true); cast.untilReady()
        val darcy = cast.roster.value.first { "Darcy" in it.character.name }
        cast.pickVoice(darcy.character.id, "male-2")
        assertEquals("male-2", cast.roster.value.first { it.character.id == darcy.character.id }.voiceId)
        assertTrue(db.people.first { it.id == darcy.character.id }.let { it.voiceId == "male-2" && it.voiceLocked }, "kept, and a rerun does not change it")
        val pieces = engine!!.castSource!!.invoke(info, sentences, "narr")!!
        assertEquals("male-2", pieces[0]!!.first { it.text.startsWith("“Good morning,”") }.voiceId)
        cast.pickVoice(darcy.character.id, null)
        assertTrue(db.people.first { it.id == darcy.character.id }.let { it.voiceId == null && !it.voiceLocked }, "Default gives the voice back to Cast")
    }

    @Test fun `This is X changes the voice the quote reads in`() = runTest {
        val cast = controller()
        cast.attach("book-1", "f.epub"); cast.setEnabled(true); cast.untilReady()
        val elizabeth = cast.roster.value.first { it.character.name.startsWith("Elizabeth") }
        cast.pickVoice(elizabeth.character.id, "female-1")
        val hit = cast.quoteAt(href, "He bowed. “", "Good morning")
        assertNotNull(hit)
        val before = engine!!.castSource!!.invoke(info, sentences, "narr")!![0]!!.first { it.text.startsWith("“Good morning,”") }.voiceId
        cast.thisIs(hit, elizabeth.character.id)
        val after = withContext(Dispatchers.Default) { withTimeout(20_000) { cast.status.first { it is CastStatus.Ready } } }
        assertNotNull(after)
        val now = engine!!.castSource!!.invoke(info, sentences, "narr")!![0]!!.first { it.text.startsWith("“Good morning,”") }.voiceId
        assertNotEquals(before, now)
        assertEquals("female-1", now, "the quote is Elizabeth's now")
    }

    @Test fun `the system voice as narrator with no voice id still gets the cast`() = runTest {
        val cast = controller()
        cast.attach("book-1", "f.epub"); cast.setEnabled(true); cast.untilReady()
        assertNotNull(engine!!.castSource!!.invoke(info, sentences, null), "a null narrator reads in the default voice and still gets pieces")
    }

    @Test fun `a phone with no second voice says so instead of casting`() = runTest {
        val cast = controller(listOf(voices.first()))
        cast.attach("book-1", "f.epub"); cast.setEnabled(true)
        withContext(Dispatchers.Default) { withTimeout(20_000) { cast.status.first { it == CastStatus.NoVoices } } }
        assertNull(engine!!.castSource!!.invoke(info, sentences, "narr"))
    }

    @Test fun `the worker finishes the analysis of a book the reader never opened and goes on where it stopped`() = runTest {
        // Chapter 1 was done before the process died; the worker does chapter 2 only and leaves chapter 1 as it is.
        val seed = controller()
        seed.attach("book-1", "f.epub"); seed.setEnabled(true); seed.untilReady()
        db.done.remove("OEBPS/ch2.xhtml")
        db.quotes.remove("OEBPS/ch2.xhtml")
        val chapterOne = db.quotes.getValue(href).toList()
        book.read.clear()
        val worker = controller()
        assertTrue(worker.finish("book-1", "f.epub"), "finished")
        assertEquals(setOf(href, "OEBPS/ch2.xhtml"), db.done.keys)
        assertEquals(chapterOne, db.quotes.getValue(href), "a chapter that was done is not made again")
        assertTrue(db.quotes.getValue("OEBPS/ch2.xhtml").isNotEmpty())
    }

    @Test fun `the worker does nothing for a book whose Cast was turned off`() = runTest {
        val worker = controller()
        assertTrue(worker.finish("book-1", "f.epub"))
        assertTrue(db.done.isEmpty() && book.read.isEmpty(), "no work for a book with Cast off")
    }
}
