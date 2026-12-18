package com.retro99.reader.domain.cast

import com.github.michaelbull.result.Err
import com.github.michaelbull.result.Ok
import com.retro99.base.result.AppError
import com.retro99.base.result.AppResult
import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastDatabase
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.epub.api.EpubChapterText
import com.retro99.epub.api.EpubSpineReader
import com.retro99.epub.api.EpubTextReader
import com.retro99.epub.api.EpubTocEntry
import com.retro99.epub.api.EpubWebManifestReader
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class FakeCastDatabase : CastDatabase {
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

internal class FakeBook(val chapters: List<Pair<String, String>>, val language: String? = "en") : EpubTextReader, EpubSpineReader, EpubWebManifestReader {
    var reads = 0
    override suspend fun readWebManifest(filePath: String): AppResult<String> = Ok("{}")
    override suspend fun readLanguage(filePath: String): AppResult<String?> = Ok(language)
    override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = Ok(chapters.map { EpubChapterText(it.first, null, it.second, emptyList()) })
    override suspend fun forEachChapterText(filePath: String, onChapter: suspend (String, String?) -> Unit): AppResult<Unit> {
        reads++
        chapters.forEach { onChapter(it.first, it.second) }
        return Ok(Unit)
    }
    override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Ok(chapters.map { it.first })
    override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Ok(chapters.map { it.first })
    override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Ok(null)
    override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Ok(emptyList())
}

internal class Unreadable : EpubTextReader, EpubSpineReader, EpubWebManifestReader {
    override suspend fun readWebManifest(filePath: String): AppResult<String> = Err(AppError.NotFoundError("gone"))
    override suspend fun readLanguage(filePath: String): AppResult<String?> = Err(AppError.NotFoundError("gone"))
    override suspend fun readChapters(filePath: String): AppResult<List<EpubChapterText>> = Err(AppError.NotFoundError("gone"))
    override suspend fun readSpineHrefs(filePath: String): AppResult<List<String>> = Err(AppError.NotFoundError("gone"))
    override suspend fun readReadingOrderHrefs(filePath: String): AppResult<List<String>> = Err(AppError.NotFoundError("gone"))
    override suspend fun readChapterSource(filePath: String, href: String): AppResult<String?> = Err(AppError.NotFoundError("gone"))
    override suspend fun readTableOfContents(filePath: String): AppResult<List<EpubTocEntry>> = Err(AppError.NotFoundError("gone"))
}

private fun novel(): List<Pair<String, String>> {
    // Block elements are one '\n' apart in the reader's text: the job turns them into paragraphs.
    fun para(i: Int) = "“Good morning, Mr. Darcy,” said Elizabeth. He bowed.\n“Good morning,” said Mr. Darcy to Elizabeth number $i."
    val body = (1..12).joinToString("\n") { para(it) }
    return listOf("OEBPS/ch1.xhtml" to body, "OEBPS/ch2.xhtml" to "She said nothing.\n“Indeed,” cried Elizabeth, “I am sure.”\n“And I,” replied Mr. Darcy. Mr. Darcy bowed to Elizabeth and she smiled.")
}

class CastJobTest {
    @Test fun `the job stores the people and each chapter's quotes and marks the chapters done`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        val progress = ArrayList<Pair<Int, Int>>()
        val out = CastJob(book, book, db, book).run("b", "f.epub") { d, t -> progress += d to t }
        assertTrue(out is CastJob.Outcome.Done)
        assertTrue(db.people.any { "Darcy" in it.name })
        assertTrue(db.people.any { it.name.startsWith("Elizabeth") })
        assertEquals(setOf("OEBPS/ch1.xhtml", "OEBPS/ch2.xhtml"), db.done.keys)
        assertTrue(db.quotes.getValue("OEBPS/ch1.xhtml").count { it.characterId != null } >= 12)
        assertEquals(2 to 2, progress.last())
    }

    @Test fun `progress is reported chapter by chapter while the people are still being found`() = runTest {
        val book = FakeBook(novel() + listOf("OEBPS/ch3.xhtml" to "“Hello,” said Elizabeth.")); val db = FakeCastDatabase()
        val whilePeopleUnknown = ArrayList<Pair<Int, Int>>()
        CastJob(book, book, db, book).run("b", "f.epub") { d, t -> if (db.people.isEmpty()) whilePeopleUnknown += d to t }
        assertTrue(whilePeopleUnknown.any { it.first > 0 && it.second == 3 }, "progress while naming: $whilePeopleUnknown")
    }

    @Test fun `a chapter that is done is not done again and a user correction survives a rerun`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        CastJob(book, book, db, book).run("b", "f.epub")
        val first = db.quotes.getValue("OEBPS/ch2.xhtml").first()
        db.correctQuote("b", "OEBPS/ch2.xhtml", first.copy(characterId = 99, source = "user"))
        db.done.remove("OEBPS/ch1.xhtml")
        CastJob(book, book, db, book).run("b", "f.epub")
        assertEquals(99L, db.quotes.getValue("OEBPS/ch2.xhtml").first { it.start == first.start }.characterId)
        assertEquals(CastJob.RULES_REVISION * CastJob.REVISION_STEP + 1, db.done.getValue("OEBPS/ch2.xhtml"))
        assertEquals(CastJob.RULES_REVISION * CastJob.REVISION_STEP, db.done.getValue("OEBPS/ch1.xhtml"))
    }

    @Test fun `chapters found by older rules are found again with today's and a user correction stays`() = runTest {
        val book = FakeBook(novel()); val db = FakeCastDatabase()
        CastJob(book, book, db, book).run("b", "f.epub")
        val first = db.quotes.getValue("OEBPS/ch2.xhtml").first()
        db.correctQuote("b", "OEBPS/ch2.xhtml", first.copy(characterId = 99, source = "user"))
        // as an older build left them: a revision that only counted corrections, and answers of the older rules
        db.done["OEBPS/ch1.xhtml"] = 1
        db.done["OEBPS/ch2.xhtml"] = 2
        db.quotes.getValue("OEBPS/ch1.xhtml").let { rows -> for (i in rows.indices) rows[i] = rows[i].copy(characterId = 77) }
        val outcome = CastJob(book, book, db, book).run("b", "f.epub")
        assertEquals(CastJob.Outcome.Done(db.done.size, db.people.size), outcome)
        assertTrue(db.quotes.getValue("OEBPS/ch1.xhtml").none { it.characterId == 77L }, "the older answers are replaced")
        assertTrue(db.done.values.all { it >= CastJob.RULES_REVISION * CastJob.REVISION_STEP }, db.done.toString())
        val kept = db.quotes.getValue("OEBPS/ch2.xhtml").first { it.start == first.start }
        assertEquals(99L, kept.characterId)
        assertEquals("user", kept.source)
    }

    @Test fun `a book whose text cannot be read ends as unreadable and stores nothing`() = runTest {
        val bad = Unreadable(); val db = FakeCastDatabase()
        assertEquals(CastJob.Outcome.Unreadable, CastJob(bad, bad, db, bad).run("b", "f.epub"))
        assertTrue(db.done.isEmpty() && db.people.isEmpty())
    }

    @Test fun `a book with no quotes finishes with no quote rows`() = runTest {
        val book = FakeBook(listOf("c.xhtml" to "Nothing is said here.\nNobody speaks.")); val db = FakeCastDatabase()
        assertTrue(CastJob(book, book, db, book).run("b", "f.epub") is CastJob.Outcome.Done)
        assertEquals(emptyList(), db.quotes("b", "c.xhtml"))
        assertEquals(setOf("c.xhtml"), db.done.keys)
    }

    @Test fun `a continuation paragraph reads in the voice of the quote before it`() = runTest {
        val text = CastText.paragraphs("Elizabeth Bennet was there. Elizabeth said, “I begin this speech,\n“and I go on with it.”")
        val people = listOf(CastCharacter(1, "Elizabeth", setOf("Elizabeth"), CastGender.Female))
        val r = CastChapterProcessor.process(text, people, SpeechTagRules())
        assertTrue(r.quotes.size >= 2 && r.quotes[1].continuation)
        assertEquals(listOf<Long?>(1, 1), r.attributions.map { it?.characterId })
    }

    @Test fun `mentions are found across a long chapter in pieces with their true offsets`() {
        val people = listOf(CastCharacter(1, "Elizabeth", setOf("Elizabeth"), CastGender.Female))
        val line = "Nothing happened here at all and the day went on. Elizabeth smiled.\n"
        val text = line.repeat(1_000)
        val m = CastMentionFinder.find(text, people)
        assertEquals(1_000, m.size)
        assertTrue(m.all { text.substring(it.start, it.end) == "Elizabeth" })
    }

    @Test fun `mentions find the longest spelling and skip a spelling shared by two people`() {
        val people = listOf(
            CastCharacter(1, "Elizabeth Bennet", setOf("Elizabeth Bennet", "Elizabeth", "Bennet"), CastGender.Female),
            CastCharacter(2, "Jane Bennet", setOf("Jane Bennet", "Jane", "Bennet"), CastGender.Female),
        )
        val m = CastMentionFinder.find("Elizabeth Bennet and Jane and the Bennet house", people)
        assertEquals(listOf(1L, 2L), m.map { it.characterId })
    }

    @Test fun `I said is given to the narrator the whole book shows and again on a later run with the names stored`() = runTest {
        val one = "\"My dear Dr. Watson, you see it,\" said Holmes.\n\n\"I do,\" I said.\n\nHolmes sat down.\n\n\"Come here, Watson, at once,\" said Holmes.\n\n\"Why?\" I asked."
        val two = "\"It is late, Watson, is it not,\" said Holmes.\n\n\"It is,\" I said.\n\n\"Good night, dear Watson, good night,\" said Holmes."
        val book = FakeBook(listOf("a.xhtml" to one, "b.xhtml" to two))
        val db = FakeCastDatabase()
        CastJob(book, book, db, book).run("b", "f.epub")
        val watson = db.people.firstOrNull { "Watson" in it.aliases }?.id ?: error("people: " + db.people.map { it.name })
        fun told(href: String) = db.quotes[href].orEmpty().sortedBy { it.start }.map { it.characterId == watson }
        assertEquals(listOf(false, true, false, true), told("a.xhtml"))
        // the second chapter is found again later: the names are stored, the narrator is not, and is seen again from the whole book
        db.done.remove("b.xhtml")
        db.quotes.remove("b.xhtml")
        CastJob(book, book, db, book).run("b", "f.epub")
        assertEquals(listOf(false, true, false), told("b.xhtml"))
    }
}
