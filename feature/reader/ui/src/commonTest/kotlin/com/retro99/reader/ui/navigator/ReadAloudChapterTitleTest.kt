package com.retro99.reader.ui.navigator

import com.retro99.books.domain.model.BookType
import com.retro99.reader.ui.model.TocItemUiModel
import com.retro99.reader.ui.reader.tocLocator
import com.retro99.reader.ui.tts.TtsPlaybackInfo
import com.retro99.reader.ui.tts.TtsSentence
import kotlin.test.Test
import kotlin.test.assertEquals

/** RA-38: the media notification's chapter line is the chapter the reader's header names. */
class ReadAloudChapterTitleTest {

    // Pride and Prejudice puts several chapters in one file; pg-2b.html is in the spine but not in the Contents.
    private val contents = listOf(
        TocItemUiModel("pg-1.html#id1", "CHAPTER II."),
        TocItemUiModel("pg-1.html#id2", "CHAPTER III."),
        TocItemUiModel("pg-1.html#id3", "CHAPTER IV."),
        TocItemUiModel("pg-2.html", "Book Two"),
    )
    private val readingOrder = listOf("cover.html", "pg-1.html", "pg-2.html", "pg-2b.html")

    private fun sentences(count: Int) = List(count) { index -> TtsSentence(index, "parrot-sentence-$index", "Sentence $index.") }

    private fun titles(chapterHref: String, count: Int, locatorHref: String? = chapterHref, locatorTitle: String? = null) =
        readAloudChapterTitles(contents, readingOrder, chapterHref, sentences(count), locatorHref, locatorTitle)

    @Test
    fun titleMovesOnAcrossContentsEntriesInOneFile() {
        assertEquals(
            listOf("CHAPTER II.", "CHAPTER II.", "CHAPTER III.", "CHAPTER III.", "CHAPTER IV.", "CHAPTER IV."),
            titles("pg-1.html", 6),
        )
    }

    @Test
    fun afterAnAutomaticMoveTheNewChapterIsNamedNotTheOldLocator() {
        // The locator still names the previous file and its chapter.
        assertEquals(List(3) { "Book Two" }, titles("pg-2.html", 3, locatorHref = "pg-1.html", locatorTitle = "CHAPTER IV."))
    }

    @Test
    fun fileOutsideTheContentsIsNamedLikeTheHeader() {
        assertEquals(List(2) { "Book Two" }, titles("pg-2b.html", 2))
    }

    @Test
    fun contentsWinOverTheLocatorTitleWhichIsOnlyAFallback() {
        assertEquals(List(2) { "Book Two" }, titles("pg-2.html", 2, locatorTitle = "Something else"))
        assertEquals(List(2) { "Prologue" }, titles("cover.html", 2, locatorTitle = "Prologue"))
        assertEquals(List<String?>(2) { null }, titles("cover.html", 2))
    }

    @Test
    fun contentsAreReadOncePerChapterNotOncePerSentence() {
        var reads = 0
        readAloudChapterTitles(contents, readingOrder, "pg-2b.html", sentences(50), "pg-2b.html", null) { toc, href, order ->
            reads++
            tocLocator(toc, href, order)
        }
        assertEquals(1, reads)
    }

    private fun info(chapterTitle: String?, sentenceTitles: List<String?> = emptyList()) = TtsPlaybackInfo(
        serverId = "s",
        bookUuid = "b",
        bookType = BookType.EBOOK,
        bookTitle = "Pride and Prejudice",
        chapterTitle = chapterTitle,
        coverArtwork = null,
        sentenceChapterTitles = sentenceTitles,
    )

    @Test
    fun noChapterShowsTheBookAndParrot() {
        assertEquals("Pride and Prejudice" to "Parrot", info(null).mediaLinesAt(0))
    }

    @Test
    fun chapterNamedLikeTheBookIsShownOnce() {
        assertEquals("Pride and Prejudice" to "Parrot", info("Pride and Prejudice").mediaLinesAt(0))
        assertEquals("Pride and Prejudice" to "Parrot", info(null, listOf(" pride and prejudice ")).mediaLinesAt(0))
    }

    @Test
    fun eachSentenceCarriesItsOwnChapter() {
        val playing = info("CHAPTER II.", listOf("CHAPTER II.", "CHAPTER III."))
        assertEquals("CHAPTER II." to "Pride and Prejudice", playing.mediaLinesAt(0))
        assertEquals("CHAPTER III." to "Pride and Prejudice", playing.mediaLinesAt(1))
    }
}
