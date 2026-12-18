package com.retro99.reader.ui.navigator

import com.retro99.reader.ui.tts.TtsSentence
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The sentence being read is kept, and Listen resumes from it after a reopen (RA-12, audit B4). */
class ReadAloudSentencePlaceTest {

    private val chapter = (0..5).map { index -> TtsSentence(index, "parrot-sentence-$index", "Sentence $index.") }
    private var clock = 0L
    private val stored = mutableListOf<ReadAloudSentencePlace>()
    private val saver = SentencePlaceSaver(save = { place -> stored += place }, now = { clock })

    @Test
    fun `the sentence is saved once per sentence start and resumed after a reopen`() = runTest {
        saver.onSentenceStarted("ch1.xhtml", chapter[3])
        // The same sentence again (its length arrived, the highlight re-ran): not saved twice.
        saver.onSentenceStarted("ch1.xhtml", chapter[3])
        saver.onSentenceStarted("ch1.xhtml", null)
        clock = 10_000
        saver.onSentenceStarted("ch1.xhtml", chapter[4])

        assertEquals(
            listOf(
                ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-3", savedAtMs = 0, sessionId = ReadAloudProcess.sessionId),
                ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-4", savedAtMs = 10_000, sessionId = ReadAloudProcess.sessionId),
            ),
            stored,
        )

        // Reopened (or the process died): a new reader with the chapter on screen, the sentence on the page.
        assertEquals(4, resumeIndexFromPlace(stored.last(), chapterHref = "ch1.xhtml", sentences = chapter) { true })
    }

    @Test
    fun `while reading the place is written at most once every ten seconds`() {
        saver.onSentenceStarted("ch1.xhtml", chapter[0])
        clock = 4_000
        saver.onSentenceStarted("ch1.xhtml", chapter[1])
        clock = 9_999
        saver.onSentenceStarted("ch1.xhtml", chapter[2])
        assertEquals(listOf("parrot-sentence-0"), stored.map { it.elementId })

        clock = 10_000
        saver.onSentenceStarted("ch1.xhtml", chapter[3])
        assertEquals(listOf("parrot-sentence-0", "parrot-sentence-3"), stored.map { it.elementId })
    }

    @Test
    fun `a chapter change writes at once and a pause writes what was not written`() {
        saver.onSentenceStarted("ch1.xhtml", chapter[0])
        clock = 1_000
        saver.onSentenceStarted("ch1.xhtml", chapter[1])
        clock = 2_000
        saver.onSentenceStarted("ch2.xhtml", chapter[0])
        clock = 3_000
        saver.onSentenceStarted("ch2.xhtml", chapter[1])
        saver.flush() // paused, stopped or closed
        saver.flush() // nothing new: nothing written

        assertEquals(
            listOf("ch1.xhtml" to "parrot-sentence-0", "ch2.xhtml" to "parrot-sentence-0", "ch2.xhtml" to "parrot-sentence-1"),
            stored.map { it.href to it.elementId },
        )
    }

    @Test
    fun `after the book left the library nothing more is written`() {
        saver.onSentenceStarted("ch1.xhtml", chapter[0])
        clock = 1_000
        saver.onSentenceStarted("ch1.xhtml", chapter[1])
        saver.stop()
        saver.flush()
        clock = 60_000
        saver.onSentenceStarted("ch2.xhtml", chapter[2])

        assertEquals(listOf("parrot-sentence-0"), stored.map { it.elementId })
    }

    @Test
    fun `rejoining consumes the closed flag once and preserves the held sentence`() {
        clock = 100
        saver.onSentenceStarted("ch1.xhtml", chapter[2], closed = true)
        val held = stored.single()

        clock = 10_000
        saver.consumeClosedPlace()
        saver.consumeClosedPlace()

        assertEquals(listOf(held, held.copy(closed = false)), stored)
    }

    @Test
    fun `a saved sentence in another chapter leaves the start to the page shown`() = runTest {
        val place = ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-4")
        assertNull(resumeIndexFromPlace(place, chapterHref = "ch2.xhtml", sentences = chapter) { true })
        assertNull(resumeIndexFromPlace(place.copy(elementId = "gone"), chapterHref = "ch1.xhtml", sentences = chapter) { true })
        assertNull(resumeIndexFromPlace(null, chapterHref = "ch1.xhtml", sentences = chapter) { true })
        assertNull(resumeIndexFromPlace(place.copy(elementId = null), chapterHref = "ch1.xhtml", sentences = chapter) { true })
    }

    @Test
    fun `RA-9 - a saved sentence not on the page shown leaves the start to the page`() = runTest {
        val place = ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-1")
        // Read on by eye past the kept sentence: it is no longer on the page.
        assertNull(resumeIndexFromPlace(place, chapterHref = "ch1.xhtml", sentences = chapter) { id -> id == "parrot-sentence-4" })
    }

    @Test
    fun `QA-BUG-0197 - after a kill the page is behind the kept sentence and the kept sentence is resumed`() = runTest {
        val place = ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-4")
        // The reader reopened at the chapter start (the saved page), the voice had reached sentence 4 on a later page.
        val resumed = resumeIndexFromPlace(
            place, chapterHref = "ch1.xhtml", sentences = chapter,
            firstVisibleElementId = { "parrot-sentence-0" },
            fromEarlierProcess = true,
        ) { id -> id == "parrot-sentence-0" || id == "parrot-sentence-1" }
        assertEquals(4, resumed)
    }

    @Test
    fun `QA-BUG-0197 - paging back in a live session starts on the page shown`() = runTest {
        val place = ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-4")
        // The place was saved by this very process: the reader paged back by hand and pressed Listen (RA-9).
        assertNull(
            resumeIndexFromPlace(
                place, chapterHref = "ch1.xhtml", sentences = chapter,
                firstVisibleElementId = { "parrot-sentence-0" },
                fromEarlierProcess = false,
            ) { id -> id == "parrot-sentence-0" },
        )
    }

    @Test
    fun `QA-BUG-0197 - a page shown past the kept sentence still wins`() = runTest {
        val place = ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-1")
        assertNull(
            resumeIndexFromPlace(
                place, chapterHref = "ch1.xhtml", sentences = chapter,
                firstVisibleElementId = { "parrot-sentence-3" },
            ) { id -> id == "parrot-sentence-3" },
        )
    }

    @Test
    fun `a closed place lands unless another device read the book after it was saved`() {
        val closed = ReadAloudSentencePlace("ch1.xhtml", "parrot-sentence-2", closed = true, savedAtMs = 5_000)
        assertEquals(closed, closedPlaceToLand(closed, otherDeviceReadAtMs = null))
        assertEquals(closed, closedPlaceToLand(closed, otherDeviceReadAtMs = 5_000))
        assertNull(closedPlaceToLand(closed, otherDeviceReadAtMs = 5_001))
        // Already landed once (saved back as not closed): not again.
        assertNull(closedPlaceToLand(closed.copy(closed = false), otherDeviceReadAtMs = null))
        assertNull(closedPlaceToLand(null, otherDeviceReadAtMs = null))
    }

    @Test
    fun `RA-31 - the pieces of a long sentence share its number`() {
        val pieces = listOf(
            TtsSentence(0, "p0", "Long, first piece"),
            TtsSentence(1, "p0", "long, second piece."),
            TtsSentence(2, "p1", "Short."),
            TtsSentence(3, "p2", "Next."),
        )
        assertEquals(listOf(1, 1, 2, 3), pieces.indices.map { pageSentenceNumber(pieces, it) })
        assertEquals(3, pageSentenceCount(pieces))
    }

    @Test
    fun `QA-BUG-0197 - a place saved by this session is not from an earlier process whatever the clock says`() {
        val now = ReadAloudProcess.sessionId
        // Clock set back after the save, or forward: only the session id counts.
        assertEquals(false, ReadAloudSentencePlace("c.xhtml", "e", savedAtMs = 1, sessionId = now).isFromEarlierProcess())
        assertEquals(false, ReadAloudSentencePlace("c.xhtml", "e", savedAtMs = Long.MAX_VALUE, sessionId = now).isFromEarlierProcess())
    }

    @Test
    fun `QA-BUG-0197 - a place from another session or none is from an earlier process`() {
        assertEquals(true, ReadAloudSentencePlace("c.xhtml", "e", savedAtMs = Long.MAX_VALUE, sessionId = "other").isFromEarlierProcess())
        assertEquals(true, ReadAloudSentencePlace("c.xhtml", "e", savedAtMs = Long.MAX_VALUE).isFromEarlierProcess())
        assertEquals(false, null.isFromEarlierProcess())
    }

    @Test
    fun `QA-BUG-0197 - the saver stamps the places with this session`() {
        saver.onSentenceStarted("ch1.xhtml", chapter[1])
        saver.saveChapterStart("ch2.xhtml")
        assertEquals(listOf(ReadAloudProcess.sessionId, ReadAloudProcess.sessionId), stored.map { it.sessionId })
    }
}
