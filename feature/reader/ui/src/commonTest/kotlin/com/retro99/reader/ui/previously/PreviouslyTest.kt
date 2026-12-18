package com.retro99.reader.ui.previously

import com.retro99.reader.domain.recap.RecapChapter
import com.retro99.reader.domain.recap.RecapPosition
import com.retro99.reader.domain.recap.RecapStatus
import com.retro99.reader.domain.recap.SessionRecap
import com.retro99.reader.ui.navigator.TtsPreviewState
import com.retro99.reader.ui.recap.ReaderRecapBanner
import com.retro99.reader.ui.reader.ChapterWords
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PreviouslyTest {
    private val day = 86_400_000L
    private val now = 100 * day

    @Test
    fun `offered at the threshold and not a day before`() {
        assertTrue(shouldOfferPreviously(now - 7 * day, now, 7, 0.3))
        assertFalse(shouldOfferPreviously(now - 7 * day + 1, now, 7, 0.3))
    }

    @Test
    fun `the days setting moves the threshold and zero turns it off`() {
        assertTrue(shouldOfferPreviously(now - 3 * day, now, 3, 0.3))
        assertFalse(shouldOfferPreviously(now - 30 * day, now, 0, 0.3))
    }

    @Test
    fun `no offer for a new book or an unknown last read time`() {
        assertFalse(shouldOfferPreviously(now - 30 * day, now, 7, null))
        assertFalse(shouldOfferPreviously(now - 30 * day, now, 7, 0.0))
        assertFalse(shouldOfferPreviously(null, now, 7, 0.5))
    }

    private val sentences = (1..10).map { "Sentence number $it ends here." }

    @Test
    fun `text at and after the position never reaches the card`() {
        // The page starts at sentence 6.
        val before = sentencesBefore(sentences, 0.5, quote = sentences[5], before = sentences[4])
        assertEquals(sentences.take(5), before)
        val card = buildPreviouslyCard("One", before, 50, 1000, 200, 8)!!
        for (later in sentences.drop(5)) assertFalse(card.passage.contains(later))
    }

    @Test
    fun `an image-heavy chapter is bound by the words and not by the progression`() {
        // Pictures fill the layout, so the page reports 0.9 while it sits on sentence 3.
        val before = sentencesBefore(sentences, 0.9, quote = sentences[2], before = sentences[1])
        assertEquals(sentences.take(2), before)
        assertFalse(lastPassage(before).contains(sentences[2]))
    }

    @Test
    fun `without the page's words none of the chapter counts and an earlier chapter is used`() {
        assertTrue(sentencesBefore(sentences, 0.9, quote = "", before = "").isEmpty())
        val earlier = listOf(emptyList(), listOf("The end of the last chapter."))
        assertEquals(listOf("The end of the last chapter."), readBefore(sentences, 0.9, "", "", earlier))
        assertTrue(readBefore(sentences, 0.9, "", "", emptyList()).isEmpty())
    }

    @Test
    fun `card holds chapter passage names progress and time left`() {
        val read = listOf(
            "It was late.", "Then Elena spoke to Marcus.", "Marcus nodded at Elena.", "Elena left the hall.",
            "Nobody told Marcus about Elena.", "Rain fell.",
        )
        val card = buildPreviouslyCard("Chapter 3", read, 42, 460, 230, 9)!!
        assertEquals("Chapter 3", card.chapterTitle)
        assertEquals(listOf("Elena", "Marcus"), card.names)
        assertEquals(42, card.percent)
        assertEquals(2, card.minutesLeft)
        assertEquals(9, card.daysAway)
        assertTrue(card.passage.endsWith("Rain fell."))
    }

    @Test
    fun `passage is a few sentences and keeps whole sentences`() {
        val long = (1..40).map { "This is a rather long sentence number $it." }
        val passage = lastPassage(long)
        assertTrue(passage.length <= 950)
        assertTrue(passage.endsWith("number 40."))
        assertTrue(passage.startsWith("This is"))
    }

    @Test
    fun `no text read gives no card unless an AI summary exists`() {
        assertNull(buildPreviouslyCard("One", emptyList(), 0, null, null, 8))
        assertEquals("Recap.", buildPreviouslyCard("One", emptyList(), 5, null, null, 8, summary = "Recap.")?.summary)
    }

    @Test
    fun `unknown length gives no time left`() {
        assertNull(minutesLeft(null, 200))
        assertEquals(3, minutesLeft(500, null))
    }

    @Test
    fun `words left count the rest of the chapter and the chapters after it`() {
        val chapters = listOf(ChapterWords("a.xhtml", 100), ChapterWords("b.xhtml", 200), ChapterWords("c.xhtml", 300))
        assertEquals(400, remainingWords(chapters, "b.xhtml#x", 0.5))
        assertNull(remainingWords(chapters, "zzz.xhtml", 0.5))
    }

    private fun recap(end: Double?, status: RecapStatus = RecapStatus.SUCCEEDED, summary: String? = "It went on.") = SessionRecap(
        sessionId = "s", serverId = "srv", bookId = "b", status = status, summary = summary, lastError = null,
        startPosition = RecapPosition(), endPosition = RecapPosition(totalProgression = end),
        startChapter = RecapChapter(), endChapter = RecapChapter(), attemptCount = 0, nextAttemptAt = null,
        engineId = "cloud", model = null, createdAt = 1, updatedAt = 1, endedAt = 2, generatedAt = null,
    )

    @Test
    fun `AI recap is used only when allowed and ended where the book opened`() {
        assertEquals("It went on.", previouslyAiSummary(listOf(recap(0.5)), true, true, 0.5))
        assertEquals("It went on.", previouslyAiSummary(listOf(recap(0.5)), true, true, 0.51))
        // Opened further on than the recap reaches: it cannot be vouched for.
        assertNull(previouslyAiSummary(listOf(recap(0.5)), true, true, 0.8))
        // Opened before where it ended: it would tell what comes next.
        assertNull(previouslyAiSummary(listOf(recap(0.5)), true, true, 0.3))
    }

    @Test
    fun `AI unavailable falls back to the on-device card`() {
        assertNull(previouslyAiSummary(listOf(recap(0.5)), cloudEnabled = false, available = true, progression = 0.5))
        assertNull(previouslyAiSummary(listOf(recap(0.5)), cloudEnabled = true, available = false, progression = 0.5))
        assertNull(previouslyAiSummary(listOf(recap(0.5, RecapStatus.PENDING, null)), true, true, 0.5))
        assertNull(previouslySummary(null))
        assertNull(previouslySummary(ReaderRecapBanner("s", "", isLatestSession = true, isWriting = true)))
        assertEquals("It went on.", previouslySummary(ReaderRecapBanner("s", "It went on.", true)))
        assertNull(buildPreviouslyCard("One", listOf("Hello there.", "More text."), 10, 100, 200, 8, previouslySummary(null))!!.summary)
    }

    @Test
    fun `the old recap stays shut while Previously is on offer and after it is closed`() {
        assertTrue(recapAutoOpenBlocked(audioActive = false, previouslyOffered = true))
        assertTrue(recapAutoOpenBlocked(audioActive = true, previouslyOffered = false))
        assertFalse(recapAutoOpenBlocked(audioActive = false, previouslyOffered = false))
    }

    @Test
    fun `one return is offered once and not again after a restart`() {
        val disk = HashMap<String, Long>()
        val first = PreviouslyOffers({ disk[it] }, { key, at -> disk[key] = at })
        assertTrue(first.claim("b1", 5))
        assertFalse(first.claim("b1", 5))
        // A new process over the same storage.
        val restarted = PreviouslyOffers({ disk[it] }, { key, at -> disk[key] = at })
        assertFalse(restarted.claim("b1", 5))
        assertTrue(restarted.claim("b1", 6))
        assertTrue(restarted.claim("b2", 5))
    }

    @Test
    fun `Listen resets when the voice never starts`() = runTest(timeout = 20.seconds) {
        awaitPreviewEnd(MutableStateFlow(TtsPreviewState.IDLE), startMs = 1_000, maxMs = 5_000)
        assertEquals(1_000, currentTime)
    }

    @Test
    fun `Listen resets when the voice never finishes`() = runTest(timeout = 20.seconds) {
        awaitPreviewEnd(MutableStateFlow(TtsPreviewState.SPEAKING), startMs = 1_000, maxMs = 5_000)
        assertEquals(5_000, currentTime)
    }

    @Test
    fun `Listen resets as soon as the voice is idle again`() = runTest(timeout = 20.seconds) {
        val states = MutableStateFlow(TtsPreviewState.SPEAKING)
        states.value = TtsPreviewState.IDLE
        awaitPreviewEnd(flowOf(TtsPreviewState.LOADING, TtsPreviewState.SPEAKING, TtsPreviewState.IDLE), 1_000, 5_000)
        assertEquals(0, currentTime)
    }
}
