package com.retro99.reader.domain.cast

import com.retro99.database.api.cast.CastCharacterEntity
import com.retro99.database.api.cast.CastQuoteEntity
import com.retro99.epub.api.EpubTextReader
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/** The plan source is asked from the engine, the controller and the UI at once: one chapter is read once. */
class CastPlanSourceConcurrencyTest {
    /** A book whose chapter text takes a while to come, so a second caller arrives while the first is still reading. */
    private class SlowBook(val book: FakeBook) : EpubTextReader by book {
        override suspend fun forEachChapterText(filePath: String, onChapter: suspend (String, String?) -> Unit) =
            book.also { delay(100) }.forEachChapterText(filePath, onChapter)
    }

    private val pool = CastVoicePool(listOf("f1"), listOf("m1"), generic = "gen")

    @Test fun `callers asking for the same chapter at once read its text once`() = runTest {
        val book = FakeBook(listOf("OEBPS/c1.xhtml" to "It was late.\n“Good evening,” said Elizabeth Bennet."))
        val db = FakeCastDatabase()
        db.saveCharacters("b", listOf(CastCharacterEntity(1, "Elizabeth Bennet", setOf("Elizabeth Bennet", "Elizabeth"), "Female", null, null, false)))
        val start = CastText.paragraphs(book.chapters[0].second).indexOf("“")
        db.saveChapter("b", "OEBPS/c1.xhtml", listOf(CastQuoteEntity(start, start + 15, 1, 0.9, "rules")), 1)
        val source = CastPlanSource(SlowBook(book), db)
        val sentences = listOf("It was late.", "“Good evening,” said Elizabeth Bennet.")

        val answers = List(4) { async { source.pieces("b", "f", "c1.xhtml", sentences, "narr", pool) } }.awaitAll()

        assertEquals(1, book.reads, "the chapter was read once, not once per caller")
        answers.forEach { assertNotNull(it) }
        assertEquals(answers.first()!!.map { it?.map(SpokenPiece::voiceId) }, answers.last()!!.map { it?.map(SpokenPiece::voiceId) })
    }
}
