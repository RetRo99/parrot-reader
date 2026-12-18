package com.retro99.saved.domain

import com.retro99.saved.domain.model.SavedItemType
import com.retro99.saved.domain.model.SavedWord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AnkiExportTest {
    private val header = "#separator:tab\n#html:true\n#columns:Front\tBack\tSentence\tBook\n"

    private fun word(id: String, headword: String, gloss: String, pos: String? = "noun", sentence: String? = "A sentence $id.") =
        item(id, type = SavedItemType.Word, quote = sentence).copy(word = SavedWord(headword, headword, "en", gloss, pos))

    private fun anki(vararg items: com.retro99.saved.domain.model.SavedItem, title: String = "The Book") =
        SavedItemsExport.anki(listOf(SavedItemsExport.BookNotes(title, null, items.toList())))

    @Test
    fun `a word becomes one row after the three header lines Anki reads`() {
        assertEquals(
            header + "mouse\t(noun) a small rodent\tThe mice ran.\tThe Book\n",
            anki(word("1", "mouse", "a small rodent", sentence = "The mice ran.")),
        )
    }

    @Test
    fun `fields are HTML escaped and cannot hold a tab or a raw line break`() {
        val text = anki(word("1", "a<b", "tab\there & \"quote\"\nsecond\r\nthird", sentence = "say \"hi\"\t<i>x</i>"))
        val row = text.removePrefix(header)
        assertEquals("a&lt;b\t(noun) tab here &amp; &quot;quote&quot;<br>second<br>third\tsay &quot;hi&quot; &lt;i&gt;x&lt;/i&gt;\tThe Book\n", row)
        assertEquals(4, row.trimEnd('\n').split('\t').size)
        assertFalse('"' in row)
        assertEquals(1, row.count { it == '\n' })
    }

    @Test
    fun `an empty definition and a missing sentence keep their columns`() {
        val row = anki(word("1", "mouse", "", pos = null, sentence = null)).removePrefix(header)
        assertEquals("mouse\t\t\tThe Book\n", row)
        assertEquals("mouse\t(noun)\t\tThe Book\n", anki(word("1", "mouse", "  ", sentence = null)).removePrefix(header))
    }

    @Test
    fun `a front that starts with a hash is not read as a comment line`() {
        val row = anki(word("1", "#hashtag", "a tag", sentence = "#not front")).removePrefix(header)
        assertEquals("&#35;hashtag\t(noun) a tag\t#not front\tThe Book\n", row)
        assertFalse(row.startsWith("#"))
    }

    @Test
    fun `non Latin words and a book title with a tab survive`() {
        val row = anki(word("1", "猫", "ネコ — кошка", pos = null, sentence = "Σ猫が好き"), title = "Tab\tBook").removePrefix(header)
        assertEquals("猫\tネコ — кошка\tΣ猫が好き\tTab Book\n", row)
    }

    @Test
    fun `only words are exported and a book without words adds nothing`() {
        val text = SavedItemsExport.anki(
            listOf(
                SavedItemsExport.BookNotes("A", null, listOf(item("1"), item("2", type = SavedItemType.Bookmark))),
                SavedItemsExport.BookNotes("B", null, listOf(item("3"), word("4", "cat", "a pet"))),
            ),
        )
        assertEquals(header + "cat\t(noun) a pet\tA sentence 4.\tB\n", text)
        assertEquals(header, SavedItemsExport.anki(emptyList()))
    }

    @Test
    fun `many words keep their order one row each`() {
        val items = (1..500).map { word("$it", "w$it", "gloss $it") }.toTypedArray()
        val rows = anki(*items).lines().drop(3).filter { it.isNotEmpty() }
        assertEquals(500, rows.size)
        assertEquals("w1", rows.first().substringBefore('\t'))
        assertEquals("w500", rows.last().substringBefore('\t'))
        assertTrue(rows.all { it.count { c -> c == '\t' } == 3 })
    }

    @Test
    fun `the export sheet renders the Anki format with the same text`() {
        val books = listOf(SavedItemsExport.BookNotes("B", null, listOf(word("1", "cat", "a pet"))))
        val labels = SavedItemsExport.Labels("b", "h", "n", "l %s", "u")
        assertEquals(SavedItemsExport.anki(books), SavedItemsExport.render(HighlightExportFormat.AnkiTsv, books, labels))
    }

    @Test
    fun `the words of a deck are the rows of the text file with the same escaping`() {
        val items = arrayOf(
            word("1", "a<b", "tab\there & \"quote\"\nsecond", sentence = "say \"hi\"\t<i>x</i>"),
            word("2", "#tag", "gloss", sentence = null),
        )
        val books = listOf(SavedItemsExport.BookNotes("The <Book>", null, items.toList()))
        val rows = SavedItemsExport.anki(books).removePrefix(header).trimEnd('\n').split('\n').map { it.split('\t') }
        val words = SavedItemsExport.ankiWords(books)

        assertEquals(2, words.size)
        // The text file only differs where a row would start with a comment hash.
        assertEquals(listOf(words[0].front, words[0].back, words[0].sentence, words[0].bookTitle), rows[0])
        assertEquals(listOf("&#35;tag", words[1].back, "", words[1].bookTitle), rows[1])
        assertEquals("#tag", words[1].headword)
        assertEquals("a&lt;b", words[0].front)
        assertEquals("The &lt;Book&gt;", words[0].bookTitle)
    }

    @Test
    fun `a deck word keeps the plain sentence to speak and the book language`() {
        val book = SavedItemsExport.BookNotes("B", null, listOf(word("1", "gato", "cat", sentence = "  El gato duerme.\n")), language = "es-ES")
        val word = SavedItemsExport.ankiWords(listOf(book)).single()

        assertEquals("El gato duerme.", word.sentenceText)
        assertEquals("es-ES", word.book.language)
        assertEquals("1", word.itemId)
    }

    @Test
    fun `a word saved without a sentence has no sentence text`() {
        val word = SavedItemsExport.ankiWords(listOf(SavedItemsExport.BookNotes("B", null, listOf(word("1", "cat", "a pet", sentence = null))))).single()
        assertEquals("", word.sentenceText)
        assertEquals("", word.sentence)
    }

    @Test
    fun `the deck format is an apkg package and has no text`() {
        assertEquals("apkg", HighlightExportFormat.AnkiDeck.extension)
        assertEquals("application/apkg", HighlightExportFormat.AnkiDeck.mimeType)
        val books = listOf(SavedItemsExport.BookNotes("B", null, listOf(word("1", "cat", "a pet"))))
        assertEquals("", SavedItemsExport.render(HighlightExportFormat.AnkiDeck, books, SavedItemsExport.Labels("b", "h", "n", "l %s", "u")))
    }

    @Test
    fun `only words become deck words`() {
        val words = SavedItemsExport.ankiWords(
            listOf(SavedItemsExport.BookNotes("A", null, listOf(item("1"), item("2", type = SavedItemType.Bookmark), word("3", "cat", "a pet")))),
        )
        assertEquals(listOf("cat"), words.map { it.headword })
    }
}
