package com.retro99.reader.domain.cast

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Books that are not English, and quote marks other than English ones: no crash, quotes found whole or not at all, and no speaker
 * from the English speech-tag rules. Their quotes keep the generic dialogue voice.
 */
class CastLanguagesTest {
    private fun texts(s: String) = CastQuoteFinder.find(s).map { s.substring(it.start, it.end) }

    private val german = "Es war ein kalter Morgen, und Anna stand am Fenster.\n\n„Guten Morgen“, sagte Herr Schmidt.\n\n„Wie geht es Ihnen?“, fragte Anna. „Ich habe Sie lange nicht gesehen.“\n\nHerr Schmidt nickte."
    private val germanAngles = "»Guten Morgen«, sagte Herr Schmidt.\n\n»Wie geht es Ihnen?«, fragte Anna."
    private val french = "Il faisait froid, et Marie regardait par la fenêtre.\n\n« Bonjour », dit Marie.\n\n« Vous êtes en retard », répondit Pierre."
    private val frenchDash = "— Bonjour, dit Marie.\n\n— Vous êtes en retard, répondit Pierre."
    private val spanishDash = "—Buenos días —dijo María—. ¿Cómo estás?\n\n—Muy bien —respondió Pedro."
    private val slovenianAngles = "»Dober dan,« je rekla Ana.\n\n»Kje si bil?« je vprašal Peter."
    private val slovenianDash = "– Dober dan, je rekla Ana.\n\n– Kje si bil? je vprašal Peter."
    private val polish = "„Dzień dobry” – powiedziała Anna.\n\n„Gdzie byłeś?” – zapytał Piotr."
    private val british = "‘Good morning,’ said Anna. ‘It’s cold.’\n\n‘Is it?’ said Peter.\n\n‘It is,’ said Anna."
    private val every = listOf(german, germanAngles, french, frenchDash, spanishDash, slovenianAngles, slovenianDash, polish, british)

    @Test fun `German low and high marks are a whole quote and the closing mark opens nothing`() {
        assertEquals(listOf("„Guten Morgen“", "„Wie geht es Ihnen?“", "„Ich habe Sie lange nicht gesehen.“"), texts(german))
    }

    @Test fun `Polish low and English closing marks are a whole quote`() {
        assertEquals(listOf("„Dzień dobry”", "„Gdzie byłeś?”"), texts(polish))
    }

    @Test fun `French guillemets are a whole quote`() {
        assertEquals(listOf("« Bonjour »", "« Vous êtes en retard »"), texts(french))
    }

    @Test fun `guillemets that point inwards are a whole quote`() {
        assertEquals(listOf("»Guten Morgen«", "»Wie geht es Ihnen?«"), texts(germanAngles))
        assertEquals(listOf("»Dober dan,«", "»Kje si bil?«"), texts(slovenianAngles))
    }

    @Test fun `dialogue set off by dashes has no quote marks and gives no quotes`() {
        for (s in listOf(frenchDash, spanishDash, slovenianDash)) assertEquals(emptyList(), texts(s), s)
    }

    @Test fun `British single marks are whole quotes and an apostrophe ends none`() {
        assertEquals(listOf("‘Good morning,’", "‘It’s cold.’", "‘Is it?’", "‘It is,’"), texts(british))
    }

    @Test fun `no passage gives a quote that is cut short or runs into the next or leaves its paragraph`() {
        val opens = "\"“„«»‘"
        val closes = "\"”“»«’"
        for (s in every + every.map { it.replace("\n\n", "\n") } + every.map { it.dropLast(3) } + every.joinToString("\n\n")) {
            val quotes = CastQuoteFinder.find(s)
            var last = 0
            for (q in quotes) {
                assertTrue(q.start >= last && q.end <= s.length && q.end - q.start >= 2, "$q in $s")
                assertTrue(s[q.start] in opens, "opens with ${s[q.start]} in $s")
                assertTrue(q.unclosed || s[q.end - 1] in closes, "closes with ${s[q.end - 1]} in $s")
                assertFalse(s.substring(q.start, q.end).contains("\n\n"), "leaves its paragraph: $q in $s")
                last = q.end
            }
        }
    }

    @Test fun `the language of a text is English only when it reads as English and the book does not say otherwise`() {
        val english = "It was a cold morning and she stood at the window of the house. " .repeat(12)
        val longGerman = (german + "\n\n").repeat(6)
        assertTrue(CastLanguage.isEnglish("en", english))
        assertTrue(CastLanguage.isEnglish("en-GB", english))
        assertTrue(CastLanguage.isEnglish(null, english))
        assertFalse(CastLanguage.isEnglish("de", english), "the book says German")
        assertFalse(CastLanguage.isEnglish("sl-SI", english))
        assertFalse(CastLanguage.isEnglish(null, longGerman))
        assertFalse(CastLanguage.isEnglish("en", longGerman), "a German book whose file says English")
        for (s in listOf(french, frenchDash, spanishDash, slovenianAngles, polish)) assertFalse(CastLanguage.isEnglish(null, (s + "\n\n").repeat(12)), s)
        assertTrue(CastLanguage.isEnglish("en", "“Yes,” cried Jane."), "too short to tell: the book's word counts")
        assertFalse(CastLanguage.isEnglish(null, "“Yes,” cried Jane."))
    }

    @Test fun `a declared language that is not a language code does not silence an English text`() {
        val english = "It was a cold morning and she stood at the window of the house. ".repeat(12)
        val longGerman = (german + "\n\n").repeat(6)
        for (d in listOf("und", "mul", "eng-US", "English (US)", "zxx", "english_us")) assertTrue(CastLanguage.isEnglish(d, english), d)
        assertFalse(CastLanguage.isEnglish("und", longGerman), "the text still decides")
        assertFalse(CastLanguage.isEnglish("de", english))
    }

    @Test fun `a short chapter of a book with no declared language goes by what the book reads as`() {
        val short = "“Yes,” cried Jane."
        assertTrue(CastLanguage.isEnglish(null, short, bookIsEnglish = true))
        assertTrue(CastLanguage.isEnglish("und", short, bookIsEnglish = true))
        assertFalse(CastLanguage.isEnglish(null, short, bookIsEnglish = false))
        assertFalse(CastLanguage.isEnglish(null, short))
        assertFalse(CastLanguage.isEnglish("de", short, bookIsEnglish = true))
    }

    @Test fun `a short chapter in an undeclared English book still gets its speakers`() = runTest {
        val long = "It was a cold morning and she stood at the window of the house. ".repeat(12) + "\n“Good morning,” said Elizabeth to Mr. Darcy. Elizabeth smiled at Mr. Darcy.\n"
        val book = FakeBook(listOf("a.xhtml" to long.repeat(2), "b.xhtml" to "“Good morning,” said Elizabeth."), language = null)
        val db = FakeCastDatabase()
        assertTrue(CastJob(book, book, db, book).run("b", "f.epub") is CastJob.Outcome.Done)
        assertTrue(db.quotes.getValue("b.xhtml").all { it.characterId != null }, db.quotes.getValue("b.xhtml").toString())
    }

    /** What the job stores for a book of [chapter] repeated, as speaker ids. */
    private suspend fun speakers(chapter: String, language: String?): List<Long?> {
        val book = FakeBook(listOf("c.xhtml" to (chapter + "\n").repeat(8)), language)
        val db = FakeCastDatabase()
        assertTrue(CastJob(book, book, db, book).run("b", "f.epub") is CastJob.Outcome.Done)
        return db.quotes.getValue("c.xhtml").map { it.characterId }
    }

    private val englishTagged = "“Good morning, Mr. Darcy,” said Elizabeth, and she looked at him.\n“Good morning,” said Mr. Darcy to Elizabeth, and he bowed to her."

    @Test fun `an English book is given its speakers`() = runTest {
        assertTrue(speakers(englishTagged, "en").all { it != null })
        assertTrue(speakers(englishTagged, null).all { it != null })
    }

    @Test fun `a book that says it is not English gets its quotes and no speaker`() = runTest {
        val got = speakers(englishTagged, "de")
        assertEquals(16, got.size)
        assertTrue(got.all { it == null }, got.toString())
    }

    @Test fun `a book that does not read as English gets its quotes and no speaker whatever its file says`() = runTest {
        // English tags inside German narration: the English rules would read them
        val mixed = "Es war ein kalter Morgen und Anna stand lange am Fenster und sah hinaus auf die Strasse vor dem Haus.\n„Guten Morgen“, said Anna.\n„Wie geht es Ihnen?“, said Schmidt."
        for (language in listOf(null, "en", "de")) {
            val got = speakers(mixed, language)
            assertEquals(16, got.size)
            assertTrue(got.all { it == null }, "$language: $got")
        }
    }

    @Test fun `passages in every style get no speaker and do not crash`() = runTest {
        for (s in every - british) for (language in listOf(null, "en")) {
            val book = FakeBook(listOf("c.xhtml" to (s.replace("\n\n", "\n") + "\n").repeat(8)), language)
            val db = FakeCastDatabase()
            assertTrue(CastJob(book, book, db, book).run("b", "f.epub") is CastJob.Outcome.Done)
            assertTrue(db.quotes["c.xhtml"].orEmpty().all { it.characterId == null }, "$language: $s")
        }
    }
}
