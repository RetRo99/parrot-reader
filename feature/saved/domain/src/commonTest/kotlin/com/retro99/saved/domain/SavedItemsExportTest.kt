package com.retro99.saved.domain

import com.retro99.base.formatClockTime
import com.retro99.saved.domain.model.SavedItemType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SavedItemsExportTest {
    @Test
    fun `the default label for a file of several books is Saved`() {
        assertEquals("Saved", SavedItemsExport.Labels("b", "h", "n", "l", "c").allBooks)
    }

    private val labels = SavedItemsExport.Labels(
        bookmark = "Bookmark",
        highlight = "Highlight",
        note = "Note",
        listeningFormat = "listening, %s",
        untitledChapter = "Untitled",
    )
    private val items = listOf(
        item("1", type = SavedItemType.Bookmark, quote = "They left the road.", chapter = "6 · The Hill Road", totalProgression = 0.41),
        item("2", quote = "The lanterns flickered.", note = "Back in the last chapter?"),
        item("3", type = SavedItemType.Bookmark, quote = "“It was not mine to open.”", audioMs = 15_128_000),
    )

    @Test
    fun `plain text lists items in book order under chapter headings`() {
        // When
        val text = SavedItemsExport.plainText("The Lantern Ferry", "A. Writer", items, labels)

        // Then
        assertEquals(
            """
            The Lantern Ferry — A. Writer

            6 · The Hill Road

            “They left the road.”
            Bookmark · 41%

            8. The Crossing

            “The lanterns flickered.”
            Note: Back in the last chapter?
            Highlight · 62%

            ““It was not mine to open.””
            Bookmark · listening, 4:12:08

            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `markdown quotes the text and puts the note in bold`() {
        // When
        val markdown = SavedItemsExport.markdown("The Lantern Ferry", null, items.take(2), labels)

        // Then
        assertEquals(
            """
            ---
            title: "The Lantern Ferry"
            ---
            # The Lantern Ferry

            ## 6 · The Hill Road

            > They left the road.

            *Bookmark · 41%* ^parrot-1

            ## 8. The Crossing

            > The lanterns flickered.

            **Note:** Back in the last chapter?

            *Highlight · 62%* ^parrot-2

            """.trimIndent(),
            markdown,
        )
    }

    @Test
    fun `markdown front matter carries author and isbn - quoted for YAML - and ids stay Obsidian-safe`() {
        // When
        val markdown = SavedItemsExport.markdown(
            "The \"Lantern\" Ferry", "A. Writer", listOf(item("a1b2:c3")), labels, isbn = "978-0-00-000000-2",
        )

        // Then
        assertTrue(
            markdown.startsWith(
                """
                ---
                title: "The \"Lantern\" Ferry"
                author: "A. Writer"
                isbn: "978-0-00-000000-2"
                ---
                # The "Lantern" Ferry

                _A. Writer_
                """.trimIndent(),
            ),
            markdown,
        )
        assertTrue(markdown.contains("*Highlight · 62%* ^parrot-a1b2-c3\n"), markdown)
    }

    @Test
    fun `markdown keeps a multi-line note on its lines and an empty note out`() {
        // When
        val markdown = SavedItemsExport.markdown(
            "Book", null, listOf(item("1", note = "First line\nSecond line"), item("2", note = "   ")), labels,
        )

        // Then
        assertTrue(markdown.contains("**Note:** First line  \nSecond line\n"), markdown)
        assertEquals(1, Regex("Note:").findAll(markdown).count())
    }

    @Test
    fun `all books in one markdown file keep each book's items under it - in the order given`() {
        // Given
        val other = SavedItemsExport.BookNotes("Second Book", "B. Writer", listOf(item("9", quote = "Later.", chapter = "1. Start")))
        val first = SavedItemsExport.BookNotes("The Lantern Ferry", null, listOf(item("2", quote = "Two"), item("1", quote = "One")))

        // When
        val markdown = SavedItemsExport.markdown(listOf(first, other), labels)

        // Then
        assertEquals(
            """
            ---
            title: "Saved"
            ---
            # Saved

            ## The Lantern Ferry

            ### 8. The Crossing

            > Two

            *Highlight · 62%* ^parrot-2

            > One

            *Highlight · 62%* ^parrot-1

            ## Second Book

            _B. Writer_

            ### 1. Start

            > Later.

            *Highlight · 62%* ^parrot-9

            """.trimIndent(),
            markdown,
        )
    }

    @Test
    fun `csv follows the Readwise template and quotes commas - quote marks and line breaks per RFC 4180`() {
        // Given
        val book = SavedItemsExport.BookNotes(
            "Ferry, The",
            "A. Writer",
            listOf(
                item("1", quote = "He said \"stop\", then left.", note = "Line one\nLine two", createdAt = "2026-10-01T10:00:00Z"),
                item("2", type = SavedItemType.Bookmark, quote = null, chapter = null, totalProgression = null),
                item("3", type = SavedItemType.Bookmark, quote = "A sentence.", createdAt = "2026-10-02T08:30:15.250Z"),
            ),
            isbn = "978-0-00-000000-2",
        )

        // When
        val csv = SavedItemsExport.csv(listOf(book))

        // Then: the empty bookmark is left out; Location counts place in the book.
        assertEquals(
            "\uFEFFHighlight,Title,Author,URL,Note,Location,Date\r\n" +
                "\"He said \"\"stop\"\", then left.\",\"Ferry, The\",A. Writer,,\"Line one\nLine two\",1,2026-10-01 10:00:00\r\n" +
                "A sentence.,\"Ferry, The\",A. Writer,,,3,2026-10-02 08:30:15\r\n",
            csv,
        )
    }

    @Test
    fun `render picks the format's writer`() {
        val books = listOf(SavedItemsExport.BookNotes("Book", null, listOf(item("1"))))

        assertEquals(SavedItemsExport.csv(books), SavedItemsExport.render(HighlightExportFormat.ReadwiseCsv, books, labels))
        assertEquals(SavedItemsExport.markdown(books, labels), SavedItemsExport.render(HighlightExportFormat.Markdown, books, labels))
        assertEquals(SavedItemsExport.plainText(books, labels), SavedItemsExport.render(HighlightExportFormat.PlainText, books, labels))
    }

    @Test
    fun `csv keeps a spreadsheet from running a quote as a formula`() {
        // When
        val csv = SavedItemsExport.csv(
            listOf(SavedItemsExport.BookNotes("Book", null, listOf(item("1", quote = "=HYPERLINK(\"x\")", note = "+1")))),
        )

        // Then
        assertTrue(csv.contains("\n\"'=HYPERLINK(\"\"x\"\")\",Book,,,'+1,"), csv)
    }

    @Test
    fun `csv rows follow the books and items in the order given`() {
        // Given
        val books = listOf(
            SavedItemsExport.BookNotes("B", null, listOf(item("3"), item("1"))),
            SavedItemsExport.BookNotes("A", null, listOf(item("2"))),
        )

        // When
        val quotes = SavedItemsExport.csv(books).trimEnd().lines().drop(1).map { row -> row.substringBefore(',') }

        // Then
        assertEquals(listOf("Quote 3", "Quote 1", "Quote 2"), quotes)
    }

    @Test
    fun `html is one escaped page with each item anchored by its id`() {
        // When
        val html = SavedItemsExport.html(
            listOf(SavedItemsExport.BookNotes("<Ferry> & Co", "A. Writer", listOf(item("1", quote = "a < b\nc", note = "Mine & yours")))),
            labels,
        )

        // Then
        assertTrue(html.startsWith("<!DOCTYPE html>"), html)
        assertTrue(html.contains("<title>&lt;Ferry&gt; &amp; Co</title>"), html)
        assertTrue(html.contains("<h1>&lt;Ferry&gt; &amp; Co</h1>"), html)
        assertTrue(html.contains("<article id=\"parrot-1\">\n<blockquote>a &lt; b<br>\nc</blockquote>"), html)
        assertTrue(html.contains("<p class=\"note\"><b>Note:</b> Mine &amp; yours</p>"), html)
        assertTrue(!html.contains("<script") && !html.contains("http"), html)
    }

    @Test
    fun `plain text of several books separates them and leaves an empty note out`() {
        // When
        val text = SavedItemsExport.plainText(
            listOf(
                SavedItemsExport.BookNotes("One", null, listOf(item("1", quote = "First", note = ""))),
                SavedItemsExport.BookNotes("Two", "B", listOf(item("2", quote = "Second"))),
            ),
            labels,
        )

        // Then
        assertEquals(
            """
            One

            8. The Crossing

            “First”
            Highlight · 62%

            Two — B

            8. The Crossing

            “Second”
            Highlight · 62%

            """.trimIndent(),
            text,
        )
    }

    @Test
    fun `audio time reads as hours minutes seconds`() {
        assertEquals("4:12:08", formatClockTime(15_128_000))
        assertEquals("3:05", formatClockTime(185_000))
    }

    private val tagged = listOf(
        item("t1", quote = "Call me Ishmael.", note = "Sets the tone.").copy(tags = listOf("wit", "first lines", "2026")),
        item("t2", quote = "No tags here."),
    )
    private val taggedBook = listOf(SavedItemsExport.BookNotes("Moby-Dick", "Herman Melville", tagged))

    @Test
    fun markdownTagsGoBeforeTheMetaWithDashesAndBareDigits() {
        val text = SavedItemsExport.markdown(taggedBook, labels)
        assertTrue("**Note:** Sets the tone.\n\nTags: #wit #first-lines 2026\n*Highlight · 62%* ^parrot-t1" in text, text)
        assertEquals(1, Regex("Tags:").findAll(text).count(), "an item without tags gets no tag line")
    }

    @Test
    fun plainTextTagsFollowTheNote() {
        val text = SavedItemsExport.plainText(taggedBook, labels)
        assertTrue("Note: Sets the tone.\nTags: wit, first lines, 2026\nHighlight · 62%" in text, text)
        assertEquals(1, Regex("Tags:").findAll(text).count())
    }

    @Test
    fun readwiseCsvPutsInlineTagsAtTheStartOfTheNote() {
        val csv = SavedItemsExport.csv(taggedBook)
        assertTrue("\".wit .first-lines .2026\nSets the tone.\"" in csv, csv)
        assertTrue(csv.lines().first().endsWith("Highlight,Title,Author,URL,Note,Location,Date"), "no new column")
        assertEquals(".solo", SavedItemsExport.readwiseNote(item("x").copy(tags = listOf("solo"))))
        assertEquals(null, SavedItemsExport.readwiseNote(item("y")))
    }

    @Test
    fun htmlHasATagsLine() {
        assertTrue("<p class=\"tags\">Tags: wit, first lines, 2026</p>" in SavedItemsExport.html(taggedBook, labels))
    }
}
