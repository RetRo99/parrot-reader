package com.retro99.reader.domain.xray

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.measureTime

class XRayIndexTest {
    private val chapterOne = listOf(
        "Mr. Bennet spoke to Mrs. Bennet about Bingley. Bingley would come soon, said Bennet.",
        "Will you come to the ball? I will, he said. Hope is a fine thing and hope is all we have. Will went home.",
        "At the ball Elizabeth met Mr. Darcy. Darcy was proud and Fitzwilliam Darcy of Pemberley disliked dancing. Elizabeth and Jane talked of Darcy.",
    ).joinToString("\n")
    private val chapterTwo =
        "Darcy proposed to Elizabeth. Elizabeth refused Darcy. Wickham lied about Darcy. Darcy secretly paid for Lydia's wedding."

    private val book = XRayIndex.build(listOf("OEBPS/ch1.xhtml" to chapterOne, "OEBPS/ch2.xhtml" to chapterTwo))
    private val secondStart = book.chapters[1].start
    private val end = book.text.length

    @Test
    fun `a card counts only the text before the bound`() {
        assertEquals(4, book.card("Darcy", secondStart)?.count)
        assertEquals(8, book.card("Darcy", end)?.count)
    }

    @Test
    fun `quotes never reach past the bound`() {
        val early = assertNotNull(book.card("Darcy", secondStart))
        assertTrue(early.quotes.isNotEmpty())
        early.quotes.forEach { quote -> assertTrue(quote.end <= secondStart, "quote ends at ${quote.end} past $secondStart") }
        assertTrue(early.quotes.none { "secretly" in it.text || "Wickham" in it.text })
        val late = assertNotNull(book.card("Darcy", end))
        assertTrue(late.quotes.any { "secretly" in it.text })
        assertTrue(early.quotes.size in 1..3 && late.quotes.size in 1..3)
    }

    @Test
    fun `the first quote is the first mention and a later bound changes the others`() {
        val early = assertNotNull(book.card("Darcy", secondStart))
        val late = assertNotNull(book.card("Darcy", end))
        assertTrue("Mr. Darcy" in early.quotes.first().text)
        assertEquals(early.quotes.first(), late.quotes.first())
        assertTrue(early.quotes != late.quotes)
    }

    @Test
    fun `first appearance is the first mention and its chapter`() {
        val card = assertNotNull(book.card("Darcy", end))
        assertEquals("OEBPS/ch1.xhtml", card.first.href)
        assertEquals(chapterOne.indexOf("Mr. Darcy"), card.first.offset)
        assertEquals(chapterOne.indexOf("Mr. Darcy").toDouble() / chapterOne.length, card.first.progression, 1e-9)
    }

    @Test
    fun `variants merge when one is a token suffix of another`() {
        val byFullName = assertNotNull(book.card("Fitzwilliam Darcy", secondStart))
        val byTitle = assertNotNull(book.card("Mr. Darcy", secondStart))
        assertEquals(4, byFullName.count)
        assertEquals(4, byTitle.count)
        assertEquals("Fitzwilliam Darcy", byFullName.name)
        assertEquals("Mr. Darcy", byTitle.name)
    }

    @Test
    fun `a possessive and a trailing comma still find the name`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "Then Darcy came. We met Darcy's sister and Darcy again. Darcy left. Later Darcy wrote."))
        assertEquals(5, index.card("Darcy,", index.text.length)?.count)
    }

    @Test
    fun `Mr and Mrs of one surname are not merged`() {
        val mr = assertNotNull(book.card("Mr. Bennet", secondStart))
        val mrs = assertNotNull(book.card("Mrs. Bennet", secondStart))
        assertEquals(2, mr.count) // Mr. Bennet and the bare Bennet that follows it
        assertEquals(1, mrs.count)
    }

    @Test
    fun `words that are also common words are not names`() {
        assertNull(book.card("Will", end))
        assertNull(book.card("Hope", end))
        assertNull(book.card("Will you", end))
        assertNotNull(book.card("Bennet", end))
    }

    @Test
    fun `a word that only ever starts sentences is not a name`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "Yesterday we left. Yesterday it rained. Yesterday was long. Darcy came. Darcy left. We saw Darcy."))
        assertNull(index.card("Yesterday", index.text.length))
    }

    @Test
    fun `the name after an opening word of the sentence still counts`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "We saw Darcy. We met Darcy. Yesterday Darcy left. Then Darcy wrote."))
        assertEquals(4, index.card("Darcy", index.text.length)?.count)
    }

    @Test
    fun `names that share paragraphs are neighbours only as far as the bound`() {
        assertEquals(emptyList(), assertNotNull(book.card("Darcy", secondStart)).neighbours)
        assertTrue("Elizabeth" in assertNotNull(book.card("Darcy", end)).neighbours)
    }

    @Test
    fun `a name not yet met has no card`() {
        assertNull(book.card("Wickham", secondStart))
        assertNull(book.card("Pemberley", 5))
    }

    @Test
    fun `a selection that is not a short name has no card`() {
        assertNull(book.card("Darcy was proud and", end))
        assertNull(book.card("darcy", end))
        assertNull(book.card("Mr.", end))
        assertNull(book.card("", end))
    }

    @Test
    fun `the bound is the chapter start without a locator and unknown for a missing chapter`() {
        val body = (1..300).joinToString("\n") { "Line $it of the first chapter with some words in it to fill space." }
        val index = XRayIndex.build(listOf("OEBPS/a.xhtml" to body, "OEBPS/b.xhtml" to body))
        val second = index.chapters[1]
        assertEquals(second.start, index.boundFor("b.xhtml", null))
        assertEquals(second.start, index.boundFor("OEBPS/b.xhtml", 0.5))
        assertNull(index.boundFor("missing.xhtml", 0.5))
    }

    @Test
    fun `a first name merges with the one full name that starts with it`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "We met Elizabeth Bennet. Later Elizabeth smiled. Then Elizabeth left. She hugged Elizabeth Bennet again."))
        assertEquals(4, index.card("Elizabeth", index.text.length)?.count)
        assertEquals(4, index.card("Elizabeth Bennet", index.text.length)?.count)
    }

    @Test
    fun `a first name shared by two full names is not merged`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "We met Jane Bennet. We met Jane Austen. Later Jane smiled. Then Jane left. Jane Bennet wrote. We saw Jane Austen."))
        assertEquals(2, index.card("Jane Bennet", index.text.length)?.count)
        assertEquals(2, index.card("Jane Austen", index.text.length)?.count)
    }

    @Test
    fun `a no break space after an honorific still joins the name`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "We saw Mr.\u00a0Darcy. Then Mr.\u00a0Darcy left. Later Mr.\u00a0Darcy wrote.\nHe met Mr.\u00a0Bingley."))
        assertEquals(3, index.card("Darcy", index.text.length)?.count)
        assertEquals(3, index.card("Mr. Darcy", index.text.length)?.count)
    }

    @Test
    fun `a long sentence is cut at a word with an ellipsis`() {
        val long = "word ".repeat(40)
        val index = XRayIndex.build(listOf("a.xhtml" to "We saw Darcy. Then ${long}Darcy ${long}end. Later Darcy left."))
        val quotes = assertNotNull(index.card("Darcy", index.text.length)).quotes
        val cut = quotes.first { "Darcy" in it.text && it.text.length > 100 }
        assertTrue(cut.text.startsWith("…") && cut.text.endsWith("…"), cut.text)
        assertTrue(cut.text.drop(1).dropLast(1).split(" ").all { it.isNotEmpty() && it.all { c -> c.isLetter() } }, cut.text)
    }

    @Test
    fun `a quote does not keep the quotation marks around the speech`() {
        val index = XRayIndex.build(listOf("a.xhtml" to "We saw Darcy. \u201cCome, Darcy,\u201d said he. Then Darcy left."))
        val quotes = assertNotNull(index.card("Darcy", index.text.length)).quotes
        assertTrue(quotes.any { it.text == "Come, Darcy,\u201d said he." }, quotes.toString())
    }

    @Test
    fun `a located selection fixes the bound whatever the progression says`() {
        // An image-heavy chapter: the page's progression (0.5) is far past where its text is.
        val text = "Intro Darcy came. " + "Plain filler words go on here. ".repeat(130) + "Later Darcy left. " + "More filler text. ".repeat(100)
        val index = XRayIndex.build(listOf("a.xhtml" to text))
        val at = text.indexOf("Darcy came")
        val later = text.indexOf("Later Darcy")
        val bound = assertNotNull(index.boundFor("a.xhtml", 0.5, quote = "Darcy", before = "Intro "))
        assertEquals(at, bound)
        assertTrue(bound < later)
    }

    @Test
    fun `without a locator the bound is the chapter start`() {
        val body = (1..400).joinToString("\n") { "Line $it of the chapter with some words in it to fill space." }
        val index = XRayIndex.build(listOf("a.xhtml" to body))
        assertEquals(0, index.boundFor("a.xhtml", 0.5))
        assertEquals(0, index.boundFor("a.xhtml", 0.99))
    }

    @Test
    fun `a book longer than the cap is indexed up to the cap and says so`() {
        val chapter = "We saw Darcy here. " + "Filler words. ".repeat(40)
        val index = XRayIndex.build(listOf("a.xhtml" to chapter, "b.xhtml" to chapter, "c.xhtml" to chapter + " Wickham Wickham Wickham"), maxChars = 1200)
        assertTrue(index.partial)
        assertTrue(index.text.length <= 1300, "kept ${index.text.length}")
        assertNull(index.card("Wickham", index.text.length))
        assertTrue(assertNotNull(index.card("Darcy", index.text.length)).partial)
        assertTrue(!XRayIndex.build(listOf("a.xhtml" to chapter)).partial)
    }

    @Test
    fun `German text is recognised from its common words`() {
        val german = "Der Mann ging nicht in die Stadt, weil das Wetter schlecht war und die Kinder mit dem Hund spielten. Ich glaube, es ist ein guter Tag. ".repeat(20)
        val english = "The man did not go to the town because the weather was bad and the children played with the dog. I think it is a good day. ".repeat(20)
        assertTrue(XRayIndex.build(listOf("a.xhtml" to german)).germanText)
        assertTrue(!XRayIndex.build(listOf("a.xhtml" to english)).germanText)
    }

    @Test
    fun `a large generated book is indexed and answered quickly`() {
        val first = listOf("Alice", "Bob", "Carol", "Dmitri", "Eleanor", "Farid", "Gwen", "Hugo")
        val filler = "the and of to a in was he she it with for on as at had by said not but have they his her from one all would there their".split(" ")
        val random = kotlin.random.Random(7)
        val chapters = (1..60).map { c ->
            "c$c.xhtml" to (1..60).joinToString("\n") {
                (1..90).joinToString(" ") { w ->
                    when {
                        w % 12 == 0 -> first[random.nextInt(first.size)]
                        w % 30 == 1 -> "Mr. " + first[random.nextInt(first.size)]
                        else -> filler[random.nextInt(filler.size)]
                    }
                }.replaceFirstChar { it.uppercase() } + "."
            }
        }
        lateinit var index: XRayIndex
        val build = measureTime { index = XRayIndex.build(chapters) }
        assertTrue(index.text.length > 1_000_000)
        val answer = measureTime { assertNotNull(index.card("Alice", index.text.length / 2)) }
        println("xray perf: built ${index.text.length} chars in $build, card in $answer")
        assertTrue(build.inWholeMilliseconds < 8_000, "build took $build")
        assertTrue(answer.inWholeMilliseconds < 2_000, "card took $answer")
    }
}
